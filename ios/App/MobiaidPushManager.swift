import Foundation
import UIKit
import UserNotifications

/// APNs（Apple の通知の仕組み）の許可・登録・停止・バッジ
final class MobiaidPushManager: NSObject {
    static let shared = MobiaidPushManager()

    private(set) var apnsToken: String?
    private(set) var permission: UNAuthorizationStatus = .notDetermined
    private let enabledKey = "mobiaid_native_push_enabled"
    private var appVersion: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? ""
    }

    private(set) var isEnabled: Bool {
        get { UserDefaults.standard.bool(forKey: enabledKey) }
        set { UserDefaults.standard.set(newValue, forKey: enabledKey) }
    }

    func restoreIfEnabled() {
        guard isEnabled else { return }
        UNUserNotificationCenter.current().getNotificationSettings { settings in
            guard settings.authorizationStatus == .authorized
                    || settings.authorizationStatus == .provisional
                    || settings.authorizationStatus == .ephemeral else { return }
            DispatchQueue.main.async {
                UIApplication.shared.registerForRemoteNotifications()
            }
        }
    }

    func refreshState(completion: @escaping ([String: Any]) -> Void) {
        UNUserNotificationCenter.current().getNotificationSettings { settings in
            let status = settings.authorizationStatus
            // 答えは別のスレッドに届く。中の値は画面と同じスレッド（main）だけで読み書きする
            DispatchQueue.main.async {
                self.permission = status
                let granted = status == .authorized || status == .provisional || status == .ephemeral
                if self.isEnabled && granted && self.apnsToken == nil {
                    UIApplication.shared.registerForRemoteNotifications()
                    self.waitForStateToken(status: status, completion: completion)
                    return
                }
                completion(self.statePayload(status))
            }
        }
    }

    private func statePayload(_ status: UNAuthorizationStatus) -> [String: Any] {
        return [
            "permission": permissionString(status),
            "provider": "apns",
            "platform": "ios",
            "installation_id": MobiaidInstallationID.get(),
            "app_version": appVersion,
            "enabled": isEnabled,
            "registered": false,
            "token_present": isEnabled && apnsToken != nil,
            "token": isEnabled ? (apnsToken ?? "") : ""
        ]
    }

    private func waitForStateToken(
        status: UNAuthorizationStatus,
        attempt: Int = 0,
        completion: @escaping ([String: Any]) -> Void
    ) {
        if apnsToken != nil || attempt >= 20 {
            completion(statePayload(status))
            return
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
            self.waitForStateToken(status: status, attempt: attempt + 1, completion: completion)
        }
    }

    func enable(completion: @escaping (Result<[String: Any], Error>) -> Void) {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .badge, .sound]) { granted, error in
            DispatchQueue.main.async {
                if let error {
                    completion(.failure(error))
                    return
                }
                guard granted else {
                    self.isEnabled = false
                    completion(.failure(NSError(domain: "MOBIAID", code: 1, userInfo: [
                        NSLocalizedDescriptionKey: "notification permission denied"
                    ])))
                    return
                }
                self.isEnabled = true
                UIApplication.shared.registerForRemoteNotifications()
                self.waitForToken(completion: completion)
            }
        }
    }

    func didRegister(deviceToken: Data) {
        apnsToken = deviceToken.map { String(format: "%02x", $0) }.joined()
    }

    func didFailToRegister(_ error: Error) {
        apnsToken = nil
        print("[MOBIAID push] APNs registration failed:", error)
    }

    func disable(completion: @escaping ([String: Any]) -> Void) {
        isEnabled = false
        // 2026-10-25：ログアウト・通知の停止のときは、通知センターに残っている前の人の通知とバッジも消す
        // （次にこの端末を使う人が、前の人の通知を押して前の人の画面へ進もうとしないように）
        UNUserNotificationCenter.current().removeAllDeliveredNotifications()
        clearBadge()
        DispatchQueue.main.async {
            UIApplication.shared.unregisterForRemoteNotifications()
            self.apnsToken = nil
            completion([
                "permission": self.permissionString(self.permission),
                "provider": "apns",
                "platform": "ios",
                "installation_id": MobiaidInstallationID.get(),
                "enabled": false
            ])
        }
    }

    func setBadge(_ count: Int) {
        UNUserNotificationCenter.current().setBadgeCount(max(0, count))
    }

    func clearBadge() {
        setBadge(0)
    }

    private func waitForToken(attempt: Int = 0, completion: @escaping (Result<[String: Any], Error>) -> Void) {
        if let token = apnsToken, !token.isEmpty {
            completion(.success([
                "permission": "granted",
                "provider": "apns",
                "platform": "ios",
                "installation_id": MobiaidInstallationID.get(),
                "app_version": appVersion,
                "enabled": true,
                "token": token
            ]))
            return
        }
        guard attempt < 40 else {
            completion(.failure(NSError(domain: "MOBIAID", code: 2, userInfo: [
                NSLocalizedDescriptionKey: "APNs token unavailable"
            ])))
            return
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
            self.waitForToken(attempt: attempt + 1, completion: completion)
        }
    }

    private func permissionString(_ status: UNAuthorizationStatus) -> String {
        switch status {
        case .authorized, .provisional, .ephemeral: return "granted"
        case .denied: return "denied"
        case .notDetermined: return "notDetermined"
        @unknown default: return "unknown"
        }
    }
}
