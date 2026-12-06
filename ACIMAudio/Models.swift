import Foundation

// MARK: - Core model

/// A single sentence. The `id` is the global (book-wide) index and doubles as
/// the audio position: the audio engine always knows which sentence it speaks,
/// the reader always knows which sentence is on which page.
struct Sentence: Codable, Identifiable, Equatable, Hashable {
    let id: Int          // global index across the whole book
    let chapterID: Int
    let sectionID: Int   // global index into `ACIMBook.sections`
    let paragraphID: Int
    let text: String

    init(id: Int, chapterID: Int, sectionID: Int = 0, paragraphID: Int, text: String) {
        self.id = id
        self.chapterID = chapterID
        self.sectionID = sectionID
        self.paragraphID = paragraphID
        self.text = text
    }
}

/// A sub-chapter. In the Text these are the numbered sections printed as
/// "I. Principles of Miracles"; a Workbook lesson or a Manual section has a
/// single unnamed one. The reader cites a position the way the Course itself
/// is cited: chapter and section, as in 3.III.
struct Section: Codable, Identifiable, Equatable {
    let id: Int          // global index across the whole book
    let chapterID: Int
    let number: Int      // 1-based position within its chapter
    let roman: String    // "III", or "" when the source prints no heading
    let title: String
    let firstSentenceID: Int
    let lastSentenceID: Int  // inclusive
}

/// A paragraph bundles consecutive sentences that belong together visually.
struct Paragraph: Codable, Identifiable, Equatable {
    let id: Int
    let chapterID: Int
    let sentenceIDs: [Int]

    var firstSentenceID: Int { sentenceIDs.first ?? 0 }
}

enum BookPart: String, Codable, CaseIterable {
    case text
    case workbook
    case manual
    case unknown

    var displayName: String {
        switch self {
        case .text: return "Text"
        case .workbook: return "Workbook"
        case .manual: return "Manual"
        case .unknown: return "Book"
        }
    }
}

/// A chapter of the book (Text chapter, workbook lesson, manual section...).
struct Chapter: Codable, Identifiable, Equatable {
    let id: Int
    let part: BookPart
    let number: Int      // chapter / lesson number, 0 when untitled
    let title: String
    let firstSentenceID: Int
    let lastSentenceID: Int  // inclusive

    var range: Range<Int> { firstSentenceID..<max(firstSentenceID, lastSentenceID + 1) }
}

// MARK: - Book

/// The parsed, page-less book. Pages are derived on demand so that future
/// font-size changes never invalidate the stored model.
struct ACIMBook: Codable, Equatable {
    let sentences: [Sentence]
    let paragraphs: [Paragraph]
    let chapters: [Chapter]
    let sections: [Section]

    init(sentences: [Sentence],
         paragraphs: [Paragraph],
         chapters: [Chapter],
         sections: [Section] = []) {
        self.sentences = sentences
        self.paragraphs = paragraphs
        self.chapters = chapters
        self.sections = sections
    }

    /// A "page" is a fixed-size window over the global sentence list.
    static let sentencesPerPage = 20

    var sentenceCount: Int { sentences.count }
    var pageCount: Int { max(1, Int(ceil(Double(sentences.count) / Double(Self.sentencesPerPage)))) }

    func page(ofSentence id: Int) -> Int {
        min(max(0, id / Self.sentencesPerPage), pageCount - 1)
    }

    func sentenceIDs(onPage page: Int) -> Range<Int> {
        let start = page * Self.sentencesPerPage
        let end = min(start + Self.sentencesPerPage, sentences.count)
        return start..<max(start, end)
    }

    func sentence(withID id: Int) -> Sentence? {
        guard sentences.indices.contains(id) else { return nil }
        return sentences[id]
    }

    /// Chapter of a global sentence id (uses an index built in `indexByID`).
    func chapterID(ofSentence id: Int) -> Int? {
        sentence(withID: id)?.chapterID
    }

    func chapter(withID id: Int) -> Chapter? {
        chapters.first { $0.id == id }
    }

    func title(forSentence id: Int) -> String {
        guard let cID = chapterID(ofSentence: id), let c = chapter(withID: cID) else { return "" }
        if c.number > 0 { return "\(c.part.displayName) · \(c.title.isEmpty ? String(c.number) : c.title)" }
        return c.title
    }

    func section(withID id: Int) -> Section? {
        guard sections.indices.contains(id) else { return nil }
        return sections[id]
    }

    func sections(ofChapter chapterID: Int) -> [Section] {
        sections.filter { $0.chapterID == chapterID }
    }

