import SwiftUI
import UniformTypeIdentifiers

/// The shelf, as a shelf: the books standing on their faces.
///
/// This is now the floor the app stands on rather than a list reached from
/// inside a book. A book opens *out of its cover* and shuts back into it, so
/// the cover has to be a real object on screen before the reading exists —
/// which is also why the rows went: a line of type is not something a page can
/// grow out of.
struct LibraryView: View {
    @ObservedObject var shelf: Shelf
    @ObservedObject var faces: Covers
    /// The space the covers and the opened book share, so the one can grow
    /// out of the other.
    let covers: Namespace.ID
    let onOpen: (BookRef) -> Void

    @Environment(\.colorScheme) private var scheme
    private var theme: RamsTheme { RamsTheme.current(scheme) }

    @State private var importing = false
    @State private var failure: String?

    private let columns = [GridItem(.flexible(), spacing: Grid.x(3)),
                           GridItem(.flexible(), spacing: Grid.x(3))]

    var body: some View {
        VStack(spacing: 0) {
            header
            ScrollView {
                LazyVGrid(columns: columns, alignment: .leading, spacing: Grid.x(4)) {
                    ForEach(shelf.books) { book in
                        tile(book)
                    }
                    addTile
                }
                .padding(.horizontal, Grid.margin)
                .padding(.top, Grid.x(3))
                .padding(.bottom, Grid.x(5))

                if let failure {
                    Text(failure)
                        .font(.rams(13))
                        .foregroundStyle(theme.accentC)
                        .padding(.horizontal, Grid.margin)
                        .padding(.bottom, Grid.x(3))
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        .background(theme.paperC.ignoresSafeArea())
        .fileImporter(isPresented: $importing,
                      allowedContentTypes: [UTType(filenameExtension: "epub") ?? .data,
                                            UTType("org.idpf.epub-container") ?? .data],
                      allowsMultipleSelection: false) { result in
            if case .success(let urls) = result, let url = urls.first { bring(in: url) }
        }
    }

    private var header: some View {
        HStack {
            Text("Library")
                .font(.ramsMedium(17))
                .foregroundStyle(theme.inkC)
            Spacer()
        }
        .padding(.horizontal, Grid.margin)
        .frame(height: Grid.x(7))
        .hairline(theme)
    }

    private func tile(_ book: BookRef) -> some View {
        Button {
            onOpen(book)
        } label: {
            VStack(alignment: .leading, spacing: Grid.x(1)) {
                BookCover(book: book, face: faces.face(of: book), theme: theme)
                    .shadow(color: .black.opacity(scheme == .dark ? 0.5 : 0.18),
                            radius: 10, y: 6)
                    .task { faces.look(for: book) }
                    // The place the book comes out of, and goes back into.
                    .matchedTransitionSource(id: book.id, in: covers)

                Text(book.title)
                    .font(.ramsMedium(13))
                    .foregroundStyle(theme.inkC)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)

                Text(book.id == shelf.openBookID ? "Reading" : book.author)
                    .font(.rams(11))
                    .foregroundStyle(book.id == shelf.openBookID ? theme.accentC : theme.inkMutedC)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .contextMenu {
            if book.isImported {
                Button("Remove", role: .destructive) { shelf.remove(book) }
            }
        }
    }

    private var addTile: some View {
        Button { importing = true } label: {
            VStack(alignment: .leading, spacing: Grid.x(1)) {
                AddCover(theme: theme)
                Text(" ").font(.ramsMedium(13))
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Add a book")
    }

    /// Read the file now rather than keeping a reference to it: a document
    /// picked elsewhere may not be readable later, and the book should survive
    /// the folder it came from being moved.
    private func bring(in url: URL) {
        failure = nil
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        do {
            // A book bought in Apple's reader sits on disk as a folder rather
            // than an archive, and is otherwise the same book.
            var folder: ObjCBool = false
            FileManager.default.fileExists(atPath: url.path, isDirectory: &folder)
            let imported = folder.boolValue
                ? try Epub.read(folder: url)
                : try Epub.read(try Data(contentsOf: url))
            let id = "import-\(UUID().uuidString.prefix(8).lowercased())"
            let file = "\(id).json"
            try imported.corpus.write(to: Shelf.supportDirectory.appendingPathComponent(file),
                                      options: .atomic)
            if let cover = imported.cover { Covers.keep(cover, for: id) }
            shelf.add(BookRef(id: id,
                              title: imported.title,
                              author: imported.author.isEmpty ? "Imported" : imported.author,
                              language: imported.language,
                              origin: .imported(file: file)))
        } catch {
            failure = error.localizedDescription
        }
    }
}

/// A book's face, drawn rather than fetched.
///
/// There is no artwork to show: the two shipped books have none and an EPUB's
/// own cover is not read in. So the cover is set, not illustrated — which is
/// what a Braun manual or a Vitsœ catalogue does anyway: the name of the thing,
/// one rule of colour, and the maker's name at the foot.
///
/// Everything is a fraction of the cover's width, so the same drawing serves a
/// thumbnail on the shelf and the full-size face it opens out of.
struct BookCover: View {
    let book: BookRef
    /// The book's own face, where it has one. Everything below is what to do
    /// when it does not.
    var face: UIImage?
    let theme: RamsTheme

    /// A number that does not change between launches. `hashValue` does — it
    /// is seeded per process — and a shelf whose books swap colour every time
    /// the app starts is not a shelf you learn the shape of.
    private var tone: Int {
        book.id.utf8.reduce(7) { ($0 &* 31 &+ Int($1)) & 0xFFFF }
    }

    /// Half the shelf is printed the other way round. Nothing else varies:
    /// two housings and one signal colour, as everywhere else in the app.
    private var inked: Bool { tone % 2 == 0 }

    private var ground: Color { inked ? theme.inkC : theme.paperC }
    private var type: Color { inked ? theme.paperC : theme.inkC }

    /// The bar is the one thing that differs from book to book by more than a
    /// letter, so it carries the whole of the variety: a third to a full width.
    private var bar: CGFloat { 0.32 + CGFloat(tone % 5) * 0.17 }

    var body: some View {
        if let face {
            Image(uiImage: face)
                .resizable()
                .aspectRatio(contentMode: .fill)
                .frame(maxWidth: .infinity)
                .aspectRatio(2.0 / 3.0, contentMode: .fit)
                .clipped()
                .overlay { Rectangle().stroke(theme.hairlineC, lineWidth: 0.5) }
        } else {
            drawn
        }
    }

    /// The face for a book that has none: set, not illustrated.
    private var drawn: some View {
        GeometryReader { geo in
            let w = geo.size.width
            VStack(alignment: .leading, spacing: 0) {
                Rectangle()
                    .fill(theme.accentC)
                    .frame(width: w * bar, height: max(2, w * 0.022))

                Text(book.title)
                    .font(.ramsMedium(w * 0.108))
                    .foregroundStyle(type)
                    .lineSpacing(w * 0.02)
                    .lineLimit(5)
                    .minimumScaleFactor(0.55)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, w * 0.1)

                Spacer(minLength: w * 0.06)

                Text(book.author)
                    .font(.rams(w * 0.058))
                    .foregroundStyle(inked ? theme.labelC : theme.inkMutedC)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(w * 0.11)
            .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
        }
        .aspectRatio(2.0 / 3.0, contentMode: .fit)
        .background(ground)
        // A book has an edge. On the inked covers it is the only thing holding
        // them off a dark page, and on paper it is the hairline used
        // everywhere else.
        .overlay {
            Rectangle().stroke(theme.hairlineC, lineWidth: 0.5)
        }
    }
}

/// The empty place at the end of the shelf.
struct AddCover: View {
    let theme: RamsTheme

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            VStack(alignment: .leading, spacing: 0) {
                Spacer()
                Text("Add")
                    .font(.ramsMedium(w * 0.108))
                    .foregroundStyle(theme.accentC)
                Text("EPUB")
                    .font(.ramsMedium(w * 0.058))
                    .tracking(w * 0.012)
                    .textCase(.uppercase)
                    .foregroundStyle(theme.inkMutedC)
                    .padding(.top, w * 0.03)
            }
            .padding(w * 0.11)
            .frame(width: geo.size.width, height: geo.size.height, alignment: .bottomLeading)
        }
        .aspectRatio(2.0 / 3.0, contentMode: .fit)
        .background(theme.paperC.opacity(0.4))
        .overlay {
            Rectangle().stroke(theme.hairlineC, style: StrokeStyle(lineWidth: 0.5, dash: [4, 4]))
        }
    }
}
