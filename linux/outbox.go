package main

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
	"unicode/utf8"
)

// A phone asks again at once, so one that was here a moment ago still counts.
const phoneGrace = 5 * time.Second

// Longer texts are better sent as a file.
const maxText = 100_000

// outgoing is a file or a text on its way to the phone.
type outgoing struct {
	ID    string `json:"id"`
	Name  string `json:"name"`
	Size  int64  `json:"size"`
	Text  string `json:"text,omitempty"` // instead of a file
	path  string
	phone string // the one that is taking it, if any
}

// outbox holds files until the phone fetches them. The phone always starts the
// connection, so it needs no open port. Nothing here is written to disk.
type outbox struct {
	mu           sync.Mutex
	files        []*outgoing
	wake         chan struct{} // closed when there is something new
	waiting      int           // phones that are connected and waiting
	seen         time.Time
	sent, failed []string // since the outbox was last empty

	changed func()                      // the list, or whether a phone is here
	emptied func(sent, failed []string) // every file is done
}

func newOutbox() *outbox {
	return &outbox{wake: make(chan struct{}), changed: func() {}, emptied: func(_, _ []string) {}}
}

// add queues files, or none of them when one cannot be sent.
func (o *outbox) add(paths []string) error {
	if len(paths) == 0 {
		return errors.New("no files given")
	}
	var files []*outgoing
	for _, path := range paths {
		if !filepath.IsAbs(path) {
			return fmt.Errorf("%s: not a full path", path)
		}
		info, err := os.Stat(path)
		if err != nil {
			return err
		}
		if info.IsDir() {
			return fmt.Errorf("%s is a folder; compress it first", path)
		}
		// Reading a pipe or a device could go on for ever.
		if !info.Mode().IsRegular() {
			return fmt.Errorf("%s is not a normal file", path)
		}
		f, err := os.Open(path)
		if err != nil {
			return err
		}
		f.Close()
		files = append(files, &outgoing{ID: randomHex(8), Name: filepath.Base(path), Size: info.Size(), path: path})
	}
	o.queue(files...)
	return nil
}

func (o *outbox) addText(text string) error {
	if err := checkText(text); err != nil {
		return err
	}
	o.queue(&outgoing{ID: randomHex(8), Name: firstWords(text), Text: text})
	return nil
}

// firstWords names a text for the user.
func firstWords(text string) string {
	line, rest, _ := strings.Cut(strings.TrimSpace(text), "\n")
	start := []rune(strings.TrimSpace(line))
	if len(start) > 40 {
		start, rest = start[:40], "more"
	}
	if rest != "" {
		return "“" + strings.TrimSpace(string(start)) + "…”"
	}
	return "“" + string(start) + "”"
}

func checkText(text string) error {
	switch {
	case strings.TrimSpace(text) == "":
		return errors.New("the text is empty")
	case !utf8.ValidString(text) || strings.ContainsRune(text, 0):
		return errors.New("this is not text")
	case utf8.RuneCountInString(text) > maxText:
		return errors.New("the text is too long; send it as a file")
	}
	return nil
}

func (o *outbox) queue(files ...*outgoing) {
	o.mu.Lock()
	o.files = append(o.files, files...)
	o.wakeUp()
	o.mu.Unlock()
	o.changed()
}

func (o *outbox) wakeUp() {
	close(o.wake)
	o.wake = make(chan struct{})
}

// forPhone lists what this phone may fetch. With several phones, a file goes
// to the first one that takes it.
func (o *outbox) forPhone(phone string) []outgoing {
	out := []outgoing{}
	for _, f := range o.files {
		if f.phone == "" || f.phone == phone {
			out = append(out, *f)
		}
	}
	return out
}

// wait answers as soon as there are files for this phone, or with an empty
// list when the time is up or the phone is gone.
func (o *outbox) wait(phone string, gone <-chan struct{}, limit time.Duration) []outgoing {
	timer := time.NewTimer(limit)
	defer timer.Stop()
	o.arrive()
	defer o.leave()
	for {
		o.mu.Lock()
		files, wake := o.forPhone(phone), o.wake
		o.mu.Unlock()
		if len(files) > 0 {
			return files
		}
		select {
		case <-wake:
		case <-timer.C:
			return files
		case <-gone:
			return files
		}
	}
}

func (o *outbox) arrive() {
	o.mu.Lock()
	before := o.isReady()
	o.waiting++
	o.mu.Unlock()
	if !before {
		o.changed()
	}
}

func (o *outbox) leave() {
	o.mu.Lock()
	o.waiting--
	o.seen = time.Now()
	o.mu.Unlock()
	time.AfterFunc(phoneGrace+100*time.Millisecond, func() {
		o.mu.Lock()
		ready := o.isReady()
		o.mu.Unlock()
		if !ready {
			o.changed()
		}
	})
}

func (o *outbox) isReady() bool {
	if o.waiting > 0 || time.Since(o.seen) < phoneGrace {
		return true
	}
	for _, f := range o.files {
		if f.phone != "" {
			return true
		}
	}
	return false
}

// status tells whether a phone is connected, and what still has to go.
func (o *outbox) status() (ready bool, names []string) {
	o.mu.Lock()
	defer o.mu.Unlock()
	names = []string{}
	for _, f := range o.files {
		names = append(names, f.Name)
	}
	return o.isReady(), names
}

// take reserves a file for a phone and returns where it is.
func (o *outbox) take(id, phone string) (string, bool) {
	o.mu.Lock()
	defer o.mu.Unlock()
	for _, f := range o.files {
		if f.ID == id && f.path != "" && (f.phone == "" || f.phone == phone) {
			f.phone = phone
			return f.path, true
		}
	}
	return "", false
}

// release gives a file back after a broken transfer, so it can be fetched again.
func (o *outbox) release(id string) {
	o.mu.Lock()
	for _, f := range o.files {
		if f.ID == id {
			f.phone = ""
		}
	}
	o.seen = time.Now()
	o.mu.Unlock()
}

// finish removes a file that is on the phone now, or that cannot get there.
func (o *outbox) finish(id string, ok bool) {
	o.mu.Lock()
	found := false
	for i, f := range o.files {
		if f.ID != id {
			continue
		}
		found = true
		o.files = append(o.files[:i:i], o.files[i+1:]...)
		if ok {
			o.sent = append(o.sent, f.Name)
		} else {
			o.failed = append(o.failed, f.Name)
		}
		break
	}
	o.seen = time.Now()
	sent, failed := o.sent, o.failed
	last := found && len(o.files) == 0
	if last {
		o.sent, o.failed = nil, nil
	}
	o.mu.Unlock()
	if found {
		o.changed()
	}
	if last {
		o.emptied(sent, failed)
	}
}

// cancel forgets everything that has not arrived yet.
func (o *outbox) cancel() {
	o.mu.Lock()
	o.files, o.sent, o.failed = nil, nil, nil
	o.mu.Unlock()
	o.changed()
}

// outcome puts the result of sending into words.
func outcome(sent, failed []string) (title, text string) {
	count := func(names []string) string {
		if len(names) == 1 {
			return names[0]
		}
		return fmt.Sprintf("%d files", len(names))
	}
	switch {
	case len(failed) == 0:
		return "Sent to your phone", count(sent)
	case len(sent) == 0:
		return "Could not send to your phone", count(failed)
	default:
		return "Sent to your phone", fmt.Sprintf("%s. Not sent: %s", count(sent), count(failed))
	}
}