    /// How the Course cites itself: chapter and section, plus how many sections
    /// that chapter has — "3.III / 3.VI". Lessons and Manual sections have no
    /// sub-headings, so they are named instead.
    func reference(forSentence id: Int) -> String {
        guard let sentence = sentence(withID: id),
              let chapter = chapter(withID: sentence.chapterID) else { return "" }

        switch chapter.part {
        case .text:
            guard let here = section(withID: sentence.sectionID), !here.roman.isEmpty,
                  let last = sections(ofChapter: chapter.id).last, !last.roman.isEmpty
            else { return chapter.title }
            return "\(chapter.number).\(here.roman) / \(chapter.number).\(last.roman)"

        case .workbook:
            return chapter.number > 0 ? "Lesson \(chapter.number)" : chapter.title

        case .manual:
            return chapter.number > 0 ? "Manual \(chapter.number)" : chapter.title

        case .unknown:
            return chapter.title
        }
    }

    /// The one line the reader shows: the Course's own citation plus the
    /// chapter's name — "3.I · The Innocent Perception", or just "Introduction"
    /// where the source prints no section.
    func heading(forSentence id: Int) -> String {
        guard let sentence = sentence(withID: id),
              let chapter = chapter(withID: sentence.chapterID) else { return "" }

        switch chapter.part {
        case .text:
            if let here = section(withID: sentence.sectionID), !here.roman.isEmpty {
                return "\(chapter.number).\(here.roman) · \(chapter.title)"
            }
            return chapter.title
        case .workbook:
            return chapter.number > 0 ? "Lesson \(chapter.number)" : chapter.title
        case .manual:
            return chapter.number > 0 ? "Manual \(chapter.number) · \(chapter.title)" : chapter.title
        case .unknown:
            return chapter.title
        }
    }

    /// Which sub-chapter of its chapter a sentence is in, and how many there
    /// are — the footer draws one mark per sub-chapter.
    func sectionPosition(forSentence id: Int) -> (index: Int, count: Int) {
        guard let sentence = sentence(withID: id) else { return (0, 1) }
        let inChapter = sections(ofChapter: sentence.chapterID)
        guard !inChapter.isEmpty else { return (0, 1) }
        let index = inChapter.firstIndex { $0.id == sentence.sectionID } ?? 0
        return (index, inChapter.count)
    }

    enum CodingKeys: String, CodingKey {
        case sentences, paragraphs, chapters, sections
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        sentences  = try container.decode([Sentence].self, forKey: .sentences)
        paragraphs = try container.decode([Paragraph].self, forKey: .paragraphs)
        chapters   = try container.decode([Chapter].self, forKey: .chapters)
        sections   = try container.decodeIfPresent([Section].self, forKey: .sections) ?? []
    }
}

/// Marks the page carries that the voice has no word for.
///
/// A footnote's number, a verse number, a reference to one: they belong on the
/// page — a reader looks for them — and nowhere in the speech. They are kept
/// in the sentence as the raised and lowered numerals they are printed as, so
/// the page and the clip are one string and a word stands in the same place in
/// both; the synthesiser is handed the sentence with them taken out.
///
/// The alternative was a second string per sentence, and then the word marker
/// would be following positions in a text nobody is looking at.
enum Marks {

    /// What a marker can be made of, once it is raised.
    static let raised: [Character: Character] = [
        "0": "\u{2070}", "1": "\u{00B9}", "2": "\u{00B2}", "3": "\u{00B3}", "4": "\u{2074}",
        "5": "\u{2075}", "6": "\u{2076}", "7": "\u{2077}", "8": "\u{2078}", "9": "\u{2079}",
        "+": "\u{207A}", "-": "\u{207B}",
        "a": "\u{1D43}", "b": "\u{1D47}", "c": "\u{1D9C}", "d": "\u{1D48}", "e": "\u{1D49}",
        "f": "\u{1DA0}", "g": "\u{1D4D}", "h": "\u{02B0}", "i": "\u{2071}", "j": "\u{02B2}",
        "k": "\u{1D4F}", "l": "\u{02E1}", "m": "\u{1D50}", "n": "\u{207F}", "o": "\u{1D52}",
        "p": "\u{1D56}", "r": "\u{02B3}", "s": "\u{02E2}", "t": "\u{1D57}", "u": "\u{1D58}",
        "v": "\u{1D5B}", "w": "\u{02B7}", "x": "\u{02E3}", "y": "\u{02B8}", "z": "\u{1DBB}",
        // The three marks that are already raised where they are printed.
        "\u{2020}": "\u{2020}", "\u{2021}": "\u{2021}", "\u{00A7}": "\u{00A7}",
    ]

    /// And the same thing the other way up.
    static let lowered: [Character: Character] = [
        "0": "\u{2080}", "1": "\u{2081}", "2": "\u{2082}", "3": "\u{2083}", "4": "\u{2084}",
        "5": "\u{2085}", "6": "\u{2086}", "7": "\u{2087}", "8": "\u{2088}", "9": "\u{2089}",
        "+": "\u{208A}", "-": "\u{208B}",
    ]

