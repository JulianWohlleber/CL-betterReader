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
    /// When the voice last stopped, while the grain is still running down
    /// from it. Nil whenever it is speaking.
    @State private var grainStopped: Date?
    /// Whether the field is on the screen at all. It outlives the speaking
    /// by the length of the run-down and is then taken away, so nothing is
    /// being drawn behind a panel that is standing still.
    @State private var grainShowing = false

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
    /// them to be explained.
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
        // The grain does not stop when the voice does. It keeps its place,
        // runs down to a stand and goes out as it does; only then is it
        // taken off the screen.
        .onAppear { grainShowing = viewModel.audio.isPlaying }
        .onChange(of: viewModel.audio.isPlaying) { _, speaking in
            grainStopped = speaking ? nil : Date()
            if speaking { grainShowing = true }
        }
        .task(id: grainStopped) {
            guard grainStopped != nil else { return }
            try? await Task.sleep(for: .milliseconds(Grain.runDownMilliseconds))
            guard !Task.isCancelled else { return }
            grainShowing = false
        }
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
        // Not interactive glass: the system's own touch highlight washes
        // the whole panel bright for half a second, and the panel is the
        // bar, so pressing play flashed the read band. The controls on it
        // answer for themselves.
        .glassy(stroke: theme.inkC.opacity(scheme == .dark ? 0.2 : 0.1),
                shape: shape, interactive: false)
    }

    /// The bottom band: how far it has been read, and where you are.
    private func bar(width: CGFloat) -> some View {
        let readEdge = audioPageIndex.map { edge(of: $0, width: width) }
        let tickX = edge(of: shownIndex, width: width)

        return ZStack(alignment: .leading) {
            Color.clear

            if let readEdge {
                // Two tones of the one orange, laid over one another and
                // crossfaded. Not a gradient being swapped: the lit band is
                // simply brought up over the resting one, which is a change
                // of state you can watch happen rather than a moment that
                // has already passed by the time you look.
                ZStack {
                    read(theme.accentRestC)
                    read(theme.accentLitC)
                        .opacity(viewModel.audio.isPlaying ? 1 : 0)
                }
                .frame(width: max(0, readEdge))
            }

            // The reading edge, alive while it speaks — and for a moment
            // after it does not.
            if grainShowing, let readEdge {
                Grain(stopped: grainStopped)
                    .frame(width: Grid.x(9))
                    .offset(x: readEdge - Grid.x(9))
                    .allowsHitTesting(false)
            }

            // Where you are, whether the voice put you here or your thumb
            // did, and always standing at the end of its page — so on the page
            // being read it closes the orange rather than sitting in it. A
            // chapter of one page has no position to show.
            //
            // Lit rather than ink: a black rule cuts the band in two, which is
            // not what a position is. It is the one bright thing on the bar
            // instead, with a little of its own light spilling either side so
            // it reads against the orange it stands in and against the pale
            // strip it has not reached yet.
            if pageCount > 1 {
                let tick = dragging ? tickWidth : 2.5
                Rectangle()
                    .fill(theme.accentEdgeC)
                    .frame(width: tick)
                    .shadow(color: theme.accentEdgeC.opacity(0.9), radius: 2.5)
                    .shadow(color: theme.accentEdgeC.opacity(0.5), radius: 5)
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
        // Let up and down over half a second. A transport control is a
        // switch, and a switch that answers instantly answers with a flash.
        .animation(.easeInOut(duration: 0.5), value: viewModel.audio.isPlaying)
        .animation(.interactiveSpring(response: 0.3, dampingFraction: 0.85), value: shownIndex)
        .animation(.interactiveSpring(response: 0.25, dampingFraction: 0.8), value: dragging)
        .allowsHitTesting(false)
    }

    /// The band itself, in one tone. Lighter at the start of the chapter
    /// than at the reading edge, so the bar has a direction.
    private func read(_ tone: Color) -> some View {
        Rectangle()
            .fill(LinearGradient(colors: [tone.opacity(0.82), tone],
                                 startPoint: .leading, endPoint: .trailing))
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
struct PressScale: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.92 : 1)
            .animation(.interactiveSpring(response: 0.2, dampingFraction: 0.7),
                       value: configuration.isPressed)
    }
}

