package main

import (
	"errors"

	"github.com/godbus/dbus/v5"
	"github.com/godbus/dbus/v5/introspect"
)

// The notch, or any other desktop widget, talks to Fling over the session bus.
const (
	busName   = "io.github.ankur17nith.Fling"
	notchName = "io.github.ankur17nith.Fling.Notch"
	busPath   = dbus.ObjectPath("/io/github/ankur17nith/Fling")
)

const busXML = `<node>
  <interface name="io.github.ankur17nith.Fling">
    <method name="GetTodos"><arg name="todos" type="a(ssb)" direction="out"/></method>
    <method name="AddTodo"><arg name="text" type="s" direction="in"/></method>
    <method name="SetDone"><arg name="id" type="s" direction="in"/><arg name="done" type="b" direction="in"/></method>
    <method name="GetStats"><arg name="cards" type="a(ssass)" direction="out"/></method>
    <method name="RefreshStats"/>
    <signal name="TodosChanged"/>
    <signal name="StatsChanged"/>
    <signal name="FilesReceived"><arg name="paths" type="as"/></signal>
  </interface>` + introspect.IntrospectDataString + `</node>`

type busTodo struct {
	ID, Text string
	Done     bool
}

type busObject struct {
	todos *todoStore
	stats *statsBoard
}

func (b busObject) GetTodos() ([]busTodo, *dbus.Error) {
	out := []busTodo{}
	for _, t := range b.todos.today() {
		out = append(out, busTodo{t.ID, t.Text, t.Done})
	}
	return out, nil
}

func (b busObject) AddTodo(text string) *dbus.Error {
	_, err := b.todos.add(text)
	return busError(err)
}

func (b busObject) SetDone(id string, done bool) *dbus.Error {
	return busError(b.todos.setDone(id, done))
}

func (b busObject) GetStats() ([]statsCard, *dbus.Error) { return b.stats.all(), nil }

func (b busObject) RefreshStats() *dbus.Error {
	b.stats.ask()
	return nil
}

func busError(err error) *dbus.Error {
	if err == nil {
		return nil
	}
	return dbus.MakeFailedError(err)
}

type bus struct{ conn *dbus.Conn }

func connectBus(todos *todoStore, stats *statsBoard) (*bus, error) {
	conn, err := dbus.ConnectSessionBus()
	if err != nil {
		return nil, err
	}
	b := &bus{conn}
	todos.changed = func() { conn.Emit(busPath, busName+".TodosChanged") }
	stats.changed = func() { conn.Emit(busPath, busName+".StatsChanged") }
	if err := conn.Export(busObject{todos, stats}, busPath, busName); err != nil {
		return nil, err
	}
	if err := conn.Export(introspect.Introspectable(busXML), busPath, "org.freedesktop.DBus.Introspectable"); err != nil {
		return nil, err
	}
	reply, err := conn.RequestName(busName, dbus.NameFlagDoNotQueue)
	if err != nil {
		return nil, err
	}
	if reply != dbus.RequestNameReplyPrimaryOwner {
		return nil, errors.New("another Fling is already on the session bus")
	}
	return b, nil
}

// showFiles hands received files to the notch. It reports false when no notch
// is running, so the caller can show a normal notification.
func (b *bus) showFiles(paths []string) bool {
	if b == nil {
		return false
	}
	var running bool
	err := b.conn.BusObject().Call("org.freedesktop.DBus.NameHasOwner", 0, notchName).Store(&running)
	if err != nil || !running {
		return false
	}
	return b.conn.Emit(busPath, busName+".FilesReceived", paths) == nil
}
