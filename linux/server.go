package main

import (
	"crypto/subtle"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"log"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"
)

var phoneID = regexp.MustCompile(`^[0-9a-f-]{8,64}$`)

type server struct {
	cfg      *Config
	received func(path string)
	todos    *todoStore
	inbox    *inbox
}

func (s *server) handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /v1/ping", s.auth(func(w http.ResponseWriter, r *http.Request) {
		reply(w, http.StatusOK, map[string]string{"name": s.cfg.Name})
	}))
	mux.HandleFunc("POST /v1/files", s.auth(s.upload))
	mux.HandleFunc("POST /v1/todos", s.auth(s.syncTodos))
	mux.HandleFunc("POST /v1/notifications", s.auth(s.syncNotifications))
	return mux
}

func (s *server) auth(next http.HandlerFunc) http.HandlerFunc {
	want := []byte("Bearer " + s.cfg.Token)
	return func(w http.ResponseWriter, r *http.Request) {
		if subtle.ConstantTimeCompare([]byte(r.Header.Get("Authorization")), want) != 1 {
			reply(w, http.StatusUnauthorized, map[string]string{"error": "not paired"})
			return
		}
		next(w, r)
	}
}

func reply(w http.ResponseWriter, status int, body any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(body)
}

func (s *server) upload(w http.ResponseWriter, r *http.Request) {
	name, err := url.PathUnescape(r.Header.Get("X-File-Name"))
	if err != nil {
		name = ""
	}
	path, err := s.store(safeName(name), idleReader{r.Body, http.NewResponseController(w)})
	if err != nil {
		log.Printf("receive failed: %v", err)
		reply(w, http.StatusInternalServerError, map[string]string{"error": "could not save the file"})
		return
	}
	log.Printf("received %s", path)
	s.received(path)
	reply(w, http.StatusCreated, map[string]string{"name": filepath.Base(path)})
}

type todoList struct {
	Todos []Todo `json:"todos"`
}

// syncTodos takes the phone's list, merges it, and answers with the result.
func (s *server) syncTodos(w http.ResponseWriter, r *http.Request) {
	var in todoList
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 8<<20)).Decode(&in); err != nil {
		reply(w, http.StatusBadRequest, map[string]string{"error": "not a to-do list"})
		return
	}
	if err := s.todos.apply(in.Todos); err != nil {
		log.Printf("could not save to-dos: %v", err)
		reply(w, http.StatusInternalServerError, map[string]string{"error": "could not save the to-dos"})
		return
	}
	reply(w, http.StatusOK, todoList{s.todos.all()})
}

// syncNotifications takes every notification that is on a phone now.
func (s *server) syncNotifications(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Phone         string      `json:"phone"`
		Notifications []phoneNote `json:"notifications"`
	}
	err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(&in)
	if err != nil || !phoneID.MatchString(in.Phone) {
		reply(w, http.StatusBadRequest, map[string]string{"error": "not a notification list"})
		return
	}
	if err := s.inbox.replace(in.Phone, in.Notifications); err != nil {
		log.Printf("could not save the notification setting: %v", err)
	}
	reply(w, http.StatusOK, struct{}{})
}

// idleReader drops a transfer that stalls, without limiting how long a big
// file may take in total.
type idleReader struct {
	io.Reader
	rc *http.ResponseController
}

func (r idleReader) Read(p []byte) (int, error) {
	r.rc.SetReadDeadline(time.Now().Add(60 * time.Second))
	return r.Reader.Read(p)
}

// store writes to a hidden temporary file first, so a broken transfer never
// leaves a half file behind under its real name.
func (s *server) store(name string, body io.Reader) (string, error) {
	if err := os.MkdirAll(s.cfg.SaveDir, 0o755); err != nil {
		return "", err
	}
	tmp, err := os.CreateTemp(s.cfg.SaveDir, ".fling-*.part")
	if err != nil {
		return "", err
	}
	defer os.Remove(tmp.Name())
	_, err = io.Copy(tmp, body)
	if cerr := tmp.Close(); err == nil {
		err = cerr
	}
	if err != nil {
		return "", err
	}
	if err := os.Chmod(tmp.Name(), 0o644); err != nil {
		return "", err
	}
	ext := filepath.Ext(name)
	stem := strings.TrimSuffix(name, ext)
	for i := 0; i < 10000; i++ {
		candidate := name
		if i > 0 {
			candidate = fmt.Sprintf("%s (%d)%s", stem, i, ext)
		}
		dst := filepath.Join(s.cfg.SaveDir, candidate)
		// Claim the name exclusively, so an existing file is never replaced.
		f, err := os.OpenFile(dst, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0o644)
		if errors.Is(err, fs.ErrExist) {
			continue
		}
		if err != nil {
			return "", err
		}
		f.Close()
		if err := os.Rename(tmp.Name(), dst); err != nil {
			os.Remove(dst)
			return "", err
		}
		return dst, nil
	}
	return "", errors.New("too many files with the same name")
}

// safeName turns whatever the phone sent into a plain file name.
func safeName(name string) string {
	name = strings.ToValidUTF8(name, "_")
	name = strings.Map(func(r rune) rune {
		if r == '/' || r == '\\' || unicode.IsControl(r) || unicode.Is(unicode.Cf, r) {
			return '_'
		}
		return r
	}, name)
	name = strings.TrimLeft(strings.TrimSpace(name), ".")
	if name == "" {
		return "file"
	}
	ext := filepath.Ext(name)
	if len(ext) > 20 {
		ext = ""
	}
	// Linux allows 255 bytes; leave room for " (123)".
	stem := strings.TrimSuffix(name, ext)
	for len(stem)+len(ext) > 240 {
		_, size := utf8.DecodeLastRuneInString(stem)
		stem = stem[:len(stem)-size]
	}
	return stem + ext
}
