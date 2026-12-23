package main

import (
	"fmt"
	"log"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

// notifier groups files that arrive together into one desktop notification.
type notifier struct {
	mu    sync.Mutex
	paths []string
	timer *time.Timer
	delay time.Duration
	show  func(paths []string)
}

func (n *notifier) add(path string) {
	n.mu.Lock()
	defer n.mu.Unlock()
	n.paths = append(n.paths, path)
	if n.timer != nil {
		n.timer.Stop()
	}
	n.timer = time.AfterFunc(n.delay, func() {
		n.mu.Lock()
		paths := n.paths
		n.paths = nil
		n.mu.Unlock()
		if len(paths) > 0 {
			n.show(paths)
		}
	})
}

// showNotification uses notify-send, which talks to whatever notification
// service the desktop has. Without it, files still arrive silently.
func showNotification(paths []string) {
	first := paths[0]
	title, body, target := "Received from your phone", filepath.Base(first), first
	if len(paths) > 1 {
		title = fmt.Sprintf("Received %d files from your phone", len(paths))
		body = filepath.Dir(first)
		target = body
	}
	args := []string{"--app-name=Fling", "--icon=" + iconFor(first)}
	// Some desktops read the body as markup.
	body = strings.NewReplacer("&", "&amp;", "<", "&lt;", ">", "&gt;").Replace(body)
	text := []string{"--", title, body}

	withActions := append(append(args, "--action=open=Open", "--action=folder=Show folder"), text...)
	out, err := exec.Command("notify-send", withActions...).Output()
	if err != nil {
		// Older versions have no --action.
		if err := exec.Command("notify-send", append(args, text...)...).Run(); err != nil {
			log.Printf("no desktop notification: %v", err)
		}
		return
	}
	switch strings.TrimSpace(string(out)) {
	case "open":
		open(target)
	case "folder":
		open(filepath.Dir(first))
	}
}

// notify shows a short message that needs no answer.
func notify(title, text string) {
	text = strings.NewReplacer("&", "&amp;", "<", "&lt;", ">", "&gt;").Replace(text)
	if err := exec.Command("notify-send", "--app-name=Fling", "--icon=phone", "--", title, text).Run(); err != nil {
		log.Printf("%s: %s", title, text)
	}
}

func open(path string) {
	if err := exec.Command("xdg-open", path).Run(); err != nil {
		log.Printf("could not open %s: %v", path, err)
	}
}

func iconFor(path string) string {
	switch strings.ToLower(filepath.Ext(path)) {
	case ".jpg", ".jpeg", ".png", ".webp", ".gif":
		return path
	}
	return "phone"
}
