import SwiftUI

/// Horizontal page browsing.
///
/// A `ScrollView` with `scrollTargetBehavior(.paging)` reads its position back
/// happily and ignores one being set: neither assigning the `scrollPosition`
/// binding nor `ScrollViewReader.scrollTo` moved it, so every page turn that
/// did not come from a finger — an edge tap, the scrubber, the chapter index,
/// the voice crossing a page break — changed the number and left the page
/// where it was.
///
/// A paged `TabView` follows its selection, which is the whole requirement.
/// It was tried once before and rejected for advancing two pages per flick,
/// but that was while the view position was a *sentence*: the binding wrote
/// back a sentence, the sentence resolved to a page, and the resolved page
/// fought the gesture mid-flick. Browsing is a page now, so the binding
/// carries exactly what the gesture produced and there is nothing to fight.
struct CarouselPager<Page: View>: View {
    let pageCount: Int
    let page: Int
    let didSwipe: (Int) -> Void
    @ViewBuilder let makePage: (Int) -> Page

    /// Held rather than derived. A binding that writes straight back reports
    /// a selection while the tab view is still settling, and that first report
    /// lands before the restored page does — which is how opening the book put
    /// you on page one of the chapter instead of where you stopped.
    @State private var selection = 0
    /// True while the selection is being brought in line with `page`.
    ///
    /// Without it the first layout reports a swipe nobody made: the pages are
    /// not measured yet, so the selection clamps to zero, and that zero is
    /// handed back as the reader's choice — overwriting the place the book was
    /// left at.
    @State private var syncing = false

    private var clamped: Int { min(max(page, 0), max(0, pageCount - 1)) }

    var body: some View {
        TabView(selection: $selection) {
            ForEach(0..<max(pageCount, 1), id: \.self) { index in
                // Not clipped here: the page between two chapters is a field
                // of colour that has to reach the physical edges, the status
                // bar included. A page of text clips itself.
                makePage(index)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .tag(index)
            }
        }
        .tabViewStyle(.page(indexDisplayMode: .never))
        .onAppear { sync() }
        .onChange(of: pageCount) { _, _ in sync() }
        // Set from outside: an edge tap, the scrubber, the index, the voice.
        .onChange(of: page) { _, _ in sync() }
        // Moved by a finger.
        .onChange(of: selection) { _, new in
            if syncing { syncing = false; return }
            guard new != page else { return }
            didSwipe(new)
        }
    }

    private func sync() {
        guard selection != clamped else { return }
        syncing = true
        selection = clamped
    }
}
