package main

import (
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func testServer(t *testing.T) (*server, *httptest.Server) {
	s := &server{cfg: &Config{Name: "test", Token: "secret", SaveDir: t.TempDir()}, received: func(string) {}}
	ts := httptest.NewServer(s.handler())
	t.Cleanup(ts.Close)
	return s, ts
}

func post(t *testing.T, ts *httptest.Server, token, name string, body io.Reader) (int, error) {
	req, _ := http.NewRequest("POST", ts.URL+"/v1/files", body)
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("X-File-Name", name)
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		return 0, err
	}
	res.Body.Close()
	return res.StatusCode, nil
}

func names(t *testing.T, dir string) string {
	entries, err := os.ReadDir(dir)
	if err != nil {
		t.Fatal(err)
	}
	var out []string
	for _, e := range entries {
		out = append(out, e.Name())
	}
	return strings.Join(out, "|")
}

func TestUploadNeverOverwrites(t *testing.T) {
	s, ts := testServer(t)
	for _, body := range []string{"one", "two"} {
		if code, err := post(t, ts, "secret", "my%20photo.jpg", strings.NewReader(body)); err != nil || code != 201 {
			t.Fatal(code, err)
		}
	}
	if got := names(t, s.cfg.SaveDir); got != "my photo (1).jpg|my photo.jpg" {
		t.Fatal(got)
	}
	if b, _ := os.ReadFile(filepath.Join(s.cfg.SaveDir, "my photo.jpg")); string(b) != "one" {
		t.Fatalf("first file changed: %q", b)
	}
}

func TestUploadNeedsToken(t *testing.T) {
	s, ts := testServer(t)
	if code, _ := post(t, ts, "wrong", "a.jpg", strings.NewReader("x")); code != 401 {
		t.Fatal(code)
	}
	if got := names(t, s.cfg.SaveDir); got != "" {
		t.Fatal(got)
	}
}

type broken struct{ sent bool }

func (b *broken) Read(p []byte) (int, error) {
	if b.sent {
		time.Sleep(50 * time.Millisecond)
		return 0, errors.New("phone went away")
	}
	b.sent = true
	return copy(p, "half"), nil
}

func TestBrokenUploadLeavesNothing(t *testing.T) {
	s, ts := testServer(t)
	post(t, ts, "secret", "a.jpg", &broken{})
	ts.Close() // waits for the handler
	if got := names(t, s.cfg.SaveDir); got != "" {
		t.Fatal(got)
	}
}

func TestSafeName(t *testing.T) {
	for in, want := range map[string]string{
		"photo.jpg":         "photo.jpg",
		"../../.bashrc":     "_.._.bashrc",
		"/etc/passwd":       "_etc_passwd",
		".hidden":           "hidden",
		"..":                "file",
		"":                  "file",
		"नमस्ते.png":        "नमस्ते.png",
		"a\nb.txt":          "a_b.txt",
		"evil\u202egpj.exe": "evil_gpj.exe",
	} {
		if got := safeName(in); got != want {
			t.Errorf("safeName(%q) = %q, want %q", in, got, want)
		}
	}
	if got := safeName(strings.Repeat("é", 300) + ".jpg"); len(got) > 240 || !strings.HasSuffix(got, "é.jpg") {
		t.Errorf("long name: %d bytes", len(got))
	}
}

func TestNotifierGroups(t *testing.T) {
	got := make(chan []string, 5)
	n := &notifier{delay: 30 * time.Millisecond, show: func(p []string) { got <- p }}
	n.add("a")
	n.add("b")
	if p := <-got; len(p) != 2 {
		t.Fatal(p)
	}
}
