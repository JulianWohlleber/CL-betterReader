import SwiftUI
import UIKit

extension NSAttributedString.Key {
    /// Marks a section heading, which belongs to no sentence: it is never
    /// spoken, never tapped into, and is coloured as type rather than as text
    /// waiting to be read.
    static let readerHeading = NSAttributedString.Key("readerHeading")

    /// Carries the global sentence id on every glyph of that sentence, so a tap
    /// anywhere in the running text resolves to exactly one sentence — the
    /// audio position.
    static let readerSentence = NSAttributedString.Key("readerSentence")
}

/// One page, drawn once and never scrolled.
///
/// The page was measured by `ChapterPaginator` to fit this exact box, so the
/// text ends where the page ends. Colour is applied here rather than during
/// pagination, because the reading position changes many times a second while
/// the page breaks do not.
struct PageTextView: UIViewRepresentable {
    let page: ChapterPaginator.Page
    /// Exactly the box the paginator measured against, so what was measured is
    /// what gets drawn. Without this the text view falls back to its intrinsic
    /// width and the lines run off the page.
    let box: CGSize
    let currentSentenceID: Int
    let currentWordRange: NSRange?
    /// False when the voice is silent. Then this is an ebook: the page is one
    /// weight of ink, with nothing set back and nothing marked, because
    /// greying out text nobody is reading aloud only makes it harder to read.
    let isReading: Bool
    let fontSize: CGFloat
    let theme: RamsTheme
    let onTap: (Int) -> Void
    /// A tap on the page while the voice is silent. Reading, not seeking.
    let onQuietTap: () -> Void
    /// A tap near an edge: the page turns, as it would in a book.
    let onTurn: (Bool) -> Void

