import Combine
import Foundation
import WatchConnectivity

/// Receives the summary and freshness mirrored from the phone's shared state.
final class WatchSession: NSObject, ObservableObject, WCSessionDelegate {
    static let shared = WatchSession()

    @Published var summary: String = ""
    @Published var status: String = "UNKNOWN"
    @Published var updatedAt: Double = 0
    @Published var received: Bool = false

    var connected: Bool { received && !summary.isEmpty }

    func activate() {
        guard WCSession.isSupported() else { return }
        let session = WCSession.default
        session.delegate = self
        if session.activationState == .notActivated {
            session.activate()
        } else if session.activationState == .activated {
            DispatchQueue.main.async { self.apply(session.receivedApplicationContext) }
        }
    }

    func session(
        _ session: WCSession,
        activationDidCompleteWith activationState: WCSessionActivationState,
        error: Error?
    ) {
        if activationState == .activated {
            DispatchQueue.main.async { self.apply(session.receivedApplicationContext) }
        }
    }

    func session(_ session: WCSession, didReceiveApplicationContext applicationContext: [String: Any]) {
        DispatchQueue.main.async { self.apply(applicationContext) }
    }

    func session(_ session: WCSession, didReceiveMessage message: [String: Any]) {
        DispatchQueue.main.async { self.apply(message) }
    }

    private func apply(_ context: [String: Any]) {
        guard let summary = context["summary"] as? String else { return }
        guard let timestamp = context["updatedAt"] as? Double, timestamp >= updatedAt else { return }
        self.summary = summary
        self.status = context["status"] as? String ?? "UNKNOWN"
        self.updatedAt = timestamp
        self.received = true
    }
}
