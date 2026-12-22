package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"log"
	"os"
	"path/filepath"
	"reflect"
	"regexp"
	"sync"
	"time"

	"github.com/godbus/dbus/v5"
)

const (
	statsEvery = 30 * time.Minute
	statsRetry = 2 * time.Minute
	// Opening the notch refreshes the stats, but not more often than this.
	statsFresh = 5 * time.Minute
)

var statsUser = regexp.MustCompile(`^[A-Za-z0-9_.-]{1,64}$`)

func statsPath() (string, error) {
	dir, err := os.UserConfigDir()
	return filepath.Join(dir, "fling", "stats.json"), err
}

// loadStatsUsers returns the username for each site key.
func loadStatsUsers(path string) (map[string]string, error) {
	users := map[string]string{}
	data, err := os.ReadFile(path)
	if errors.Is(err, fs.ErrNotExist) {
		return users, nil
	}
	if err != nil {
		return nil, err
	}
	if err := json.Unmarshal(data, &users); err != nil {
		return nil, fmt.Errorf("%s: %w", path, err)
	}
	return users, nil
}

func saveStatsUsers(path string, users map[string]string) error {
	data, err := json.MarshalIndent(users, "", "  ")
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, data, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

// statsBoard keeps the newest stats for the notch.
type statsBoard struct {
	path    string
	changed func()
	wake    chan struct{}

	mu    sync.Mutex
	cards []statsCard

	// Only used by refresh.
	users  map[string]string
	good   map[string]loadedCard
	last   time.Time
	failed bool
}

type loadedCard struct {
	user string
	card statsCard
	at   time.Time
}

func newStatsBoard(path string) *statsBoard {
	return &statsBoard{path: path, changed: func() {}, wake: make(chan struct{}, 1), good: map[string]loadedCard{}}
}

func (b *statsBoard) all() []statsCard {
	b.mu.Lock()
	defer b.mu.Unlock()
	return append([]statsCard{}, b.cards...)
}

// ask requests a refresh and returns at once.
func (b *statsBoard) ask() {
	select {
	case b.wake <- struct{}{}:
	default:
	}
}

func (b *statsBoard) run() {
	for {
		b.refresh(time.Now())
		wait := statsEvery
		if b.failed {
			wait = statsRetry
		}
		select {
		case <-b.wake:
		case <-time.After(wait):
		}
	}
}

func (b *statsBoard) refresh(now time.Time) {
	users, err := loadStatsUsers(b.path)
	if err != nil {
		log.Printf("stats: %v", err)
		return
	}
	// Without the monotonic clock, which stands still while a laptop sleeps.
	now = now.Round(0)
	age := now.Sub(b.last)
	if reflect.DeepEqual(users, b.users) && !b.failed && age >= 0 && age < statsFresh {
		return
	}
	b.users, b.last, b.failed = users, now, false
	cards := []statsCard{}
	for _, site := range statsSites {
		user := users[site.key]
		if user == "" {
			continue
		}
		card, err := site.card(user)
		switch old := b.good[site.key]; {
		case err == nil:
			b.good[site.key] = loadedCard{user, card, now}
		case errors.Is(err, errNoUser):
			card.Headline, card.Lines = "Not found", []string{user}
		default:
			log.Printf("stats: %v", err)
			b.failed = true
			card.Headline, card.Lines = "Not loaded", []string{"Trying again soon"}
			if old.user == user {
				card = old.card
				card.Lines = append(append([]string{}, card.Lines...), "As of "+old.at.Format("2 Jan 15:04"))
			}
		}
		cards = append(cards, card)
	}
	b.mu.Lock()
	same := reflect.DeepEqual(cards, b.cards)
	b.cards = cards
	b.mu.Unlock()
	if !same {
		b.changed()
	}
}

const statsUsage = `usage: fling stats                     show your stats
       fling stats leetcode USERNAME   show LeetCode in the notch
       fling stats codeforces HANDLE   show Codeforces in the notch
       fling stats SITE --off          stop showing a site`

// stats is the "fling stats" command.
func stats(args []string) error {
	path, err := statsPath()
	if err != nil {
		return err
	}
	users, err := loadStatsUsers(path)
	if err != nil {
		return err
	}
	if len(args) == 0 {
		return printStats(users)
	}
	var site *statsSite
	for i := range statsSites {
		if statsSites[i].key == args[0] {
			site = &statsSites[i]
		}
	}
	if site == nil || len(args) != 2 {
		return errors.New(statsUsage)
	}
	if args[1] == "--off" {
		delete(users, site.key)
		if err := saveStatsUsers(path, users); err != nil {
			return err
		}
		fmt.Printf("%s is off.\n", site.name)
		refreshRunningFling()
		return nil
	}
	if !statsUser.MatchString(args[1]) {
		return errors.New("give the username only, not a link")
	}
	card, err := site.card(args[1])
	if errors.Is(err, errNoUser) {
		return fmt.Errorf("%s has no user called %s", site.name, args[1])
	}
	users[site.key] = args[1]
	if saveErr := saveStatsUsers(path, users); saveErr != nil {
		return saveErr
	}
	refreshRunningFling()
	if err != nil {
		return fmt.Errorf("saved, but %s could not be reached now: %w", site.name, err)
	}
	printCard(card)
	return nil
}

func printStats(users map[string]string) error {
	shown := false
	var failed error
	for _, site := range statsSites {
		if user := users[site.key]; user != "" {
			shown = true
			card, err := site.card(user)
			if err != nil {
				failed = errors.Join(failed, fmt.Errorf("%s: %w", site.name, err))
				continue
			}
			printCard(card)
		}
	}
	if !shown {
		fmt.Println(statsUsage)
	}
	return failed
}

func printCard(c statsCard) {
	fmt.Printf("%s: %s\n", c.Site, c.Headline)
	for _, line := range c.Lines {
		fmt.Println("  " + line)
	}
}

// refreshRunningFling tells the background program about new usernames. When
// it is not running, it reads them at its next start.
func refreshRunningFling() {
	conn, err := dbus.ConnectSessionBus()
	if err != nil {
		return
	}
	defer conn.Close()
	conn.Object(busName, busPath).Call(busName+".RefreshStats", dbus.FlagNoAutoStart)
}
