package replay

import (
	"bufio"
	"bytes"
	"compress/bzip2"
	"fmt"
	"io"

	"github.com/klauspost/compress/zstd"
)

// Magic bytes at the start of each supported format.
var (
	magicZstd   = []byte{0x28, 0xb5, 0x2f, 0xfd}
	magicBzip2  = []byte("BZh")
	magicSource = []byte("PBDEMS2\x00") // an uncompressed Source 2 demo
)

// Decompress returns a reader over the raw .dem bytes. Valve serves replays named ".dem.bz2",
// but newer replays are actually zstd. The format is detected from the first bytes, not the name.
func Decompress(r io.Reader) (io.ReadCloser, error) {
	br := bufio.NewReaderSize(r, 1<<20)
	head, err := br.Peek(8)
	if err != nil && len(head) < 4 {
		return nil, fmt.Errorf("replay too short: %w", err)
	}
	switch {
	case bytes.HasPrefix(head, magicZstd):
		d, err := zstd.NewReader(br, zstd.WithDecoderLowmem(true))
		if err != nil {
			return nil, err
		}
		return d.IOReadCloser(), nil
	case bytes.HasPrefix(head, magicBzip2):
		return io.NopCloser(bzip2.NewReader(br)), nil
	case bytes.HasPrefix(head, magicSource):
		return io.NopCloser(br), nil
	default:
		return nil, fmt.Errorf("unknown replay format (first bytes %x)", head)
	}
}
