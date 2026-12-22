package main

import (
	"encoding/json"
	"errors"
	"io/fs"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"time"
)

const (
	maxNotes       = 50
	maxNoteApp     = 40
	maxNoteTitle   = 80
	maxNoteText    = 160
	noteStillFresh = 5 * time.Minute
)

// phoneNote is one notification on the phone. Time is in Unix milliseconds.
type phoneNote struct {
	Key   string `json:"key"`
	App   string `json:"app"`
	Title string `json:"title"`
	Text  string `json:"text"`
	Time  int64  `json:"time"`
}

func (n phoneNote) sameContent(o phoneNote) bool {
	return n.Key == o.Key && n.App == o.App && n.Title == o.Title && n.Text == o.Text
}

// inbox mirrors the notifications on the phone. A phone always sends all of
// its current ones, so whatever was read there disappears here too. Their
// content is private and is kept in memory only.
type inbox struct {
	path    string
	now     func() time.Time
	changed func() // both are called without the lock held
	arrived func(phoneNote)

	mu       sync.Mutex
	settings inboxSettings
	phones   map[string][]phoneNote
	cleared  map[string]phoneNote // cleared in the notch, still on the phone
}

// inboxSettings is stored in ~/.config/fling/notifications.json.
type inboxSettings struct {
	SetUp bool `json:"set_up"` // a phone has sent notifications before
	On    bool `json:"on"`
}

func inboxPath() (string, error) {
	dir, err := os.UserConfigDir()
	return filepath.Join(dir, "fling", "notifications.json"), err
}

func openInbox(path string) (*inbox, error) {
	in := &inbox{
		path: path, now: time.Now, changed: func() {}, arrived: func(phoneNote) {},
		phones: map[string][]phoneNote{}, cleared: map[string]phoneNote{},
	}
	data, err := os.ReadFile(path)
	if errors.Is(err, fs.ErrNotExist) {
		return in, nil
	}
	if err != nil {
		return nil, err
	}
	return in, json.Unmarshal(data, &in.settings)
}

func noteID(phone, key string) string { return phone + "/" + key }

// replace takes everything that is on one phone now.
func (in *inbox) replace(phone string, sent []phoneNote) error {
	notes := []phoneNote{}
	seen := map[string]bool{}
	for _, n := range sent {
		n.App, n.Title, n.Text = tidy(n.App, maxNoteApp), tidy(n.Title, maxNoteTitle), tidy(n.Text, maxNoteText)
		if n.Key == "" || seen[n.Key] || n.Title+n.Text == "" {
			continue
		}
		seen[n.Key] = true
		notes = append(notes, n)
	}
	newestFirst(notes)
	notes = notes[:min(len(notes), maxNotes)]

	in.mu.Lock()
	var err error
	if !in.settings.SetUp {
		in.settings = inboxSettings{SetUp: true, On: true}
		err = saveJSON(in.path, in.settings)
	}
	old := in.phones[phone]
	in.phones[phone] = notes
	still := map[string]bool{}
	var fresh *phoneNote
	for i, n := range notes {
		id := noteID(phone, n.Key)
		still[id] = true
		if was, ok := in.cleared[id]; ok && !was.sameContent(n) {
			delete(in.cleared, id)
		}
		// After a break many can be new at once; only the newest pops up.
		if fresh == nil && !slices.ContainsFunc(old, n.sameContent) &&
			in.now().Sub(time.UnixMilli(n.Time)) < noteStillFresh {
			if _, hidden := in.cleared[id]; !hidden {
				fresh = &notes[i]
			}
		}
	}
	for id := range in.cleared {
		if strings.HasPrefix(id, phone+"/") && !still[id] {
			delete(in.cleared, id)
		}
	}
	on := in.settings.On
	in.mu.Unlock()
	if !on {
		return err
	}
	in.changed()
	if fresh != nil {
		in.arrived(*fresh)
	}
	return err
}

// all returns what the notch shows, newest first. Keys are unique across phones.
func (in *inbox) all() (inboxSettings, []phoneNote) {
	in.mu.Lock()
	defer in.mu.Unlock()
	out := []phoneNote{}
	if !in.settings.On {
		return in.settings, out
	}
	for phone, notes := range in.phones {
		for _, n := range notes {
			n.Key = noteID(phone, n.Key)
			if _, hidden := in.cleared[n.Key]; !hidden {
				out = append(out, n)
			}
		}
	}
	newestFirst(out)
	return in.settings, out
}

func (in *inbox) setOn(on bool) error {
	in.mu.Lock()
	in.settings.On = on
	err := saveJSON(in.path, in.settings)
	in.mu.Unlock()
	in.changed()
	return err
}

// clear hides notifications here. They stay on the phone.
func (in *inbox) clear(ids []string) {
	in.mu.Lock()
	for phone, notes := range in.phones {
		for _, n := range notes {
			if id := noteID(phone, n.Key); slices.Contains(ids, id) {
				in.cleared[id] = n
			}
		}
	}
	in.mu.Unlock()
	in.changed()
}

func newestFirst(notes []phoneNote) {
	slices.SortFunc(notes, func(a, b phoneNote) int {
		if a.Time != b.Time {
			return int(max(-1, min(1, b.Time-a.Time)))
		}
		return strings.Compare(a.Key, b.Key)
	})
}

// tidy puts text on one line and shortens it.
func tidy(text string, limit int) string {
	text = strings.Join(strings.Fields(strings.ToValidUTF8(text, "")), " ")
	if runes := []rune(text); len(runes) > limit {
		return strings.TrimSpace(string(runes[:limit-1])) + "…"
	}
	return text
}
