package jp.mobiaid.app

/**
 * このアプリだけの値。アプリごとに変わる値はここに集める
 * （識別名・Web のアドレスは build.gradle.kts、アプリ名・画像・リンクの範囲は AndroidManifest.xml と res/）
 */
object AppProfile {
    const val NAME = "モビエイド"
    const val FILE_PREFIX = "MOBIAID"
    const val COLOR = 0xFF2563A6.toInt()
    /** 通知の行き先が使えないときに開く画面 */
    const val HOME = "/core.html"
    /** サーバーがアプリ用の部品を足すための目印（contract/bridge.json と同じ文字） */
    const val USER_AGENT_MARK = "MOBIAIDNative/1"
}
