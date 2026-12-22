package main

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/godbus/dbus/v5"
)

// Nearly every Linux player, and every browser, can be controlled through the
// MPRIS standard: https://specifications.freedesktop.org/mpris-spec/latest/
const (
	mprisPrefix = "org.mpris.MediaPlayer2."
	mprisPath   = dbus.ObjectPath("/org/mpris/MediaPlayer2")
	mprisRoot   = "org.mpris.MediaPlayer2"
	mprisPlayer = "org.mpris.MediaPlayer2.Player"

	maxCover     = 8 << 20
	playerAnswer = 2 * time.Second
)

// song is what the notch shows. Position and Length are in milliseconds, and
// Length is 0 when the player does not know it.
type song struct {
	App, Title, Artist   string
	Cover                string // a local file, or empty
	Playing              bool
	CanPrevious, CanNext bool
	CanSeek              bool
	Position, Length     int64
}

// player is one running program that can play music.
type player struct {
	name     string // on the bus
	track    dbus.ObjectPath
	coverURL string
	song     song
}

type jukebox struct {
	conn     *dbus.Conn
	coverDir string
	changed  func()

	mu      sync.Mutex
	current player // name is empty when nothing plays
	asked   string // the cover downloaded last, so that a failure is not repeated
}

func newJukebox() *jukebox {
	dir, err := os.UserCacheDir()
	if err != nil {
		dir = os.TempDir()
	}
	return &jukebox{coverDir: filepath.Join(dir, "fling", "covers"), changed: func() {}}
}

// run follows all players until the bus closes.
func (j *jukebox) run() {
	conn := j.conn
	signals := make(chan *dbus.Signal, 64)
	conn.Signal(signals)
	for _, match := range [][]dbus.MatchOption{
		{dbus.WithMatchInterface("org.freedesktop.DBus.Properties"), dbus.WithMatchObjectPath(mprisPath)},
		{dbus.WithMatchInterface(mprisPlayer), dbus.WithMatchMember("Seeked"), dbus.WithMatchObjectPath(mprisPath)},
		{dbus.WithMatchInterface("org.freedesktop.DBus"), dbus.WithMatchMember("NameOwnerChanged"),
			dbus.WithMatchArg0Namespace(strings.TrimSuffix(mprisPrefix, "."))},
	} {
		if err := conn.AddMatchSignal(match...); err != nil {
			log.Printf("music: %v", err)
			return
		}
	}
	j.refresh(false)
	// Players send several signals for one new song, so wait for the last.
	var soon <-chan time.Time
	seeked := false
	for {
		select {
		case s, ok := <-signals:
			if !ok {
				return
			}
			seeked = seeked || s.Name == mprisPlayer+".Seeked"
			if soon == nil {
				soon = time.After(150 * time.Millisecond)
			}
		case <-soon:
			soon = nil
			j.refresh(seeked)
			seeked = false
		}
	}
}

func (j *jukebox) refresh(seeked bool) {
	var names []string
	if err := j.conn.BusObject().Call("org.freedesktop.DBus.ListNames", 0).Store(&names); err != nil {
		log.Printf("music: %v", err)
		return
	}
	var players []player
	for _, name := range names {
		// playerctld only repeats what another player says.
		if strings.HasPrefix(name, mprisPrefix) && name != mprisPrefix+"playerctld" {
			if p, err := j.read(name); err == nil {
				players = append(players, p)
			}
		}
	}
	j.mu.Lock()
	next := choosePlayer(players, j.current.name)
	next.song.Cover = j.cover(next.coverURL)
	missing := next.song.Cover == "" && next.coverURL != j.asked
	if missing {
		j.asked = next.coverURL
	}
	old, now := j.current, next
	j.current = next
	j.mu.Unlock()
	// The position always moves; it alone is no news.
	old.song.Position, now.song.Position = 0, 0
	if old != now || seeked {
		j.changed()
	}
	if missing {
		go j.fetchCover(next.coverURL)
	}
}

func (j *jukebox) read(name string) (player, error) {
	ctx, cancel := context.WithTimeout(context.Background(), playerAnswer)
	defer cancel()
	var props map[string]dbus.Variant
	object := j.conn.Object(name, mprisPath)
	err := object.CallWithContext(ctx, "org.freedesktop.DBus.Properties.GetAll", dbus.FlagNoAutoStart, mprisPlayer).Store(&props)
	if err != nil {
		return player{}, err
	}
	p := playerFrom(name, props)
	var app dbus.Variant
	if object.CallWithContext(ctx, "org.freedesktop.DBus.Properties.Get", 0, mprisRoot, "Identity").Store(&app) == nil {
		p.song.App = tidy(as[string](app), 40)
	}
	if p.song.Title == "" {
		p.song.Title = p.song.App
	}
	return p, nil
}

// as reads a value whose type players sometimes get wrong.
func as[T any](v dbus.Variant) T {
	value, _ := v.Value().(T)
	return value
}

func number(v dbus.Variant) int64 {
	switch n := v.Value().(type) {
	case int64:
		return n
	case uint64:
		return int64(n)
	case int32:
		return int64(n)
	case uint32:
		return int64(n)
	case float64:
		return int64(n)
	}
	return 0
}

