import SwiftUI

/// The player: one glass panel that is also the progress bar, with three
/// controls lying on it.
///
/// The panel carries two positions — **filled** is how far the voice has read,
/// the **tick** is where the eye is — and dragging it runs through the
/// chapter. The controls are kept to the size of their own marks and the panel
/// is given far more room than they need, so a broad band of it stays free to
/// be grabbed: the surface the element exists for must not be the one part of
/// it you cannot reach.
///
/// Hiding it moves nothing. The place you are keeps its position and only the
/// glass, the fill and the two outer controls go, so the panel settles into
/// the page instead of dropping off it.
struct PlayerOverlay: View {
    @ObservedObject var viewModel: ReaderViewModel
    let pageIndex: Int
    let pageCount: Int
    /// Where the voice is in this chapter, or nil when it is reading another.
    let audioPageIndex: Int?
    let bottomInset: CGFloat
    @Binding var hidden: Bool
    let onChapters: () -> Void
    /// What stands on a page: its heading and its opening words. Shown over
    /// the panel while the finger moves, so a scrub is a look through the
    /// chapter and not a blind jump.
    let previewOf: (Int) -> (heading: String, excerpt: String)
    /// On lift: go there.
    let onPage: (Int) -> Void
    /// Play, which reads the page on screen rather than pulling the eye back.
    let onPlay: () -> Void
    /// Back to wherever the voice has got to.
    let onReturnToVoice: () -> Void

    @Environment(\.colorScheme) private var scheme
    private var theme: RamsTheme { RamsTheme.current(scheme) }

    /// The page the finger is over mid-drag. Nothing commits until it lifts.
    @State private var preview: Int?
    /// The settings stand in the same room the preview does, and the gear is
    /// the switch for it: press it again and the panel closes.
    @State private var settingsOpen = false
    @AppStorage("readerFontSize") private var fontSize: Double = 19

    private var dragging: Bool { preview != nil }
    private var shownIndex: Int { clamp(preview ?? pageIndex) }

    private func clamp(_ index: Int) -> Int { min(max(index, 0), max(0, pageCount - 1)) }

    /// A chapter opens with a sliver of orange rather than with nothing, so
    /// the bar reads as a bar from its first page and the first page of a
    /// chapter is a place on it, not an empty end.
    private let leadIn: CGFloat = Grid.x(1.5)
    /// Reserved at the far end so the mark for the last page stands inside the
    /// panel instead of being cut off by its corner.
    private let tickWidth: CGFloat = 4

    /// Where a page *ends* on the bar.
    ///
    /// One function for both marks, and that is what makes the rule hold: the
    /// fill runs to the end of the page the voice is on, the line stands at the
    /// end of the page you are looking at. On the same page they are the same
    /// number, so the line sits hard against the orange with no gap between
    /// them to be explained — and the line is ink in every case. Orange is how
    /// far it has been read; where you are is never orange.
    private func edge(of index: Int, width: CGFloat) -> CGFloat {
        let span = max(0, width - leadIn - tickWidth)
        return leadIn + span * CGFloat(clamp(index) + 1) / CGFloat(max(1, pageCount))
    }

    /// Tall enough that the controls leave a band of it free above and below.
    private let barHeight = Grid.x(9)
    /// What the panel opens above the bar to show the page under the finger.
    private let previewHeight = Grid.x(10)
    /// And what it opens for the settings, which are the same gesture made
    /// permanent: one panel, two things it can hold.
    private let settingsHeight = Grid.x(39)
    /// The panel does not get an overlay laid on top of it: it grows, and
    /// whatever it is showing stands in the room it made. The bar and the
    /// marks stay where they were, uncovered, so a scrub can be watched while
    /// it happens.
    private var openHeight: CGFloat {
        if dragging { return previewHeight }
        return settingsOpen ? settingsHeight : 0
    }
    private var panelHeight: CGFloat { barHeight + openHeight }

