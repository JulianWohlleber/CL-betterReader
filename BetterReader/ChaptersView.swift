import SwiftUI

/// The chapter index, as a continuously driven accordion.
///
/// A `ScrollView` cannot do this honestly: a row's height depends on how far it
/// is from the focus, and the focus was read back from the rows' measured
/// positions — so every height change moved the thing that decided the heights,
/// and the content slid out from under the finger. The earlier version avoided
/// that by freezing the layout until the scroll stopped, which is why it only
/// opened on release.
///
/// Here there is no scroll view and nothing ever scrolls off: the whole book is
/// on screen at once. One continuous value — `position`, in chapter units — is
/// the single source of truth. The focused chapter is open, its neighbours are
/// named, and every other chapter collapses to a rule. The rules then share out
/// whatever height is left, so the index always fills the panel exactly and the
/// accordion opens *while* you drag.
struct ChaptersView: View {
    let book: ParsedBook
    /// The shelf, so the index can lead back out of the book entirely.
    @ObservedObject var shelf: Shelf
    /// What has been heard. The index is the only place in the app that shows
    /// the shape of a reading rather than a position in it.
    @ObservedObject var progress: ReadingProgress
    /// The sentence to jump to. Call with Section.firstSentenceID or Chapter.firstSentenceID.
    /// The sentence to go to, and whether to be read to once there.
    let onPick: (Int, Bool) -> Void
    /// The way out. Not `dismiss`: the index is no longer presented over the
    /// reader but grown out of its player, so closing it is the reader's own
    /// movement and the index only asks for it.
    let onClose: () -> Void
    /// Shut the book itself. The index is where that lives, because the book
    /// mark and the book's name belong on the same line.
    let onLibrary: () -> Void
    /// The chapter to open on, so the overview starts where the reader is.
    var startChapterID: Int = 0

    @Environment(\.colorScheme) private var scheme
    private var theme: RamsTheme { RamsTheme.current(scheme) }

    /// Continuous chapter position. 3.0 is chapter index 3 fully open; 3.5 is
    /// half way between three and four, with both half open.
    @State private var position: Double = 0
    @State private var dragAnchor: Double = 0
    @State private var isDragging = false

    /// Finger travel per chapter.
    private static let travelPerChapter: CGFloat = 34
    /// A collapsed rule never gets thinner than this, even in a long book.
    private static let minimumRule: CGFloat = 4
    private static let namedRow: CGFloat = 52
    /// Resume is a control a thumb aims at, so it is given the size a thumb
    /// needs — the 44 points Apple asks for, not the 26 a label takes.
    private static let controlHeight: CGFloat = 44

    private var count: Int { max(1, book.chapters.count) }

    var body: some View {
        VStack(spacing: 0) {
            header
            GeometryReader { geo in
                accordion(viewport: geo.size, width: geo.size.width)
            }
        }
        // The ground belongs to the panel this stands in; here the index only
        // fills what it was given.
        .background(theme.paperC)
        .onAppear {
            let start = book.chapters.firstIndex { $0.id == startChapterID } ?? 0
            position = Double(start)
            dragAnchor = position
        }
    }

    /// One line across the top of the panel: out of the book, which book, and
    /// out of the panel.
    ///
    /// Not the old header come back. That one was a screen's chrome — a bar
    /// with words on it, Done at the right — and this is three marks on the
    /// panel's own paper: the shelf on the left, the book's name in the
    /// middle, and the cross that shuts it on the right. The black behind the
    /// panel still closes it; the cross is for the thumb that is already up
    /// here, on a phone where the top of the screen is a reach.
    private var header: some View {
        ZStack {
            Text(shelf.openBook.title)
                .font(.ramsMedium(13))
                .foregroundStyle(theme.inkC)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .padding(.horizontal, Grid.x(5))

            HStack(spacing: 0) {
                chip("book", action: onLibrary)
                    .accessibilityLabel("Library")

                Spacer(minLength: 0)

                chip("xmark", action: onClose)
                    .accessibilityLabel("Close")
            }
        }
        .padding(.horizontal, Grid.x(1.5))
        .frame(height: Grid.x(7))
        .hairline(theme)
    }

