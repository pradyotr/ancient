import Compression
import Foundation

enum Gzip {
    struct Invalid: Error {}

    /// Decompresses a gzip file (RFC 1952). Apple's COMPRESSION_ZLIB is raw DEFLATE, so the gzip
    /// header and trailer are handled here.
    static func decompress(_ data: Data) throws -> Data {
        let bytes = [UInt8](data)
        guard bytes.count > 18, bytes[0] == 0x1f, bytes[1] == 0x8b, bytes[2] == 8 else { throw Invalid() }
        let flags = bytes[3]
        var pos = 10
        if flags & 0x04 != 0 { // FEXTRA
            guard pos + 2 <= bytes.count else { throw Invalid() }
            pos += 2 + Int(bytes[pos]) + Int(bytes[pos + 1]) << 8
        }
        if flags & 0x08 != 0 { // FNAME
            while pos < bytes.count && bytes[pos] != 0 { pos += 1 }
            pos += 1
        }
        if flags & 0x10 != 0 { // FCOMMENT
            while pos < bytes.count && bytes[pos] != 0 { pos += 1 }
            pos += 1
        }
        if flags & 0x02 != 0 { pos += 2 } // FHCRC
        guard pos < bytes.count - 8 else { throw Invalid() }

        let n = bytes.count
        // ISIZE: uncompressed size mod 2^32 (timelines are far below 4 GB).
        let isize = Int(bytes[n - 4]) | Int(bytes[n - 3]) << 8 | Int(bytes[n - 2]) << 16 | Int(bytes[n - 1]) << 24
        guard isize > 0 else { throw Invalid() }

        let srcCount = n - 8 - pos
        var out = Data(count: isize)
        let written = out.withUnsafeMutableBytes { (dst: UnsafeMutableRawBufferPointer) -> Int in
            bytes.withUnsafeBufferPointer { src -> Int in
                compression_decode_buffer(
                    dst.bindMemory(to: UInt8.self).baseAddress!, isize,
                    src.baseAddress! + pos, srcCount,
                    nil, COMPRESSION_ZLIB)
            }
        }
        guard written == isize else { throw Invalid() }
        return out
    }
}