    private var shape: RoundedRectangle {
        RoundedRectangle(cornerRadius: Grid.x(2.75), style: .continuous)
    }

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .bottom) {
                panel(width: geo.size.width)
                    .opacity(hidden ? 0 : 1)
                    .scaleEffect(hidden ? 0.96 : 1, anchor: .bottom)

                ZStack {
                    // The band the controls lie on, and the surface that
                    // answers a finger. It has to be here, under them, rather
                    // than the gesture being hung on the controls themselves:
                    // a gesture lying over nothing but the pills is a gesture
                    // that eats every press of them.
                    Color.clear
                        .contentShape(Rectangle())
                        // A touch is enough where there is nothing else to
                        // mean: tapping the bar goes to that page. A tap, not
                        // a drag of no distance — a drag gesture down here
                        // claims the whole touch and the controls above it
                        // never hear a press at all.
                        // Folded away, the bar is not a bar: it is the one
                        // place that brings the player back. Reading mode has
                        // no visible control to press, so the strip the player
                        // left behind has to be it.
                        .onTapGesture { point in
                            guard !hidden else { hidden = false; return }
                            go(to: point.x, width: geo.size.width)
                        }
                        // And a touch that rolls a little is still a press.
                        // A thumb reaching the bottom edge of a phone never
                        // lands square, and a tap gesture gives up at the
                        // first millimetre of travel.
                        .gesture(DragGesture(minimumDistance: 0).onEnded { value in
                            guard hypot(value.translation.width,
                                        value.translation.height) < 30 else { return }
                            hidden = false
                        }, including: hidden ? .all : .none)

                    controls
                        // Folded away, the controls are not there. They are
                        // drawn at nothing and the pill is switched off, but a
                        // view at zero opacity still answers a finger — so a
                        // touch on the place label was swallowed by a control
                        // nobody could see, instead of reaching the strip
                        // underneath and bringing the player back.
                        .allowsHitTesting(!hidden)
                }
                .frame(height: barHeight)
                // Over the controls as well: a finger that sets out to scrub
                // should not be stopped by whichever pill it happened to start
                // on. A press that does not travel still belongs to the button
                // — and this is bound to the bar alone, so a slider in the
                // room above is free to be moved.
                .highPriorityGesture(scrub(width: geo.size.width, minimum: 14),
                                     including: hidden ? .subviews : .all)
            }
            .frame(width: geo.size.width, height: panelHeight, alignment: .bottom)
        }
        .frame(height: panelHeight, alignment: .bottom)
        .padding(.horizontal, Grid.margin)
        // The strip runs to the physical edge, so the panel has to
        // clear the home indicator itself.
        .padding(.bottom, max(bottomInset, Grid.x(4.25)))
        .animation(.spring(response: 0.42, dampingFraction: 0.82), value: hidden)
        // The panel opening upward is one movement, so the glass, the preview
        // and the page text sliding out from under it all run on one spring.
        .animation(.spring(response: 0.34, dampingFraction: 0.84), value: dragging)
        .animation(.spring(response: 0.38, dampingFraction: 0.86), value: settingsOpen)
        // Folding the player away folds the settings with it; coming back to
        // a panel standing open on something you left behind is a surprise.
        .onChange(of: hidden) { _, away in if away { settingsOpen = false } }
    }

    // MARK: - The panel, which is the bar

    private func panel(width: CGFloat) -> some View {
        ZStack(alignment: .bottom) {
            // Fills the panel, so the whole of it answers to a finger.
            Color.clear

            // The room the panel opened, with whatever it opened for in it.
            Group {
                if dragging {
                    preview(width: width)
                        .allowsHitTesting(false)
                } else if settingsOpen {
                    PlayerSettings(audio: viewModel.audio,
                                   fontSize: $fontSize,
                                   theme: theme)
                }
            }
            .frame(width: width, height: openHeight, alignment: .top)
            .frame(maxHeight: .infinity, alignment: .top)
            .clipped()
            .transition(.opacity)

            bar(width: width)
        }
        .frame(width: width, height: panelHeight, alignment: .bottom)
        .clipShape(shape)
        .glassy(stroke: theme.inkC.opacity(scheme == .dark ? 0.2 : 0.1), shape: shape)
    }

    /// The bottom band: how far it has been read, and where you are.
    private func bar(width: CGFloat) -> some View {
        let readEdge = audioPageIndex.map { edge(of: $0, width: width) }
        let tickX = edge(of: shownIndex, width: width)

        return ZStack(alignment: .leading) {
            Color.clear

            if let readEdge {
                Rectangle()
                    .fill(LinearGradient(colors: [theme.accentC.opacity(0.82), theme.accentC],
                                         startPoint: .leading, endPoint: .trailing))
                    .frame(width: max(0, readEdge))
            }

            // The reading edge, alive while it speaks.
            if viewModel.audio.isPlaying, let readEdge {
                Embers(tint: theme.paperC)
                    .frame(width: Grid.x(9))
                    .offset(x: readEdge - Grid.x(9))
                    .allowsHitTesting(false)
            }

            // Where you are. Always ink, whether the voice put you here or
            // your thumb did, and always standing at the end of its page — so
            // on the page being read it closes the orange rather than sitting
            // in it. A chapter of one page has no position to show.
            if pageCount > 1 {
                Rectangle()
                    .fill(theme.inkC)
                    .frame(width: dragging ? tickWidth : 2.5)
                    .offset(x: tickX)
            }
        }
        .frame(width: width, height: barHeight)
        // A line across the top of the band while the panel stands open, so
        // the preview reads as being above the bar and not on it.
        .overlay(alignment: .top) {
            if dragging {
                Rectangle()
                    .fill(theme.inkC.opacity(scheme == .dark ? 0.16 : 0.09))
                    .frame(height: 0.5)
            }
        }
        .animation(.interactiveSpring(response: 0.3, dampingFraction: 0.85), value: shownIndex)
        .animation(.interactiveSpring(response: 0.25, dampingFraction: 0.8), value: dragging)
        .allowsHitTesting(false)
    }

    // MARK: - The controls lying on it

    private var controls: some View {
        HStack(spacing: Grid.x(1)) {
            // The thumb reaches the left of a phone held in the left hand and
            // the right of one held in the right; play is the control that is
            // pressed most, so it sits where the reading hand already is.
            Button {
                if viewModel.audio.isPlaying { viewModel.pressedPause() }
                else { onPlay() }
            } label: {
                // Paper, with the mark in accent — not an accent disc. Play
                // now stands at the left of the bar, which is exactly where
                // the orange fill is, and orange on orange is no control.
                transportMark
                    .frame(width: Grid.x(4.5), height: Grid.x(4.5))
                    .background(theme.paperC, in: Circle())
                    .shadow(color: .black.opacity(0.18), radius: 7, y: 2)
                    .contentShape(Circle())
            }
            .buttonStyle(PressScale())
            .accessibilityLabel(viewModel.audio.isPlaying ? "Pause" : "Play")
            .opacity(hidden ? 0 : 1)
            .scaleEffect(hidden ? 0.6 : 1)

            Spacer(minLength: Grid.x(0.5))

            // The way back to the voice stands on the side the voice is on:
            // behind you, it is to the left of where you are; ahead of you, to
            // the right. The control says which way the book will move.
            if voiceAway == -1 { returnChip(back: true) }

            // Always on screen and always in the same place: hiding the player
            // must not move the page count, or the eye has to find it again
            // every time the panel comes and goes.
            place.layoutPriority(1)

            if voiceAway == 1 { returnChip(back: false) }

            Spacer(minLength: Grid.x(0.5))

            // The settings open in the panel itself, so the gear is a switch
            // and shows it: pressed in, it is the thing standing open above.
            chip({ settingsOpen.toggle() }) {
                Image(systemName: "gearshape")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(settingsOpen ? theme.accentC : theme.inkC)
                    .rotationEffect(.degrees(settingsOpen ? 60 : 0))
                    .frame(width: Grid.x(2.5), height: Grid.x(2.5))
            }
            .accessibilityLabel("Settings")
            .opacity(hidden ? 0 : 1)
            .scaleEffect(hidden ? 0.6 : 1)
        }
        .padding(.horizontal, Grid.x(1.5))
        .animation(.spring(response: 0.3, dampingFraction: 0.8), value: voiceAway)
    }

    /// Which side of the page on screen the voice is on, while you are not
    /// with it: -1 behind, +1 ahead, nil when the voice is on this page or
    /// when there is nothing to show it on.
    private var voiceAway: Int? {
        guard !hidden, viewModel.isBrowsing else { return nil }
        if let audioPageIndex {
            if audioPageIndex < pageIndex { return -1 }
            if audioPageIndex > pageIndex { return 1 }
            return nil
        }
        // Another chapter altogether; then the chapter says the direction.
        let voice = viewModel.audioChapterID
        let eye = viewModel.viewChapterID
        if voice < eye { return -1 }
        if voice > eye { return 1 }
        return nil
    }

    /// Back to where the voice has got to. Orange, because that is what the
    /// fill behind it means: this control goes to the orange.
    private func returnChip(back: Bool) -> some View {
        chip(onReturnToVoice) {
            Image(systemName: back ? "arrow.uturn.backward" : "arrow.uturn.forward")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(theme.accentC)
                .frame(width: Grid.x(2.5), height: Grid.x(2.5))
        }
        .accessibilityLabel("Back to the voice")
        .transition(.scale(scale: 0.6).combined(with: .opacity))
    }

    /// Where you are: the chapter the voice is in, and the page you are
    /// looking at. A control while the panel is there, a label when it is not.
    private var place: some View {
        Button(action: onChapters) {
            placeLabel(muted: false)
                .padding(.vertical, Grid.x(1))
                .padding(.horizontal, Grid.x(1.5))
                .glassy(stroke: theme.inkC.opacity(scheme == .dark ? 0.22 : 0.14))
                .opacity(hidden ? 0 : 1)
                // The same words in the same place, without the glass.
                .overlay { if hidden { placeLabel(muted: true) } }
                .contentShape(Capsule())
                // Where this pill stands, so the index can come out of it
                // rather than out of the screen.
                .background {
                    GeometryReader { pill in
                        Color.clear.preference(key: PillFrame.self,
                                               value: pill.frame(in: .named(PillFrame.space)))
                    }
                }
        }
        .buttonStyle(PressScale())
        .disabled(hidden)
        .accessibilityLabel("Chapters")
    }

    private func placeLabel(muted: Bool) -> some View {
        HStack(spacing: Grid.x(0.75)) {
            Text(viewModel.audioChapterTitle)
                .font(.ramsMedium(12))
                .foregroundStyle(muted ? theme.inkMutedC : theme.inkC)
                .lineLimit(1)
                .truncationMode(.tail)
            Text("\(shownIndex + 1)/\(pageCount)")
                .font(.ramsMedium(10))
                .tracking(0.6)
                .foregroundStyle(theme.inkMutedC)
                .monospacedDigit()
        }
        .frame(height: Grid.x(2.5))
    }

    /// A control the size of its own mark, in glass: it stays legible over the
    /// fill without putting a filled box between the reader and the text.
    private func chip<Content: View>(_ action: @escaping () -> Void,
                                     @ViewBuilder content: () -> Content) -> some View {
        Button(action: action) {
            content()
                .padding(.vertical, Grid.x(1))
                .padding(.horizontal, Grid.x(1.5))
                .glassy(stroke: theme.inkC.opacity(scheme == .dark ? 0.22 : 0.14))
                .contentShape(Capsule())
        }
        .buttonStyle(PressScale())
    }

    private var transportMark: some View {
        Group {
            if viewModel.audio.isPreparing {
                ProgressView().progressViewStyle(.circular).tint(theme.accentC)
            } else {
                Image(systemName: viewModel.audio.isPlaying ? "pause.fill" : "play.fill")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(theme.accentC)
            }
        }
    }

    /// The page under the finger, before you commit to it. No surface of its
    /// own: it stands in the panel, on the panel's glass.
    private func preview(width: CGFloat) -> some View {
        let page = previewOf(shownIndex)
        return VStack(alignment: .leading, spacing: Grid.x(0.75)) {
            HStack(spacing: Grid.x(1)) {
                Text("\(shownIndex + 1) / \(pageCount)")
                    .font(.ramsMedium(10))
                    .tracking(1.2)
                    .monospacedDigit()
                    .foregroundStyle(theme.accentC)
                if !page.heading.isEmpty {
                    Text(page.heading)
                        .font(.ramsMedium(10))
                        .tracking(1.2)
                        .textCase(.uppercase)
                        .foregroundStyle(theme.inkMutedC)
                        .lineLimit(1)
                }
            }
            Text(page.excerpt)
                .font(.rams(13))
                .foregroundStyle(theme.inkC)
                .lineLimit(3)
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(.horizontal, Grid.x(2))
        .padding(.top, Grid.x(1.75))
        .padding(.bottom, Grid.x(1))
    }

    // MARK: - Scrubbing

    /// The page a touch at this x stands for.
    private func page(at x: CGFloat, width: CGFloat) -> Int {
        let share = min(max(x / width, 0), 1)
        return min(pageCount - 1, Int(share * CGFloat(pageCount)))
    }

    private func go(to x: CGFloat, width: CGFloat) {
        guard width > 0, pageCount > 1 else { return }
        let wanted = page(at: x, width: width)
        if wanted != pageIndex { onPage(wanted) }
    }

    private func scrub(width: CGFloat, minimum: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: minimum)
            .onChanged { value in
                guard width > 0, pageCount > 1 else { return }
                let wanted = page(at: value.location.x, width: width)
                guard wanted != preview else { return }
                preview = wanted
            }
            .onEnded { _ in
                let wanted = preview
                preview = nil
                if let wanted, wanted != pageIndex { onPage(wanted) }
            }
    }
}