    func makeUIView(context: Context) -> UITextView {
        let view = UITextView()
        view.isEditable = false
        view.isScrollEnabled = false
        view.isSelectable = true
        view.backgroundColor = .clear
        view.textContainerInset = .zero
        view.textContainer.lineFragmentPadding = 0
        view.textContainer.lineBreakMode = .byWordWrapping

        let tap = UITapGestureRecognizer(target: context.coordinator,
                                         action: #selector(Coordinator.handleTap(_:)))
        tap.cancelsTouchesInView = false
        view.addGestureRecognizer(tap)

        // Hold a word to look it up. iOS carries the dictionaries — on a German
        // device the Duden Universalwörterbuch is one of them — so this works
        // offline and asks nobody for a licence. There is no public Duden API
        // to call instead.
        let hold = UILongPressGestureRecognizer(target: context.coordinator,
                                                action: #selector(Coordinator.handleHold(_:)))
        hold.minimumPressDuration = 0.45
        view.addGestureRecognizer(hold)
        context.coordinator.textView = view
        return view
    }

    func updateUIView(_ view: UITextView, context: Context) {
        let coordinator = context.coordinator
        coordinator.onTap = onTap
        coordinator.onQuietTap = onQuietTap
        coordinator.onTurn = onTurn
        coordinator.isReading = isReading
        view.textContainer.size = box

        // A page that holds only the *next* sentence must repaint too, or the
        // lead-in tone would never appear on it.
        let holdsCursor = page.sentenceIDs.contains(currentSentenceID)
            || page.sentenceIDs.contains(currentSentenceID + 1)
        let key = holdsCursor
            ? "c:\(page.chapterID):\(page.id):\(currentSentenceID):\(currentWordRange?.location ?? -1):\(currentWordRange?.length ?? 0):\(fontSize):\(theme.isDark):\(isReading)"
            : "i:\(page.chapterID):\(page.id):\(fontSize):\(theme.isDark):\(isReading)"
        guard key != coordinator.renderedKey else { return }
        coordinator.renderedKey = key
        view.attributedText = coloured()
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: UITextView, context: Context) -> CGSize? {
        CGSize(width: proposal.width ?? box.width, height: proposal.height ?? box.height)
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(onTap: onTap, onQuietTap: onQuietTap, onTurn: onTurn)
    }

    final class Coordinator: NSObject {
        var onTap: (Int) -> Void
        var onQuietTap: () -> Void
        var onTurn: (Bool) -> Void
        var isReading = false
        var renderedKey = ""
        weak var textView: UITextView?

        init(onTap: @escaping (Int) -> Void,
             onQuietTap: @escaping () -> Void,
             onTurn: @escaping (Bool) -> Void) {
            self.onTap = onTap
            self.onQuietTap = onQuietTap
            self.onTurn = onTurn
        }

        /// How much of each side turns the page. A fifth is wide enough to hit
        /// without aiming and narrow enough that the middle of the page, where
        /// the words are, still belongs to the words.
        private static let edgeShare: CGFloat = 0.2

        @objc func handleHold(_ gesture: UILongPressGestureRecognizer) {
            guard gesture.state == .began,
                  let view = textView,
                  let text = view.attributedText, text.length > 0,
                  let position = view.closestPosition(to: gesture.location(in: view)),
                  let range = view.tokenizer.rangeEnclosingPosition(position,
                                                                   with: .word,
                                                                   inDirection: .layout(.right)),
                  let word = view.text(in: range), !word.isEmpty else { return }

            let reference = UIReferenceLibraryViewController(term: word)
            var presenter: UIResponder? = view
            while let next = presenter, !(next is UIViewController) { presenter = next.next }
            (presenter as? UIViewController)?.present(reference, animated: true)
        }

        @objc func handleTap(_ gesture: UITapGestureRecognizer) {
            // The edges turn the page, reading aloud or not, the way the
            // corners of a paperback do.
            if let view = textView, view.bounds.width > 0 {
                let x = gesture.location(in: view).x
                let edge = view.bounds.width * Self.edgeShare
                if x < edge { onTurn(false); return }
                if x > view.bounds.width - edge { onTurn(true); return }
            }
            // With the voice silent this is a book, and a tap on the page is
            // not an instruction to read from there — it folds the player away
            // so there is nothing on screen but the text.
            guard isReading else { onQuietTap(); return }
            guard let view = textView,
                  let text = view.attributedText, text.length > 0,
                  let position = view.closestPosition(to: gesture.location(in: view)) else { return }
            let offset = view.offset(from: view.beginningOfDocument, to: position)
            let index = min(max(0, offset), text.length - 1)
            if let id = text.attribute(.readerSentence, at: index, effectiveRange: nil) as? Int {
                onTap(id)
            }
        }
    }

    /// Four strengths, so the page says where the voice is without shouting:
    /// the text at rest is grey, the sentence coming next leans in, the
    /// sentence being read is full-strength ink, and the single word being
    /// spoken is the only orange on the screen.
    private func coloured() -> NSAttributedString {
        let out = NSMutableAttributedString(attributedString: page.text)
        let whole = NSRange(location: 0, length: out.length)

        // Silent: one weight of ink and nothing else. The three strengths and
        // the marker say where a voice is, and with no voice they say nothing
        // while making the page harder to read than paper.
        guard isReading else {
            out.addAttribute(.foregroundColor, value: theme.ink, range: whole)
            return out
        }

        out.addAttribute(.foregroundColor, value: theme.inkMuted, range: whole)

        // Headings are not part of the reading, so they do not sit back in
        // grey with the text that has not been reached yet.
        page.text.enumerateAttribute(.readerHeading, in: whole) { value, range, _ in
            guard value != nil else { return }
            out.addAttribute(.foregroundColor, value: theme.ink, range: range)
        }

        let nextSentenceID = currentSentenceID + 1
        var sentenceOnPage: NSRange?
        page.text.enumerateAttribute(.readerSentence, in: whole) { value, range, _ in
            guard let id = value as? Int else { return }
            if id == currentSentenceID {
                out.addAttribute(.foregroundColor, value: theme.ink, range: range)
                // The whole of the sentence that is on this page, not just the
                // first run of it: the marker is clamped into this below.
                sentenceOnPage = sentenceOnPage.map { NSUnionRange($0, range) } ?? range
            } else if id == nextSentenceID {
                out.addAttribute(.foregroundColor, value: theme.inkNext, range: range)
            }
        }

        if let sentence = sentenceOnPage, let word = currentWordRange, word.length > 0 {
            // Word offsets count from the start of the sentence, which is not
            // the start of what is on this page: a sentence running over a page
            // break continues here mid-way, and the paginator records by how
            // much. The clamp below is the net — a marker pinned to the visible
            // edge still says where the voice is, where the old code dropped it
            // altogether on exactly these pages.
            let local = word.location - page.offset(ofSentence: currentSentenceID)
            let wanted = NSRange(location: sentence.location + local,
                                 length: word.length)
            let lower = max(sentence.location, min(wanted.location, NSMaxRange(sentence) - 1))
            let upper = min(NSMaxRange(sentence), max(NSMaxRange(wanted), lower + 1))

            if upper > lower, upper <= out.length {
                // A wash, the way a highlighter works: the words keep their
                // own ink and the colour lies under them. Solid accent with
                // the text knocked out white reads as a selection rather than
                // as something being read aloud.
                //
                // Background only: changing the cut would change the width,
                // which re-breaks the line and makes the paragraph twitch word
                // by word as the marker moves.
                out.addAttribute(.backgroundColor, value: theme.marker,
                                 range: NSRange(location: lower, length: upper - lower))
            }
        }
        return out
    }
}

/// The page that stands between two chapters.
///
/// It names the chapter you are about to enter and shows nothing else: no
/// eyebrow, no rule, no count. A page of one colour and one line is a pause in
/// the reading — the point is that there is nothing here to read, so the eye
/// moves on.
struct ChapterTurnView: View {
    let next: Chapter
    let theme: RamsTheme
    /// True when this page stands *before* the chapter on screen — the way
    /// back into the one you came from.
    var backward: Bool = false
    let onOpen: () -> Void

    private var title: String {
        next.title.isEmpty ? "\(next.part.displayName) \(next.number)" : next.title
    }

    var body: some View {
        ZStack {
            // Edge to edge, under the status bar as well: it is a pause in the
            // book, not a card lying on a page.
            theme.accentC.ignoresSafeArea()

            Text(title)
                .font(.ramsBold(28))
                .foregroundStyle(theme.paperC)
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, Grid.margin)
        }
        .contentShape(Rectangle())
        .onTapGesture(perform: onOpen)
        // The separator is the end of the pager, so a swipe that carries on
        // outwards has nowhere to go and the book would stop at every chapter.
        // Simultaneous rather than high priority: the tab view keeps the
        // inward swipe, which is simply a page back into the text.
        .simultaneousGesture(
            DragGesture(minimumDistance: 30).onEnded { value in
                let dx = value.translation.width
                guard abs(dx) > abs(value.translation.height) else { return }
                if backward ? dx > 40 : dx < -40 { onOpen() }
            }
        )
    }
}
