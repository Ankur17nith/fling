package main

import (
	"encoding/json"
	"errors"
	"io/fs"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"
	"unicode/utf8"
)

const (
	maxTodoLength = 500
	keepDoneFor   = 90 * 24 * time.Hour
)

// Todo is one item on the shared list. Times are Unix milliseconds. The phone
// and the laptop both keep the whole list, and the newest change to an item
// wins, so either can be offline for a while.
type Todo struct {
	ID      string `json:"id"`
	Text    string `json:"text"`
	Done    bool   `json:"done"`
	Created int64  `json:"created"`
	Updated int64  `json:"updated"`
	// A deleted item stays without its text, so the phone learns about it.
	Deleted bool `json:"deleted,omitempty"`
}

var todoID = regexp.MustCompile(`^[0-9a-f-]{8,64}$`)

func (t Todo) valid() bool {
	return todoID.MatchString(t.ID) && strings.TrimSpace(t.Text) != "" &&
		utf8.RuneCountInString(t.Text) <= maxTodoLength && t.Created > 0 && t.Updated > 0
}

// newerThan tells which change wins. Deleting always does, so an item cannot
// come back from a device that had not heard of it yet.
func (t Todo) newerThan(o Todo) bool {
	if t.Deleted != o.Deleted {
		return t.Deleted
	}
	return t.Updated > o.Updated || t.Updated == o.Updated && t.Done && !o.Done
}

type todoStore struct {
	mu      sync.Mutex
	path    string
	items   map[string]Todo
	now     func() time.Time
	changed func() // called without the lock held
}

func todosPath() (string, error) {
	if dir := os.Getenv("XDG_DATA_HOME"); filepath.IsAbs(dir) {
		return filepath.Join(dir, "fling", "todos.json"), nil
	}
	home, err := os.UserHomeDir()
	return filepath.Join(home, ".local", "share", "fling", "todos.json"), err
}

func openTodos(path string) (*todoStore, error) {
	s := &todoStore{path: path, items: map[string]Todo{}, now: time.Now, changed: func() {}}
	data, err := os.ReadFile(path)
	if errors.Is(err, fs.ErrNotExist) {
		return s, nil
	}
	if err != nil {
		return nil, err
	}
	var list []Todo
	if err := json.Unmarshal(data, &list); err != nil {
		return nil, err
	}
	for _, t := range list {
		s.items[t.ID] = t
	}
	return s, nil
}

// all returns every item, oldest first.
func (s *todoStore) all() []Todo {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.sorted()
}

func (s *todoStore) sorted() []Todo {
	out := make([]Todo, 0, len(s.items))
	for _, t := range s.items {
		out = append(out, t)
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Created != out[j].Created {
			return out[i].Created < out[j].Created
		}
		return out[i].ID < out[j].ID
	})
	return out
}

// today returns what is worth showing: open items, then those done today.
func (s *todoStore) today() []Todo {
	y, m, d := s.now().Date()
	midnight := time.Date(y, m, d, 0, 0, 0, 0, s.now().Location()).UnixMilli()
	var open, done []Todo
	for _, t := range s.all() {
		if t.Deleted {
			continue
		}
		if !t.Done {
			open = append(open, t)
		} else if t.Updated >= midnight {
			done = append(done, t)
		}
	}
	return append(open, done...)
}

func (s *todoStore) add(text string) (Todo, error) {
	now := s.now().UnixMilli()
	// Two items added in the same instant still keep their order.
	if list := s.all(); len(list) > 0 {
		now = max(now, list[len(list)-1].Created+1)
	}
	t := Todo{ID: randomHex(16), Text: strings.Join(strings.Fields(text), " "), Created: now, Updated: now}
	if !t.valid() {
		return Todo{}, errors.New("a to-do needs some text, up to 500 characters")
	}
	return t, s.apply([]Todo{t})
}

func (s *todoStore) setDone(id string, done bool) error {
	s.mu.Lock()
	t, ok := s.items[id]
	s.mu.Unlock()
	if !ok || t.Deleted {
		return errors.New("no such to-do")
	}
	if t.Done == done {
		return nil
	}
	t.Done = done
	// Later than the change it replaces, even if the phone's clock runs ahead.
	t.Updated = max(s.now().UnixMilli(), t.Updated+1)
	return s.apply([]Todo{t})
}

func (s *todoStore) remove(id string) error {
	s.mu.Lock()
	t, ok := s.items[id]
	s.mu.Unlock()
	if !ok || t.Deleted {
		return errors.New("no such to-do")
	}
	// An older Fling on the phone does not know Deleted. It shows this as done,
	// and hides it the next day.
	t.Text, t.Done, t.Deleted = "Deleted", true, true
	t.Updated = max(s.now().UnixMilli(), t.Updated+1)
	return s.apply([]Todo{t})
}

// apply merges changes, from this laptop or from the phone, and saves them.
func (s *todoStore) apply(changes []Todo) error {
	s.mu.Lock()
	next := make(map[string]Todo, len(s.items))
	for id, t := range s.items {
		next[id] = t
	}
	dirty := false
	for _, t := range changes {
		if old, ok := next[t.ID]; t.valid() && (!ok || t.newerThan(old)) {
			next[t.ID] = t
			dirty = true
		}
	}
	if !dirty {
		s.mu.Unlock()
		return nil
	}
	limit := s.now().Add(-keepDoneFor).UnixMilli()
	for id, t := range next {
		if t.Done && t.Updated < limit {
			delete(next, id)
		}
	}
	old := s.items
	s.items = next
	err := s.save()
	if err != nil {
		s.items = old
	}
	s.mu.Unlock()
	if err == nil {
		s.changed()
	}
	return err
}

func (s *todoStore) save() error {
	return saveJSON(s.path, s.sorted())
}
