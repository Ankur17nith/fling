package main

import (
	"errors"
	"log"
	"sync"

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
    <method name="DeleteTodo"><arg name="id" type="s" direction="in"/></method>
    <method name="GetStats"><arg name="cards" type="a(ssass)" direction="out"/></method>
    <method name="RefreshStats"/>
    <method name="GetNotifications">
      <arg name="set_up" type="b" direction="out"/>
      <arg name="on" type="b" direction="out"/>
      <arg name="notifications" type="a(ssssx)" direction="out"/>
    </method>
    <method name="ShowNotifications"><arg name="on" type="b" direction="in"/></method>
    <method name="GetMusic"><arg name="song" type="(ssssbbbbxx)" direction="out"/></method>
    <method name="ControlMusic"><arg name="action" type="s" direction="in"/></method>
    <method name="SeekMusic"><arg name="milliseconds" type="x" direction="in"/></method>
    <method name="ClearNotifications"><arg name="keys" type="as" direction="in"/></method>
    <method name="SendFiles"><arg name="paths" type="as" direction="in"/></method>
    <method name="ChooseFiles"/>
    <method name="SendText"><arg name="text" type="s" direction="in"/></method>
    <method name="GetText"><arg name="text" type="s" direction="out"/></method>
    <method name="ClearText"/>
    <method name="CancelFiles"/>
    <method name="GetOutbox">
      <arg name="connected" type="b" direction="out"/>
      <arg name="names" type="as" direction="out"/>
    </method>
    <signal name="OutboxChanged"/>
    <signal name="TextReceived"><arg name="text" type="s"/></signal>
    <signal name="Message"><arg name="title" type="s"/><arg name="text" type="s"/></signal>
    <signal name="TodosChanged"/>
    <signal name="StatsChanged"/>
    <signal name="MusicChanged"/>
    <signal name="NotificationsChanged"/>
    <signal name="NotificationArrived">
      <arg name="app" type="s"/><arg name="title" type="s"/><arg name="text" type="s"/>
    </signal>
    <signal name="FilesReceived"><arg name="paths" type="as"/></signal>
  </interface>` + introspect.IntrospectDataString + `</node>`

type busTodo struct {
	ID, Text string
	Done     bool
}

type busObject struct {
	todos *todoStore
	stats *statsBoard
	inbox *inbox
	music *jukebox
	desk  *bus
	out   *outbox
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

func (b busObject) DeleteTodo(id string) *dbus.Error {
	return busError(b.todos.remove(id))
}

func (b busObject) GetStats() ([]statsCard, *dbus.Error) { return b.stats.all(), nil }

func (b busObject) RefreshStats() *dbus.Error {
	b.stats.ask()
	return nil
}

func (b busObject) GetNotifications() (setUp, on bool, notes []phoneNote, _ *dbus.Error) {
	settings, notes := b.inbox.all()
	return settings.SetUp, settings.On, notes, nil
}

func (b busObject) ShowNotifications(on bool) *dbus.Error { return busError(b.inbox.setOn(on)) }

func (b busObject) ClearNotifications(keys []string) *dbus.Error {
	b.inbox.clear(keys)
	return nil
}

func (b busObject) GetMusic() (song, *dbus.Error) { return b.music.now(), nil }

func (b busObject) ControlMusic(action string) *dbus.Error { return busError(b.music.control(action)) }

func (b busObject) SeekMusic(position int64) *dbus.Error { return busError(b.music.seek(position)) }

// SendFiles queues files for the phone, and says so when it is not connected.
func (b busObject) SendFiles(paths []string) *dbus.Error {
	if err := b.out.add(paths); err != nil {
		return busError(err)
	}
	b.warnWhenAway()
	return nil
}

func (b busObject) SendText(text string) *dbus.Error {
	if err := b.out.addText(text); err != nil {
		return busError(err)
	}
	b.warnWhenAway()
	return nil
}

func (b busObject) warnWhenAway() {
	if ready, _ := b.out.status(); !ready {
		go b.desk.tell("Waiting for your phone", "Open Fling on it, on the same network.")
	}
}

// GetText returns the last text from the phone, until it is cleared.
func (b busObject) GetText() (string, *dbus.Error) {
	b.desk.mu.Lock()
	defer b.desk.mu.Unlock()
	return b.desk.text, nil
}

func (b busObject) ClearText() *dbus.Error {
	b.desk.mu.Lock()
	b.desk.text = ""
	b.desk.mu.Unlock()
	return nil
}

// ChooseFiles opens a window to pick files in, and returns at once.
func (b busObject) ChooseFiles() *dbus.Error {
	go func() {
		paths, err := chooseFiles(b.desk.conn)
		if err != nil {
			log.Printf("no file window: %v", err)
			b.desk.tell("Could not open the file window", "In a terminal, run: fling send FILES")
			return
		}
		if len(paths) == 0 {
			return
		}
		if err := b.SendFiles(paths); err != nil {
			b.desk.tell("Could not send to your phone", err.Error())
		}
	}()
	return nil
}

func (b busObject) CancelFiles() *dbus.Error {
	b.out.cancel()
	return nil
}

func (b busObject) GetOutbox() (connected bool, names []string, _ *dbus.Error) {
	connected, names = b.out.status()
	return connected, names, nil
}

func busError(err error) *dbus.Error {
	if err == nil {
		return nil
	}
	return dbus.MakeFailedError(err)
}

type bus struct {
	conn *dbus.Conn
	mu   sync.Mutex
	text string // the last one from the phone, kept in memory only
}

func connectBus(todos *todoStore, stats *statsBoard, inbox *inbox, music *jukebox, out *outbox) (*bus, error) {
	conn, err := dbus.ConnectSessionBus()
	if err != nil {
		return nil, err
	}
	b := &bus{conn: conn}
	todos.changed = func() { conn.Emit(busPath, busName+".TodosChanged") }
	stats.changed = func() { conn.Emit(busPath, busName+".StatsChanged") }
	music.conn = conn
	music.changed = func() { conn.Emit(busPath, busName+".MusicChanged") }
	inbox.changed = func() { conn.Emit(busPath, busName+".NotificationsChanged") }
	out.changed = func() { conn.Emit(busPath, busName+".OutboxChanged") }
	inbox.arrived = func(n phoneNote) {
		conn.Emit(busPath, busName+".NotificationArrived", n.App, n.Title, n.Text)
	}
	if err := conn.Export(busObject{todos, stats, inbox, music, b, out}, busPath, busName); err != nil {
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

// hasNotch tells whether a notch is running. Without one, normal desktop
// notifications are used.
func (b *bus) hasNotch() bool {
	if b == nil {
		return false
	}
	var running bool
	err := b.conn.BusObject().Call("org.freedesktop.DBus.NameHasOwner", 0, notchName).Store(&running)
	return err == nil && running
}

// showFiles hands received files to the notch, and reports whether it did.
func (b *bus) showFiles(paths []string) bool {
	return b.hasNotch() && b.conn.Emit(busPath, busName+".FilesReceived", paths) == nil
}

// showText shows a text from the phone in the notch, and reports whether it did.
func (b *bus) showText(text string) bool {
	if !b.hasNotch() {
		return false
	}
	b.mu.Lock()
	b.text = text
	b.mu.Unlock()
	return b.conn.Emit(busPath, busName+".TextReceived", text) == nil
}

// showMessage shows a short message in the notch, and reports whether it did.
func (b *bus) showMessage(title, text string) bool {
	return b.hasNotch() && b.conn.Emit(busPath, busName+".Message", title, text) == nil
}

func (b *bus) tell(title, text string) {
	if !b.showMessage(title, text) {
		notify(title, text)
	}
}