    /// The same control the player wears, because it is the same control: a
    /// mark the size of itself, in glass, that presses in when touched. Two
    /// kinds of button on one screen is one kind too many.
    private func chip(_ glyph: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: glyph)
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(theme.inkC)
                .frame(width: Grid.x(2.5), height: Grid.x(2.5))
                .padding(.vertical, Grid.x(1))
                .padding(.horizontal, Grid.x(1.5))
                .glassy(stroke: theme.inkC.opacity(scheme == .dark ? 0.22 : 0.14))
                .contentShape(Capsule())
        }
        .buttonStyle(PressScale())
    }

    // MARK: - Layout

    private func accordion(viewport: CGSize, width: CGFloat) -> some View {
        let heights = rowHeights(panel: viewport.height, width: width)

        return VStack(spacing: 0) {
            ForEach(Array(book.chapters.enumerated()), id: \.offset) { index, chapter in
                row(index: index, chapter: chapter, width: width, height: heights[index])
                    .frame(height: heights[index], alignment: .topLeading)
                    .clipped()
            }
        }
        .frame(width: width, height: viewport.height, alignment: .top)
        .contentShape(Rectangle())
        .gesture(scroll)
    }

    /// Every chapter's height, solved so the column fills the panel exactly.
    ///
    /// A row is `rule + namedness·(named − rule) + openness·(open − named)`.
    /// Summing that over all chapters and setting it equal to the panel height
    /// leaves one unknown — the rule height — which falls straight out:
    ///
    ///     rule = (panel − fixed) / Σ(1 − namedness)
    ///
    /// so the collapsed chapters absorb exactly the space the open and named
    /// ones do not take. Nothing is measured and nothing is cut off.
    private func rowHeights(panel: CGFloat, width: CGFloat) -> [CGFloat] {
        var openness: [CGFloat] = []
        var namedness: [CGFloat] = []
        var fixed: CGFloat = 0
        var collapsedWeight: CGFloat = 0

        for (index, chapter) in book.chapters.enumerated() {
            let d = abs(Double(index) - position)
            let o = CGFloat(min(max(1 - d, 0), 1))        // 1 at the focus
            let n = CGFloat(min(max(4 - d, 0), 1))        // 1 within three either side
            openness.append(o)
            namedness.append(n)
            fixed += Self.namedRow * (n - o) + expandedHeight(for: chapter, width: width) * o
            collapsedWeight += (1 - n)
        }

        let rule = collapsedWeight > 0
            ? max(Self.minimumRule, (panel - fixed) / collapsedWeight)
            : Self.minimumRule

        return book.chapters.indices.map { index in
            rule * (1 - namedness[index])
                + Self.namedRow * (namedness[index] - openness[index])
                + expandedHeight(for: book.chapters[index], width: width) * openness[index]
        }
    }

    private var scroll: some Gesture {
        DragGesture(minimumDistance: 2)
            .onChanged { value in
                if !isDragging {
                    isDragging = true
                    dragAnchor = position
                }
                position = clamp(dragAnchor - Double(value.translation.height / Self.travelPerChapter))
            }
            .onEnded { value in
                isDragging = false
                // Carry the flick, then come to rest on one chapter.
                let predicted = dragAnchor - Double(value.predictedEndTranslation.height / Self.travelPerChapter)
                let target = clamp(predicted.rounded())
                withAnimation(.spring(response: 0.45, dampingFraction: 0.85)) {
                    position = target
                }
                dragAnchor = target
            }
    }

    private func clamp(_ value: Double) -> Double {
        min(max(value, 0), Double(count - 1))
    }

    // MARK: - A row

    /// Computed, never measured: the block above, at this width.
    private func expandedHeight(for chapter: Chapter, width: CGFloat) -> CGFloat {
        let tiles = book.sections(ofChapter: chapter.id).filter { !$0.roman.isEmpty }.count
        // top, eyebrow, gap, the title however many lines it runs to, the
        // control row under everything, bottom.
        var total = Grid.x(2) + 13 + Grid.x(1)
            + titleHeight(chapter, width: width)
            + Grid.x(1.5) + Self.controlHeight
            + Grid.x(3)
        if tiles > 0 {
            let usable = width - Grid.margin * 2
            let columns = max(1, Int((usable + Grid.x(1)) / (44 + Grid.x(1))))
            let rows = Int(ceil(Double(tiles) / Double(columns)))
            total += Grid.x(1) + CGFloat(rows) * 44 + CGFloat(rows - 1) * Grid.x(1)
        }
        return total
    }

    /// How tall the open chapter's title is, measured rather than assumed.
    ///
    /// It used to be assumed — one line, 25 points — and so a long title was
    /// cut off with an ellipsis to make the assumption true. A chapter's name
    /// is the one thing the index exists to show; it gets as many lines as it
    /// needs, and the row is told how many that is.
    private func titleHeight(_ chapter: Chapter, width: CGFloat) -> CGFloat {
        let box = (title(chapter) as NSString).boundingRect(
            with: CGSize(width: max(1, width - Grid.margin * 2), height: .greatestFiniteMagnitude),
            options: [.usesLineFragmentOrigin, .usesFontLeading],
            attributes: [.font: RamsFont.medium(21)],
            context: nil)
        return ceil(box.height)
    }

    private func row(index: Int, chapter: Chapter, width: CGFloat, height: CGFloat) -> some View {
        let d = abs(Double(index) - position)
        let openness = min(max(1 - d, 0), 1)
        let namedness = min(max(4 - d, 0), 1)

        // Nothing here is swapped for something else. The rule grows into the
        // selector, and the title is one block throughout — it only gets
        // larger, heavier and paler as its chapter comes into focus.
        // How much of this chapter has been heard. Both the line and the
        // selector carry it, so the reading stays visible at every point of
        // the drag rather than appearing only once a chapter opens.
        let heard = progress.fraction(from: chapter.firstSentenceID,
                                      through: chapter.lastSentenceID)

        return ZStack(alignment: .topLeading) {
            // The rule, grown: full row height, no margins. The part that has
            // been read is accent, the part still to come stays ink — the
            // selector *is* the progress bar, rather than carrying one.
            filled(width: width - Grid.margin * 2 * CGFloat(1 - openness),
                   fraction: heard,
                   rest: theme.inkC,
                   strength: 0.7)
                .frame(height: 2 + CGFloat(openness) * (height - 2))
                .padding(.horizontal, Grid.margin * CGFloat(1 - openness))
                .opacity(openness)

            content(chapter, index: index, openness: openness)
                .opacity(namedness)

            // The rule as a line, lying over the type. Titles come out from
            // under it; it fades only once the selector has taken its place.
            filled(width: width - Grid.margin * 2, fraction: heard, rest: theme.hairlineC)
                .frame(height: 2)
                .padding(.horizontal, Grid.margin)
                .opacity(1 - openness)
        }
        .frame(maxWidth: .infinity, alignment: .topLeading)
        .contentShape(Rectangle())
        .onTapGesture {
            guard abs(Double(index) - position) > 0.5 else { return }
            withAnimation(.spring(response: 0.4, dampingFraction: 0.85)) {
                position = Double(index)
            }
            dragAnchor = Double(index)
        }
    }

    /// A bar that is accent as far as it has been heard and `rest` after that.
    ///
    /// `strength` exists for the open chapter: there the bar is a whole field
    /// rather than a line, and at full accent it shouts down the title and the
    /// tiles standing on it. Held back it still reads as progress without
    /// becoming the loudest thing in the index.
    private func filled(width: CGFloat,
                        fraction: Double,
                        rest: Color,
                        strength: Double = 1) -> some View {
        ZStack(alignment: .leading) {
            Rectangle().fill(rest)
            Rectangle()
                .fill(theme.accentC.opacity(strength))
                .frame(width: max(0, width) * CGFloat(min(max(fraction, 0), 1)))
        }
    }

    /// One block of type for every state. The eyebrow and the tiles grow out of
    /// zero height, and the title itself is a single `Text` whose size, weight
    /// and colour are read straight off `openness`.
    private func content(_ chapter: Chapter, index: Int, openness: Double) -> some View {
        let tiles = book.sections(ofChapter: chapter.id).filter { !$0.roman.isEmpty }
        let eyebrow = chapter.part == .unknown
            ? "Chapter \(chapter.number)"
            : chapter.number == 0
                ? chapter.part.displayName
                : "\(chapter.part.displayName) · Chapter \(chapter.number)"

        return VStack(alignment: .leading, spacing: 0) {
            Text(eyebrow)
                .font(.ramsMedium(10))
                .tracking(1.4)
                .textCase(.uppercase)
                .foregroundStyle(theme.paperC.opacity(0.5))
                .frame(height: 13 * CGFloat(openness), alignment: .bottom)
                .clipped()
                .opacity(openness)

            // A tap on a chapter that is not in focus brings it into focus; it
            // does not start reading it. Opening the index to look for
            // something and being read to instead is the wrong answer to a
            // tap. Once the chapter *is* open, the same tap starts it — which
            // is also the only way into a chapter that prints no sections.
            // Centred, not on the baseline: the control beside the title is a
            // standing object and a baseline hangs it too low against type
            // this size.
            Button {
                if openness > 0.9 {
                    onPick(chapter.firstSentenceID, false)   // go there, do not read
                    onClose()
                } else {
                    withAnimation(.spring(response: 0.4, dampingFraction: 0.85)) {
                        position = Double(index)
                    }
                    dragAnchor = Double(index)
                }
            } label: {
                // The whole of it. A collapsing row keeps to one line because
                // there is no room for two, but the open chapter is the thing
                // being looked at and is never abbreviated.
                Text(title(chapter))
                    .font(.custom("HelveticaNeue", size: 16 + 5 * CGFloat(openness))
                            .weight(openness > 0.5 ? .medium : .regular))
                    .foregroundStyle(theme.inkMutedC.mix(with: theme.paperC, by: openness))
                    .multilineTextAlignment(.leading)
                    .lineLimit(openness > 0.9 ? nil : 1)
                    .fixedSize(horizontal: false, vertical: openness > 0.9)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .buttonStyle(.plain)
            .padding(.top, Grid.x(1) * CGFloat(openness))

            if openness > 0.001, !tiles.isEmpty {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 44, maximum: 44), spacing: Grid.x(1))],
                          alignment: .leading, spacing: Grid.x(1)) {
                    ForEach(tiles) { section in
                        let heard = progress.fraction(from: section.firstSentenceID,
                                                      through: section.lastSentenceID)
                        let done = progress.isComplete(from: section.firstSentenceID,
                                                       through: section.lastSentenceID)
                        Button {
                            onPick(section.firstSentenceID, false)
                            onClose()
                        } label: {
                            ZStack(alignment: .leading) {
                                // Its own ground, so the tile's fill is read as
                                // the section's own progress and not as part of
                                // the chapter bar running behind it.
                                Rectangle().fill(theme.inkC)
                                Rectangle()
                                    .fill(theme.accentC)
                                    .frame(width: 44 * CGFloat(min(max(heard, 0), 1)))
                                Text(section.roman)
                                    .font(.ramsMedium(15))
                                    .foregroundStyle(theme.paperC)
                                    .frame(width: 44, height: 44)
                                if done { SectionCheck(tint: theme.paperC) }
                            }
                            .frame(width: 44, height: 44)
                            .overlay(Rectangle().stroke(theme.paperC.opacity(0.35), lineWidth: 0.5))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.top, Grid.x(1))
                .opacity(openness)
            }

            if openness > 0.9 {
                // Carry on where this chapter was left, rather than from its
                // first word. Going to a chapter and resuming it are different
                // wishes and have different controls — and this one acts, so
                // it stands alone at the foot on the right, where a thumb
                // comes to rest, rather than crowding the title.
                HStack(spacing: 0) {
                    Spacer(minLength: 0)
                    Button {
                        onPick(progress.resumePoint(from: chapter.firstSentenceID,
                                                    through: chapter.lastSentenceID), true)
                        onClose()
                    } label: {
                        ResumeButton(standing: standing(of: chapter), theme: theme)
                    }
                    .buttonStyle(PressScale())
                    .accessibilityLabel(standing(of: chapter) == .heard
                                        ? "Read this chapter again" : "Read this chapter")
                }
                .padding(.top, Grid.x(1.5))
            }
        }
        .padding(.top, Grid.x(2))
        .padding(.horizontal, Grid.margin)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// What this chapter has had of the reader.
    private func standing(of chapter: Chapter) -> ResumeButton.Standing {
        if progress.isComplete(from: chapter.firstSentenceID,
                               through: chapter.lastSentenceID) { return .heard }
        let heard = progress.fraction(from: chapter.firstSentenceID,
                                      through: chapter.lastSentenceID)
        return heard > 0.005 ? .started : .untouched
    }

    private func title(_ chapter: Chapter) -> String {
        if !chapter.title.isEmpty { return chapter.title }
        // An imported book has no parts, so "Book 7" named nothing. A chapter
        // the book itself never named is a chapter, and is numbered.
        return chapter.part == .unknown
            ? "Chapter \(chapter.number)"
            : "\(chapter.part.displayName) \(chapter.number)"
    }
}