/// A control that gives under the finger. Nothing else moves on this screen,
/// so the press has to be felt on the control itself.
private struct PressScale: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.92 : 1)
            .animation(.interactiveSpring(response: 0.2, dampingFraction: 0.7),
                       value: configuration.isPressed)
    }
}

private extension View {
    /// Liquid Glass where the system has it, a material where it does not.
    @ViewBuilder func glassy<S: InsettableShape>(stroke: Color, shape: S) -> some View {
        if #available(iOS 26.0, *) {
            self.glassEffect(.regular.interactive(), in: shape)
                .overlay(shape.stroke(stroke, lineWidth: 0.5))
        } else {
            self.background(.thinMaterial, in: shape)
                .overlay(shape.stroke(stroke, lineWidth: 0.5))
                .shadow(color: .black.opacity(0.12), radius: 8, y: 3)
        }
    }

    @ViewBuilder func glassy(stroke: Color) -> some View {
        self.glassy(stroke: stroke, shape: Capsule())
    }
}

/// Sparks lifting off the reading edge while the voice speaks.
///
/// Drawn in one `Canvas` from a seeded, time-driven formula rather than kept
/// as particle objects: there is no state to update, nothing to allocate per
/// frame, and the figure is identical on every device.
private struct Embers: View {
    let tint: Color
    private static let count = 18

