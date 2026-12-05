import UIKit

/// Breaks a chapter into pages that actually fit the screen.
///
/// The reader does not scroll: a page holds exactly as much as the viewport can
/// show, so "page 3 of 11" is a real count, not a guess. TextKit does the
/// measuring — the same engine that will draw the text — by laying the chapter
/// out into page-sized containers one after another.
///
/// Pagination is per chapter and cached, because the page counter in the
/// footer is per chapter and because one chapter lays out in a few
/// milliseconds, while the whole book would take many seconds.
@MainActor
final class ChapterPaginator {

    struct Page: Identifiable, Equatable {
        /// Index within its chapter.
        let id: Int
        let chapterID: Int
        let text: NSAttributedString
        let sentenceIDs: [Int]
        /// How much of the first sentence ran out on the page before this one.
        ///
        /// A sentence longer than the rest of a page continues on the next one,
        /// so this page starts mid-sentence. Word offsets count from the start
        /// of the whole sentence; this is what to subtract to land in the text
        /// that is actually here, and the threshold at which a word belongs to
        /// this page rather than the one before.
        let firstSentenceOffset: Int

        var firstSentenceID: Int { sentenceIDs.first ?? 0 }
        var lastSentenceID: Int { sentenceIDs.last ?? firstSentenceID }

        /// The offset into `sentenceID` at which this page begins — zero for
        /// every sentence that starts here, which is all of them but the first.
        func offset(ofSentence sentenceID: Int) -> Int {
            sentenceIDs.first == sentenceID ? firstSentenceOffset : 0
        }

        static func == (a: Page, b: Page) -> Bool {
            a.id == b.id && a.chapterID == b.chapterID && a.sentenceIDs == b.sentenceIDs
                && a.firstSentenceOffset == b.firstSentenceOffset
        }
    }

    private struct Key: Hashable {
        let chapterID: Int
        let width: Int
        let height: Int
        let fontSize: Int
    }

    private var cache: [Key: [Page]] = [:]

    func pages(forChapter chapterID: Int,
               in book: ACIMBook,
               size: CGSize,
               fontSize: CGFloat) -> [Page] {
        guard size.width > 1, size.height > 1 else { return [] }
        let key = Key(chapterID: chapterID,
                      width: Int(size.width.rounded()),
                      height: Int(size.height.rounded()),
                      fontSize: Int(fontSize.rounded()))
        if let cached = cache[key] { return cached }

        let built = layOut(chapterID: chapterID, book: book, size: size, fontSize: fontSize)
        cache[key] = built
        // Geometry rarely changes; keep the cache from growing without bound.
        if cache.count > 24, let oldest = cache.keys.first(where: { $0 != key }) {
            cache.removeValue(forKey: oldest)
        }
        return built
    }

    /// Which page of its chapter a sentence sits on.
    func pageIndex(ofSentence sentenceID: Int, in pages: [Page]) -> Int {
        for page in pages where sentenceID <= page.lastSentenceID {
            if sentenceID >= page.firstSentenceID { return page.id }
            return page.id            // the sentence fell in a gap; use the next page
        }
        return max(0, pages.count - 1)
    }

    /// Which page a *word* sits on.
    ///
    /// A long sentence spans a page break, and the page has to turn the moment
    /// the voice reaches a word that is on the next one — not when the next
    /// sentence starts, which can be most of a page later. Among the pages this
    /// sentence runs across, that is the last one whose text begins at or
    /// before the word.
    func pageIndex(ofSentence sentenceID: Int, wordOffset: Int, in pages: [Page]) -> Int {
        var landed: Int?
        for page in pages where page.sentenceIDs.contains(sentenceID) {
            guard wordOffset >= page.offset(ofSentence: sentenceID) else { break }
            landed = page.id
        }
        return landed ?? pageIndex(ofSentence: sentenceID, in: pages)
    }

    // MARK: - Building