/// The mark on a section that has been heard all the way through.
///
/// Drawn rather than set, because a tick at this size wants its own weight:
/// the system glyph is too fine to survive against the accent at 9 points.
private struct SectionCheck: View {
    let tint: Color

    var body: some View {
        Path { path in
            path.move(to: CGPoint(x: 0, y: 4))
            path.addLine(to: CGPoint(x: 3.2, y: 7.5))
            path.addLine(to: CGPoint(x: 9, y: 0))
        }
        .stroke(tint, style: StrokeStyle(lineWidth: 1.8, lineCap: .round, lineJoin: .round))
        .frame(width: 9, height: 8)
        .padding(5)
        .frame(width: 44, height: 44, alignment: .topTrailing)
        .accessibilityHidden(true)
    }
}

/// The mark on a control that goes back a level.
private struct BackMark: View {
    let theme: RamsTheme

    var body: some View {
        Path { path in
            path.move(to: CGPoint(x: 6, y: 0))
            path.addLine(to: CGPoint(x: 6, y: 10))
            path.addLine(to: CGPoint(x: 0, y: 5))
            path.closeSubpath()
        }
        .fill(theme.accentC)
        .frame(width: 6, height: 10)
        .accessibilityHidden(true)
    }
}

/// Read this chapter, from where it was left.
///
/// A named control, in paper on the dark panel: the open chapter already
/// carries orange — its own progress, running behind the type — so an accent
/// pill would sit on top of the one thing the colour already means. Paper is
/// the only surface on this screen that nothing else uses, which makes this
/// the only object on the row that reads as something to press.
private struct ResumeButton: View {
    /// What the chapter has had of the reader, which is what the control is
    /// for. A chapter never heard is not resumed but read; a chapter heard to
    /// its last sentence has no "where I left off" left in it, so resuming it
    /// would silently start it over — it says so instead.
    enum Standing: Equatable { case untouched, started, heard }

    let standing: Standing
    let theme: RamsTheme

    private var mark: String {
        switch standing {
        case .untouched: return "book"
        case .started:   return "play.fill"
        case .heard:     return "arrow.counterclockwise"
        }
    }

    private var name: String {
        switch standing {
        case .untouched: return "Read"
        case .started:   return "Resume"
        case .heard:     return "Play again"
        }
    }

    var body: some View {
        HStack(spacing: Grid.x(1)) {
            Image(systemName: mark)
                .font(.system(size: 12, weight: .bold))
            Text(name)
                .font(.ramsMedium(12))
                .tracking(1.4)
                .textCase(.uppercase)
        }
        .foregroundStyle(theme.inkC)
        .padding(.horizontal, Grid.x(2.25))
        .frame(height: Grid.x(5.5))
        .background(theme.paperC, in: Capsule())
        .contentShape(Capsule())
        .accessibilityHidden(true)
    }
}
