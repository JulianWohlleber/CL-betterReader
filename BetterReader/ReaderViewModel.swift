import Foundation
import Combine
import SwiftUI

/// Keeps the *audio* position and the *view* position apart.
///
/// Both are sentence ids; the view layer turns them into pages, because only it
/// knows how big a page is. The rules from the brief:
/// - swiping moves the view only, never the audio
/// - tapping a sentence moves the audio there
/// - play first returns to the page the audio is on
@MainActor
final class ReaderViewModel: ObservableObject {

    let book: ParsedBook
    let audio: AudioReader

    /// The first sentence of the page on screen.
    @Published var viewSentenceID: Int = 0
    /// False while the reader is browsing away from the voice.
    @Published var followingAudio = true

    private var cancellables: Set<AnyCancellable> = []

    init(book: ParsedBook, ref: BookRef, reader: AudioReader? = nil) {
        self.book = book
        self.audio = reader ?? AudioReader()
        audio.attach(book: book, ref: ref)
        viewSentenceID = audio.currentSentenceID

        // `audio` is a nested ObservableObject, so its changes do not reach this
        // view model's observers by themselves. Republish the slow signals only:
        // the word marker ticks many times a second and the page view observes
        // `audio` directly for it.
        Publishers.Merge3(audio.$isPlaying.map { _ in () },
                          audio.$isPaused.map { _ in () },
                          audio.$isPreparing.map { _ in () })
            .receive(on: DispatchQueue.main)
            .sink { [weak self] in self?.objectWillChange.send() }
            .store(in: &cancellables)

        audio.$currentSentenceID
            .receive(on: DispatchQueue.main)
            .sink { [weak self] id in
                guard let self else { return }
                self.objectWillChange.send()
                if self.followingAudio, self.viewSentenceID != id {
                    self.viewSentenceID = id
                }
            }
            .store(in: &cancellables)
    }

    // MARK: Derived

    var viewChapterID: Int { book.sentence(withID: viewSentenceID)?.chapterID ?? 0 }
    var audioChapterID: Int { book.sentence(withID: audio.currentSentenceID)?.chapterID ?? 0 }
    var heading: String { book.heading(forSentence: viewSentenceID) }
    var isBrowsing: Bool { !followingAudio }
    var sectionMarks: (index: Int, count: Int) { book.sectionPosition(forSentence: viewSentenceID) }

    /// The chapter the *voice* is in, which is what the player names — not the
    /// one the eye has wandered to.
    var audioChapterTitle: String {
        guard let chapter = book.chapter(withID: book.chapterID(ofSentence: audio.currentSentenceID) ?? 0)
        else { return "" }
        return chapter.title.isEmpty
            ? "\(chapter.part.displayName) \(chapter.number)"
            : chapter.title
    }

    /// Where this chapter sits in the book — the rail under the marks.
    var chapterPosition: (index: Int, count: Int) {
        let index = book.chapters.firstIndex { $0.id == viewChapterID } ?? 0
        return (index, max(1, book.chapters.count))
    }

    // MARK: Interactions

    /// The finger moved the page. The audio keeps going wherever it was.
    func browsed(toSentence id: Int, holdsAudio: Bool) {
        viewSentenceID = id
        followingAudio = holdsAudio
    }

    /// A tap in the running text moves the audio to that sentence.
    func tapped(sentenceID: Int) {
        audio.seek(to: sentenceID)
        viewSentenceID = sentenceID
        followingAudio = true
    }

    /// Play reads the page in front of you.
    ///
    /// The brief had it the other way round — play pulled the eye back to the
    /// voice — and in the hand that is wrong: you turn to a page in order to
    /// hear *it*, and having the book jump somewhere else the moment you press
    /// play loses the place you just found. So the voice comes to the page, and
    /// the chip in the player is the way back to where the voice had been.
    ///
    /// `id` is the first sentence of the page on screen, or nil when the voice
    /// is already somewhere on that page: a pause in the middle of a page
    /// resumes mid-page rather than starting it again.
    func pressedPlay(fromSentence id: Int? = nil) {
        if let id, id != audio.currentSentenceID { audio.seek(to: id) }
        followingAudio = true
        viewSentenceID = id ?? audio.currentSentenceID
        audio.play()
    }

    func pressedPause() { audio.pause() }

    func returnToAudio() {
        followingAudio = true
        viewSentenceID = audio.currentSentenceID
    }

    /// From the chapter overview.
    /// `andPlay` is the difference between going to a place and being read to
    /// there: picking a chapter should move the eye, pressing its play button
    /// should move the voice.
    func jump(toSentence id: Int, andPlay play: Bool = false) {
        audio.seek(to: id)
        if play { audio.play() }
        viewSentenceID = id
        followingAudio = true
    }

    /// Turning the page past the end of a chapter — or back over its start,
    /// which lands on the last page of the chapter before it rather than on
    /// its first: you came from that direction, so that is where it continues.
    func openChapter(_ chapter: Chapter, atEnd: Bool = false) {
        let id = atEnd ? chapter.lastSentenceID : chapter.firstSentenceID
        viewSentenceID = id
        followingAudio = (audio.currentSentenceID == id)
    }
}