func playerFrom(name string, props map[string]dbus.Variant) player {
	meta := as[map[string]dbus.Variant](props["Metadata"])
	artist := strings.Join(as[[]string](meta["xesam:artist"]), ", ")
	if artist == "" {
		artist = as[string](meta["xesam:artist"])
	}
	return player{
		name:     name,
		track:    as[dbus.ObjectPath](meta["mpris:trackid"]),
		coverURL: as[string](meta["mpris:artUrl"]),
		song: song{
			Title:       tidy(as[string](meta["xesam:title"]), 120),
			Artist:      tidy(artist, 120),
			Playing:     as[string](props["PlaybackStatus"]) == "Playing",
			CanPrevious: as[bool](props["CanGoPrevious"]),
			CanNext:     as[bool](props["CanGoNext"]),
			CanSeek:     as[bool](props["CanSeek"]),
			Position:    max(0, number(props["Position"])/1000),
			Length:      max(0, number(meta["mpris:length"])/1000),
		},
	}
}

// choosePlayer prefers whatever plays now, then the one shown before. A player
// that has no song loaded is never chosen.
func choosePlayer(players []player, before string) player {
	var best player
	score := 0
	for _, p := range players {
		s := 1
		if p.song.Playing {
			s += 2
		} else if p.track == "" && p.coverURL == "" && p.song.Length == 0 {
			continue
		}
		if p.name == before {
			s++
		}
		if s > score {
			best, score = p, s
		}
	}
	return best
}

// now returns the current song with a fresh position.
func (j *jukebox) now() song {
	j.mu.Lock()
	p := j.current
	j.mu.Unlock()
	if p.name == "" || j.conn == nil {
		return song{}
	}
	ctx, cancel := context.WithTimeout(context.Background(), playerAnswer)
	defer cancel()
	var position dbus.Variant
	if j.conn.Object(p.name, mprisPath).CallWithContext(ctx, "org.freedesktop.DBus.Properties.Get",
		dbus.FlagNoAutoStart, mprisPlayer, "Position").Store(&position) == nil {
		p.song.Position = max(0, number(position)/1000)
	}
	return p.song
}

var musicActions = map[string]string{"play-pause": "PlayPause", "next": "Next", "previous": "Previous"}

func (j *jukebox) control(action string) error {
	method, ok := musicActions[action]
	if !ok {
		return fmt.Errorf("unknown action %q", action)
	}
	return j.call(method)
}

// seek jumps to a place in the song, in milliseconds.
func (j *jukebox) seek(position int64) error {
	j.mu.Lock()
	p := j.current
	j.mu.Unlock()
	if !p.song.CanSeek || p.song.Length == 0 {
		return errors.New("this player cannot jump within the song")
	}
	return j.call("SetPosition", p.track, min(max(0, position), p.song.Length)*1000)
}

func (j *jukebox) call(method string, args ...any) error {
	j.mu.Lock()
	name := j.current.name
	j.mu.Unlock()
	if name == "" || j.conn == nil {
		return errors.New("nothing is playing")
	}
	ctx, cancel := context.WithTimeout(context.Background(), playerAnswer)
	defer cancel()
	return j.conn.Object(name, mprisPath).CallWithContext(ctx, mprisPlayer+"."+method, dbus.FlagNoAutoStart, args...).Err
}

// cover returns the picture for an address when it is on this laptop already.
func (j *jukebox) cover(address string) string {
	u, err := url.Parse(address)
	if err != nil || address == "" {
		return ""
	}
	path := u.Path
	if u.Scheme == "http" || u.Scheme == "https" {
		path = j.coverFile(address)
	} else if u.Scheme != "file" {
		return ""
	}
	if info, err := os.Stat(path); err != nil || !info.Mode().IsRegular() {
		return ""
	}
	return path
}

func (j *jukebox) coverFile(address string) string {
	sum := sha256.Sum256([]byte(address))
	return filepath.Join(j.coverDir, hex.EncodeToString(sum[:16]))
}

// fetchCover downloads a cover, as Spotify gives only a web address.
func (j *jukebox) fetchCover(address string) {
	if !strings.HasPrefix(address, "https://") && !strings.HasPrefix(address, "http://") {
		return
	}
	if err := j.download(address); err != nil {
		log.Printf("music: cover: %v", err)
		return
	}
	j.refresh(false)
}

func (j *jukebox) download(address string) error {
	res, err := statsHTTP.Get(address)
	if err != nil {
		return err
	}
	defer res.Body.Close()
	data, err := io.ReadAll(io.LimitReader(res.Body, maxCover+1))
	if err != nil {
		return err
	}
	if kind := http.DetectContentType(data); res.StatusCode != http.StatusOK ||
		len(data) > maxCover || !strings.HasPrefix(kind, "image/") {
		return fmt.Errorf("not a picture (%s, %s)", res.Status, kind)
	}
	// Only the newest covers are worth keeping.
	os.RemoveAll(j.coverDir)
	if err := os.MkdirAll(j.coverDir, 0o700); err != nil {
		return err
	}
	return os.WriteFile(j.coverFile(address), data, 0o600)
}
