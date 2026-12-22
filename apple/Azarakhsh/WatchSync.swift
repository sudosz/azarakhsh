import Foundation
import WatchConnectivity
import AzarakhshKit

/// Sends the shared summary and freshness to the paired watch over WatchConnectivity.
final class WatchSync: NSObject, WCSessionDelegate {
    static let shared = WatchSync()

    func activate() {
        guard WCSession.isSupported() else { return }
        let session = WCSession.default
        session.delegate = self
        session.activate()
    }

    /// Safe to call from any thread.
    func push() {
        guard WCSession.isSupported() else { return }
        let session = WCSession.default
        guard session.activationState == .activated else { return }
        let payload: [String: Any] = [
            "summary": IosPlatformKt.watchSummaryIos(),
            "status": IosPlatformKt.watchStatusIos(),
            "updatedAt": Date().timeIntervalSince1970 * 1000.0,
        ]
        do {
            try session.updateApplicationContext(payload)
        } catch {
            print("Watch context update failed: \(error.localizedDescription)")
        }
        if session.isReachable {
            session.sendMessage(payload, replyHandler: nil, errorHandler: nil)
        }
    }

    func session(
        _ session: WCSession,
        activationDidCompleteWith activationState: WCSessionActivationState,
        error: Error?
    ) {
        if activationState == .activated {
            DispatchQueue.main.async { self.push() }
        }
    }

    func sessionDidBecomeInactive(_ session: WCSession) {}

    func sessionDidDeactivate(_ session: WCSession) {
        session.activate()
    }
}
