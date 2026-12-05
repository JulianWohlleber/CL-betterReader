import Foundation
import Compression

/// Just enough ZIP to read an EPUB.
///
/// iOS ships no public API for reading a zip archive, and an EPUB is nothing
/// but a zip with an agreed layout. Pulling in a whole archiving library for
/// two entry types is more dependency than this is worth: the central
/// directory is a flat list, and the only compression an EPUB uses in practice
/// is raw deflate, which the system's Compression framework already does.
enum Zip {

    struct Entry {
        let name: String
        let compressed: Int
        let uncompressed: Int
        let method: UInt16
        let localHeaderOffset: Int
    }

    /// Read the central directory, which sits at the end and points back into
    /// the file — so nothing has to be scanned twice.
    static func entries(in data: Data) -> [Entry] {
        guard data.count > 22 else { return [] }
        // End-of-central-directory, searched backwards past any comment.
        var eocd = -1
        let lower = max(0, data.count - 66_000)
        var i = data.count - 22
        while i >= lower {
            if data[i] == 0x50, data[i+1] == 0x4B, data[i+2] == 0x05, data[i+3] == 0x06 { eocd = i; break }
            i -= 1
        }
        guard eocd >= 0 else { return [] }

        let count = Int(u16(data, eocd + 10))
        var offset = Int(u32(data, eocd + 16))
        var found: [Entry] = []
        for _ in 0..<count {
            guard offset + 46 <= data.count,
                  data[offset] == 0x50, data[offset+1] == 0x4B,
                  data[offset+2] == 0x01, data[offset+3] == 0x02 else { break }
            let method = u16(data, offset + 10)
            let compressed = Int(u32(data, offset + 20))
            let uncompressed = Int(u32(data, offset + 24))
            let nameLength = Int(u16(data, offset + 28))
            let extraLength = Int(u16(data, offset + 30))
            let commentLength = Int(u16(data, offset + 32))
            let local = Int(u32(data, offset + 42))
            let nameStart = offset + 46
            guard nameStart + nameLength <= data.count else { break }
            let name = String(decoding: data[nameStart..<nameStart+nameLength], as: UTF8.self)
            found.append(Entry(name: name, compressed: compressed, uncompressed: uncompressed,
                               method: method, localHeaderOffset: local))
            offset = nameStart + nameLength + extraLength + commentLength
        }
        return found
    }

    static func read(_ entry: Entry, from data: Data) -> Data? {
        let head = entry.localHeaderOffset
        guard head + 30 <= data.count,
              data[head] == 0x50, data[head+1] == 0x4B,
              data[head+2] == 0x03, data[head+3] == 0x04 else { return nil }
        let nameLength = Int(u16(data, head + 26))
        let extraLength = Int(u16(data, head + 28))
        let start = head + 30 + nameLength + extraLength
        guard start + entry.compressed <= data.count else { return nil }
        let payload = data.subdata(in: start..<start+entry.compressed)

        if entry.method == 0 { return payload }                  // stored
        guard entry.method == 8 else { return nil }              // only deflate
        return inflate(payload, expected: entry.uncompressed)
    }

    private static func inflate(_ payload: Data, expected: Int) -> Data? {
        guard expected > 0 else { return Data() }
        var out = Data(count: expected)
        let written = out.withUnsafeMutableBytes { destination -> Int in
            payload.withUnsafeBytes { source -> Int in
                compression_decode_buffer(
                    destination.bindMemory(to: UInt8.self).baseAddress!, expected,
                    source.bindMemory(to: UInt8.self).baseAddress!, payload.count,
                    nil, COMPRESSION_ZLIB)
            }
        }
        guard written > 0 else { return nil }
        return out.prefix(written)
    }

    private static func u16(_ d: Data, _ i: Int) -> UInt16 {
        guard i + 1 < d.count else { return 0 }
        return UInt16(d[i]) | UInt16(d[i+1]) << 8
    }

    private static func u32(_ d: Data, _ i: Int) -> UInt32 {
        guard i + 3 < d.count else { return 0 }
        return UInt32(d[i]) | UInt32(d[i+1]) << 8 | UInt32(d[i+2]) << 16 | UInt32(d[i+3]) << 24
    }
}

/// Turns an EPUB into the same corpus shape the shipped books use.
///
/// An EPUB says what it is in two places: `META-INF/container.xml` points at
/// the package document, and that document carries the metadata and the spine —
/// the reading order. Everything else in the archive is decoration. The spine
/// is followed in order, one document per chapter, and the chapters keep the
/// order the book was published in rather than whatever order the zip happens
/// to store its files.
enum Epub {

    struct Imported {
        let title: String
        let author: String
        let language: String
        let corpus: Data
        /// The book's own cover, as it lies in the archive. A book that has a
        /// face should show it; only one that has none gets a drawn one.
        let cover: Data?
    }

    enum Failure: LocalizedError {
        case notAnArchive, noPackage, empty

        var errorDescription: String? {
            switch self {
            case .notAnArchive: return "That file is not an EPUB."
            case .noPackage:    return "The EPUB has no package document."
            case .empty:        return "The EPUB holds no readable text."
            }
        }
    }

