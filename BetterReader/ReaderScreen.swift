import SwiftUI

/// The reading screen.
///
/// One line of heading, the page, and a control strip. Nothing else: no
/// contents button (the heading opens the chapters), no sentence counter (the
/// marks in the strip say where you are), no title block. Pressing play is what
/// brings you back to the voice, so there is no "back" control either.
struct ReaderScreen: View {
    @StateObject private var viewModel: ReaderViewModel
    @State private var paginator = ChapterPaginator()
    @State private var showChapters = false
    /// Which separator the pager is standing on, if any: -1 is the page
    /// before this chapter, +1 the page after it. The book is one continuous
    /// swipe, and these orange pages are what lies between two chapters.
    @State private var separator: Int?
    /// The player folds away in the reading mode, leaving the page number.
    @State private var playerHidden = false
    /// The page the eye asked for.
    ///
    /// It cannot be derived from the sentence being viewed: a long speech runs
    /// over several pages, so consecutive pages share a first sentence and
    /// turning to the next one would resolve back to the page you were on.
    /// Browsing is a page, and only the voice moves by sentence.
    @State private var requestedPage: Int?
    /// Where the chapter pill is standing, reported by the player. The index
    /// comes out of it, so it has to be measured rather than guessed.
    @State private var pillFrame: CGRect = .zero

    @Environment(\.colorScheme) private var scheme
    @AppStorage("readerFontSize") private var fontSize: Double = 19

    private var theme: RamsTheme { RamsTheme.current(scheme) }
    private var book: ParsedBook { viewModel.book }

    private let headerHeight = Grid.x(9)
    private let footerHeight = Grid.x(11)

    let shelf: Shelf
    /// Shut the book and go back to the shelf it came from.
    let onLibrary: () -> Void

    @MainActor
    init(book: ParsedBook,
         ref: BookRef,
         shelf: Shelf,
         reader: AudioReader,
         onLibrary: @escaping () -> Void) {
        self.shelf = shelf
        self.onLibrary = onLibrary
        _viewModel = StateObject(wrappedValue: ReaderViewModel(book: book, ref: ref, reader: reader))
    }

