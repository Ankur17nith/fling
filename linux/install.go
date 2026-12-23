package main

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

func autostartPaths() (unit, desktop string, err error) {
	dir, err := os.UserConfigDir()
	return filepath.Join(dir, "systemd", "user", "fling.service"),
		filepath.Join(dir, "autostart", "fling.desktop"), err
}

// install starts Fling at login: with systemd where the user has it, and
// with the desktop autostart standard everywhere else.
func install() error {
	exe, err := os.Executable()
	if err != nil {
		return err
	}
	if exe, err = filepath.EvalSymlinks(exe); err != nil {
		return err
	}
	if strings.ContainsAny(exe, "\"\\%$`\n") {
		return fmt.Errorf("move the program to a path without special characters: %s", exe)
	}
	unit, desktop, err := autostartPaths()
	if err != nil {
		return err
	}
	if err := addMenus(exe); err != nil {
		fmt.Fprintln(os.Stderr, "The file manager's menu could not be changed:", err)
	}
	if exec.Command("systemctl", "--user", "show-environment").Run() == nil {
		if err := writeFile(unit, fmt.Sprintf(`[Unit]
Description=Fling, send files between your phone and this computer

[Service]
ExecStart="%s" run
Restart=on-failure
RestartSec=5

[Install]
WantedBy=default.target
`, exe)); err != nil {
			return err
		}
		for _, args := range [][]string{{"daemon-reload"}, {"enable", "fling"}, {"restart", "fling"}} {
			if out, err := exec.Command("systemctl", append([]string{"--user"}, args...)...).CombinedOutput(); err != nil {
				return fmt.Errorf("systemctl %s: %s", args[0], strings.TrimSpace(string(out)))
			}
		}
		fmt.Println("Fling is running and will start when you log in.")
		return nil
	}
	if err := writeFile(desktop, fmt.Sprintf("[Desktop Entry]\nType=Application\nName=Fling\nExec=\"%s\" run\nNoDisplay=true\n", exe)); err != nil {
		return err
	}
	fmt.Println("Fling will start at your next login. To start it now, run: fling run")
	return nil
}

func uninstall() error {
	unit, desktop, err := autostartPaths()
	if err != nil {
		return err
	}
	if _, err := os.Stat(unit); err == nil {
		exec.Command("systemctl", "--user", "disable", "--now", "fling").Run()
	}
	for _, p := range []string{unit, desktop} {
		if err := os.Remove(p); err != nil && !os.IsNotExist(err) {
			return err
		}
	}
	if err := removeMenus(); err != nil {
		return err
	}
	exec.Command("systemctl", "--user", "daemon-reload").Run()
	fmt.Println("Fling will no longer start by itself. Your received files are untouched.")
	return nil
}

func writeFile(path, content string) error {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	return os.WriteFile(path, []byte(content), 0o644)
}