    private func layOut(chapterID: Int,
                        book: ACIMBook,
                        size: CGSize,
                        fontSize: CGFloat) -> [Page] {
        guard let chapter = book.chapter(withID: chapterID) else { return [] }

        let full = NSMutableAttributedString()
        let style = NSMutableParagraphStyle()
        style.lineSpacing = (fontSize * 0.46).rounded()
        style.paragraphSpacing = (fontSize * 0.95).rounded()
        style.alignment = .natural
        style.hyphenationFactor = 0
        let body = RamsFont.regular(fontSize)

        // Where a section begins, so the page can name it. A section with
        // neither number nor title — a workbook lesson's single unnamed one —
        // gets no heading: there is nothing to say.
        var headings: [Int: Section] = [:]
        for section in book.sections(ofChapter: chapterID)
        where !(section.roman.isEmpty && section.title.isEmpty) {
            headings[section.firstSentenceID] = section
        }

        let eyebrowStyle = NSMutableParagraphStyle()
        eyebrowStyle.paragraphSpacingBefore = (fontSize * 1.8).rounded()
        eyebrowStyle.paragraphSpacing = (fontSize * 0.2).rounded()
        let headingStyle = NSMutableParagraphStyle()
        headingStyle.lineSpacing = (fontSize * 0.2).rounded()
        headingStyle.paragraphSpacing = (fontSize * 0.8).rounded()

        var lastParagraphID = -1
        var openingASection = false
        var sentenceStart: [Int: Int] = [:]
        for id in chapter.firstSentenceID...chapter.lastSentenceID {
            guard let sentence = book.sentence(withID: id) else { continue }

            // A heading carries no sentence id on purpose. A tap on it must not
            // select a sentence, and the word marker counts from the start of
            // its own sentence's run — anything else in that run would shift
            // every word of it.
            if let section = headings[id] {
                if full.length > 0 {
                    full.append(NSAttributedString(string: "\n",
                                                   attributes: [.font: body, .paragraphStyle: style]))
                }
                if !section.roman.isEmpty {
                    full.append(NSAttributedString(string: section.roman + "\n", attributes: [
                        .font: RamsFont.medium(10),
                        .kern: 1.4,
                        .paragraphStyle: eyebrowStyle
                    ]))
                }
                if !section.title.isEmpty {
                    full.append(NSAttributedString(string: section.title + "\n", attributes: [
                        .font: RamsFont.medium(fontSize + 2),
                        .paragraphStyle: headingStyle,
                        .acimHeading: true
                    ]))
                }
                openingASection = true
            }

            // Separators carry no sentence id, so every sentence's run begins
            // exactly at its first character. The word marker is an offset into
            // the sentence, so a stray leading space would shift every word.
            if full.length > 0, !openingASection {
                let separator = sentence.paragraphID != lastParagraphID ? "\n" : " "
                full.append(NSAttributedString(string: separator, attributes: [
                    .font: body, .paragraphStyle: style
                ]))
            }
            lastParagraphID = sentence.paragraphID
            openingASection = false

            sentenceStart[sentence.id] = full.length
            full.append(NSAttributedString(string: sentence.text, attributes: [
                .font: body,
                .paragraphStyle: style,
                .acimSentence: sentence.id
            ]))
        }
        guard full.length > 0 else { return [] }

        // Lay the chapter into page-sized containers, one after another.
        let storage = NSTextStorage(attributedString: full)
        let manager = NSLayoutManager()
        manager.usesFontLeading = true
        storage.addLayoutManager(manager)

        var pages: [Page] = []
        var consumed = 0
        while consumed < storage.length, pages.count < 400 {
            let container = NSTextContainer(size: size)
            container.lineFragmentPadding = 0
            container.lineBreakMode = .byWordWrapping
            manager.addTextContainer(container)

            let glyphs = manager.glyphRange(for: container)
            let characters = manager.characterRange(forGlyphRange: glyphs, actualGlyphRange: nil)
            guard characters.length > 0 else { break }

            let slice = storage.attributedSubstring(from: characters)
            var ids: [Int] = []
            slice.enumerateAttribute(.acimSentence, in: NSRange(location: 0, length: slice.length)) { value, _, _ in
                if let id = value as? Int, ids.last != id { ids.append(id) }
            }

            // How far into its own sentence this page begins. Only the first
            // sentence can start before the page does, and only when the page
            // before ran out in the middle of it.
            let firstOffset = ids.first
                .flatMap { sentenceStart[$0] }
                .map { max(0, characters.location - $0) } ?? 0

            pages.append(Page(id: pages.count,
                              chapterID: chapterID,
                              text: slice,
                              sentenceIDs: ids,
                              firstSentenceOffset: firstOffset))
            consumed = NSMaxRange(characters)
        }
        return pages
    }
}
