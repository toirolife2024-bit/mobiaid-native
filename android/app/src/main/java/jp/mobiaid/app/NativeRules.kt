package jp.mobiaid.app

import java.net.URI

/** 画面に依存しない判定だけを集めたもの（端末なしで試験できる） */
object NativeRules {
    /** 端末の「戻る」を押したとき、画面へ先に聞く。画面が案内を閉じたときだけ true（部品の無い画面では false） */
    const val BACK_SCRIPT = "(function(){try{return typeof window.MOBIAID_NATIVE_BACK==='function'&&window.MOBIAID_NATIVE_BACK()===true}catch(e){return false}})()"

    /** 通知・リンクから開いてよいのは、モビエイドの中のページだけ */
    fun internalPath(raw: String?): String? {
        val path = raw?.trim() ?: return null
        if (!path.startsWith("/") || path.startsWith("//") || path.startsWith("/\\") || path.length > 2000) return null
        if (path.any { it.code < 0x20 || it.code == 0x7f }) return null
        return path
    }

    // 通知の行き先の形。サーバーが作る形だけを受け付ける
    private val NOTICE = Regex("/([a-z0-9-]{1,60}\\.html(\\?[A-Za-z0-9_]{1,60}=[A-Za-z0-9_-]{1,64}(&[A-Za-z0-9_]{1,60}=[A-Za-z0-9_-]{1,64})*)?)?")
    private val SECRET_KEYS = setOf("access_token", "refresh_token", "token", "token_hash", "code", "password", "t")

    /** 通知を押したときの行き先。形が違うもの・ログイン用の秘密の値が付いたものは、モビエイドホームにする */
    fun noticePath(raw: String?): String {
        val path = raw ?: return AppProfile.HOME
        if (path.length > 2000 || !NOTICE.matches(path)) return AppProfile.HOME
        val keys = path.substringAfter('?', "").split('&').map { it.substringBefore('=').lowercase() }
        return if (keys.any { it in SECRET_KEYS }) AppProfile.HOME else path
    }

    private val NOTICE_TAG = Regex("mobiaid-[0-9]{1,18}")

    /**
     * 同じ通知が2回届いたか（Google の送り直しなど）。番号は1つの通知に1つだけ付くので、一度出した番号は二度と鳴らさない。
     * recent：最近出した番号（新しい順・カンマ区切り）。戻り値は、覚え直す内容。すでに出したものなら null
     */
    fun rememberNotice(recent: String?, tag: String): String? {
        if (!NOTICE_TAG.matches(tag)) return recent ?: ""   // 番号の無い通知は止めない
        val list = (recent ?: "").split(',').filter { it.isNotEmpty() }
        return if (tag in list) null else (listOf(tag) + list).take(100).joinToString(",")
    }

    /** 端末の機能を呼べるページかどうか。プロトコル・ホスト・ポートがすべて一致したときだけ */
    fun sameOrigin(origin: String, url: String?): Boolean {
        val a = runCatching { URI(origin) }.getOrNull() ?: return false
        val b = runCatching { URI(url ?: return false) }.getOrNull() ?: return false
        if (b.userInfo != null || a.host == null || b.host == null) return false
        return a.scheme.equals(b.scheme, true) && a.host.equals(b.host, true) && port(a) == port(b)
    }

    private fun port(u: URI): Int = if (u.port != -1) u.port else if (u.scheme.equals("https", true)) 443 else 80

    fun safeFileName(raw: String): String {
        val name = raw.replace(Regex("[\\\\/\\u0000-\\u001f\\u007f:*?\"<>|]+"), "_").trim().trimStart('.').take(180)
        return name.ifBlank { AppProfile.FILE_PREFIX + "-file" }
    }

    /** 支払い・カード変更・契約のページ。アプリからは開かない（請求書と領収書のファイルだけは開ける） */
    fun isPaymentPage(url: String?): Boolean {
        val u = runCatching { URI(url ?: return false) }.getOrNull() ?: return url?.contains("stripe", true) == true
        val host = u.host?.lowercase()?.trimEnd('.') ?: return false
        if (listOf("stripe.com", "stripe.network", "link.com").none { host == it || host.endsWith(".$it") }) return false
        val document = host == "files.stripe.com" || (host == "pay.stripe.com" && Regex("/invoice/.+/pdf").matches(u.path ?: ""))
        return !(document && u.scheme.equals("https", true) && u.port == -1 && u.userInfo == null)
    }

    /** サーバーの障害の番号か（ページが無い・権限が無いは、画面の案内をそのまま見せる） */
    fun serverDown(status: Int): Boolean = status in 500..599

    fun externalAllowed(scheme: String?): Boolean = scheme?.lowercase() in setOf("https", "http", "tel", "mailto")

    /** 配信処理がブラウザ版と同じ部品で作った文だけを通す。印が無い・長すぎる・制御文字や文字の向きを変える記号があるときは null */
    fun noticeText(version: String?, title: String?, body: String?): Pair<String, String>? {
        fun ok(value: String?, max: Int, lines: Boolean) = !value.isNullOrBlank() && value.length <= max && value.none {
            (it.isISOControl() && !(lines && it == '\n')) || it in '\u2028'..'\u202E' || it in '\u2066'..'\u2069'
        }
        return if (version == NotificationPresenter.TEXT_VERSION && ok(title, 160, false) && ok(body, 300, true)) title!! to body!! else null
    }
}
