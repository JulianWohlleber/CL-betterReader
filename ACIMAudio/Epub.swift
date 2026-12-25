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
/// An EPUB says what it is in three places, and the old reading of it used
/// only two. `META-INF/container.xml` points at the package document; the
/// package carries the metadata, the manifest and the spine, which is the
/// order the files are read in. The third is the table of contents — an
/// EPUB 3 navigation document or an EPUB 2 NCX — and it is the only place
/// that says where a *chapter* begins.
///
/// That distinction is the whole of this file. A spine file is not a chapter.
/// Publishers cut a long book into files of a convenient size, so one chapter
/// may be spread over a dozen of them and a dozen chapters may sit in one; a
/// Bible packaged that way came out as a hundred namesless "Book 7"s, several
/// of them starting in the middle of a sentence. The contents are read first
/// and the spine is cut where they say, not where the packager's files happen
/// to end.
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

    // MARK: - Reading the book

    static func read(_ data: Data) throws -> Imported {
        let entries = Zip.entries(in: data)
        guard !entries.isEmpty else { throw Failure.notAnArchive }
        return try read(Archive(names: entries.map(\.name)) { name in
            entries.first { $0.name == name }.flatMap { Zip.read($0, from: data) }
        })
    }

    /// An EPUB that was unpacked rather than zipped.
    ///
    /// Books bought through Apple's own reader sit on disk as a folder with
    /// the layout inside it, and a reader handed one of those should not be
    /// told it is not an EPUB. Nothing else about reading it differs: the
    /// folder answers the same questions the archive does.
    static func read(folder: URL) throws -> Imported {
        let manager = FileManager.default
        guard let walk = manager.enumerator(at: folder, includingPropertiesForKeys: nil)
        else { throw Failure.notAnArchive }
        var names: [String] = []
        let root = folder.standardizedFileURL.path
        for case let url as URL in walk {
            let path = url.standardizedFileURL.path
            guard path.hasPrefix(root) else { continue }
            names.append(String(path.dropFirst(root.count).drop(while: { $0 == "/" })))
        }
        guard names.contains("META-INF/container.xml") else { throw Failure.notAnArchive }
        return try read(Archive(names: names) { name in
            try? Data(contentsOf: folder.appendingPathComponent(name))
        })
    }

    private static func read(_ archive: Archive) throws -> Imported {

        guard let container = archive.text("META-INF/container.xml"),
              let opfHref = attribute("full-path", inFirst: "rootfile", of: container),
              let opf = archive.text(opfHref) else { throw Failure.noPackage }
        let opfPath = resolve(opfHref, from: "")

        let title = element("dc:title", in: opf) ?? element("title", in: opf) ?? "Imported book"
        let author = element("dc:creator", in: opf) ?? element("creator", in: opf) ?? ""
        let language = (element("dc:language", in: opf) ?? "en").lowercased()

        // The manifest names every file; the spine puts them in order.
        var hrefByID: [String: String] = [:]
        var navHref: String?
        var ncxHref: String?
        for item in tags("item", in: opf) {
            guard let id = attribute("id", in: item),
                  let href = attribute("href", in: item) else { continue }
            hrefByID[id] = href
            if (attribute("properties", in: item) ?? "").contains("nav") { navHref = href }
            if attribute("media-type", in: item) == "application/x-dtbncx+xml" { ncxHref = href }
        }
        if ncxHref == nil, let id = attribute("toc", inFirst: "spine", of: opf) {
            ncxHref = hrefByID[id]
        }
        let order = tags("itemref", in: opf).compactMap { attribute("idref", in: $0) }

        let cover = cover(from: opf, hrefByID: hrefByID, opfPath: opfPath, archive: archive)
        let marks = contents(navHref: navHref, ncxHref: ncxHref, opfPath: opfPath, archive: archive)
        let drafts = numbered(chapters(spine: order, hrefByID: hrefByID, opfPath: opfPath,
                                       archive: archive, contents: marks))
        guard !drafts.isEmpty else { throw Failure.empty }

        var nodes: [[String: Any]] = []
        for (index, draft) in drafts.enumerated() {
            nodes.append([
                "part": "unknown",
                "number": index + 1,
                "title": draft.title,
                "sections": [["number": 1, "roman": "", "title": "",
                              "paragraphs": draft.paragraphs]],
            ])
        }

        let corpus: [String: Any] = [
            "edition": title,
            "source": "imported EPUB",
            "license": "supplied by the reader",
            "chapters": nodes,
        ]
        return Imported(title: title, author: author,
                        language: language.hasPrefix("de") ? "de" : "en-us",
                        corpus: try JSONSerialization.data(withJSONObject: corpus),
                        cover: cover)
    }

    // MARK: - The archive

    private struct Archive {
        /// Every file in it, and how to get one.
        let names: [String]
        let fetch: (String) -> Data?

        /// A name as the archive spells it, which is not always how the
        /// package spells it: one may be percent-encoded and the other not.
        func bytes(_ name: String) -> Data? {
            var tried = [name]
            if let decoded = name.removingPercentEncoding { tried.append(decoded) }
            if let encoded = name.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) {
                tried.append(encoded)
            }
            for candidate in tried where names.contains(candidate) {
                if let found = fetch(candidate) { return found }
            }
            return nil
        }

        /// Most books are UTF-8. The ones that are not are almost always
        /// Latin-1, and a book that will not decode is worse than one with a
        /// wrong accent in it.
        func text(_ name: String) -> String? {
            guard let raw = bytes(name) else { return nil }
            return String(data: raw, encoding: .utf8) ?? String(data: raw, encoding: .isoLatin1)
        }
    }

    // MARK: - The cover

    /// The cover, said two ways. EPUB 3 marks the manifest item itself —
    /// `properties="cover-image"`; EPUB 2 has no such property and points at
    /// the item from the metadata instead, `<meta name="cover" content="id">`.
    /// Both are common in the wild, so both are read, and a file called
    /// cover.* is the last resort for the books that declare nothing at all.
    private static func cover(from opf: String, hrefByID: [String: String],
                              opfPath: String, archive: Archive) -> Data? {
        var href: String?
        for item in tags("item", in: opf)
        where (attribute("properties", in: item) ?? "").contains("cover-image") {
            href = attribute("href", in: item)
        }
        if href == nil {
            for meta in tags("meta", in: opf) where attribute("name", in: meta) == "cover" {
                if let id = attribute("content", in: meta) { href = hrefByID[id] }
            }
        }
        if let href, let found = archive.bytes(resolve(href, from: opfPath)) { return found }
        return archive.names.first { path in
            let name = (path as NSString).lastPathComponent.lowercased()
            return name.hasPrefix("cover")
                && ["jpg", "jpeg", "png"].contains((name as NSString).pathExtension)
        }
        .flatMap { archive.bytes($0) }
    }

    // MARK: - The table of contents

    /// One place a chapter begins: a file, somewhere inside it, and its name.
    private struct Mark {
        let path: String
        let fragment: String?
        let title: String
    }

    private static func contents(navHref: String?, ncxHref: String?,
                                 opfPath: String, archive: Archive) -> [Mark] {
        if let navHref {
            let path = resolve(navHref, from: opfPath)
            if let document = archive.text(path) {
                let found = navMarks(in: document, at: path)
                if !found.isEmpty { return found }
            }
        }
        if let ncxHref {
            let path = resolve(ncxHref, from: opfPath)
            if let document = archive.text(path) {
                return ncxMarks(in: document, at: path)
            }
        }
        return []
    }

    /// EPUB 3: a `<nav epub:type="toc">` of ordinary links.
    private static func navMarks(in document: String, at path: String) -> [Mark] {
        let navs = elements("nav", in: document)
        let scope = navs.first { $0.attributes.lowercased().contains("toc") }?.content
            ?? navs.first?.content
            ?? document
        return elements("a", in: scope).compactMap { link in
            guard let href = attribute("href", in: link.attributes) else { return nil }
            let name = tagless(link.content)
            guard !name.isEmpty else { return nil }
            return Mark(path: resolve(href, from: path),
                        fragment: fragment(of: href), title: name)
        }
    }

    /// EPUB 2: an NCX of `navPoint`s. They nest, and a non-greedy match of a
    /// nesting element ends at the wrong place — so the labels and the links
    /// are read as two flat lists and each link is given the label that
    /// stands nearest above it, which is its own.
    private static func ncxMarks(in document: String, at path: String) -> [Mark] {
        let labels = elements("text", in: document)
            .map { (at: $0.at, title: tagless($0.content)) }
        return tagMatches("content", in: document).compactMap { link in
            guard let href = attribute("src", in: link.tag), !href.isEmpty else { return nil }
            let name = labels.last { $0.at < link.at }?.title ?? ""
            guard !name.isEmpty else { return nil }
            return Mark(path: resolve(href, from: path),
                        fragment: fragment(of: href), title: name)
        }
    }

    // MARK: - Cutting the spine into chapters

    private struct Draft {
        var title: String
        var paragraphs: [String]
    }

    private static func chapters(spine: [String], hrefByID: [String: String],
                                 opfPath: String, archive: Archive,
                                 contents: [Mark]) -> [Draft] {
        // Read the spine once. Everything below is a question about the same
        // files, and an OCR of a Bible has eighteen hundred of them.
        struct Document {
            let path: String
            let name: String
            let body: String
            let blocks: [Block]
        }
        var documents: [Document] = []
        for idref in spine {
            guard let href = hrefByID[idref] else { continue }
            let path = resolve(href, from: opfPath)
            guard let raw = archive.text(path) else { continue }
            let body = readable(raw)
            let blocks = blocks(in: body)
            guard !blocks.isEmpty else { continue }
            documents.append(Document(path: path,
                                      name: element("title", in: raw) ?? "",
                                      body: body, blocks: blocks))
        }
        guard !documents.isEmpty else { return [] }

        var marksByPath: [String: [Mark]] = [:]
        for mark in contents { marksByPath[mark.path, default: []].append(mark) }
        let named = documents.filter { marksByPath[$0.path] != nil }.count

        // A book whose contents name nothing is cut by size instead.
        if named < 3 && documents.count >= 8 {
            return runOn(documents.map { ($0.name, $0.blocks) })
        }

        var drafts: [Draft] = []
        for document in documents {
            var cuts = (marksByPath[document.path] ?? []).map { mark in
                (at: mark.fragment.flatMap { anchor($0, in: document.body) } ?? 0,
                 title: mark.title)
            }
            // A file the contents never mention, before any chapter has been
            // opened, is front matter and gets its own.
            if cuts.isEmpty, drafts.isEmpty { cuts = [(at: 0, title: document.name)] }
            cuts.sort { $0.at < $1.at }

            var next = 0
            var first = true
            for block in document.blocks {
                while next < cuts.count, block.at >= cuts[next].at {
                    drafts.append(Draft(title: cuts[next].title, paragraphs: []))
                    next += 1
                }
                if drafts.isEmpty { drafts.append(Draft(title: "", paragraphs: [])) }
                put(block, into: &drafts[drafts.count - 1], joining: first)
                first = false
            }
        }
        return settled(drafts)
    }

    /// A heading into a chapter that has no paragraphs yet is the chapter's
    /// name; a heading that only repeats the name it was already given is
    /// dropped rather than read out a second time.
    private static func put(_ block: Block, into draft: inout Draft, joining: Bool) {
        if block.heading {
            if draft.title.isEmpty, draft.paragraphs.isEmpty {
                draft.title = block.text
                return
            }
            if draft.paragraphs.isEmpty, same(block.text, draft.title) { return }
        }
        add(block.text, to: &draft.paragraphs, joining: joining)
    }

    private static func same(_ left: String, _ right: String) -> Bool {
        func bare(_ text: String) -> String {
            text.lowercased().filter { $0.isLetter || $0.isNumber }
        }
        return bare(left) == bare(right)
    }

    /// Chapters that came out with nothing in them.
    ///
    /// A nested table of contents names the same chapter twice — "Chapter
    /// One." standing over "The Burnt Prairie." — and read flat that is two
    /// chapters, the first of them empty. The empty one is not dropped: its
    /// name is given to the chapter it was standing over, which is the
    /// chapter it was naming.
    private static func settled(_ drafts: [Draft]) -> [Draft] {
        var out: [Draft] = []
        var carried: [String] = []
        // Two names over one chapter is a nested contents naming it twice. A
        // dozen is a whole section whose text was all footnotes and has been
        // taken out: those names belong to nothing that is left, and none of
        // them belongs to whatever chapter happens to come next.
        var orphaned = false
        for draft in drafts {
            guard !draft.paragraphs.isEmpty else {
                if !draft.title.isEmpty { carried.append(draft.title) }
                if carried.count > 2 { carried = []; orphaned = true }
                continue
            }
            var kept = draft
            if !carried.isEmpty, !orphaned {
                let names = carried + (kept.title.isEmpty ? [] : [kept.title])
                let joined = names.joined(separator: " ")
                kept.title = joined.count <= 120 ? joined : kept.title
            }
            carried = []
            orphaned = false
            out.append(kept)
        }
        return out
    }

    /// A book that declares no structure at all.
    ///
    /// An OCR of a printed book is often one file per printed page and a
    /// contents naming none of them: cut at the files and every chapter opens
    /// in the middle of a sentence, which is what it did. What the printer set
    /// is still in there, though — character recognition reads the heading at
    /// the top of a page as part of the page's text — so the book is cut where
    /// it says it is cut, and only failing that by size.
    private static func runOn(_ documents: [(name: String, blocks: [Block])]) -> [Draft] {
        if let stem = runningHead(of: documents) {
            return parted(documents, by: stem)
        }
        return sized(documents)
    }

    /// Cut where the printed book says a new part of it begins.
    ///
    /// A scan carries the heading the printer set — "Lamsa OT - Genesis",
    /// "Lamsa Translation - Matthew Chapter 7" — in the middle of the running
    /// text, wherever on the page it stood. Each one opens a division, and the
    /// text before it on that page still belongs to the division before: a
    /// book of the Bible does not wait for a new page to start.
    ///
    /// Divisions whose names differ only in a trailing number are numbered
    /// parts of one thing and are put back together, so a Bible comes out as
    /// its sixty-six books and not as its eleven hundred chapters.
    private static func parted(_ documents: [(name: String, blocks: [Block])],
                               by stem: String) -> [Draft] {
        var drafts: [Draft] = []

        func open(_ title: String) {
            drafts.append(Draft(title: title, paragraphs: []))
        }
        func write(_ text: Substring, joining: Bool, fallback: String) {
            let line = text.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !line.isEmpty else { return }
            if drafts.isEmpty { open(fallback) }
            add(line, to: &drafts[drafts.count - 1].paragraphs, joining: joining)
        }

        for document in documents {
            // The first paragraph of a file carries on the last paragraph of
            // the file before it: a printed page breaks mid-sentence, and the
            // two halves are one sentence.
            var joining = true
            for block in document.blocks {
                var rest = block.text[...]
                while let head = heading(in: rest, stem: stem) {
                    write(rest[..<head.start], joining: joining, fallback: document.name)
                    open(head.title)
                    rest = rest[head.end...]
                    joining = false
                }
                write(rest, joining: joining, fallback: document.name)
                joining = false
            }
        }
        return renamed(gathered(settled(drafts)))
    }

    /// Numbered parts of one thing, back together.
    ///
    /// "Matthew Chapter 1" through "Matthew Chapter 28" are one book of the
    /// Bible printed in chapters, not twenty-eight books. Two divisions in a
    /// row whose names are the same once a trailing number is taken off are
    /// the same division, and the number goes with it.
    private static func gathered(_ drafts: [Draft]) -> [Draft] {
        func stemOf(_ title: String) -> String {
            var words = title.split(separator: " ").map(String.init)
            // "… Chapter 7" — the number and the word that introduces it.
            while let last = words.last {
                if last.allSatisfy({ $0.isNumber || $0 == "." || $0 == ":" }) {
                    words.removeLast()
                    continue
                }
                if words.count > 1,
                   ["chapter", "kapitel", "part", "teil", "book", "psalm", "no", "no."]
                    .contains(last.lowercased()) {
                    words.removeLast()
                    continue
                }
                break
            }
            return words.joined(separator: " ")
        }

        var out: [Draft] = []
        var stems: [String] = []
        for draft in drafts {
            let stem = stemOf(draft.title)
            if !stem.isEmpty, stems.last == stem {
                out[out.count - 1].paragraphs.append(contentsOf: draft.paragraphs)
                continue
            }
            out.append(Draft(title: stem.isEmpty ? draft.title : stem,
                             paragraphs: draft.paragraphs))
            stems.append(stem)
        }
        return out
    }

    /// The series label off the front of every name.
    ///
    /// Every chapter of the scan is called "Lamsa OT - Genesis", "Lamsa OT -
    /// Exodus": the first words are the edition, printed on every page, and
    /// the chapter's name is what follows them. A leading word that opens many
    /// of the names is not part of any of them.
    private static func renamed(_ drafts: [Draft]) -> [Draft] {
        guard drafts.count >= 6 else { return drafts }
        var words = drafts.map { $0.title.split(separator: " ").map(String.init) }

        // Strip one leading word at a time for as long as a fair share of the
        // names begin with the same one — a fifth of them is a label, not a
        // coincidence — and never the last word of a name, so every chapter
        // keeps something of its own. A scan prints two labels as often as
        // one: "Lamsa OT -" over the Old Testament and "Lamsa Translation -"
        // over the New, so neither of them is a majority of the book.
        let carriers = ["the", "a", "an", "der", "die", "das", "ein", "eine"]
        while true {
            var counts: [String: Int] = [:]
            for name in words where name.count > 1 { counts[name[0], default: 0] += 1 }
            guard let (word, count) = counts
                    .filter({ !carriers.contains($0.key.lowercased()) })
                    .max(by: { $0.value < $1.value }),
                  count >= max(3, words.count / 5) else { break }
            for index in words.indices where words[index].count > 1 && words[index][0] == word {
                words[index].removeFirst()
            }
        }

        return zip(drafts, words).map { draft, name in
            let kept = name.joined(separator: " ")
                .trimmingCharacters(in: CharacterSet(charactersIn: " -–—|,:"))
            // "1Samuel" is a name the scanner ran together.
            let spaced = kept.replacingOccurrences(of: "^([0-9])([A-Z])", with: "$1 $2",
                                                   options: .regularExpression)
            return Draft(title: spaced.isEmpty ? draft.title : spaced,
                         paragraphs: draft.paragraphs)
        }
    }

    /// A scan with no heading anywhere in it, cut by size.
    ///
    /// The last resort, and the only place a chapter break is this reader's
    /// own idea rather than the book's: the files are run together and a
    /// chapter closed once it is long enough *and* the text has come to a
    /// stop — never in the middle of a sentence.
    private static func sized(_ documents: [(name: String, blocks: [Block])]) -> [Draft] {
        /// Long enough to be a chapter, short enough to be a place.
        let enough = 20_000
        var drafts: [Draft] = []
        var length = 0
        var opening = true

        for document in documents {
            if opening {
                drafts.append(Draft(title: document.name, paragraphs: []))
                opening = false
                length = 0
            }
            var first = true
            for block in document.blocks {
                put(block, into: &drafts[drafts.count - 1], joining: first)
                length += block.text.count
                first = false
            }
            let stopped = drafts[drafts.count - 1].paragraphs.last?.last
                .map { ".!?\u{201D}\"\u{2019}".contains($0) } ?? false
            if length >= enough, stopped { opening = true }
        }
        return settled(drafts)
    }

    /// The running head a scanner left in the page.
    ///
    /// A printed book carries its own name, or the name of the part you are
    /// in, across the top of every page, and character recognition reads that
    /// line as text like any other. In a file with no contents and no headings
    /// it is the only structure there is: where it changes, a new part of the
    /// book begins.
    ///
    /// It is found by asking which capitalised word appears on many pages and
    /// never twice on one. A heading is printed once per page; a name in the
    /// story is not, and "the" is on every page several times over.
    private static func runningHead(of documents: [(name: String, blocks: [Block])]) -> String? {
        guard documents.count >= 40 else { return nil }
        let carriers = ["the", "and", "a", "an", "in", "of", "it", "he", "she", "they",
                        "but", "for", "so", "then", "when", "this", "that", "there",
                        "der", "die", "das", "und", "ein", "eine", "er", "sie", "es",
                        "page", "chapter", "kapitel", "seite"]
        var pages: [String: Int] = [:]          // files the word appears in
        var times: [String: Int] = [:]          // times in all
        for document in documents {
            var here: Set<String> = []
            for block in document.blocks {
                for word in block.text.split(separator: " ") {
                    let word = String(word)
                    guard let letter = word.first, letter.isUppercase,
                          word.count >= 3, word.contains(where: { $0.isLowercase }),
                          !carriers.contains(word.lowercased()) else { continue }
                    times[word, default: 0] += 1
                    here.insert(word)
                }
            }
            for word in here { pages[word, default: 0] += 1 }
        }

        let floor = max(6, documents.count / 100)
        let ceiling = documents.count * 2 / 5
        var best: (word: String, pages: Int)?
        for (word, count) in pages {
            guard count >= floor, count <= ceiling else { continue }
            // Once per page it appears on, give or take: that is a heading.
            // Twice and more is a word the book is using.
            guard times[word, default: 0] <= count * 11 / 10 else { continue }
            if count > (best?.pages ?? 0) { best = (word, count) }
        }
        return best?.word
    }

    /// The heading standing in this stretch of text, if one does: where it
    /// starts, where the book's own text picks up again, and what it says.
    private static func heading(in text: Substring,
                                stem: String) -> (start: Substring.Index,
                                                  end: Substring.Index,
                                                  title: String)? {
        var from = text.startIndex
        while let found = text.range(of: stem, range: from..<text.endIndex) {
            from = found.upperBound
            // A word of its own, not the inside of a longer one.
            let before = found.lowerBound == text.startIndex
                ? " " : text[text.index(before: found.lowerBound)]
            let after = found.upperBound == text.endIndex
                ? " " : text[found.upperBound]
            guard before == " " || before == "\n", after == " " else { continue }

            var words: [String] = []
            var cursor = found.lowerBound
            var end = found.lowerBound
            while cursor < text.endIndex, words.count < 8 {
                while cursor < text.endIndex, text[cursor] == " " { cursor = text.index(after: cursor) }
                guard cursor < text.endIndex else { break }
                var stop = cursor
                while stop < text.endIndex, text[stop] != " " { stop = text.index(after: stop) }
                let word = String(text[cursor..<stop])
                guard let letter = word.first else { break }
                // The text the head stands over begins at a quotation mark, at
                // a verse number, or at the small-caps opening word a Bible
                // sets.
                if letter == "\"" || letter == "\u{201C}" { break }
                // A number standing on its own ends the head: it is the
                // first verse. "1Samuel" is a name the scanner ran together,
                // and a name is part of the head.
                if letter.isNumber, word.allSatisfy({ !$0.isLetter }) {
                    // A head may end in a number — "Matthew Chapter 7".
                    if words.count >= 2, words.last?.first?.isUppercase == true,
                       word.count <= 3 {
                        words.append(word)
                        end = stop
                    }
                    break
                }
                if word.count >= 3, word.allSatisfy({ !$0.isLowercase }) { break }
                words.append(word)
                end = stop
                cursor = stop
            }
            let title = words.joined(separator: " ")
                .trimmingCharacters(in: CharacterSet(charactersIn: " -|,"))
            guard title.count > stem.count else { continue }
            return (found.lowerBound, end, title)
        }
        return nil
    }

    // MARK: - Verse numbers an OCR left lying in the text

    /// A printed Bible raises its verse numbers. A page put through character
    /// recognition hands them over as ordinary digits standing between the
    /// sentences, and the voice reads them out: "satisfied. Fifteen. And when
    /// she was risen up".
    ///
    /// One of them cannot be told from any other number by looking at it —
    /// "in 1945 The war" is the same shape — so the book is asked instead of
    /// the number. A text where this happens every few hundred characters all
    /// the way through is numbered by verse; a book where it happens twice is
    /// a book with two dates in it, and is left alone.
    private static let versePattern =
        "(^|[\\s\"\u{201C}\u{2018}])([0-9]{1,3})\\s+(?=[A-Z\u{201C}\"])"

    private static func numbered(_ drafts: [Draft]) -> [Draft] {
        var characters = 0
        var hits = 0
        for draft in drafts {
            for line in draft.paragraphs {
                characters += line.count
                hits += count(versePattern, in: line)
            }
        }
        // Better than one in a thousand characters, over a book's worth of
        // them. A novel runs at a hundredth of that.
        guard characters > 20_000, Double(hits) > Double(characters) * 0.0012 else { return drafts }
        return drafts.map { draft in
            Draft(title: draft.title, paragraphs: draft.paragraphs.map(raiseVerses))
        }
    }

    private static func raiseVerses(in line: String) -> String {
        guard let regex = try? NSRegularExpression(pattern: versePattern) else { return line }
        let ns = NSMutableString(string: line)
        let all = regex.matches(in: line, range: NSRange(location: 0, length: ns.length))
        for match in all.reversed() where match.numberOfRanges > 2 {
            let lead = ns.substring(with: match.range(at: 1))
            let mark = raised(ns.substring(with: match.range(at: 2)))
            guard !mark.isEmpty else { continue }
            ns.replaceCharacters(in: match.range, with: lead + mark + " ")
        }
        return ns as String
    }

    private static func count(_ pattern: String, in text: String) -> Int {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return 0 }
        return regex.numberOfMatches(in: text,
                                     range: NSRange(location: 0, length: (text as NSString).length))
    }

    /// Put a line at the end of a chapter.
    ///
    /// `joining` is set for the first line out of a new file, and only there:
    /// a packager cutting a book into files of a size cuts paragraphs in half,
    /// and the halves have to be put back together. Two paragraphs *within*
    /// one file were written as two and are left as two, however they read.
    private static func add(_ line: String, to paragraphs: inout [String], joining: Bool) {
        guard joining, let last = paragraphs.last, continues(last, with: line) else {
            paragraphs.append(line)
            return
        }
        paragraphs[paragraphs.count - 1] = last + " " + line
    }

    /// A paragraph that stops without stopping, followed by one that starts
    /// without starting.
    private static func continues(_ left: String, with right: String) -> Bool {
        guard let end = left.last, let start = right.first else { return false }
        if ".!?:;)]»”\"’".contains(end) { return false }
        if Marks.isMark(end) { return false }
        return start.isLowercase || start == "," || start == "—" || start == "–"
    }

    // MARK: - One file, read

    private struct Block {
        let text: String
        /// Where it stands in the file, so a chapter can begin in the middle
        /// of one.
        let at: Int
        let heading: Bool
    }

    /// The body, with everything that is not to be read blanked out.
    ///
    /// Blanked rather than deleted: the contents point into this file by
    /// character position, so taking anything out would move every chapter
    /// boundary after it. Spaces of the same length leave the file the length
    /// it was.
    private static func readable(_ document: String) -> String {
        var body = elements("body", in: document).first?.content ?? document
        for pattern in [
            "<!--.*?-->",
            "<(script|style|head)\\b[^>]*>.*?</\\1\\s*>",
            // A note is a note however the book says so.
            "<(aside|div|section|ol|ul|p)\\b[^>]*epub:type\\s*=\\s*[\"'][^\"']*(?:footnote|endnote|rearnote|note)[^\"']*[\"'][^>]*>.*?</\\1\\s*>",
            "<(aside|div|section|ol|ul|p|table)\\b[^>]*class\\s*=\\s*[\"'][^\"']*(?:footnote|endnote|rearnote|fnote|notes)[^\"']*[\"'][^>]*>.*?</\\1\\s*>",
        ] {
            body = blank(pattern, in: body)
        }
        return body
    }

    /// A paragraph per block element. `<li>` counts: a book set as a list is
    /// still a book.
    private static func blocks(in body: String) -> [Block] {
        var found = matched("<(p|h[1-6]|li)\\b[^>]*>(.*?)</\\1\\s*>", in: body)
        // A file set entirely in `<div>`s has no paragraphs to find, and is
        // commoner than it should be.
        if found.isEmpty {
            found = matched("<(div)\\b[^>]*>([^<]{2,}?)</\\1\\s*>", in: body)
        }

        // `<li><p>…` matches twice. The inner one is the paragraph.
        let spans = found.map { $0.range }
        var blocks: [Block] = []
        for (index, match) in found.enumerated() {
            let holdsAnother = spans.enumerated().contains { other, span in
                other != index
                    && span.location > match.range.location
                    && span.location + span.length <= match.range.location + match.range.length
            }
            if holdsAnother { continue }
            let line = plain(match.content)
            guard line.count > 1 else { continue }
            blocks.append(Block(text: line, at: match.range.location,
                                heading: match.name.lowercased().hasPrefix("h")))
        }
        return blocks
    }

    /// Where an `id` stands in the file.
    private static func anchor(_ fragment: String, in body: String) -> Int? {
        let wanted = NSRegularExpression.escapedPattern(for: fragment)
        let pattern = "<[^>]*\\b(?:id|name)\\s*=\\s*[\"']\(wanted)[\"'][^>]*>"
        guard let regex = try? NSRegularExpression(pattern: pattern, options: .caseInsensitive),
              let match = regex.firstMatch(in: body, range: NSRange(location: 0, length: (body as NSString).length))
        else { return nil }
        return match.range.location
    }

    // MARK: - Markup, read rather than parsed

    /// What a run of markup says, with its marks raised.
    ///
    /// A footnote's number, a verse number and a reference to one are not
    /// words. The voice has nothing to say for them and a reader looks for
    /// them, so they are kept as the raised numerals they are printed as —
    /// and `Marks` takes them back out again on the way to the synthesiser.
    /// Everything else inside a link is ordinary text and stays where it is.
    private static func plain(_ markup: String) -> String {
        var text = markup
        for pattern in [
            "<sup\\b[^>]*>(.*?)</sup\\s*>",
            "<a\\b[^>]*epub:type\\s*=\\s*[\"'][^\"']*noteref[^\"']*[\"'][^>]*>(.*?)</a\\s*>",
            "<a\\b[^>]*class\\s*=\\s*[\"'][^\"']*(?:noteref|footnote|fnref|fn)[^\"']*[\"'][^>]*>(.*?)</a\\s*>",
            "<span\\b[^>]*class\\s*=\\s*[\"'][^\"']*(?:verse|versenum|vnum|chapternum|noteref|footnote)[^\"']*[\"'][^>]*>(.*?)</span\\s*>",
            // A link into the same book whose whole text is a number is a
            // note marker that forgot to say it was one.
            "<a\\b[^>]*href\\s*=\\s*[\"']#[^\"']*[\"'][^>]*>\\s*([\\[(]?[0-9]{1,4}[\\])]?)\\s*</a\\s*>",
        ] {
            text = rewrite(pattern, in: text) { raised($0) }
        }
        text = rewrite("<sub\\b[^>]*>(.*?)</sub\\s*>", in: text) { lowered($0) }
        // A link that is only an arrow is the way back from a note.
        text = rewrite("<a\\b[^>]*>\\s*([^A-Za-z0-9<>\\s])\\s*</a\\s*>", in: text) { _ in "" }
        return tagless(text)
    }

    /// Markup with the tags taken out and the entities put back.
    private static func tagless(_ markup: String) -> String {
        var text = markup.replacingOccurrences(of: "<[^>]*>", with: " ", options: .regularExpression)
        for (entity, character) in [("&nbsp;", " "), ("&amp;", "&"), ("&lt;", "<"),
                                    ("&gt;", ">"), ("&quot;", "\""), ("&apos;", "'"),
                                    ("&#39;", "'"), ("&rsquo;", "’"), ("&lsquo;", "‘"),
                                    ("&ldquo;", "“"), ("&rdquo;", "”"), ("&mdash;", "—"),
                                    ("&ndash;", "–"), ("&hellip;", "…")] {
            text = text.replacingOccurrences(of: entity, with: character)
        }
        // A numbered entity used to be deleted, which took the apostrophes out
        // of half the books in the world. They are characters; they are read.
        text = rewrite("&#([0-9]{1,7});", in: text) { body in
            Int(body).flatMap(Unicode.Scalar.init).map { String(Character($0)) } ?? ""
        }
        text = rewrite("&#[xX]([0-9A-Fa-f]{1,6});", in: text) { body in
            UInt32(body, radix: 16).flatMap(Unicode.Scalar.init).map { String(Character($0)) } ?? ""
        }
        // A mark belongs to the word in front of it, not to the space behind.
        text = text.replacingOccurrences(of: "\\s+([\(Marks.characters)])",
                                         with: "$1", options: .regularExpression)
        return text.split(whereSeparator: \.isWhitespace).joined(separator: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func raised(_ inner: String) -> String { lift(inner, through: Marks.raised) }
    private static func lowered(_ inner: String) -> String { lift(inner, through: Marks.lowered) }

    /// A marker, if what is in there can be one. A `<sup>` holding a sentence
    /// is a note in the text rather than a marker for one, and goes.
    private static func lift(_ inner: String, through table: [Character: Character]) -> String {
        let bare = tagless(inner).trimmingCharacters(in: CharacterSet(charactersIn: " .,:;[]()"))
        guard !bare.isEmpty, bare.count <= 6 else { return "" }
        var out = ""
        for character in bare.lowercased() {
            guard let lifted = table[character] else { return "" }
            out.append(lifted)
        }
        return out
    }

    // MARK: - Regular expressions, which is all the parsing there is

    private struct Match {
        let name: String
        let attributes: String
        let content: String
        let range: NSRange
        var at: Int { range.location }
    }

    private static func matched(_ pattern: String, in xml: String) -> [Match] {
        guard let regex = try? NSRegularExpression(
            pattern: pattern, options: [.dotMatchesLineSeparators, .caseInsensitive])
        else { return [] }
        let ns = xml as NSString
        return regex.matches(in: xml, range: NSRange(location: 0, length: ns.length)).map {
            Match(name: ns.substring(with: $0.range(at: 1)),
                  attributes: "",
                  content: ns.substring(with: $0.range(at: 2)),
                  range: $0.range)
        }
    }

    /// Every `<name …>…</name>` in the order it stands, with what was on its
    /// opening tag and where it was.
    private static func elements(_ name: String, in xml: String) -> [Match] {
        guard let regex = try? NSRegularExpression(
            pattern: "<\(name)\\b([^>]*)>(.*?)</\(name)\\s*>",
            options: [.dotMatchesLineSeparators, .caseInsensitive])
        else { return [] }
        let ns = xml as NSString
        return regex.matches(in: xml, range: NSRange(location: 0, length: ns.length)).map {
            Match(name: name,
                  attributes: ns.substring(with: $0.range(at: 1)),
                  content: ns.substring(with: $0.range(at: 2)),
                  range: $0.range)
        }
    }

    /// Opening tags only, for the elements that carry everything on the tag.
    private static func tagMatches(_ name: String, in xml: String) -> [(tag: String, at: Int)] {
        guard let regex = try? NSRegularExpression(pattern: "<\(name)\\b[^>]*/?>",
                                                   options: .caseInsensitive)
        else { return [] }
        let ns = xml as NSString
        return regex.matches(in: xml, range: NSRange(location: 0, length: ns.length))
            .map { (tag: ns.substring(with: $0.range), at: $0.range.location) }
    }

    private static func tags(_ name: String, in xml: String, wantingContent: Bool = false) -> [String] {
        if wantingContent { return elements(name, in: xml).map(\.content) }
        return tagMatches(name, in: xml).map(\.tag)
    }

    /// Replace every match with what `transform` makes of its first group,
    /// back to front so the matches that are still to come keep their places.
    private static func rewrite(_ pattern: String, in text: String,
                                _ transform: (String) -> String) -> String {
        guard let regex = try? NSRegularExpression(
            pattern: pattern, options: [.dotMatchesLineSeparators, .caseInsensitive])
        else { return text }
        let ns = NSMutableString(string: text)
        let all = regex.matches(in: text, range: NSRange(location: 0, length: ns.length))
        for match in all.reversed() where match.numberOfRanges > 1 {
            guard match.range(at: 1).location != NSNotFound else { continue }
            let inner = ns.substring(with: match.range(at: 1))
            ns.replaceCharacters(in: match.range, with: transform(inner))
        }
        return ns as String
    }

    /// The same string with a run blanked out and its length kept, so nothing
    /// that points into it by position has to be told.
    private static func blank(_ pattern: String, in xml: String) -> String {
        guard let regex = try? NSRegularExpression(
            pattern: pattern, options: [.dotMatchesLineSeparators, .caseInsensitive])
        else { return xml }
        let ns = NSMutableString(string: xml)
        let all = regex.matches(in: xml, range: NSRange(location: 0, length: ns.length))
        for match in all.reversed() {
            ns.replaceCharacters(in: match.range,
                                 with: String(repeating: " ", count: match.range.length))
        }
        return ns as String
    }

    private static func attribute(_ name: String, in tag: String) -> String? {
        guard let regex = try? NSRegularExpression(
            pattern: "\\b\(name)\\s*=\\s*[\"']([^\"']*)[\"']", options: .caseInsensitive),
              let match = regex.firstMatch(in: tag, range: NSRange(tag.startIndex..., in: tag)),
              let range = Range(match.range(at: 1), in: tag) else { return nil }
        return String(tag[range])
    }

    private static func attribute(_ name: String, inFirst tag: String, of xml: String) -> String? {
        tags(tag, in: xml).compactMap { attribute(name, in: $0) }.first
    }

    private static func element(_ name: String, in xml: String) -> String? {
        elements(name, in: xml).map { tagless($0.content) }.first { !$0.isEmpty }
    }

    // MARK: - Paths

    /// Where `href` lands, written as the archive writes it. Relative to the
    /// folder the document naming it sits in, which is not the root.
    private static func resolve(_ href: String, from document: String) -> String {
        let path = href.split(separator: "#", maxSplits: 1).first.map(String.init) ?? href
        var parts = (document as NSString).deletingLastPathComponent
            .split(separator: "/").map(String.init)
        for piece in path.split(separator: "/") {
            switch piece {
            case ".":  continue
            case "..": if !parts.isEmpty { parts.removeLast() }
            default:   parts.append(String(piece))
            }
        }
        let joined = parts.joined(separator: "/")
        return joined.removingPercentEncoding ?? joined
    }

    private static func fragment(of href: String) -> String? {
        guard let hash = href.firstIndex(of: "#") else { return nil }
        let tail = String(href[href.index(after: hash)...])
        return tail.isEmpty ? nil : tail
    }
}
