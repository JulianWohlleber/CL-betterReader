import SwiftUI

/// The shelf, and the book standing open over it.
///
/// The library is the floor now, not a screen reached from inside a book. A
/// book is *presented* over it, out of its own cover, and closing it puts it
/// back on the shelf it came from — so the gesture of opening a book is the
/// book getting larger, which is the only thing opening a book has ever been.
///
/// The app still starts in the book it was last in: `reading` begins true, and
/// the shelf is behind it from the first frame, waiting.
struct RootView: View {
    @StateObject private var shelf = Shelf()
    @StateObject private var store = BookStore()
    /// One voice for the whole app, not one per opening. Closing a book stops
    /// the reading either way — attaching a book stops whatever was being said
    /// — but the engine, the audio session and the synthesiser outlive it.
    @StateObject private var audio = AudioReader()
    /// The faces of the books, looked up once and kept.
    @StateObject private var faces = Covers()

    /// False for the first instant only. The app still opens in the book it
    /// was last in — but the shelf has to exist before the book can come out
    /// of it, and presenting in the frame the app launches in leaves the zoom
    /// with no cover to grow from, so it falls back to the middle of the
    /// screen and stays that way for the rest of the session.
    @State private var reading = false
    @Namespace private var covers

    @Environment(\.colorScheme) private var scheme
    private var theme: RamsTheme { RamsTheme.current(scheme) }

    var body: some View {
        LibraryView(shelf: shelf,
                    faces: faces,
                    covers: covers,
                    onOpen: { book in
                        shelf.open(book)
                        reading = true
                    })
            .fullScreenCover(isPresented: $reading) {
                opened
                    .navigationTransition(.zoom(sourceID: shelf.openBookID, in: covers))
            }
            .background(theme.paperC.ignoresSafeArea())
            .task {
                store.load(shelf.openBook)
                try? await Task.sleep(for: .milliseconds(120))
                reading = true
            }
            .onChange(of: shelf.openBookID) { _, _ in store.load(shelf.openBook) }
    }

    /// What the open book shows: itself, while it loads, or why it could not
    /// be loaded.
    @ViewBuilder
    private var opened: some View {
        switch store.state {
        case .ready(let book):
            ReaderScreen(book: book,
                         ref: shelf.openBook,
                         shelf: shelf,
                         reader: audio,
                         onLibrary: { reading = false })
                .id(shelf.openBookID)      // a different book is a different reader
        case .loading:
            WaitingView(title: shelf.openBook.title)
        case .failed(let message):
            FailureView(message: message)
        }
    }
}

private struct WaitingView: View {
    let title: String
    @Environment(\.colorScheme) private var scheme
    private var theme: RamsTheme { RamsTheme.current(scheme) }

    var body: some View {
        VStack(alignment: .leading, spacing: Grid.x(1)) {
            Spacer()
            Text("Opening").panelLabel(theme)
            Text(title)
                .font(.ramsMedium(22))
                .foregroundStyle(theme.inkC)
            Rectangle()
                .fill(theme.accentC)
                .frame(width: Grid.x(5), height: 2)
                .padding(.top, Grid.x(2))
            Spacer()
        }
        .padding(.horizontal, Grid.margin)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.paperC.ignoresSafeArea())
    }
}

private struct FailureView: View {
    let message: String
    @Environment(\.colorScheme) private var scheme
    private var theme: RamsTheme { RamsTheme.current(scheme) }

    var body: some View {
        VStack(alignment: .leading, spacing: Grid.x(1)) {
            Spacer()
            Text("Cannot open").panelLabel(theme)
            Text(message)
                .font(.rams(17))
                .foregroundStyle(theme.inkC)
            Spacer()
        }
        .padding(.horizontal, Grid.margin)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.paperC.ignoresSafeArea())
    }
}
