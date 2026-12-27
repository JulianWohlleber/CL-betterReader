import Foundation

/// Loads whichever book the shelf has open.
///
/// The parse is expensive — sentence segmentation over a couple of million
/// characters — so each book keeps its own cache beside the app and is parsed
/// again only when that cache is missing or stale. Everything is keyed by the
/// book's id, which is what lets two books be read in parallel without one
/// losing the other's place.
@MainActor
final class BookStore: ObservableObject {

    enum State {
        case loading
        case failed(String)
        case ready(ParsedBook)
    }

    @Published private(set) var state: State = .loading
    /// The book currently loaded, so views can ask what they are reading.
    @Published private(set) var current: BookRef?

    /// Bumped when the shape of the parsed model changes, so an old cache on a
    /// device is discarded instead of silently kept.
    private static let format = 5

    private var task: Task<Void, Never>?

    nonisolated static func cacheURL(for bookID: String) -> URL {
        Shelf.supportDirectory.appendingPathComponent("book-\(bookID)-v\(format).json")
    }

    func load(_ ref: BookRef) {
        guard current?.id != ref.id else { return }
        task?.cancel()
        current = ref
        state = .loading
        task = Task { [weak self] in
            guard let self else { return }
            if let cached = await Self.cached(ref) {
                guard !Task.isCancelled else { return }
                self.state = .ready(cached)
                return
            }
            guard let data = Self.corpusData(for: ref) else {
                self.state = .failed("The text for “\(ref.title)” is missing.")
                return
            }
            let built = await Self.build(data)
            guard !Task.isCancelled else { return }
            switch built {
            case .some(let book):
                Task.detached { try? JSONEncoder().encode(book).write(to: Self.cacheURL(for: ref.id), options: .atomic) }
                self.state = .ready(book)
            case .none:
                self.state = .failed("“\(ref.title)” could not be read.")
            }
        }
    }

    /// Throw the parsed cache away; the next load rebuilds it.
    nonisolated static func forget(_ bookID: String) {
        try? FileManager.default.removeItem(at: cacheURL(for: bookID))
    }

    // MARK: - Sources

    private static func corpusData(for ref: BookRef) -> Data? {
        switch ref.origin {
        case .bundled(let resource):
            guard let url = Bundle.main.url(forResource: resource, withExtension: "json") else { return nil }
            return try? Data(contentsOf: url)
        case .imported(let file):
            return try? Data(contentsOf: Shelf.supportDirectory.appendingPathComponent(file))
        }
    }

    private nonisolated static func cached(_ ref: BookRef) async -> ParsedBook? {
        await withCheckedContinuation { continuation in
            DispatchQueue.global(qos: .userInitiated).async {
                guard let data = try? Data(contentsOf: cacheURL(for: ref.id)) else {
                    continuation.resume(returning: nil); return
                }
                continuation.resume(returning: try? JSONDecoder().decode(ParsedBook.self, from: data))
            }
        }
    }

    private nonisolated static func build(_ data: Data) async -> ParsedBook? {
        await withCheckedContinuation { continuation in
            DispatchQueue.global(qos: .userInitiated).async {
                continuation.resume(returning: try? CorpusBuilder.build(from: data))
            }
        }
    }
}
