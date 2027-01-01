import Compression
import Foundation

/// 零依赖流式解压器：自动识别 GZIP (`1F 8B`)、ZLIB (`78 xx`) 与 Raw DEFLATE（B站 XML / 爱奇艺 `.z` / XMLTV `.xml.gz`）。
enum ZlibDecompressor {
    static func inflateAuto(_ data: Data) -> Data {
        guard data.count >= 2 else { return data }
        let b0 = data[data.startIndex]
        let b1 = data[data.index(after: data.startIndex)]

        // 1. GZIP (RFC 1952)
        if b0 == 0x1F && b1 == 0x8B {
            if let payload = stripGzipHeader(data), let out = inflateRawDeflate(payload), !out.isEmpty {
                return out
            }
            return data
        }

        // 2. ZLIB (RFC 1950): 78 01 / 78 5E / 78 9C / 78 DA
        if b0 == 0x78 && (b1 == 0x01 || b1 == 0x5E || b1 == 0x9C || b1 == 0xDA) {
            let fdict = (b1 & 0x20) != 0
            let offset = fdict ? 6 : 2
            if data.count > offset, let out = inflateRawDeflate(data.dropFirst(offset)), !out.isEmpty {
                return out
            }
            return data
        }

        // 3. Raw DEFLATE (RFC 1951，如 B站 comment.bilibili.com XML)
        if b0 != UInt8(ascii: "<") && b0 != UInt8(ascii: "{") && b0 != UInt8(ascii: "[") {
            if let out = inflateRawDeflate(data), !out.isEmpty {
                return out
            }
        }
        return data
    }

    static func inflateRawDeflate(_ raw: Data) -> Data? {
        guard !raw.isEmpty else { return nil }
        let dummyDst = UnsafeMutablePointer<UInt8>.allocate(capacity: 1)
        let dummySrc = UnsafeMutablePointer<UInt8>.allocate(capacity: 1)
        defer {
            dummyDst.deallocate()
            dummySrc.deallocate()
        }

        var stream = compression_stream(
            dst_ptr: dummyDst,
            dst_size: 0,
            src_ptr: dummySrc,
            src_size: 0,
            state: nil
        )
        guard compression_stream_init(&stream, COMPRESSION_STREAM_DECODE, COMPRESSION_ZLIB) == COMPRESSION_STATUS_OK else {
            return nil
        }
        defer { compression_stream_destroy(&stream) }

        let chunkSize = 64 * 1024
        let dstBuffer = UnsafeMutablePointer<UInt8>.allocate(capacity: chunkSize)
        defer { dstBuffer.deallocate() }

        var output = Data()
        let ok: Bool = raw.withUnsafeBytes { rawBuf in
            guard let base = rawBuf.bindMemory(to: UInt8.self).baseAddress else { return false }
            stream.src_ptr = base
            stream.src_size = raw.count

            while true {
                stream.dst_ptr = dstBuffer
                stream.dst_size = chunkSize
                let status = compression_stream_process(&stream, Int32(COMPRESSION_STREAM_FINALIZE.rawValue))
                let produced = chunkSize - stream.dst_size
                if produced > 0 {
                    output.append(dstBuffer, count: produced)
                }
                if status == COMPRESSION_STATUS_END {
                    return true
                }
                if status == COMPRESSION_STATUS_ERROR {
                    return !output.isEmpty
                }
                if produced == 0 && stream.src_size == 0 {
                    return !output.isEmpty
                }
            }
        }
        return ok ? output : nil
    }

    private static func stripGzipHeader(_ data: Data) -> Data? {
        let bytes = [UInt8](data)
        guard bytes.count > 18, bytes[0] == 0x1F, bytes[1] == 0x8B, bytes[2] == 0x08 else { return nil }
        let flg = bytes[3]
        var idx = 10

        if (flg & 0x04) != 0 { // FEXTRA
            guard idx + 2 <= bytes.count else { return nil }
            let xlen = Int(bytes[idx]) | (Int(bytes[idx + 1]) << 8)
            idx += 2 + xlen
        }
        if (flg & 0x08) != 0 { // FNAME
            while idx < bytes.count && bytes[idx] != 0 { idx += 1 }
            idx += 1
        }
        if (flg & 0x10) != 0 { // FCOMMENT
            while idx < bytes.count && bytes[idx] != 0 { idx += 1 }
            idx += 1
        }
        if (flg & 0x02) != 0 { // FHCRC
            idx += 2
        }
        guard idx < bytes.count - 8 else { return nil }
        return Data(bytes[idx..<(bytes.count - 8)])
    }
}
