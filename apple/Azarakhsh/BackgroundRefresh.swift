import BackgroundTasks
import Foundation
import AzarakhshKit

/// Serializes task completion between the sync callback and the expiration handler.
private final class CompletionGate {
    private let lock = NSLock()
    private var finished = false

    func finish(_ action: () -> Void) {
        lock.lock()
        if finished {
            lock.unlock()
            return
        }
        finished = true
        lock.unlock()
        action()
    }
}

/// Registers the single opportunistic background refresh task. The system decides when it runs.
final class BackgroundRefresh {
    static let shared = BackgroundRefresh()
    static let taskId = "io.github.sudosz.azarakhsh.refresh"

    func register() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: Self.taskId, using: nil) { task in
            guard let refreshTask = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            self.handle(refreshTask)
        }
    }

    func schedule() {
        let request = BGAppRefreshTaskRequest(identifier: Self.taskId)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        do {
            try BGTaskScheduler.shared.submit(request)
        } catch {
            // The simulator and disabled Background App Refresh reject requests.
            print("Background refresh not scheduled: \(error.localizedDescription)")
        }
    }

    private func handle(_ task: BGAppRefreshTask) {
        schedule()
        let gate = CompletionGate()
        let completion = SyncCompletion { success in
            gate.finish {
                WatchSync.shared.push()
                task.setTaskCompleted(success: success)
            }
        }
        let work = DispatchWorkItem {
            IosPlatformKt.syncIos(callback: completion)
        }
        task.expirationHandler = {
            work.cancel()
            gate.finish {
                task.setTaskCompleted(success: false)
            }
        }
        DispatchQueue.global(qos: .utility).async(execute: work)
    }
}
