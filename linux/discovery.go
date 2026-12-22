package main

import (
	"fmt"
	"log"
	"net"
	"net/url"
	"strings"
)

// answerDiscovery lets the phone find the laptop again after its address
// changes. The reply carries nothing secret, and the phone still checks the
// pinned certificate before it sends anything.
func answerDiscovery(conn net.PacketConn, cfg *Config) {
	buf := make([]byte, 256)
	for {
		n, from, err := conn.ReadFrom(buf)
		if err != nil {
			log.Printf("discovery stopped: %v", err)
			return
		}
		if string(buf[:n]) == "FLING? "+cfg.ID {
			fmt.Fprintf(packetWriter{conn, from}, "FLING! %s %d", cfg.ID, cfg.Port)
		}
	}
}

type packetWriter struct {
	conn net.PacketConn
	to   net.Addr
}

func (p packetWriter) Write(b []byte) (int, error) { return p.conn.WriteTo(b, p.to) }

// localAddresses lists the IPv4 addresses a phone could reach.
func localAddresses() []string {
	var out []string
	ifaces, _ := net.Interfaces()
	for _, i := range ifaces {
		if i.Flags&net.FlagUp == 0 || i.Flags&net.FlagLoopback != 0 || isVirtual(i.Name) {
			continue
		}
		addrs, _ := i.Addrs()
		for _, a := range addrs {
			if n, ok := a.(*net.IPNet); ok && n.IP.To4() != nil && !n.IP.IsLinkLocalUnicast() {
				out = append(out, n.IP.String())
			}
		}
	}
	return out
}

func isVirtual(name string) bool {
	for _, p := range []string{"docker", "br-", "veth", "virbr", "podman", "cni", "lxc"} {
		if strings.HasPrefix(name, p) {
			return true
		}
	}
	return false
}

func pairingLink(cfg *Config, hosts []string) (string, error) {
	fp, err := cfg.fingerprint()
	if err != nil {
		return "", err
	}
	q := url.Values{
		"n": {cfg.Name},
		"h": {strings.Join(hosts, ",")},
		"p": {fmt.Sprint(cfg.Port)},
		"i": {cfg.ID},
		"f": {fp},
		"t": {cfg.Token},
	}
	// Android's Uri does not read "+" as a space in every version.
	return "fling://pair?" + strings.ReplaceAll(q.Encode(), "+", "%20"), nil
}
