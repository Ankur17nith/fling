package main

import (
	"bytes"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func testInbox(t *testing.T) (*inbox, *[]string) {
	in, err := openInbox(filepath.Join(t.TempDir(), "fling", "notifications.json"))
	if err != nil {
		t.Fatal(err)
	}
	popups := []string{}
	in.arrived = func(n phoneNote) { popups = append(popups, n.Text) }
	return in, &popups
}

func texts(in *inbox) string {
	_, notes := in.all()
	out := []string{}
	for _, n := range notes {
		out = append(out, n.Text)
	}
	return strings.Join(out, ",")
}

func TestInboxFollowsThePhone(t *testing.T) {
	in, popups := testInbox(t)
	if s, _ := in.all(); s.SetUp {
		t.Fatal("set up before any phone")
	}
	now := time.Now().UnixMilli()
	hi := phoneNote{"a", "WhatsApp", "Riya", "hi", now}
	old := phoneNote{"b", "Gmail", "Prof", "old", now - time.Hour.Milliseconds()}
	in.replace("p1", []phoneNote{old, hi})
	in.replace("p1", []phoneNote{old, hi})
	if got := texts(in); got != "hi,old" {
		t.Fatal(got)
	}
	hi2 := hi
	hi2.Text = "are you\n  there?"
	in.replace("p1", []phoneNote{hi2})
	in.replace("p2", []phoneNote{{"a", "Slack", "", "other phone", now - 1}})
	if got := texts(in); got != "are you there?,other phone" {
		t.Fatal(got)
	}
	if got := strings.Join(*popups, ","); got != "hi,are you there?,other phone" {
		t.Fatal(got)
	}
}

func TestInboxClear(t *testing.T) {
	in, _ := testInbox(t)
	n := phoneNote{"a", "WhatsApp", "Riya", "hi", 1}
	in.replace("p", []phoneNote{n})
	_, shown := in.all()
	in.clear([]string{shown[0].Key})
	in.replace("p", []phoneNote{n})
	if got := texts(in); got != "" {
		t.Fatalf("came back: %s", got)
	}
	n.Text = "new message"
	in.replace("p", []phoneNote{n})
	if got := texts(in); got != "new message" {
		t.Fatal(got)
	}
}

func TestInboxSwitch(t *testing.T) {
	in, popups := testInbox(t)
	in.replace("p", nil)
	in.setOn(false)
	in.replace("p", []phoneNote{{"a", "WhatsApp", "Riya", "secret words", time.Now().UnixMilli()}})
	again, err := openInbox(in.path)
	if err != nil {
		t.Fatal(err)
	}
	if s, notes := again.all(); s.On || !s.SetUp || len(notes) != 0 {
		t.Fatal("the switch was forgotten")
	}
	if texts(in) != "" || len(*popups) != 0 {
		t.Fatal("shown while off")
	}
	in.setOn(true)
	if texts(in) != "secret words" {
		t.Fatal("missing after switching on")
	}
	if data, _ := os.ReadFile(in.path); bytes.Contains(data, []byte("secret")) {
		t.Fatal("content was written to disk")
	}
}

func TestNotificationsNeedPairing(t *testing.T) {
	in, _ := testInbox(t)
	h := (&server{cfg: &Config{Token: "secret"}, inbox: in}).handler()
	post := func(token, body string) int {
		r := httptest.NewRequest("POST", "/v1/notifications", strings.NewReader(body))
		r.Header.Set("Authorization", "Bearer "+token)
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w.Code
	}
	good := `{"phone":"0123456789abcdef","notifications":[{"key":"k","app":"A","title":"T","text":"x","time":1}]}`
	if got := post("wrong", good); got != http.StatusUnauthorized || texts(in) != "" {
		t.Fatal(got)
	}
	if got := post("secret", `{"phone":"../x"}`); got != http.StatusBadRequest {
		t.Fatal(got)
	}
	if got := post("secret", good); got != http.StatusOK || texts(in) != "x" {
		t.Fatal(got)
	}
}
