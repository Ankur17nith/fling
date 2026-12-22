package main

import (
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"testing"

	"github.com/godbus/dbus/v5"
)

func props(status, title string, meta map[string]dbus.Variant) map[string]dbus.Variant {
	if meta == nil {
		meta = map[string]dbus.Variant{}
	}
	meta["xesam:title"] = dbus.MakeVariant(title)
	return map[string]dbus.Variant{
		"PlaybackStatus": dbus.MakeVariant(status),
		"Position":       dbus.MakeVariant(int64(61_500_000)),
		"CanGoNext":      dbus.MakeVariant(true),
		"Metadata":       dbus.MakeVariant(meta),
	}
}

func TestPlayerFrom(t *testing.T) {
	// Spotify sends the length unsigned; some players send one artist as text.
	p := playerFrom("spotify", props("Playing", "Kun  Faya Kun", map[string]dbus.Variant{
		"xesam:artist": dbus.MakeVariant([]string{"A. R. Rahman", "Javed Ali"}),
		"mpris:length": dbus.MakeVariant(uint64(472_000_000)),
	}))
	want := song{Title: "Kun Faya Kun", Artist: "A. R. Rahman, Javed Ali", Playing: true, CanNext: true, Position: 61_500, Length: 472_000}
	if p.song != want {
		t.Errorf("got %+v", p.song)
	}
	p = playerFrom("x", props("Paused", "t", map[string]dbus.Variant{"xesam:artist": dbus.MakeVariant("One")}))
	if p.song.Artist != "One" || p.song.Playing {
		t.Errorf("got %+v", p.song)
	}
	if p := playerFrom("x", nil); p.song != (song{}) {
		t.Errorf("got %+v", p.song)
	}
}

func TestChoosePlayer(t *testing.T) {
	loaded := map[string]dbus.Variant{"mpris:length": dbus.MakeVariant(int64(1_000_000))}
	paused := playerFrom("paused", props("Paused", "a", loaded))
	before := playerFrom("before", props("Paused", "b", loaded))
	playing := playerFrom("playing", props("Playing", "c", nil))
	idle := playerFrom("idle", props("Stopped", "", nil))
	for _, c := range []struct {
		players []player
		want    string
	}{
		{nil, ""},
		{[]player{idle}, ""},
		{[]player{paused, before}, "before"},
		{[]player{before, paused, playing}, "playing"},
	} {
		if got := choosePlayer(c.players, "before").name; got != c.want {
			t.Errorf("got %q, want %q", got, c.want)
		}
	}
}

func TestCover(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/a.png" {
			fmt.Fprint(w, "\x89PNG\r\n\x1a\n...")
		} else {
			fmt.Fprint(w, "<html>")
		}
	}))
	defer srv.Close()
	j := newJukebox()
	j.coverDir = t.TempDir()
	if err := j.download(srv.URL + "/page"); err == nil {
		t.Error("kept something that is not a picture")
	}
	if j.cover(srv.URL+"/a.png") != "" {
		t.Error("found a cover before the download")
	}
	if err := j.download(srv.URL + "/a.png"); err != nil {
		t.Fatal(err)
	}
	path := j.cover(srv.URL + "/a.png")
	if _, err := os.Stat(path); err != nil || j.cover("file://"+path) != path {
		t.Error(path, err)
	}
	for _, bad := range []string{"", "file:///missing", "data:image/png;base64,AA", "file://" + t.TempDir()} {
		if got := j.cover(bad); got != "" {
			t.Errorf("%q gave %q", bad, got)
		}
	}
}
