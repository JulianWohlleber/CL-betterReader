import SwiftUI

@main
struct BetterReaderApp: App {
    var body: some Scene {
        WindowGroup {
            // The shelf and the loaded book live in RootView: which book is
            // open is one piece of state, and nothing above it needs to know.
            RootView()
        }
    }
}
