import CoreLocation
import Foundation

/// Foreground-only location permission helper for the existing Web geolocation flow.
final class MobiaidLocationPermissionManager: NSObject, CLLocationManagerDelegate {
    static let shared = MobiaidLocationPermissionManager()

    private let manager = CLLocationManager()
    private var completion: ((Bool) -> Void)?

    override init() {
        super.init()
        manager.delegate = self
    }

    func ensureWhenInUse(completion: @escaping (Bool) -> Void) {
        let status = manager.authorizationStatus
        switch status {
        case .authorizedWhenInUse, .authorizedAlways:
            completion(true)
        case .denied, .restricted:
            completion(false)
        case .notDetermined:
            // 許可の画面が出ている間にもう一度呼ばれたときは、両方に答える
            let earlier = self.completion
            self.completion = { earlier?($0); completion($0) }
            manager.requestWhenInUseAuthorization()
        @unknown default:
            completion(false)
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        guard let completion else { return }
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways:
            self.completion = nil
            completion(true)
        case .denied, .restricted:
            self.completion = nil
            completion(false)
        case .notDetermined:
            break
        @unknown default:
            self.completion = nil
            completion(false)
        }
    }
}
