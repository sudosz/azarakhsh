import SwiftUI
import UIKit
import AzarakhshKit

@main
struct AzarakhshApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @Environment(\.scenePhase) private var scenePhase

    init() {
        // Must run before any compose view or watch push reads shared state.
        AppleBootstrap.configure()
    }

    var body: some Scene {
        WindowGroup {
            ComposeRoot()
                .ignoresSafeArea(.keyboard)
        }
        .onChange(of: scenePhase) { phase in
            switch phase {
            case .active:
                appDelegate.refreshNow()
                WatchSync.shared.push()
            case .background:
                BackgroundRefresh.shared.schedule()
            default:
                break
            }
        }
    }
}

/// Hosts the shared Compose Multiplatform UI from AzarakhshKit.
struct ComposeRoot: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
