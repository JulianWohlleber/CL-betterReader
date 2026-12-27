import Foundation
import UIKit

/// One book the reader can open.
///
/// The id is also the storage key: reading position, progress and the parsed
/// cache all hang off it, which is what keeps two books from overwriting each
/// other's place.
struct BookRef: Identifiable, Hashable, Codable {

    enum Origin: Hashable, Codable {
        /// A corpus built at development time and shipped in the app.
        case bundled(resource: String)
        /// An EPUB the reader added, parsed into a corpus beside the app.
        case imported(file: String)
    }

    let id: String
    let title: String
    let author: String
    /// Decides which voice speaks it. espeak takes the same codes.
    let language: String
    let origin: Origin

    var isImported: Bool {
        if case .imported = origin { return true }
        return false
    }
}

/// What is on the shelf, and which book is open.
///
/// The shipped books are a constant; imported ones are discovered from disk, so
/// the shelf survives a reinstall of the app's state but not of the app itself.
@MainActor
final class Shelf: ObservableObject {

    @Published private(set) var books: [BookRef] = []
    /// The book the reader was last in. The app opens on it.
    @Published private(set) var openBookID: String

    private static let openKey = "shelf.openBook"
    private static let importIndex = "imported.json"

    static let shipped: [BookRef] = [
        // Technology
        BookRef(id: "networks",
                title: "The Wealth of Networks",
                author: "Yochai Benkler, 2006",
                language: "en-us",
                origin: .bundled(resource: "networks")),
        BookRef(id: "cathedral",
                title: "The Cathedral and the Bazaar",
                author: "Eric S. Raymond, 2000",
                language: "en-us",
                origin: .bundled(resource: "cathedral")),
        // Creativity
        BookRef(id: "freeculture",
                title: "Free Culture",
                author: "Lawrence Lessig, 2004",
                language: "en-us",
                origin: .bundled(resource: "freeculture")),
        BookRef(id: "intentions",
                title: "Intentions",
                author: "Oscar Wilde, 1891",
                language: "en-us",
                origin: .bundled(resource: "intentions")),
        // Art
        BookRef(id: "geistige",
                title: "Über das Geistige in der Kunst",
                author: "Wassily Kandinsky, 1912",
                language: "de",
                origin: .bundled(resource: "geistige")),
        BookRef(id: "vision",
                title: "Vision and Design",
                author: "Roger Fry, 1920",
                language: "en-us",
                origin: .bundled(resource: "vision")),
        // Communication
        BookRef(id: "controversy",
                title: "The Art of Controversy",
                author: "Arthur Schopenhauer, 1896",
                language: "en-us",
                origin: .bundled(resource: "controversy")),
        BookRef(id: "massen",
                title: "Massenpsychologie und Ich-Analyse",
                author: "Sigmund Freud, 1921",
                language: "de",
                origin: .bundled(resource: "massen")),
        BookRef(id: "faust",
                title: "Faust. Der Tragödie erster Teil",
                author: "Johann Wolfgang von Goethe, 1808",
                language: "de",
                origin: .bundled(resource: "faust")),
    ]

    init() {
        openBookID = UserDefaults.standard.string(forKey: Self.openKey) ?? Self.shipped[0].id
        reload()
        if !books.contains(where: { $0.id == openBookID }) {
            openBookID = books.first?.id ?? Self.shipped[0].id
        }
    }

    var openBook: BookRef {
        books.first { $0.id == openBookID } ?? Self.shipped[0]
    }

    func open(_ book: BookRef) {
        guard openBookID != book.id else { return }
        openBookID = book.id
        UserDefaults.standard.set(book.id, forKey: Self.openKey)
    }

    // MARK: - Imported books