extension View {
    /// Liquid Glass where the system has it, a material where it does not.
    @ViewBuilder func glassy<S: InsettableShape>(stroke: Color, shape: S,
                                                interactive: Bool = true) -> some View {
        if #available(iOS 26.0, *) {
            self.glassEffect(interactive ? .regular.interactive() : .regular, in: shape)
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

/// The reading edge, grained.
///
/// Not sparks and not snow: a grain so fine it is a change of surface rather
/// than anything on it. There were scratched film lines over it for a while
/// too, and they were wrong — a band nine units wide is not enough room for a
/// worn print, and a line across it is a thing to look at.
///
/// It is at full strength where the voice has got to and gone entirely a
/// thumb's width to the left of that, so the band is a gradient into the
/// orange and never an object lying on it. The whole of it travels leftwards,
/// back over the words already said, while the grain itself crawls — a print
/// running through a gate.
///
/// Stopping the voice does not switch it off. A reel does not stop when the
/// motor does: the field keeps its place, loses its speed over about half a
/// second and goes out while it is still moving. Both the travel and the
/// renewal hang off one clock, so slowing that clock slows the whole field
/// together and nothing jumps.
///
/// Drawn in one `Canvas` from a hash of each cell's place in the field,
/// column by column: nothing is allocated per frame and the figure is the
/// same on every device.
private struct Grain: View {

    /// When the voice stopped, if it has. Nil while it is speaking.
    let stopped: Date?

    /// Plain white and plain black, at the strength of a breath. Grain has
    /// no colour of its own — it is the surface the picture is on, and the
    /// moment it takes a tint it becomes part of the picture.
    private static let white = Color(white: 1)
    private static let black = Color(white: 0)

    /// A point. Grain any coarser stops being a surface and starts being a
    /// pattern, and a pattern is something to look at.
    private static let cell: CGFloat = 1
    /// Points a second the field travels — slow enough that it is noticed
    /// only once the eye is already there.
    private static let drift: CGFloat = 11
    /// How often the grain renews. Film is twenty-four; this is less, and
    /// is as fast as a surface needs to crawl.
    private static let fps: Double = 18
    /// How long the field takes to lose its speed once the voice stops.
    private static let coast: Double = 0.5
    /// And how long until there is nothing left of it. Longer than the
    /// coast, so the last of it is still moving when it goes.
    private static let runDown: Double = 1.1
    /// When the field can be taken down: a little past the end of it, so
    /// what is removed is already nothing.
    static var runDownMilliseconds: Int { Int(runDown * 1000) + 50 }

    var body: some View {
        TimelineView(.animation(minimumInterval: 1 / Self.fps)) { timeline in
            let now = timeline.date.timeIntervalSinceReferenceDate
            // One clock for the whole field. While the voice speaks it is
            // the wall clock; once it stops, the clock itself slows to a
            // halt, which carries the travel and the crawl down with it.
            let since = stopped.map { max(0, now - $0.timeIntervalSinceReferenceDate) }
            let t: Double = {
                guard let since, let stopped else { return now }
                return stopped.timeIntervalSinceReferenceDate
                     + Self.coast * (1 - exp(-since / Self.coast))
            }()
            // Gone by the end of the run-down, and squared so it leaves
            // quickly and then takes its time about the last of it.
            let left = since.map { max(0, 1 - $0 / Self.runDown) } ?? 1
            let strength = left * left

            Canvas(opaque: false, rendersAsynchronously: true) { context, size in
                guard size.width > 0, size.height > 0, strength > 0.004 else { return }
                let cell = Self.cell
                // One column over, so sliding the field never bares an edge.
                let columns = Int(ceil(size.width / cell)) + 1
                let rows = Int(ceil(size.height / cell))

                // The cells stay where they are; which part of the field each
                // one shows is what moves. Whole cells step through the index
                // and the remainder is slid, so the travel is smooth rather
                // than a stutter from cell to cell.
                let travel = CGFloat(t) * Self.drift
                let whole = (travel / cell).rounded(.down)
                let slide = travel - whole * cell
                let column0 = Int(whole)
                let face = Int(t * Self.fps)

                for cx in 0..<columns {
                    let x = CGFloat(cx) * cell - slide
                    // Into the orange on the left, full at the edge. Squared
                    // rather than steeper: a gradient long enough that the
                    // band has no side to it.
                    let ramp = min(max((x + cell) / size.width, 0), 1)
                    let reach = Double(ramp * ramp)
                    guard reach > 0.03 else { continue }
                    let column = cx + column0

                    // Two fields over one another: one
                    // that only travels, so the drift can be seen, and one
                    // that is new every frame, so it crawls. Either alone is
                    // wrong — a field that only travels is a texture being
                    // slid across the screen, and one that is wholly new
                    // every frame holds still however fast you move it.
                    var lit = Path(), shade = Path()
                    for cy in 0..<rows {
                        let v = Self.hash(column, cy, 0) * 0.55
                              + Self.hash(column, cy, face) * 0.45
                        let rect = CGRect(x: x, y: CGFloat(cy) * cell,
                                          width: cell, height: cell)
                        if v > 0.82 { lit.addRect(rect) }
                        else if v < 0.18 { shade.addRect(rect) }
                    }
                    context.opacity = reach * strength * 0.15
                    context.fill(lit, with: .color(Self.white))
                    context.opacity = reach * strength * 0.11
                    context.fill(shade, with: .color(Self.black))
                }
            }
        }
    }
}

extension Grain {
    /// A number in 0..<1 for a place in the field, the same on every device
    /// and in every launch. Three rounds of the usual mixer: anything less
    /// and the grain stands in rows.
    fileprivate static func hash(_ x: Int, _ y: Int, _ t: Int) -> Double {
        var h = UInt64(bitPattern: Int64((x &* 73856093) ^ (y &* 19349663) ^ (t &* 83492791)))
        h ^= h >> 33
        h = h &* 0xff51_afd7_ed55_8ccd
        h ^= h >> 33
        h = h &* 0xc4ce_b9fe_1a85_ec53
        h ^= h >> 33
        return Double(h & 0xFFFF) / Double(0xFFFF)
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
