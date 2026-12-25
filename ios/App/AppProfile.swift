import Foundation

/// このアプリだけの値（Android の AppProfile.kt と同じ）。アプリごとに変わる値はここに集める
enum AppProfile {
    static let name = "モビエイド"
    static let filePrefix = "MOBIAID"
    /// 通知の行き先が使えないときに開く画面
    static let home = "/core.html"
    /// サーバーがアプリ用の部品を足すための目印（contract/bridge.json と同じ文字）
    static let userAgentMark = "MOBIAIDNative/1"
}
