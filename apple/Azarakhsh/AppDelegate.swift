import UIKit
import UserNotifications
import AzarakhshKit

final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        AppleBootstrap.configure()
        UNUserNotificationCenter.current().delegate = self
        WatchSync.shared.activate()
        BackgroundRefresh.shared.register()
        BackgroundRefresh.shared.schedule()
        refreshNow()
        return true
    }

    func applicationDidEnterBackground(_ application: UIApplication) {
        BackgroundRefresh.shared.schedule()
    }

    /// Recomputes local alerts from saved state. Provider sync is driven by the shared UI
    /// on foreground and by the background task when the system grants it.
    func refreshNow() {
        DispatchQueue.global(qos: .utility).async {
            IosPlatformKt.refreshIos()
            DispatchQueue.main.async {
                WatchSync.shared.push()
            }
        }
    }

    // Lets local test and reminder alerts present while the app is in the foreground.
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .sound, .list])
    }
}
