import Foundation

/// アプリを入れた端末ごとの番号（通知の送り先の整理に使う）。
/// バックアップから別の端末へ復元されて、2台が同じ番号にならないように、バックアップの対象から外した場所に置く。
enum MobiaidInstallationID {
    private static let lock = NSLock()

    static func get() -> String {
        lock.lock()
        defer { lock.unlock() }
        let manager = FileManager.default
        guard var folder = try? manager.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
            .appendingPathComponent("Installation", isDirectory: true) else { return fallback }
        let file = folder.appendingPathComponent("id")
        if let saved = try? String(contentsOf: file, encoding: .utf8), saved.hasPrefix("ios-") { return saved }
        let value = "ios-" + UUID().uuidString.lowercased()
        do {
            try manager.createDirectory(at: folder, withIntermediateDirectories: true)
            excludeFromBackup(&folder)
            try value.write(to: file, atomically: true, encoding: .utf8)
            return value
        } catch { return fallback }
    }

    /// 書き込めないときだけ使う、起動している間だけの番号
    private static let fallback = "ios-" + UUID().uuidString.lowercased()

    static func excludeFromBackup(_ url: inout URL) {
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? url.setResourceValues(values)
    }

    /// 画面の保存領域（ログイン情報を含む）も、バックアップと機種変更のコピーに入れない
    static func excludeWebDataFromBackup() {
        guard var web = FileManager.default.urls(for: .libraryDirectory, in: .userDomainMask).first?
            .appendingPathComponent("WebKit", isDirectory: true) else { return }
        try? FileManager.default.createDirectory(at: web, withIntermediateDirectories: true)
        excludeFromBackup(&web)
    }
}
