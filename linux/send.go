package main

import (
	"errors"
	"fmt"
	"io"
	"net/url"
	"os"
	"path/filepath"
	"strings"

	"github.com/godbus/dbus/v5"
)

// send hands files to the Fling that runs in the background.
func send(args []string) error {
	if len(args) == 1 && args[0] == "--cancel" {
		if err := callFling("CancelFiles"); err != nil {
			return err
		}
		fmt.Println("Nothing is waiting for your phone any more.")
		return nil
	}
	if len(args) > 0 && args[0] == "--menu" {
		// From a file manager, which would hide the reason.
		err := sendFiles(args[1:])
		if err != nil {
			notify("Could not send to your phone", err.Error())
		}
		return err
	}
	if len(args) > 0 && args[0] == "--" {
		args = args[1:]
	}
	return sendFiles(args)
}

func sendFiles(args []string) error {
	if len(args) == 0 {
		return errors.New("give the files to send, for example: fling send photo.jpg")
	}
	paths := make([]string, len(args))
	for i, arg := range args {
		var err error
		if paths[i], err = filepath.Abs(arg); err != nil {
			return err
		}
	}
	if err := callFling("SendFiles", paths); err != nil {
		return err
	}
	return sayWhetherReady()
}

// sendText sends the words after the command, or else what is piped in.
func sendText(args []string) error {
	text := strings.Join(args, " ")
	if len(args) == 0 {
		in, err := io.ReadAll(io.LimitReader(os.Stdin, 4*maxText+1))
		if err != nil {
			return err
		}
		text = string(in)
	}
	if err := callFling("SendText", text); err != nil {
		return err
	}
	return sayWhetherReady()
}

func sayWhetherReady() error {
	conn, err := dbus.ConnectSessionBus()
	if err != nil {
		return err
	}
	defer conn.Close()
	var ready bool
	var names []string
	if err := conn.Object(busName, busPath).Call(busName+".GetOutbox", dbus.FlagNoAutoStart).Store(&ready, &names); err != nil {
		return explain(err)
	}
	if ready {
		fmt.Println("Sending to your phone.")
	} else {
		fmt.Println("Your phone is not connected. It goes to the phone when you open Fling there, on the same network.")
	}
	return nil
}

func callFling(method string, args ...any) error {
	conn, err := dbus.ConnectSessionBus()
	if err != nil {
		return err
	}
	defer conn.Close()
	if err := conn.Object(busName, busPath).Call(busName+"."+method, dbus.FlagNoAutoStart, args...).Err; err != nil {
		return explain(err)
	}
	return nil
}

func explain(err error) error {
	var failure dbus.Error
	if errors.As(err, &failure) {
		switch failure.Name {
		case "org.freedesktop.DBus.Error.ServiceUnknown", "org.freedesktop.DBus.Error.NameHasNoOwner":
			return errors.New("Fling is not running. Start it with: fling install")
		case "org.freedesktop.DBus.Error.UnknownMethod":
			return errors.New("an older Fling is still running. Restart it with: fling install")
		}
	}
	return err
}

// chooseFiles shows the desktop's own file window. It returns nothing when the
// user cancels.
func chooseFiles(conn *dbus.Conn) ([]string, error) {
	const portal, request = "org.freedesktop.portal.Desktop", "org.freedesktop.portal.Request"
	token := "fling" + randomHex(8)
	sender := strings.ReplaceAll(strings.TrimPrefix(conn.Names()[0], ":"), ".", "_")
	handle := dbus.ObjectPath("/org/freedesktop/portal/desktop/request/" + sender + "/" + token)

	// Listen first, so the answer cannot be missed.
	match := []dbus.MatchOption{dbus.WithMatchObjectPath(handle), dbus.WithMatchInterface(request)}
	if err := conn.AddMatchSignal(match...); err != nil {
		return nil, err
	}
	defer conn.RemoveMatchSignal(match...)
	signals := make(chan *dbus.Signal, 16)
	conn.Signal(signals)
	defer conn.RemoveSignal(signals)

	options := map[string]dbus.Variant{
		"handle_token": dbus.MakeVariant(token),
		"accept_label": dbus.MakeVariant("Send"),
		"multiple":     dbus.MakeVariant(true),
	}
	err := conn.Object(portal, "/org/freedesktop/portal/desktop").
		Call("org.freedesktop.portal.FileChooser.OpenFile", 0, "", "Send to your phone", options).Err
	if err != nil {
		return nil, err
	}
	for s := range signals {
		if s.Path != handle || s.Name != request+".Response" {
			continue
		}
		var code uint32
		var results map[string]dbus.Variant
		if err := dbus.Store(s.Body, &code, &results); err != nil {
			return nil, err
		}
		if code != 0 {
			return nil, nil
		}
		uris, _ := results["uris"].Value().([]string)
		return localPaths(uris), nil
	}
	return nil, errors.New("the session bus closed")
}

func localPaths(uris []string) []string {
	var paths []string
	for _, uri := range uris {
		if u, err := url.Parse(uri); err == nil && u.Scheme == "file" && u.Path != "" {
			paths = append(paths, u.Path)
		}
	}
	return paths
}