    var body: some View {
        TimelineView(.animation) { timeline in
            let t = timeline.date.timeIntervalSinceReferenceDate
            Canvas { context, size in
                for i in 0..<Self.count {
                    let seed = Double(i) * 1.618
                    let speed = 0.42 + 0.3 * (seed.truncatingRemainder(dividingBy: 1))
                    let life = (t * speed + seed).truncatingRemainder(dividingBy: 1)
                    let rise = life                       // 0 at the edge, 1 at the top
                    // Sparks leave the edge, drift sideways as they lift, and
                    // thin out: the shape of heat, not of a progress bar.
                    let drift = sin(seed * 2.7 + t * 0.9) * 7 * rise
                    let x = size.width - 5 + drift * 0.5
                    let y = size.height * (0.8 - 0.65 * rise)
                    let r = (0.9 + 1.4 * (1 - rise)) * (0.7 + 0.6 * (seed.truncatingRemainder(dividingBy: 1)))
                    let fade = sin(life * .pi)            // in and out, never a pop
                    context.opacity = fade * 0.55
                    context.fill(
                        Path(ellipseIn: CGRect(x: x - r, y: y - r, width: r * 2, height: r * 2)),
                        with: .color(tint)
                    )
                }
            }
        }
    }
}

extension Collection {
    /// Index without the crash, for the handful of places where a page number
    /// and a page list can be a frame apart.
    subscript(safe index: Index) -> Element? {
        indices.contains(index) ? self[index] : nil
    }
}


/// The chapter pill's place on screen.
///
/// The index opens out of the control that was pressed, and only the player
/// knows where that control ended up: the pill is centred between two
/// spacers and its width is whatever the chapter's name takes.
struct PillFrame: PreferenceKey {
    static let space = "reader"
    static let defaultValue: CGRect = .zero
    static func reduce(value: inout CGRect, nextValue: () -> CGRect) {
        let next = nextValue()
        if next != .zero { value = next }
    }
}