    var body: some View {
        GeometryReader { geo in
            // The strip is a panel on the front of the device: it runs past the
            // home indicator to the physical edge, and its contents sit above it.
            let bottomInset = geo.safeAreaInsets.bottom
            let box = CGSize(
                width: max(1, geo.size.width - Grid.margin * 2),
                height: max(1, geo.size.height - footerHeight - bottomInset - Grid.x(6))
            )
            let pages = paginator.pages(forChapter: viewModel.viewChapterID,
                                        in: book, size: box, fontSize: CGFloat(fontSize))
            let pageIndex = paginator.pageIndex(ofSentence: viewModel.viewSentenceID, in: pages)
            let nextChapter = book.chapter(withID: viewModel.viewChapterID + 1)

            ZStack(alignment: .bottom) {
                // No header. Everything the reader does lives at the bottom,
                // within reach of a thumb, and the page gets the whole screen.
                pager(pages: pages, pageIndex: pageIndex, nextChapter: nextChapter, box: box)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)

                // The strip the player stands in belongs to the player across
                // its whole width, not only where the glass is. Beside the
                // panel lie the margins, which turn the page — so a thumb
                // reaching for play or for the settings and landing a little
                // wide of them used to turn the page instead. Nothing here
                // turns a page; folded away, a touch brings the player back.
                Color.clear
                    .frame(height: Grid.x(9) + max(bottomInset, Grid.x(4.25)))
                    .contentShape(Rectangle())
                    .onTapGesture { reveal() }
                    // A thumb at the bottom edge rolls as it lands, which is
                    // enough to call off a tap. Anything that stays near where
                    // it touched down counts.
                    .gesture(DragGesture(minimumDistance: 0).onEnded { value in
                        guard hypot(value.translation.width,
                                    value.translation.height) < 30 else { return }
                        reveal()
                    }, including: playerHidden ? .all : .none)

                // The player lies over the page rather than taking a strip of
                // it, so the reading measure does not change when it goes away.
                PlayerOverlay(viewModel: viewModel,
                              // What is on screen, not what the sentence
                              // implies: a speech spanning pages makes those
                              // two disagree, and the number must follow the
                              // paper.
                              pageIndex: requestedPage ?? pageIndex,
                              pageCount: max(1, pages.count),
                              audioPageIndex: book.chapterID(ofSentence: viewModel.audio.currentSentenceID)
                                  == viewModel.viewChapterID
                                  ? paginator.pageIndex(ofSentence: viewModel.audio.currentSentenceID,
                                                        in: pages)
                                  : nil,
                              bottomInset: bottomInset,
                              hidden: $playerHidden,
                              onChapters: { openChapters() },
                              previewOf: { index in
                                  guard let page = pages[safe: index] else { return ("", "") }
                                  // The sentences, not the laid-out page: the
                                  // page carries its headings as text and the
                                  // preview would open with the heading twice.
                                  let text = page.sentenceIDs.prefix(4)
                                      .compactMap { book.sentence(withID: $0)?.text }
                                      .joined(separator: " ")
                                  return (book.heading(forSentence: page.firstSentenceID),
                                          String(text.prefix(180)))
                              },
                              onPage: { index in
                                  guard let page = pages[safe: index] else { return }
                                  requestedPage = index
                                  viewModel.browsed(toSentence: page.firstSentenceID,
                                                    holdsAudio: page.sentenceIDs
                                                        .contains(viewModel.audio.currentSentenceID))
                              },
                              // Play reads what is on screen. Only when the
                              // voice is already somewhere on this page does it
                              // simply carry on, so a pause mid-page resumes
                              // mid-page instead of starting the page again.
                              onPlay: {
                                  let page = pages[safe: requestedPage ?? pageIndex]
                                  let holds = page?.sentenceIDs
                                      .contains(viewModel.audio.currentSentenceID) ?? true
                                  viewModel.pressedPlay(fromSentence: holds ? nil : page?.firstSentenceID)
                              },
                              onReturnToVoice: {
                                  requestedPage = nil
                                  separator = nil
                                  viewModel.returnToAudio()
                              })

                // The index is not another screen: it is a panel that comes
                // out of the chapter pill and stands over the book, with the
                // book darkened behind it. What was pressed is visibly what
                // opened, and the reading never goes away — it only steps
                // back into the dark for as long as the index is up.
                scrim

                chapters(geo: geo, bottomInset: bottomInset)

                // Nothing to see. It is the only thing on this screen that
                // watches the word marker, so the page can turn the moment the
                // voice crosses onto the next one without the whole screen
                // being redrawn several times a second for it.
                PageTurner(audio: viewModel.audio,
                           resolve: { sentence, offset in
                               guard viewModel.followingAudio,
                                     book.chapterID(ofSentence: sentence) == viewModel.viewChapterID
                               else { return nil }
                               return paginator.pageIndex(ofSentence: sentence,
                                                          wordOffset: offset,
                                                          in: pages)
                           },
                           onTurn: { page in
                               guard viewModel.followingAudio,
                                   page != (requestedPage ?? pageIndex) else { return }
                               requestedPage = page
                           })
            }
        }
        .coordinateSpace(name: PillFrame.space)
        .onPreferenceChange(PillFrame.self) { frame in
            pillFrame = frame
        }
        .ignoresSafeArea(edges: .bottom)
        // The page between two chapters is a field of colour to the physical
        // edges. The pager cannot reach past the status bar, so the screen
        // behind it carries that colour while a separator is on.
        .background {
            (separator == nil ? theme.paperC : theme.accentC)
                .animation(.easeInOut(duration: 0.22), value: separator)
                .ignoresSafeArea()
        }
        .onChange(of: viewModel.viewChapterID) { _, _ in
            separator = nil
            requestedPage = nil                 // a new chapter starts at its own page
        }
        // Following the voice hands the page back to the sentence it is on.
        .onChange(of: viewModel.audio.currentSentenceID) { _, _ in
            if viewModel.followingAudio { requestedPage = nil }
        }
    }

    // MARK: - The index, grown out of the chapter pill

    /// The book, stepped back.
    ///
    /// Black rather than a blur: the index is a thing standing in front of the
    /// page, and what is behind a thing is in its shadow. It is also the way
    /// out — the panel has no Done, because the whole of the rest of the
    /// screen is one.
    private var scrim: some View {
        Color.black
            .opacity(showChapters ? 0.55 : 0)
            .ignoresSafeArea()
            .allowsHitTesting(showChapters)
            .onTapGesture { closeChapters() }
    }

    /// The index, which is the chapter pill opened.
    ///
    /// Closed it is exactly the pill — the player reports where that ended up,
    /// since only the player knows; open it is a panel standing over the book,
    /// its foot where the player's foot is and the page still showing above
    /// it. One rectangle moving between two places, so the thing pressed is
    /// the thing that opens and the way back is the way it came.
    private func chapters(geo: GeometryProxy, bottomInset: CGFloat) -> some View {
        let shut = pillFrame == .zero
            ? CGRect(x: geo.size.width / 2 - 60,
                     y: geo.size.height - Grid.x(13), width: 120, height: Grid.x(4.5))
            : pillFrame
        let foot = geo.size.height - max(bottomInset, Grid.x(4.25))
        let open = CGRect(x: Grid.margin,
                          y: Grid.x(1),
                          width: max(1, geo.size.width - Grid.margin * 2),
                          height: max(1, foot - Grid.x(1)))
        let rect = showChapters ? open : shut
        let shape = RoundedRectangle(cornerRadius: showChapters ? Grid.x(2.75) : shut.height / 2,
                                     style: .continuous)

        return ZStack(alignment: .top) {
            // The panel exists whether or not it is holding anything. An empty
            // one is an `EmptyView`, which has no frame at all — so the index
            // would arrive already at full size and merely fade up, instead of
            // the pill growing into it.
            Color.clear

            if showChapters {
                ChaptersView(book: book,
                             shelf: shelf,
                             progress: viewModel.audio.progress,
                             onPick: { viewModel.jump(toSentence: $0, andPlay: $1) },
                             onClose: { closeChapters() },
                             onLibrary: {
                                 showChapters = false   // it goes with the book
                                 onLibrary()
                             },
                             // Where the voice is, not where the eye wandered
                             // off to: the index is for finding your way back.
                             startChapterID: book.chapterID(ofSentence: viewModel.audio.currentSentenceID)
                                 ?? viewModel.viewChapterID)
                    .padding(.bottom, Grid.x(1))
                    .transition(.opacity)
            }
        }
        .frame(width: rect.width, height: rect.height)
        .background(theme.paperC)
        .clipShape(shape)
        .shadow(color: .black.opacity(showChapters ? 0.3 : 0), radius: 28, y: 10)
        .opacity(showChapters ? 1 : 0)
        .position(x: rect.midX, y: rect.midY)
        // Shut, it is the pill's own rectangle lying over the pill, and the
        // pill has to go on answering fingers through it.
        .allowsHitTesting(showChapters)
    }

    private func openChapters() {
        withAnimation(.spring(response: 0.46, dampingFraction: 0.86)) {
            showChapters = true
        }
    }

    private func closeChapters() {
        withAnimation(.spring(response: 0.42, dampingFraction: 0.88)) {
            showChapters = false
        }
    }

    // MARK: - Heading

    // MARK: - The page

    private func pager(pages: [ChapterPaginator.Page],
                       pageIndex: Int,
                       nextChapter: Chapter?,
                       box: CGSize) -> some View {
        // A chapter is not the end of the book. The pager carries the orange
        // separator of the chapter before it and of the one after it, so the
        // whole work can be swiped through and the index is never needed.
        let previousChapter = book.chapter(withID: viewModel.viewChapterID - 1)
        let lead = previousChapter != nil ? 1 : 0
        let trail = nextChapter != nil ? 1 : 0
        let total = lead + pages.count + trail
        let shown: Int = {
            switch separator {
            case .some(-1): return 0
            case .some(1):  return lead + pages.count
            default:  return lead + (requestedPage ?? pageIndex)
            }
        }()

        // One rule for turning the page, wherever the tap landed. Past either
        // end of the chapter it lands on the separator, exactly as a swipe
        // would: the book runs on.
        let turn: (Bool) -> Void = { forward in
            let wanted = (requestedPage ?? pageIndex) + (forward ? 1 : -1)
            guard let page = pages[safe: wanted] else {
                if forward, nextChapter != nil { separator = 1 }
                if !forward, previousChapter != nil { separator = -1 }
                return
            }
            requestedPage = wanted
            viewModel.browsed(toSentence: page.firstSentenceID,
                              holdsAudio: page.sentenceIDs
                                  .contains(viewModel.audio.currentSentenceID))
        }

        return CarouselPager(pageCount: max(1, total), page: shown) { index in
            if index < lead {
                separator = -1
            } else if index >= lead + pages.count {
                separator = 1
            } else {
                separator = nil
                let textIndex = index - lead
                requestedPage = textIndex
                guard let page = pages[safe: textIndex] else { return }
                viewModel.browsed(toSentence: page.firstSentenceID,
                                  holdsAudio: page.sentenceIDs.contains(viewModel.audio.currentSentenceID))
            }
        } makePage: { index in
            // The margins belong to the running text, not to the page between
            // chapters: that one is a field of colour and has to reach the
            // edges, or it reads as a card lying on paper rather than as a
            // pause in the book.
            Group {
                if index < lead, let previousChapter {
                    ChapterTurnView(next: previousChapter, theme: theme, backward: true) {
                        viewModel.openChapter(previousChapter, atEnd: true)
                    }
                } else if index < lead + pages.count {
                    MarkedPage(audio: viewModel.audio,
                               page: pages[index - lead],
                               box: box,
                               fontSize: CGFloat(fontSize),
                               theme: theme,
                               isReading: viewModel.audio.isPlaying,
                               onTap: { viewModel.tapped(sentenceID: $0) },
                               onQuietTap: {
                                   withAnimation { playerHidden.toggle() }
                               },
                               onTurn: turn)
                        .frame(width: box.width, height: box.height, alignment: .topLeading)
                        .clipped()
                        .padding(.horizontal, Grid.margin)
                        .padding(.top, Grid.x(2))
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                        // The margin belongs to the page. A thumb at the
                        // physical edge of the screen never reaches the text
                        // view, which begins inside that margin — so the
                        // gutters carry the page turn themselves, the whole
                        // height of the screen.
                        .overlay {
                            HStack(spacing: 0) {
                                gutter { turn(false) }
                                Spacer(minLength: 0)
                                gutter { turn(true) }
                            }
                        }
                } else if let nextChapter {
                    ChapterTurnView(next: nextChapter, theme: theme) {
                        viewModel.openChapter(nextChapter)
                    }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
    }

    /// Bring the player back out of reading mode.
    private func reveal() {
        guard playerHidden else { return }
        withAnimation(.spring(response: 0.42, dampingFraction: 0.82)) {
            playerHidden = false
        }
    }

    /// A strip of the margin that turns the page. Taps only: the pager still
    /// gets every swipe that starts here.
    private func gutter(_ action: @escaping () -> Void) -> some View {
        Color.clear
            .frame(width: Grid.margin)
            .contentShape(Rectangle())
            .onTapGesture(perform: action)
    }
}

/// Turns the page just before the voice crosses onto the next one.
///
/// A sentence can be longer than what is left of a page, and waiting for the
/// next sentence to start leaves the voice reading words that are not on
/// screen. The page has to follow the *word*, which moves several times a
/// second — so this view, which draws nothing, is the only one that watches it
/// at this level. It follows the word after the one being spoken, so the page
/// turns a word early and there is something to read when the voice gets
/// there, rather than a page arriving on top of the word.
private struct PageTurner: View {
    @ObservedObject var audio: AudioReader
    /// Sentence and the offset of the word within it, to a page of the chapter
    /// on screen — or nil when there is nothing to follow.
    let resolve: (Int, Int) -> Int?
    let onTurn: (Int) -> Void

    private var landing: Int? {
        // The edge, not the marker: one word ahead of the voice, so the page is
        // already there when the voice arrives. With nothing sounding there is
        // no edge, and the sentence stands for it.
        let edge = audio.readingEdge
        return resolve(edge?.sentenceID ?? audio.currentSentenceID,
                       edge?.wordOffset ?? audio.currentWordRange?.location ?? 0)
    }

    var body: some View {
        Color.clear
            .frame(width: 0, height: 0)
            .allowsHitTesting(false)
            .onChange(of: landing) { _, page in
                if let page { onTurn(page) }
            }
    }
}

/// The page, watching the reader itself.
///
/// `ReaderViewModel` republishes only the slow signals from its nested
/// `AudioReader` — playing, paused, preparing, and the sentence — on the
/// stated assumption that the page view would observe the reader directly for
/// the word marker. It never did: it read the word range through the view
/// model without observing it, so the marker only ever reached the screen when
/// something *else* changed. That is why it appeared on pause, holding its
/// last position, and was missing while the voice ran.
///
/// Observing here rather than republishing from the view model keeps the cost
/// where it belongs: the marker moves several times a second, and only this
/// page is redrawn for it, not the whole screen.
private struct MarkedPage: View {
    @ObservedObject var audio: AudioReader
    let page: ChapterPaginator.Page
    let box: CGSize
    let fontSize: CGFloat
    let theme: RamsTheme
    let isReading: Bool
    let onTap: (Int) -> Void
    let onQuietTap: () -> Void
    let onTurn: (Bool) -> Void

    var body: some View {
        PageTextView(page: page,
                     box: box,
                     currentSentenceID: audio.currentSentenceID,
                     currentWordRange: audio.currentWordRange,
                     isReading: isReading,
                     fontSize: fontSize,
                     theme: theme,
                     onTap: onTap,
                     onQuietTap: onQuietTap,
                     onTurn: onTurn)
    }
}
