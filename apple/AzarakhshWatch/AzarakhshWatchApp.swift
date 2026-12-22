import SwiftUI

@main
struct AzarakhshWatchApp: App {
    @StateObject private var session = WatchSession.shared

    var body: some Scene {
        WindowGroup {
            WatchContentView()
                .environmentObject(session)
                .onAppear { session.activate() }
        }
    }
}
