package main

import (
	"bufio"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io/fs"
	"math/big"
	"os"
	"path/filepath"
	"strings"
	"time"
)

const defaultPort = 47823

// Config is stored in ~/.config/fling/config.json. It holds the pairing
// secret and the TLS private key, so it is only readable by its owner.
type Config struct {
	Name    string `json:"name"`
	Port    int    `json:"port"`
	SaveDir string `json:"save_dir"`
	Token   string `json:"token"`
	ID      string `json:"id"` // public, used only to answer discovery
	CertPEM string `json:"cert_pem"`
	KeyPEM  string `json:"key_pem"`
}

func configPath() (string, error) {
	dir, err := os.UserConfigDir()
	if err != nil {
		return "", err
	}
	return filepath.Join(dir, "fling", "config.json"), nil
}

func randomHex(n int) string {
	b := make([]byte, n)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return hex.EncodeToString(b)
}

func newConfig() (*Config, error) {
	name, err := os.Hostname()
	if err != nil || name == "" {
		name = "Linux laptop"
	}
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return nil, err
	}
	serial, err := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 120))
	if err != nil {
		return nil, err
	}
	// The phone pins this exact certificate, so its names do not matter.
	tmpl := &x509.Certificate{
		SerialNumber: serial,
		Subject:      pkix.Name{CommonName: "fling"},
		DNSNames:     []string{"fling"},
		NotBefore:    time.Now().Add(-24 * time.Hour),
		NotAfter:     time.Now().AddDate(20, 0, 0),
		KeyUsage:     x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		return nil, err
	}
	keyDER, err := x509.MarshalPKCS8PrivateKey(key)
	if err != nil {
		return nil, err
	}
	return &Config{
		Name:    name,
		Port:    defaultPort,
		SaveDir: filepath.Join(downloadDir(), "Fling"),
		Token:   randomHex(32),
		ID:      randomHex(8),
		CertPEM: string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})),
		KeyPEM:  string(pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: keyDER})),
	}, nil
}

func loadConfig() (*Config, error) {
	path, err := configPath()
	if err != nil {
		return nil, err
	}
	data, err := os.ReadFile(path)
	if errors.Is(err, fs.ErrNotExist) {
		c, err := newConfig()
		if err != nil {
			return nil, err
		}
		return c, c.save()
	}
	if err != nil {
		return nil, err
	}
	c := new(Config)
	if err := json.Unmarshal(data, c); err != nil {
		return nil, fmt.Errorf("%s: %w", path, err)
	}
	if c.Token == "" || c.ID == "" || c.SaveDir == "" || c.Port < 1 || c.Port > 65535 {
		return nil, fmt.Errorf("%s is incomplete; delete it to start again", path)
	}
	return c, nil
}

func (c *Config) save() error {
	path, err := configPath()
	if err != nil {
		return err
	}
	return saveJSON(path, c)
}

// saveJSON replaces a file in one step, readable by its owner only.
func saveJSON(path string, value any) error {
	data, err := json.MarshalIndent(value, "", "  ")
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, data, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

func (c *Config) certificate() (tls.Certificate, error) {
	return tls.X509KeyPair([]byte(c.CertPEM), []byte(c.KeyPEM))
}

// fingerprint is the SHA-256 of the certificate, which the phone pins.
func (c *Config) fingerprint() (string, error) {
	cert, err := c.certificate()
	if err != nil {
		return "", err
	}
	sum := sha256.Sum256(cert.Certificate[0])
	return hex.EncodeToString(sum[:]), nil
}

// downloadDir finds the user's download folder, including translated names.
func downloadDir() string {
	home, _ := os.UserHomeDir()
	if cfg, err := os.UserConfigDir(); err == nil {
		if f, err := os.Open(filepath.Join(cfg, "user-dirs.dirs")); err == nil {
			defer f.Close()
			for s := bufio.NewScanner(f); s.Scan(); {
				if v, ok := strings.CutPrefix(strings.TrimSpace(s.Text()), "XDG_DOWNLOAD_DIR="); ok {
					v = strings.Replace(strings.Trim(v, `"`), "$HOME", home, 1)
					if filepath.IsAbs(v) {
						return v
					}
				}
			}
		}
	}
	return filepath.Join(home, "Downloads")
}
