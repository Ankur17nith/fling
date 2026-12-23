// Fling sends files between your Android phone and your laptop.
package main

import (
	"crypto/tls"
	"errors"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"time"

	qrcode "github.com/skip2/go-qrcode"
)

const usage = `Fling: send photos and files between your phone and your laptop.

  fling install      start now and at every login
  fling pair         show the QR code to scan with the phone
  fling send FILES   send files to the phone
  fling text TEXT    send text to the phone
  fling run          run in this terminal
  fling dir [PATH]   show or change where files are saved
  fling stats        LeetCode and Codeforces in the notch
  fling reset        forget every paired phone
  fling uninstall    stop starting at login
`

func main() {
	log.SetFlags(log.Ltime)
	cmd := ""
	if len(os.Args) > 1 {
		cmd = os.Args[1]
	}
	var err error
	switch cmd {
	case "run":
		err = run()
	case "pair":
		err = pair()
	case "install":
		err = install()
	case "uninstall":
		err = uninstall()
	case "reset":
		err = reset()
	case "send":
		err = send(os.Args[2:])
	case "text":
		err = sendText(os.Args[2:])
	case "stats":
		err = stats(os.Args[2:])
	case "dir":
		err = dir(os.Args[2:])
	default:
		fmt.Print(usage)
		if cmd != "" && cmd != "help" && cmd != "--help" && cmd != "-h" {
			os.Exit(2)
		}
	}
	if err != nil {
		fmt.Fprintln(os.Stderr, "fling:", err)
		os.Exit(1)
	}
}

func run() error {
	cfg, err := loadConfig()
	if err != nil {
		return err
	}
	cert, err := cfg.certificate()
	if err != nil {
		return err
	}
	addr := fmt.Sprintf(":%d", cfg.Port)
	ln, err := net.Listen("tcp", addr)
	if err != nil {
		return fmt.Errorf("%w (is Fling already running?)", err)
	}
	if udp, err := net.ListenPacket("udp4", addr); err != nil {
		log.Printf("the phone cannot find a changed address: %v", err)
	} else {
		go answerDiscovery(udp, cfg)
	}
	path, err := todosPath()
	if err != nil {
		return err
	}
	todos, err := openTodos(path)
	if err != nil {
		return fmt.Errorf("to-do list %s: %w", path, err)
	}
	statsFile, err := statsPath()
	if err != nil {
		return err
	}
	board := newStatsBoard(statsFile)
	inboxFile, err := inboxPath()
	if err != nil {
		return err
	}
	inbox, err := openInbox(inboxFile)
	if err != nil {
		return fmt.Errorf("%s: %w", inboxFile, err)
	}
	music := newJukebox()
	outbox := newOutbox()
	desktop, err := connectBus(todos, board, inbox, music, outbox)
	if err != nil {
		log.Printf("the notch is not available: %v", err)
	} else {
		// Only the notch shows stats and music, so without it nothing is read.
		go board.run()
		go music.run()
	}
	outbox.emptied = func(sent, failed []string) { go desktop.tell(outcome(sent, failed)) }
	n := &notifier{delay: 1500 * time.Millisecond, show: func(paths []string) {
		if !desktop.showFiles(paths) {
			showNotification(paths)
		}
	}}
	srv := &http.Server{
		Handler:           (&server{cfg: cfg, received: n.add, todos: todos, inbox: inbox, outbox: outbox, texted: desktop.showText}).handler(),
		TLSConfig:         &tls.Config{Certificates: []tls.Certificate{cert}, MinVersion: tls.VersionTLS12},
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       2 * time.Minute,
		// HTTP/1.1 only: simpler, and one phone gains nothing from HTTP/2.
		TLSNextProto: map[string]func(*http.Server, *tls.Conn, http.Handler){},
	}
	log.Printf("ready on port %d, saving to %s", cfg.Port, cfg.SaveDir)
	return srv.ServeTLS(ln, "", "")
}

func pair() error {
	cfg, err := loadConfig()
	if err != nil {
		return err
	}
	hosts := localAddresses()
	if len(hosts) == 0 {
		return errors.New("this laptop has no network connection; join the phone's Wi-Fi or hotspot first")
	}
	link, err := pairingLink(cfg, hosts)
	if err != nil {
		return err
	}
	qr, err := qrcode.New(link, qrcode.Low)
	if err != nil {
		return err
	}
	fmt.Print(qr.ToSmallString(false))
	fmt.Printf("\nOpen Fling on your phone and scan this code to pair with %q.\n", cfg.Name)
	fmt.Printf("No camera? Paste this link in the app:\n\n%s\n\n", link)
	fmt.Println("Keep the code private. Anyone who has it and is on your network can send you files, and get files you send.")
	if c, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", cfg.Port), time.Second); err != nil {
		fmt.Println("\nFling is not running yet. Start it with: fling install")
	} else {
		c.Close()
	}
	return nil
}

func reset() error {
	old, err := loadConfig()
	if err != nil {
		return err
	}
	c, err := newConfig()
	if err != nil {
		return err
	}
	c.Name, c.Port, c.SaveDir = old.Name, old.Port, old.SaveDir
	if err := c.save(); err != nil {
		return err
	}
	fmt.Println("Done. Restart Fling (fling install) to lock out old phones, then pair again.")
	return nil
}

func dir(args []string) error {
	cfg, err := loadConfig()
	if err != nil {
		return err
	}
	if len(args) == 0 {
		fmt.Println(cfg.SaveDir)
		return nil
	}
	if cfg.SaveDir, err = filepath.Abs(args[0]); err != nil {
		return err
	}
	if err := cfg.save(); err != nil {
		return err
	}
	fmt.Println("Saving to", cfg.SaveDir, "after Fling restarts (fling install).")
	return nil
}
