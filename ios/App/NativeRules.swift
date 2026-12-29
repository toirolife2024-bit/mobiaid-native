import Foundation

/// 画面に依存しない判定だけを集めたもの（Android の NativeRules.kt と同じ規則）
enum NativeRules {
    static func internalPath(_ raw: String?) -> String? {
        guard let path = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
              path.hasPrefix("/"), !path.hasPrefix("//"), !path.hasPrefix("/\\"), path.count <= 2000,
              !path.unicodeScalars.contains(where: { $0.value < 0x20 || $0.value == 0x7f }) else { return nil }
        return path
    }

    /// 通知を押したときの行き先。形が違うもの・ログイン用の秘密の値が付いたものは、モビエイドホームにする
    static func noticePath(_ raw: String?) -> String {
        let home = AppProfile.home
        let shape = "\\A/([a-z0-9-]{1,60}\\.html(\\?[A-Za-z0-9_]{1,60}=[A-Za-z0-9_-]{1,64}(&[A-Za-z0-9_]{1,60}=[A-Za-z0-9_-]{1,64})*)?)?\\z"
        guard let raw, raw.utf8.count <= 2000, raw.range(of: shape, options: .regularExpression) != nil else { return home }
        let secrets: Set<String> = ["access_token", "refresh_token", "token", "token_hash", "code", "password", "t"]
        let query = raw.split(separator: "?", maxSplits: 1).dropFirst().first ?? ""
        let hasSecret = query.split(separator: "&").contains { secrets.contains(($0.split(separator: "=").first ?? "").lowercased()) }
        return hasSecret ? home : raw
    }

    static func sameOrigin(_ origin: URL, _ url: URL?) -> Bool {
        guard let url, url.user == nil, let host = url.host, let own = origin.host else { return false }
        return url.scheme?.lowercased() == origin.scheme?.lowercased()
            && host.lowercased() == own.lowercased() && port(url) == port(origin)
    }

    private static func port(_ url: URL) -> Int { url.port ?? (url.scheme?.lowercased() == "https" ? 443 : 80) }

    /// 支払い・カード変更・契約のページ。アプリからは開かない（請求書と領収書のファイルだけは開ける）
    static func isPaymentPage(_ url: URL) -> Bool {
        guard var host = url.host?.lowercased() else { return false }
        if host.hasSuffix(".") { host.removeLast() }
        guard ["stripe.com", "stripe.network", "link.com"].contains(where: { host == $0 || host.hasSuffix("." + $0) }) else { return false }
        let document = host == "files.stripe.com"
            || (host == "pay.stripe.com" && url.path.hasPrefix("/invoice/") && url.path.hasSuffix("/pdf"))
        return !(document && url.scheme?.lowercased() == "https" && url.port == nil && url.user == nil)
    }

    /// サーバーの障害の番号か（ページが無い・権限が無いは、画面の案内をそのまま見せる）
    static func serverDown(_ status: Int) -> Bool { (500...599).contains(status) }

    static func safeFileName(_ raw: String) -> String {
        let bad = CharacterSet(charactersIn: "/\\:*?\"<>|").union(.controlCharacters)
        let joined = raw.components(separatedBy: bad).filter { !$0.isEmpty }.joined(separator: "_")
        let name = String(joined.trimmingCharacters(in: .whitespaces).drop(while: { $0 == "." }).prefix(180))
        return name.trimmingCharacters(in: .whitespaces).isEmpty ? AppProfile.filePrefix + "-file" : name
    }

    static func shouldRelock(enabled: Bool, leftAt: TimeInterval?, now: TimeInterval) -> Bool {
        guard enabled else { return false }
        guard let leftAt else { return true }
        return now < leftAt || now - leftAt >= 60
    }
}
