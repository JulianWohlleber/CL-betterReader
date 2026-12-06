import Foundation
import Combine

/// What has actually been read aloud, sentence by sentence.
///
/// Progress is kept per *sentence* rather than as a furthest-point mark,
/// because the reader does not move in one direction: you can tap into the
/// middle of a chapter, come back later, and leave gaps behind. A single
/// "furthest sentence" would claim everything before it had been heard.
///
/// A sentence counts as read when its clip has been played to the end — not
/// when it starts, and not when the eye passes over it.
///
/// One bit per sentence. The whole book is some 18,500 sentences, so the state
/// is about 2.3 KB and can simply be written out whenever it changes.
@MainActor
final class ReadingProgress: ObservableObject {

    /// Bumped whenever a sentence is marked, so views can observe progress
    /// without the store having to publish the bitmap itself.
    @Published private(set) var revision = 0

    private var words: [UInt64]
    private var sentenceCount = 0
    private var saveTask: Task<Void, Never>?

    /// Per book: two books must not overwrite each other's reading.
    private var bookID = ""
    private var key: String { "progress.\(bookID).v1" }

    init() { words = [] }

    /// Point the store at a book, writing out whatever the last one had.
    func use(bookID newID: String) {
        guard newID != bookID else { return }
        if !bookID.isEmpty { save() }
        saveTask?.cancel()
        bookID = newID
        words = []
        if let data = UserDefaults.standard.data(forKey: key) {
            words = data.withUnsafeBytes { Array($0.bindMemory(to: UInt64.self)) }
        }
        revision &+= 1
    }

    /// Called once the book is known, so the bitmap can grow to fit it.
    func attach(sentenceCount count: Int) {
        sentenceCount = count
        let needed = (count + 63) / 64
        if words.count < needed {
            words.append(contentsOf: repeatElement(0, count: needed - words.count))
        }
    }

    // MARK: - Reading

    func isSpoken(_ sentenceID: Int) -> Bool {
        let index = sentenceID >> 6
        guard sentenceID >= 0, index < words.count else { return false }
        return words[index] & (1 << UInt64(sentenceID & 63)) != 0
    }

    /// How much of a stretch of the book has been heard, from 0 to 1.
    func fraction(from first: Int, through last: Int) -> Double {
        guard last >= first, first >= 0 else { return 0 }
        var spoken = 0
        for id in first...last where isSpoken(id) { spoken += 1 }
        return Double(spoken) / Double(last - first + 1)
    }

    /// Where reading would pick up again: the first sentence in the range that
    /// has not been heard. A chapter heard to the end starts over, because
    /// there is no "where I left off" left in it.
    func resumePoint(from first: Int, through last: Int) -> Int {
        guard last >= first, first >= 0 else { return max(0, first) }
        for id in first...last where !isSpoken(id) { return id }
        return first
    }

    func isComplete(from first: Int, through last: Int) -> Bool {
        guard last >= first, first >= 0 else { return false }
        for id in first...last where !isSpoken(id) { return false }
        return true
    }

    // MARK: - Writing

    func markSpoken(_ sentenceID: Int) {
        let index = sentenceID >> 6
        guard sentenceID >= 0, index < words.count else { return }
        let bit: UInt64 = 1 << UInt64(sentenceID & 63)
        guard words[index] & bit == 0 else { return }       // already known
        words[index] |= bit
        revision &+= 1
        scheduleSave()
    }

    /// Forget everything. Offered because a reader may want to start the book
    /// again rather than see it permanently marked as done.
    func reset() {
        guard words.contains(where: { $0 != 0 }) else { return }
        words = Array(repeating: 0, count: words.count)
        revision &+= 1
        scheduleSave()
    }

    /// Sentences are marked several times a minute; the file does not need to
    /// be written that often. A short coalescing delay keeps it to one write
    /// per burst, and the state is small enough that losing the last few
    /// seconds of it on a crash costs nothing worth protecting.
    private func scheduleSave() {
        saveTask?.cancel()
        saveTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(2))
            guard !Task.isCancelled, let self else { return }
            self.save()
        }
    }

    private func save() {
        guard !bookID.isEmpty else { return }
        let data = words.withUnsafeBufferPointer { Data(buffer: $0) }
        UserDefaults.standard.set(data, forKey: key)
    }
}