    /// Every character a mark can be. Spelled out rather than derived, because
    /// it is also a regular expression character class.
    static let characters: String =
        "\u{2070}\u{00B9}\u{00B2}\u{00B3}\u{2074}\u{2075}\u{2076}\u{2077}\u{2078}\u{2079}"
        + "\u{207A}\u{207B}\u{2071}\u{207F}"
        + "\u{1D43}\u{1D47}\u{1D9C}\u{1D48}\u{1D49}\u{1DA0}\u{1D4D}\u{02B0}\u{02B2}"
        + "\u{1D4F}\u{02E1}\u{1D50}\u{1D52}\u{1D56}\u{02B3}\u{02E2}\u{1D57}\u{1D58}"
        + "\u{1D5B}\u{02B7}\u{02E3}\u{02B8}\u{1DBB}"
        + "\u{2020}\u{2021}\u{00A7}"
        + "\u{2080}\u{2081}\u{2082}\u{2083}\u{2084}\u{2085}\u{2086}\u{2087}\u{2088}\u{2089}"
        + "\u{208A}\u{208B}"

    /// The same thing as a set, for a search over a string.
    static let characterSet = CharacterSet(charactersIn: characters)
    /// A lowered digit is not a footnote: CO\u{2082} is a thing with a name,
    /// and a voice that drops the two says carbon monoxide. Lowered marks go
    /// back to being digits for the voice; raised ones go.
    private static let plain: [Character: Character] = {
        var table: [Character: Character] = [:]
        for (flat, low) in lowered { table[low] = flat }
        return table
    }()

    static func isMark(_ scalar: Unicode.Scalar) -> Bool { characterSet.contains(scalar) }
    static func isMark(_ character: Character) -> Bool {
        character.unicodeScalars.allSatisfy(isMark)
    }

    /// Which way a mark is set, and what it is made of underneath.
    ///
    /// The marks are stored as Unicode superscripts, and no face has all of
    /// them: HelveticaNeue draws \u{00B9}\u{00B2}\u{00B3} itself and has no glyph at
    /// all for \u{2074} to \u{2079}, so iOS reaches for another font to fill
    /// those in — which is why "18" came out with the 1 and the 8 sitting at
    /// different heights. The page therefore sets the marks itself, from this.
    enum Lift { case raised, lowered }

    private static let flattened: [Character: (Character, Lift)] = {
        var table: [Character: (Character, Lift)] = [:]
        for (flat, low) in lowered { table[low] = (flat, .lowered) }
        // Raised second: a mark that is both — there is none today — reads as
        // raised, which is what a footnote is.
        for (flat, high) in raised { table[high] = (flat, .raised) }
        return table
    }()

    /// A mark taken apart: the plain character it is made of, and which way it
    /// is set. Nil for anything that is not a mark.
    static func lift(of character: Character) -> (plain: Character, lift: Lift)? {
        flattened[character]
    }

    /// A title with the book's own decoration taken off, for the voice.
    ///
    /// An ebook may rule a chapter's name off with marks of its own — "~~
    /// Chapter 5 ~~" is how *The Dispossessed* writes it. On the page that is
    /// the book's typography and it stays; read aloud it is noise, and a
    /// synthesiser handed a tilde either says something or stumbles over it.
    static func undecorated(_ title: String) -> String {
        let decoration = CharacterSet(charactersIn: "~*_=#|<>\u{2022}\u{00B7}\u{2039}\u{203A}\u{00AB}\u{00BB}\u{2500}\u{25AA}\u{25A0}\u{25C6}\u{2756}")
        let kept = String(title.unicodeScalars.map { decoration.contains($0) ? " " : Character($0) })
        return kept
            .replacingOccurrences(of: " {2,}", with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// The sentence as the voice gets it: the marks gone and the space they
    /// stood in closed up.
    static func strip(_ text: String) -> String {
        guard text.unicodeScalars.contains(where: isMark) else { return text }
        var kept = ""
        for character in text {
            if let flat = plain[character] { kept.append(flat); continue }
            if isMark(character) { continue }
            kept.append(character)
        }
        return kept
            .replacingOccurrences(of: " {2,}", with: " ", options: .regularExpression)
            .replacingOccurrences(of: " ([.,;:!?])", with: "$1", options: .regularExpression)
            .trimmingCharacters(in: .whitespaces)
    }
}

extension Sentence {
    /// What the voice says, which is not always what the page shows.
    var spoken: String {
        let said = Marks.strip(text)
        return said.isEmpty ? text : said
    }
}