    nonisolated static var supportDirectory: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let dir = base.appendingPathComponent("Books", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private var indexURL: URL { Self.supportDirectory.appendingPathComponent(Self.importIndex) }

    func reload() {
        var imported: [BookRef] = []
        if let data = try? Data(contentsOf: indexURL),
           let decoded = try? JSONDecoder().decode([BookRef].self, from: data) {
            imported = decoded
        }
        books = Self.shipped + imported
    }

    /// Put an imported book on the shelf. The corpus itself is already written.
    func add(_ book: BookRef) {
        var imported = books.filter(\.isImported)
        imported.removeAll { $0.id == book.id }
        imported.append(book)
        if let data = try? JSONEncoder().encode(imported) {
            try? data.write(to: indexURL, options: .atomic)
        }
        books = Self.shipped + imported
        open(book)
    }

    func remove(_ book: BookRef) {
        guard book.isImported else { return }          // the shipped ones stay
        var imported = books.filter(\.isImported)
        imported.removeAll { $0.id == book.id }
        if let data = try? JSONEncoder().encode(imported) {
            try? data.write(to: indexURL, options: .atomic)
        }
        if case .imported(let file) = book.origin {
            try? FileManager.default.removeItem(at: Self.supportDirectory.appendingPathComponent(file))
        }
        try? FileManager.default.removeItem(at: BookStore.cacheURL(for: book.id))
        UserDefaults.standard.removeObject(forKey: "position.\(book.id)")
        UserDefaults.standard.removeObject(forKey: "progress.\(book.id).v1")
        books = Self.shipped + imported
        if openBookID == book.id { openBookID = Self.shipped[0].id }
    }
}

/// Where a book's face comes from.
///
/// Three sources, in order of how much they know about the book:
///
/// 1. The book itself. An EPUB usually carries its own cover, and that is the
///    real one — it is what the publisher put on it. It is written out beside
///    the corpus at import, so it costs nothing afterwards.
/// 2. Open Library, for the books shipped with the app. They have no file to
///    carry a cover, and their titles are public facts rather than anything of
///    the reader's — which is why the lookup is *only* ever done for those.
///    A book the reader brought in is never named to anyone.
/// 3. Nothing, and then `BookCover` sets one.
///
/// Whatever is found is written to disk, so a book is looked up once ever.
@MainActor
final class Covers: ObservableObject {

    @Published private(set) var faces: [String: UIImage] = [:]
    private var asked: Set<String> = []

    nonisolated static var directory: URL {
        let dir = Shelf.supportDirectory.appendingPathComponent("Covers", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    nonisolated static func url(for id: String) -> URL {
        directory.appendingPathComponent("\(id).img")
    }

    /// A cover that came out of the book. Written at import, read ever after.
    nonisolated static func keep(_ data: Data, for id: String) {
        try? data.write(to: url(for: id), options: .atomic)
    }

    func face(of book: BookRef) -> UIImage? { faces[book.id] }

    /// Find this book's face, once. Safe to call from every redraw.
    func look(for book: BookRef) {
        guard faces[book.id] == nil, !asked.contains(book.id) else { return }
        asked.insert(book.id)

        if let data = try? Data(contentsOf: Self.url(for: book.id)),
           let image = UIImage(data: data) {
            faces[book.id] = image
            return
        }
        // Only the shipped books are asked about, and only once: an imported
        // book's title belongs to the reader, not to a search engine.
        guard !book.isImported else { return }
        Task { [weak self] in
            guard let image = await Self.fetch(book) else { return }
            await MainActor.run { self?.faces[book.id] = image }
        }
    }

    // MARK: - Open Library

    /// The author as a search engine would know them: "Goethe, 1808" is a
    /// line for a cover, not a name to look up.
    private static func searchable(_ author: String) -> String {
        guard let comma = author.lastIndex(of: ",") else { return author }
        let tail = author[author.index(after: comma)...].trimmingCharacters(in: .whitespaces)
        return Int(tail) == nil ? author : String(author[..<comma])
    }

    private static func fetch(_ book: BookRef) async -> UIImage? {
        var search = URLComponents(string: "https://openlibrary.org/search.json")
        search?.queryItems = [
            URLQueryItem(name: "title", value: book.title),
            URLQueryItem(name: "author", value: searchable(book.author)),
            URLQueryItem(name: "fields", value: "cover_i"),
            URLQueryItem(name: "limit", value: "8"),
        ]
        guard let url = search?.url else { return nil }

        var request = URLRequest(url: url)
        request.timeoutInterval = 12
        // A plain, generic client: the lookup says what it is for and nothing
        // about whose shelf it is.
        request.setValue("BookReader/1.0 (cover lookup)", forHTTPHeaderField: "User-Agent")

        guard let (data, _) = try? await URLSession.shared.data(for: request),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let docs = json["docs"] as? [[String: Any]],
              let id = docs.compactMap({ $0["cover_i"] as? Int }).first,
              let face = URL(string: "https://covers.openlibrary.org/b/id/\(id)-L.jpg"),
              let (bytes, response) = try? await URLSession.shared.data(from: face),
              (response as? HTTPURLResponse)?.statusCode == 200,
              // Open Library answers a missing cover with a 1×1 pixel rather
              // than a 404, so the picture itself has to be looked at.
              bytes.count > 2_000,
              let image = UIImage(data: bytes), image.size.width > 10
        else { return nil }

        keep(bytes, for: book.id)
        return image
    }
}
