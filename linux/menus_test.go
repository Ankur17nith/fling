package main

import (
	"os"
	"os/exec"
	"path/filepath"
	"testing"
)

func TestMenus(t *testing.T) {
	home := t.TempDir()
	t.Setenv("HOME", home)
	t.Setenv("XDG_DATA_HOME", "")
	t.Setenv("XDG_CONFIG_HOME", "")
	bin := filepath.Join(home, "my bin")
	os.Mkdir(bin, 0o755)
	t.Setenv("PATH", bin+":/usr/bin:/bin")
	os.WriteFile(filepath.Join(bin, "nautilus"), []byte("#!/bin/sh\n"), 0o755)
	out := filepath.Join(home, "out")
	fling := filepath.Join(bin, "fling")
	os.WriteFile(fling, []byte("#!/bin/sh\nprintf '%s|' \"$@\" > \""+out+"\"\n"), 0o755)

	if err := addMenus(fling); err != nil {
		t.Fatal(err)
	}
	script := filepath.Join(home, ".local/share/nautilus/scripts/Send to phone")
	if err := exec.Command(script, "a b.jpg", "$x.png").Run(); err != nil {
		t.Fatal(err)
	}
	if got, _ := os.ReadFile(out); string(got) != "send|--menu|a b.jpg|$x.png|" {
		t.Fatalf("%s", got)
	}
	if _, err := os.Stat(filepath.Join(home, ".local/share/nemo")); err == nil {
		t.Fatal("added a menu for a file manager that is not there")
	}
	if err := removeMenus(); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(script); !os.IsNotExist(err) {
		t.Fatal("the menu is still there")
	}
}
