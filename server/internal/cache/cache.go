// Package cache is a small on-disk cache of byte blobs with a modification time.
package cache

import (
	"crypto/sha1"
	"encoding/hex"
	"os"
	"path/filepath"
	"time"
)

type Disk struct {
	dir string
}

func NewDisk(dir string) (*Disk, error) {
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return nil, err
	}
	return &Disk{dir: dir}, nil
}

func (d *Disk) path(key string) string {
	h := sha1.Sum([]byte(key))
	name := hex.EncodeToString(h[:])
	return filepath.Join(d.dir, name[:2], name)
}

// Get returns the cached value and how old it is.
func (d *Disk) Get(key string) ([]byte, time.Duration, bool) {
	p := d.path(key)
	st, err := os.Stat(p)
	if err != nil {
		return nil, 0, false
	}
	b, err := os.ReadFile(p)
	if err != nil {
		return nil, 0, false
	}
	return b, time.Since(st.ModTime()), true
}

// Put stores a value. It writes to a temp file and renames, so readers never see half a file.
func (d *Disk) Put(key string, value []byte) error {
	p := d.path(key)
	if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
		return err
	}
	tmp := p + ".tmp"
	if err := os.WriteFile(tmp, value, 0o644); err != nil {
		return err
	}
	return os.Rename(tmp, p)
}