    static func read(_ data: Data) throws -> Imported {
        let entries = Zip.entries(in: data)
        guard !entries.isEmpty else { throw Failure.notAnArchive }

        func text(_ name: String) -> String? {
            guard let entry = entries.first(where: { $0.name == name }),
                  let raw = Zip.read(entry, from: data) else { return nil }
            return String(data: raw, encoding: .utf8)
        }

        guard let container = text("META-INF/container.xml"),
              let opfPath = attribute("full-path", inFirst: "rootfile", of: container),
              let opf = text(opfPath) else { throw Failure.noPackage }

        let base = (opfPath as NSString).deletingLastPathComponent
        let title = element("dc:title", in: opf) ?? element("title", in: opf) ?? "Imported book"
        let author = element("dc:creator", in: opf) ?? element("creator", in: opf) ?? ""
        let language = (element("dc:language", in: opf) ?? "en").lowercased()

        // manifest: id -> href, then spine: idrefs in reading order
        var hrefByID: [String: String] = [:]
        for item in tags("item", in: opf) {
            if let id = attribute("id", in: item), let href = attribute("href", in: item) {
                hrefByID[id] = href
            }
        }
        let order = tags("itemref", in: opf).compactMap { attribute("idref", in: $0) }

        // The cover, said two ways. EPUB 3 marks the manifest item itself —
        // `properties="cover-image"`; EPUB 2 has no such property and points
        // at the item from the metadata instead, `<meta name="cover"
        // content="id">`. Both are common in the wild, so both are read, and
        // a file called cover.* is the last resort for the books that declare
        // nothing at all.
        var coverHref: String?
        for item in tags("item", in: opf)
        where (attribute("properties", in: item) ?? "").contains("cover-image") {
            coverHref = attribute("href", in: item)
        }
        if coverHref == nil {
            for meta in tags("meta", in: opf)
            where attribute("name", in: meta) == "cover" {
                if let id = attribute("content", in: meta) { coverHref = hrefByID[id] }
            }
        }
        let cover = coverHref
            .map { base.isEmpty ? $0 : "\(base)/\($0)" }
            .flatMap { path in
                entries.first { $0.name == (path.removingPercentEncoding ?? path) || $0.name == path }
            }
            .flatMap { Zip.read($0, from: data) }
            ?? entries.first { entry in
                let name = (entry.name as NSString).lastPathComponent.lowercased()
                return name.hasPrefix("cover") &&
                    ["jpg", "jpeg", "png"].contains((name as NSString).pathExtension)
            }
            .flatMap { Zip.read($0, from: data) }

        var chapters: [[String: Any]] = []
        for idref in order {
            guard let href = hrefByID[idref] else { continue }
            let path = base.isEmpty ? href : "\(base)/\(href)"
            guard let document = text(path.removingPercentEncoding ?? path) ?? text(path) else { continue }
            let paragraphs = paragraphs(in: document)
            guard !paragraphs.isEmpty else { continue }
            let heading = element("h1", in: document) ?? element("h2", in: document)
            chapters.append([
                "part": "unknown",
                "number": chapters.count + 1,
                "title": heading ?? "",
                "sections": [["number": 1, "roman": "", "title": "", "paragraphs": paragraphs]],
            ])
        }
        guard !chapters.isEmpty else { throw Failure.empty }

        let corpus: [String: Any] = [
            "edition": title,
            "source": "imported EPUB",
            "license": "supplied by the reader",
            "chapters": chapters,
        ]
        return Imported(title: title, author: author,
                        language: language.hasPrefix("de") ? "de" : "en-us",
                        corpus: try JSONSerialization.data(withJSONObject: corpus),
                        cover: cover)
    }

    // MARK: - Markup, read rather than parsed

    /// A paragraph per `<p>`, which is what an EPUB uses for running text.
    /// Headings become their own paragraph so they are read in place.
    private static func paragraphs(in document: String) -> [String] {
        var found: [String] = []
        for block in tags("p", in: document, wantingContent: true)
            where !block.isEmpty {
            let line = plain(block)
            if line.count > 1 { found.append(line) }
        }
        return found
    }

    private static func plain(_ markup: String) -> String {
        var text = markup.replacingOccurrences(of: "<[^>]+>", with: " ", options: .regularExpression)
        for (entity, character) in [("&nbsp;", " "), ("&amp;", "&"), ("&lt;", "<"),
                                    ("&gt;", ">"), ("&quot;", "\""), ("&#39;", "'"),
                                    ("&rsquo;", "’"), ("&lsquo;", "‘"), ("&mdash;", "—")] {
            text = text.replacingOccurrences(of: entity, with: character)
        }
        text = text.replacingOccurrences(of: "&#[0-9]+;", with: "", options: .regularExpression)
        return text.split(separator: " ", omittingEmptySubsequences: true).joined(separator: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func tags(_ name: String, in xml: String, wantingContent: Bool = false) -> [String] {
        let pattern = wantingContent ? "<\(name)\\b[^>]*>(.*?)</\(name)>" : "<\(name)\\b[^>]*/?>"
        guard let regex = try? NSRegularExpression(pattern: pattern, options: [.dotMatchesLineSeparators, .caseInsensitive])
        else { return [] }
        let whole = NSRange(xml.startIndex..., in: xml)
        return regex.matches(in: xml, range: whole).compactMap { match in
            let index = wantingContent ? 1 : 0
            guard let range = Range(match.range(at: index), in: xml) else { return nil }
            return String(xml[range])
        }
    }

    private static func attribute(_ name: String, in tag: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: "\(name)\\s*=\\s*[\"']([^\"']*)[\"']", options: .caseInsensitive),
              let match = regex.firstMatch(in: tag, range: NSRange(tag.startIndex..., in: tag)),
              let range = Range(match.range(at: 1), in: tag) else { return nil }
        return String(tag[range])
    }

    private static func attribute(_ name: String, inFirst tag: String, of xml: String) -> String? {
        tags(tag, in: xml).compactMap { attribute(name, in: $0) }.first
    }

    private static func element(_ name: String, in xml: String) -> String? {
        tags(name, in: xml, wantingContent: true).map(plain).first { !$0.isEmpty }
    }
}
