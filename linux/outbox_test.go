package main

import (
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

const testPhone = "0123456789abcdef"

func outboxServer(t *testing.T) (*outbox, func(method, path, body string) (int, string)) {
	o := newOutbox()
	ts := httptest.NewServer((&server{cfg: &Config{Token: "secret"}, outbox: o}).handler())
	t.Cleanup(ts.Close)
	return o, func(method, path, body string) (int, string) {
		req, _ := http.NewRequest(method, ts.URL+path, strings.NewReader(body))
		req.Header.Set("Authorization", "Bearer secret")
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		b, _ := io.ReadAll(res.Body)
		return res.StatusCode, string(b)
	}
}

func tempFile(t *testing.T, name, content string) string {
	path := filepath.Join(t.TempDir(), name)
	if err := os.WriteFile(path, []byte(content), 0o600); err != nil {
		t.Fatal(err)
	}
	return path
}

func listed(t *testing.T, body string) []outgoing {
	var in struct{ Files []outgoing }
	if err := json.Unmarshal([]byte(body), &in); err != nil {
		t.Fatal(err)
	}
	return in.Files
}

func TestWaitingPhoneGetsFileAtOnce(t *testing.T) {
	o, ask := outboxServer(t)
	var sent, failed []string
	o.emptied = func(s, f []string) { sent, failed = s, f }
	if ready, _ := o.status(); ready {
		t.Fatal("ready before any phone came")
	}
	go func() {
		time.Sleep(150 * time.Millisecond)
		if ready, _ := o.status(); !ready {
			t.Error("a waiting phone does not count as connected")
		}
		if err := o.add([]string{tempFile(t, "छुट्टी.jpg", "photo"), tempFile(t, "b.mp4", "video")}); err != nil {
			t.Error(err)
		}
	}()
	start := time.Now()
	code, body := ask("GET", "/v1/outbox?wait=1&phone="+testPhone, "")
	files := listed(t, body)
	if code != 200 || len(files) != 2 || files[0].Name != "छुट्टी.jpg" || files[0].Size != 5 || time.Since(start) > 2*time.Second {
		t.Fatal(code, body, time.Since(start))
	}
	if strings.Contains(body, os.TempDir()) {
		t.Fatal("the phone was told where the file is on the laptop")
	}
	for i, want := range []string{"photo", "video"} {
		if code, got := ask("GET", "/v1/outbox/"+files[i].ID+"?phone="+testPhone, ""); code != 200 || got != want {
			t.Fatal(code, got)
		}
		if code, _ := ask("POST", "/v1/outbox/"+files[i].ID, `{"saved":`+[]string{"true", "false"}[i]+`}`); code != 200 {
			t.Fatal(code)
		}
	}
	if len(sent) != 1 || len(failed) != 1 || failed[0] != "b.mp4" {
		t.Fatal(sent, failed)
	}
	if _, body := ask("GET", "/v1/outbox?phone="+testPhone, ""); len(listed(t, body)) != 0 {
		t.Fatal(body)
	}
}

func TestFileStaysUntilConfirmed(t *testing.T) {
	o, ask := outboxServer(t)
	if err := o.add([]string{tempFile(t, "a.txt", "a")}); err != nil {
		t.Fatal(err)
	}
	_, body := ask("GET", "/v1/outbox?phone="+testPhone, "")
	id := listed(t, body)[0].ID
	ask("GET", "/v1/outbox/"+id+"?phone="+testPhone, "")
	if _, body := ask("GET", "/v1/outbox?phone="+testPhone, ""); len(listed(t, body)) != 1 {
		t.Fatal("the file was dropped before the phone saved it")
	}
	// While one phone takes it, another does not see it.
	o.take(id, testPhone)
	if _, body := ask("GET", "/v1/outbox?phone=fedcba9876543210", ""); len(listed(t, body)) != 0 {
		t.Fatal(body)
	}
	o.cancel()
	if code, _ := ask("GET", "/v1/outbox/"+id+"?phone="+testPhone, ""); code != 404 {
		t.Fatal("a cancelled file can still be fetched")
	}
}

func TestDeletedFileIsReported(t *testing.T) {
	o, ask := outboxServer(t)
	var failed []string
	o.emptied = func(_, f []string) { failed = f }
	path := tempFile(t, "gone.jpg", "x")
	if err := o.add([]string{path}); err != nil {
		t.Fatal(err)
	}
	os.Remove(path)
	_, body := ask("GET", "/v1/outbox?phone="+testPhone, "")
	if code, _ := ask("GET", "/v1/outbox/"+listed(t, body)[0].ID+"?phone="+testPhone, ""); code != 404 {
		t.Fatal(code)
	}
	if len(failed) != 1 {
		t.Fatal(failed)
	}
}

func TestOutboxTakesOnlyNormalFiles(t *testing.T) {
	o := newOutbox()
	good := tempFile(t, "ok", "1")
	for _, bad := range []string{t.TempDir(), "/dev/zero", "relative.jpg", "/no/such/file"} {
		if o.add([]string{good, bad}) == nil {
			t.Errorf("%s was accepted", bad)
		}
	}
	if o.add(nil) == nil {
		t.Error("an empty list was accepted")
	}
	if _, names := o.status(); len(names) != 0 {
		t.Fatal("part of a refused list was queued", names)
	}
}

func TestOutboxNeedsPairing(t *testing.T) {
	h := (&server{cfg: &Config{Token: "secret"}, outbox: newOutbox()}).handler()
	for _, r := range [][2]string{{"GET", "/v1/outbox"}, {"GET", "/v1/outbox/1"}, {"POST", "/v1/outbox/1"}, {"POST", "/v1/text"}} {
		w := httptest.NewRecorder()
		h.ServeHTTP(w, httptest.NewRequest(r[0], r[1], nil))
		if w.Code != 401 {
			t.Errorf("%v: %d", r, w.Code)
		}
	}
}

func TestOutcome(t *testing.T) {
	for _, c := range []struct {
		sent, failed []string
		title, text  string
	}{
		{[]string{"a.jpg"}, nil, "Sent to your phone", "a.jpg"},
		{[]string{"a", "b"}, nil, "Sent to your phone", "2 files"},
		{nil, []string{"a"}, "Could not send to your phone", "a"},
		{[]string{"a", "b"}, []string{"c"}, "Sent to your phone", "2 files. Not sent: c"},
	} {
		if title, text := outcome(c.sent, c.failed); title != c.title || text != c.text {
			t.Errorf("%q %q", title, text)
		}
	}
}

func TestLocalPaths(t *testing.T) {
	got := localPaths([]string{"file:///home/a/My%20photo%23.jpg", "https://example.com/x", "file:///b"})
	if strings.Join(got, "|") != "/home/a/My photo#.jpg|/b" {
		t.Fatal(got)
	}
}

func TestTextToPhone(t *testing.T) {
	o, ask := outboxServer(t)
	text := "नमस्ते\n\"line two\" <b> https://example.com"
	if err := o.addText(text); err != nil {
		t.Fatal(err)
	}
	_, body := ask("GET", "/v1/outbox?phone="+testPhone, "")
	files := listed(t, body)
	if len(files) != 1 || files[0].Text != text {
		t.Fatal(body)
	}
	if code, _ := ask("GET", "/v1/outbox/"+files[0].ID+"?phone="+testPhone, ""); code != 404 {
		t.Fatal("a text was offered as a file", code)
	}
	ask("POST", "/v1/outbox/"+files[0].ID, `{"saved":true}`)
	if _, names := o.status(); len(names) != 0 {
		t.Fatal(names)
	}
	for text, name := range map[string]string{" hi ": "“hi”", "a\nb": "“a…”", strings.Repeat("न", 41): "“" + strings.Repeat("न", 40) + "…”"} {
		if got := firstWords(text); got != name {
			t.Errorf("%q", got)
		}
	}
	for _, bad := range []string{"", " \n", "a\x00b", "\xff", strings.Repeat("x", maxText+1)} {
		if o.addText(bad) == nil {
			t.Errorf("accepted %.10q", bad)
		}
	}
	if err := o.addText(strings.Repeat("न", maxText)); err != nil {
		t.Error(err)
	}
}

func TestTextFromPhone(t *testing.T) {
	var shown string
	notch := true
	s := &server{cfg: &Config{Token: "secret", SaveDir: t.TempDir()}, received: func(string) {},
		texted: func(text string) bool { shown = text; return notch }}
	send := func(body string) int {
		r := httptest.NewRequest("POST", "/v1/text", strings.NewReader(body))
		r.Header.Set("Authorization", "Bearer secret")
		w := httptest.NewRecorder()
		s.handler().ServeHTTP(w, r)
		return w.Code
	}
	if code := send(`{"text":"hello"}`); code != 200 || shown != "hello" || names(t, s.cfg.SaveDir) != "" {
		t.Fatal(code, shown)
	}
	// Without a notch it must not be lost.
	notch = false
	if code := send(`{"text":"hello"}`); code != 200 || names(t, s.cfg.SaveDir) != "Text from phone.txt" {
		t.Fatal(code, names(t, s.cfg.SaveDir))
	}
	for _, bad := range []string{`{"text":""}`, `{}`, `x`} {
		if code := send(bad); code != 400 {
			t.Error(bad, code)
		}
	}
}
