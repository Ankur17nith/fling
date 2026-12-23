package main

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
)

const menuName = "Send to phone"

// fileMenu is the entry in the right-click menu of one file manager.
type fileMenu struct{ program, path, content string }

func fileMenus(exe string) ([]fileMenu, error) {
	home, err := os.UserHomeDir()
	if err != nil {
		return nil, err
	}
	config, err := os.UserConfigDir()
	if err != nil {
		return nil, err
	}
	data := os.Getenv("XDG_DATA_HOME")
	if !filepath.IsAbs(data) {
		data = filepath.Join(home, ".local", "share")
	}
	script := fmt.Sprintf("#!/bin/sh\nexec \"%s\" send --menu \"$@\"\n", exe)
	return []fileMenu{
		{"nautilus", filepath.Join(data, "nautilus", "scripts", menuName), script},
		{"nemo", filepath.Join(data, "nemo", "scripts", menuName), script},
		{"caja", filepath.Join(config, "caja", "scripts", menuName), script},
		{"dolphin", filepath.Join(data, "kio", "servicemenus", "fling.desktop"), fmt.Sprintf(`[Desktop Entry]
Type=Service
MimeType=application/octet-stream;
Actions=send;

[Desktop Action send]
Name=%s
Icon=phone
Exec="%s" send --menu %%F
`, menuName, exe)},
	}, nil
}

// addMenus adds the entry to every file manager that is installed.
func addMenus(exe string) error {
	menus, err := fileMenus(exe)
	if err != nil {
		return err
	}
	for _, m := range menus {
		if _, err := exec.LookPath(m.program); err != nil {
			continue
		}
		if err := writeFile(m.path, m.content); err != nil {
			return err
		}
		// File managers only offer scripts that may be run.
		if err := os.Chmod(m.path, 0o755); err != nil {
			return err
		}
	}
	return nil
}

func removeMenus() error {
	menus, err := fileMenus("")
	if err != nil {
		return err
	}
	for _, m := range menus {
		if err := os.Remove(m.path); err != nil && !os.IsNotExist(err) {
			return err
		}
	}
	return nil
}
