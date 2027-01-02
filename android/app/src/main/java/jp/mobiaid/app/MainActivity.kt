package jp.mobiaid.app

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

/** モビエイドの画面（Web）を表示し、通知・写真・共有・印刷・ロックなど端末の機能だけを受け持つ */
class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var pushManager: MobiaidPushManager
    // 2026-10-25：onCreate の中の変数だと、端末の機能の呼び出し（location.ensurePermission）から使えずビルドが止まった。画面のメンバーにする
    private lateinit var locationPermissionLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>
    // 本番は https://app.mobiaid-app.com。検証用（debug）のビルドだけ、手元のサーバーへ向けられる
    private val origin = BuildConfig.WEB_ORIGIN
    private lateinit var root: FrameLayout
    private lateinit var appLock: AppLock
    private var errorView: View? = null
    private var loadFailed = false   // 今の読み込みが失敗したか（失敗の案内を、開けたときだけ片付けるため）
    private var serverErrorUrl: String? = null   // 障害の番号が返ったページ。番号の知らせは onPageStarted より先に届く（Android 16 のエミュレーターで確認）
    private var quickRetries = 0
    private var pendingGeolocation: (() -> Unit)? = null
    private lateinit var geolocationLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>
    private var networkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private var pendingDeepLink: String? = null
    // 2026-10-24：今のページの画面側がリンクを受け取れる状態か（runtime.ready で true、読み込みが始まるたびに false）
    @Volatile private var runtimeReady = false
    private var lastDeliveredPath: String? = null
    private var lastDeliveredAt = 0L
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    // 2026-10-25：写真の撮影で選んだときの一時ファイル（カメラが書き込む先）。撮影しなかったら空のまま
    private var cameraPhotoUri: Uri? = null
    private var cameraPhotoFile: java.io.File? = null
    private var pendingLocationRequestId: String? = null
    private var printWebView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NotificationPresenter.createChannel(this)
        clearOldTemporaryFiles()

        // Android 15 以降は画面が端まで広がる。時計・操作ボタン・キーボードとモビエイドの画面が重ならないように余白を取る
        root = FrameLayout(this).apply { setBackgroundColor(android.graphics.Color.WHITE) }
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val types = androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout() or
                androidx.core.view.WindowInsetsCompat.Type.ime()
            val b = insets.getInsets(types)
            v.setPadding(b.left, b.top, b.right, b.bottom)
            androidx.core.view.WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        // 画面の土台ができてから呼ぶ（setContentView より先に呼ぶと Android 11 以降で落ちる。エミュレーターで確認）
        androidx.core.view.WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        appLock = AppLock(this, root) { if (::webView.isInitialized) webView else null }
        geolocationLauncher = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
        ) {
            val next = pendingGeolocation
            pendingGeolocation = null
            next?.invoke()
        }

        val fileChooserLauncher = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
        ) { result ->
            // まとめて選んだファイルは clipData に入る（parseResult だけだと1つしか渡らない WebView がある）
            val picked = result.data?.clipData?.takeIf { result.resultCode == RESULT_OK && it.itemCount > 0 }
                ?.let { clip -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }.toTypedArray() }
            var uris = picked?.takeIf { it.isNotEmpty() } ?: WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
            // カメラで撮ったときは結果のデータが空。一時ファイルに写真があればそれを渡す
            val photo = cameraPhotoFile
            if ((uris == null || uris.isEmpty()) && result.resultCode == RESULT_OK && photo != null && photo.length() > 0) {
                uris = cameraPhotoUri?.let { arrayOf(it) }
            }
            fileChooserCallback?.onReceiveValue(uris)
            fileChooserCallback = null
            cameraPhotoUri = null
            cameraPhotoFile = null
        }

        locationPermissionLauncher = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
        ) { result ->
            val granted = result[android.Manifest.permission.ACCESS_FINE_LOCATION] == true
                || result[android.Manifest.permission.ACCESS_COARSE_LOCATION] == true
            val requestId = pendingLocationRequestId
            pendingLocationRequestId = null
            if (requestId != null) {
                if (granted) respond(requestId, true, JSONObject().put("granted", true))
                else respond(requestId, false, code = "LOCATION_PERMISSION_DENIED", error = "location permission denied")
            }
        }

        lateinit var manager: MobiaidPushManager
        val permissionLauncher = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { granted ->
            manager.onNotificationPermissionResult(granted)
        }
        manager = MobiaidPushManager(this, permissionLauncher)
        pushManager = manager

        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)   // ストアに出すビルドでは必ず無効
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // 2026-10-25：アプリの目印。サーバーはこの目印のあるページにだけネイティブ用の起動スクリプトを足す（Web・PWA の表示は変えない）。
            // 目印は画面の行き先・表示にだけ使い、権限の判断には使わない
            settings.userAgentString = (settings.userAgentString ?: "") + " " + AppProfile.USER_AGENT_MARK
            android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                settings.safeBrowsingEnabled = true
            }
            webChromeClient = object : WebChromeClient() {
                override fun onJsAlert(
                    view: WebView?,
                    url: String?,
                    message: String?,
                    result: android.webkit.JsResult?
                ): Boolean {
                    androidx.appcompat.app.AlertDialog.Builder(this@MainActivity)
                        .setTitle(AppProfile.NAME)
                        .setMessage(message ?: "")
                        .setPositiveButton("OK") { _, _ -> result?.confirm() }
                        .setOnCancelListener { result?.cancel() }
                        .show()
                    return true
                }

                override fun onJsConfirm(
                    view: WebView?,
                    url: String?,
                    message: String?,
                    result: android.webkit.JsResult?
                ): Boolean {
                    androidx.appcompat.app.AlertDialog.Builder(this@MainActivity)
                        .setTitle(AppProfile.NAME)
                        .setMessage(message ?: "")
                        .setNegativeButton("キャンセル") { _, _ -> result?.cancel() }
                        .setPositiveButton("OK") { _, _ -> result?.confirm() }
                        .setOnCancelListener { result?.cancel() }
                        .show()
                    return true
                }

                override fun onJsPrompt(
                    view: WebView?,
                    url: String?,
                    message: String?,
                    defaultValue: String?,
                    result: android.webkit.JsPromptResult?
                ): Boolean {
                    val input = android.widget.EditText(this@MainActivity).apply {
                        setText(defaultValue ?: "")
                        setSelection(text?.length ?: 0)
                    }
                    androidx.appcompat.app.AlertDialog.Builder(this@MainActivity)
                        .setTitle(AppProfile.NAME)
                        .setMessage(message ?: "")
                        .setView(input)
                        .setNegativeButton("キャンセル") { _, _ -> result?.cancel() }
                        .setPositiveButton("OK") { _, _ -> result?.confirm(input.text?.toString() ?: "") }
                        .setOnCancelListener { result?.cancel() }
                        .show()
                    return true
                }

                override fun onGeolocationPermissionsShowPrompt(
                    origin: String?,
                    callback: android.webkit.GeolocationPermissions.Callback?
                ) {
                    if (!NativeRules.sameOrigin(this@MainActivity.origin, origin?.trimEnd('/'))) {
                        callback?.invoke(origin, false, false)
                        return
                    }
                    if (hasLocationPermission()) {
                        callback?.invoke(origin, true, false)
                        return
                    }
                    if (pendingGeolocation != null) {
                        callback?.invoke(origin, false, false)
                        return
                    }
                    // 位置の共有を始めたときに、はじめて端末の許可を聞く
                    pendingGeolocation = { callback?.invoke(origin, hasLocationPermission(), false) }
                    geolocationLauncher.launch(arrayOf(
                        android.Manifest.permission.ACCESS_FINE_LOCATION,
                        android.Manifest.permission.ACCESS_COARSE_LOCATION
                    ))
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    fileChooserCallback?.onReceiveValue(null)
                    fileChooserCallback = filePathCallback
                    val contentIntent = runCatching { fileChooserParams?.createIntent() }
                        .getOrNull()
                        ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "*/*"
                        }
                    if (fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE) contentIntent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    // 2026-10-25：画像を受け付ける欄では、写真の撮影も選べるようにする（capture 指定の欄は、WebView がそう伝えてきたときだけカメラを直接開く。Android 16 では選択画面が出る）。
                    // カメラ アプリに撮影を頼む方式なので、このアプリにカメラの権限は要らない
                    val accepts = fileChooserParams?.acceptTypes?.filter { it.isNotBlank() } ?: emptyList()
                    val wantsImage = accepts.isEmpty() || accepts.any { it.startsWith("image/") || it == "*/*" }
                    val cameraIntent = if (wantsImage) runCatching {
                        val dir = java.io.File(cacheDir, "native-share").apply { mkdirs() }
                        val file = java.io.File.createTempFile("mobiaid-photo-", ".jpg", dir)
                        val uri = androidx.core.content.FileProvider.getUriForFile(this@MainActivity, "$packageName.files", file)
                        cameraPhotoFile = file
                        cameraPhotoUri = uri
                        Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).apply {
                            putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
                            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    }.getOrNull() else null
                    val intent = when {
                        cameraIntent != null && fileChooserParams?.isCaptureEnabled == true -> cameraIntent
                        cameraIntent != null -> Intent.createChooser(contentIntent, "写真・ファイルを選ぶ").apply {
                            putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cameraIntent))
                        }
                        else -> contentIntent
                    }
                    return try {
                        fileChooserLauncher.launch(intent)
                        true
                    } catch (_: Throwable) {
                        fileChooserCallback?.onReceiveValue(null)
                        fileChooserCallback = null
                        false
                    }
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    runtimeReady = false
                    loadFailed = serverErrorUrl != null && url?.substringBefore('#') == serverErrorUrl
                    serverErrorUrl = null
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    // リンクは runtime.ready の合図のあとに渡す（ここでは渡さない）
                    // 「戻る」などで別の画面が開けたのに、「通信できません」の案内が上に残らないようにする
                    // serverErrorUrl はここで消さない：この知らせは前のページの分のことがあり、消すと次の onPageStarted が障害と分からず、案内が消える
                    if (!loadFailed) hideLoadError()
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val url = request?.url ?: return true
                    if (NativeRules.sameOrigin(origin, url.toString())) return false
                    openOutside(url)
                    return true
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: android.webkit.WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        // 原因を調べるための番号だけ。URL は書かない（合言葉が入ることがある）
                        android.util.Log.w("MOBIAID", "load error ${error?.errorCode} ${error?.description}")
                        loadFailed = true
                        showLoadError()
                    }
                }

                // 通信はできたのにサーバーが答えられないとき（障害・工事中）。英語のエラー画面で行き止まりにしない
                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: android.webkit.WebResourceResponse?
                ) {
                    val status = errorResponse?.statusCode ?: return
                    if (request?.isForMainFrame != true || !NativeRules.serverDown(status)) return
                    android.util.Log.w("MOBIAID", "server error $status")
                    loadFailed = true
                    serverErrorUrl = request.url.toString().substringBefore('#')
                    showLoadError(server = true)
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: android.webkit.RenderProcessGoneDetail?
                ): Boolean {
                    root.removeView(view)
                    view?.destroy()
                    recreate()
                    return true
                }
            }
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            showUnsupportedWebView()
            return
        }

        WebViewCompat.addWebMessageListener(
            webView,
            "MOBIAID_ANDROID_BRIDGE",
            setOf(origin)
        ) { _, message, sourceOrigin, isMainFrame, _ ->
            if (!isMainFrame) return@addWebMessageListener
            if (!NativeRules.sameOrigin(origin, sourceOrigin.toString())) return@addWebMessageListener
            // 2026-10-25：message.data は文字列以外（空）の場合がある。空なら何もしない（ビルドで型の誤りが分かった）
            val data = message.data ?: return@addWebMessageListener
            handleBridgeMessage(data)
        }

        root.addView(webView, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        webView.setDownloadListener { url, _, _, _, _ ->
            // blob: の書き出しは画面側が共有の画面へ渡す。ここへ来るのは通常の https のファイルだけ
            runCatching { Uri.parse(url) }.getOrNull()?.takeIf { it.scheme == "https" }?.let { openOutside(it) }
        }
        appLock.onCreate()

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!::webView.isInitialized) return leave()
                // 画面が案内を出しているときは、先に案内だけを閉じてもらう（contract の android_back）。
                // 答えが無い画面（読み込み中・止まっている）でも、少し待って必ず前の画面へ戻る
                var settled = false
                val settle = { handled: Boolean ->
                    if (!settled) {
                        settled = true
                        if (!handled && !isFinishing && !isDestroyed) goBack()
                    }
                }
                webView.evaluateJavascript(NativeRules.BACK_SCRIPT) { settle(it == "true") }
                webView.postDelayed({ settle(false) }, 400)
            }

            private fun goBack() = if (webView.canGoBack()) webView.goBack() else leave()

            private fun leave() {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })

        // 端末がアプリを一度片付けたあとは、前に見ていた画面へ戻す
        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) webView.loadUrl("$origin/")
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::webView.isInitialized) webView.saveState(outState)
    }

    override fun onStart() {
        super.onStart()
        appLock.onStart()
        NotificationPresenter.tidy(this)
    }

    override fun onStop() {
        appLock.onStop()
        super.onStop()
    }

    override fun onDestroy() {
        stopWaitingForNetwork()
        super.onDestroy()
    }

    private fun hasLocationPermission(): Boolean = listOf(
        android.Manifest.permission.ACCESS_FINE_LOCATION,
        android.Manifest.permission.ACCESS_COARSE_LOCATION
    ).any {
        androidx.core.content.ContextCompat.checkSelfPermission(this, it) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    /** 電話・メール・ほかのサイトは、端末のアプリに渡す。受け取るアプリが無い端末でも落ちないようにする */
    private fun openOutside(url: Uri): Boolean {
        if (!NativeRules.externalAllowed(url.scheme) || NativeRules.isPaymentPage(url.toString())) return false
        return runCatching { startActivity(Intent(Intent.ACTION_VIEW, url)) }.isSuccess
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleBridgeMessage(raw: String) {
            if (!isTrustedPage()) return
            val message = runCatching { JSONObject(raw) }.getOrNull() ?: return
            val action = message.optString("action")
            val requestId = message.optString("request_id").takeIf { it.isNotBlank() }
            when (action) {
                "runtime.ready" -> {
                    // ready は「リンクを受け取れる」という合図だけ。ログインや権限の判断には使わない
                    runtimeReady = true
                    quickRetries = 0
                    val pending = pendingDeepLink
                    if (pending != null && isTrustedPage()) {
                        pendingDeepLink = null
                        deliverDeepLink(pending)
                    }
                }
                "openExternal" -> {
                    val rawUrl = message.optString("url")
                    val url = runCatching { Uri.parse(rawUrl) }.getOrNull()
                    if (url != null && openOutside(url)) {
                        respond(requestId, true, JSONObject().put("opened", true))
                    } else respond(requestId, false, code = "INVALID_URL", error = "invalid external URL")
                }
                "push.getState" ->
                    pushManager.getState { state -> respond(requestId, true, JSONObject(state)) }

                "push.enable" ->
                    pushManager.enable { result ->
                        result.fold(
                            onSuccess = { state -> respond(requestId, true, JSONObject(state)) },
                            onFailure = { error -> respond(requestId, false, code = "PUSH_ENABLE_FAILED", error = error.message ?: "push enable failed") }
                        )
                    }

                "push.disable" ->
                    pushManager.disable { state -> respond(requestId, true, JSONObject(state)) }

                "badge.set" -> {
                    val count = message.optInt("count", 0)
                    pushManager.setBadge(count)
                    respond(requestId, true, JSONObject().put("count", count.coerceAtLeast(0)))
                }

                "badge.clear" -> {
                    pushManager.clearBadge()
                    respond(requestId, true, JSONObject().put("count", 0))
                }

                "location.ensurePermission" -> {
                    val fine = androidx.core.content.ContextCompat.checkSelfPermission(
                        this,
                        android.Manifest.permission.ACCESS_FINE_LOCATION
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    val coarse = androidx.core.content.ContextCompat.checkSelfPermission(
                        this,
                        android.Manifest.permission.ACCESS_COARSE_LOCATION
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    if (fine || coarse) {
                        respond(requestId, true, JSONObject().put("granted", true))
                    } else if (pendingLocationRequestId != null) {
                        respond(requestId, false, code = "LOCATION_PERMISSION_IN_PROGRESS", error = "location permission request already in progress")
                    } else {
                        pendingLocationRequestId = requestId
                        locationPermissionLauncher.launch(arrayOf(
                            android.Manifest.permission.ACCESS_FINE_LOCATION,
                            android.Manifest.permission.ACCESS_COARSE_LOCATION
                        ))
                    }
                }

                "clipboard.write" -> {
                    val value = message.optString("text")
                    if (value.length > 10_000) {
                        respond(requestId, false, code = "INVALID_CLIPBOARD_TEXT", error = "invalid clipboard text")
                    } else {
                        val manager = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        manager.setPrimaryClip(android.content.ClipData.newPlainText(AppProfile.NAME, value))
                        respond(requestId, true, JSONObject().put("copied", true))
                    }
                }

                "file.share" -> {
                    val raw = message.optString("base64")
                    val bytes = runCatching { android.util.Base64.decode(raw, android.util.Base64.DEFAULT) }.getOrNull()
                    if (bytes == null || bytes.isEmpty() || bytes.size > 5_000_000) {
                        respond(requestId, false, code = "INVALID_FILE", error = "invalid file payload")
                    } else {
                        val rawName = message.optString("filename", AppProfile.FILE_PREFIX + "-file").take(180)
                        val fileName = NativeRules.safeFileName(rawName)
                        val mime = message.optString("mime", "application/octet-stream").take(120)
                        val dir = java.io.File(cacheDir, "native-share").apply { mkdirs() }
                        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
                        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { runCatching { it.delete() } }
                        val file = java.io.File(dir, fileName)
                        runCatching {
                            file.writeBytes(bytes)
                            val uri = androidx.core.content.FileProvider.getUriForFile(
                                this,
                                packageName + ".files",
                                file
                            )
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = mime.ifBlank { "application/octet-stream" }
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(Intent.createChooser(share, "ファイルを共有・保存"))
                        }.onSuccess {
                            respond(requestId, true, JSONObject().put("presented", true))
                        }.onFailure {
                            respond(requestId, false, code = "FILE_SHARE_FAILED", error = it.message ?: "file share failed")
                        }
                    }
                }

                "document.printHtml" -> {
                    val html = message.optString("html")
                    val title = message.optString("title", AppProfile.NAME).take(120)
                    if (html.isBlank() || html.toByteArray(Charsets.UTF_8).size > 1_000_000) {
                        respond(requestId, false, code = "INVALID_PRINT_DOCUMENT", error = "invalid print document")
                    } else {
                        val printer = WebView(this).apply {
                            settings.javaScriptEnabled = false
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            webViewClient = object : WebViewClient() {
                                override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                                    view?.destroy()
                                    printWebView = null
                                    return true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    val manager = getSystemService(android.content.Context.PRINT_SERVICE) as android.print.PrintManager
                                    val adapter = createPrintDocumentAdapter(title.ifBlank { AppProfile.NAME })
                                    manager.print(title.ifBlank { AppProfile.NAME }, adapter, null)
                                    respond(requestId, true, JSONObject().put("presented", true))
                                }
                            }
                        }
                        printWebView = printer
                        printer.loadDataWithBaseURL(
                            "$origin/",
                            html,
                            "text/html",
                            "UTF-8",
                            null
                        )
                    }
                }

                "page.print" -> {
                    val title = message.optString("title", AppProfile.NAME).take(120).ifBlank { AppProfile.NAME }
                    val manager = getSystemService(android.content.Context.PRINT_SERVICE) as android.print.PrintManager
                    manager.print(title, webView.createPrintDocumentAdapter(title), null)
                    respond(requestId, true, JSONObject().put("presented", true))
                }

                "lock.getState" -> respond(requestId, true, lockState())

                "lock.set" -> appLock.setEnabled(message.optBoolean("enabled", false)) { ok, code ->
                    if (ok) respond(requestId, true, lockState())
                    else respond(requestId, false, code = code ?: "LOCK_FAILED", error = "app lock was not changed")
                }

                "session.signedOut" -> {
                    appLock.clear()
                    pushManager.clearBadge()
                    respond(requestId, true, lockState())
                }

                "device.getInfo" -> {
                    val packageInfo = packageManager.getPackageInfo(packageName, 0)
                    respond(
                        requestId,
                        true,
                        JSONObject()
                            .put("platform", "android")
                            .put("os_version", android.os.Build.VERSION.RELEASE ?: "")
                            .put("app_version", packageInfo.versionName ?: "")
                            .put("build_number", if (android.os.Build.VERSION.SDK_INT >= 28) packageInfo.longVersionCode.toString() else @Suppress("DEPRECATION") packageInfo.versionCode.toString())
                            .put("installation_id", MobiaidInstallationId.get(this@MainActivity))
                    )
                }

                "device.openSettings" -> {
                    val intent = Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + packageName)
                    )
                    startActivity(intent)
                    respond(requestId, true, JSONObject().put("opened", true))
                }
                else -> respond(requestId, false, code = "UNKNOWN_ACTION", error = "unknown native action")
            }
    }

    private fun handleIntent(intent: Intent?) {
        val url = intent?.data ?: return
        if (!NativeRules.sameOrigin(origin, url.toString())) return
        val path = buildString {
            append(if (url.path.isNullOrBlank()) "/" else url.path)
            if (!url.query.isNullOrBlank()) append("?").append(url.query)
            if (!url.fragment.isNullOrBlank()) append("#").append(url.fragment)
        }
        queueDeepLink(path)
    }

    private fun showUnsupportedWebView() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Android System WebViewの更新が必要です")
            .setMessage("安全に${AppProfile.NAME}を利用するため、Android System WebViewまたはChromeを最新版に更新してから、もう一度アプリを開いてください。")
            .setNeutralButton("更新する") { _, _ ->
                val target = WebView.getCurrentWebViewPackage()?.packageName ?: "com.google.android.webview"
                openOutside(Uri.parse("https://play.google.com/store/apps/details?id=$target"))
                finish()
            }
            .setPositiveButton("閉じる") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    private fun lockState(): JSONObject =
        JSONObject().put("available", appLock.available()).put("enabled", appLock.enabled)

    /** 通信できないときの画面。つながったら自動で開き直す（入力途中の画面では出さない＝ページの読み込みに失敗したときだけ） */
    private fun showLoadError(server: Boolean = false) {
        if (errorView != null) return
        val box = if (server) CoverView.build(this, "ただいま開けません", "モビエイドが混み合っているか、\n点検中の可能性があります。\n少し待ってから、もう一度開いてください。", "もう一度開く") { retryLoad() }
        else CoverView.build(this, "通信できません", "電波やWi-Fiを確認してください。\nつながると自動で開きます。", "もう一度開く") { retryLoad() }
        // ロックの覆いより下、画面より上に置く
        root.addView(box, 1, FrameLayout.LayoutParams(-1, -1))
        errorView = box
        waitForNetwork()
        // 電波はあるのに一瞬だけ失敗したとき（回線の切り替わりなど）は、少し待って2回まで自動で開き直す
        val manager = getSystemService(android.net.ConnectivityManager::class.java)
        if (quickRetries < 2 && manager != null && online(manager)) {
            box.postDelayed({ if (errorView === box) { quickRetries++; retryLoad() } }, if (quickRetries == 0) 3_000L else 10_000L)
        }
    }

    private fun hideLoadError() {
        stopWaitingForNetwork()
        errorView?.let { root.removeView(it) }
        errorView = null
    }

    private fun retryLoad() {
        serverErrorUrl = null
        hideLoadError()
        val current = webView.url
        if (NativeRules.sameOrigin(origin, current)) webView.reload() else webView.loadUrl("$origin/")
    }

    private fun waitForNetwork() {
        if (networkCallback != null) return
        val manager = getSystemService(android.net.ConnectivityManager::class.java) ?: return
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            // 電波はあるのにサーバーへつながらないときに、読み込み直しを延々と繰り返さないように、
            // 「切れていたものがつながった」ときだけ開き直す（それ以外は「もう一度開く」を押してもらう）
            private var wasOffline = !online(manager)
            override fun onLost(network: android.net.Network) { wasOffline = true }
            override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) {
                if (!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) { wasOffline = true; return }
                if (!wasOffline) return
                wasOffline = false
                runOnUiThread { if (errorView != null) retryLoad() }
            }
        }
        runCatching { manager.registerDefaultNetworkCallback(callback) }.onSuccess { networkCallback = callback }
    }

    private fun online(manager: android.net.ConnectivityManager): Boolean =
        manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

    private fun stopWaitingForNetwork() {
        val callback = networkCallback ?: return
        networkCallback = null
        runCatching { getSystemService(android.net.ConnectivityManager::class.java)?.unregisterNetworkCallback(callback) }
    }

    /** 撮影・共有のために一時的に置いたファイルは、1日たったら消す（資格証や案件の書類を端末に残さない） */
    private fun clearOldTemporaryFiles() {
        val limit = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        java.io.File(cacheDir, "native-share").listFiles()?.filter { it.lastModified() < limit }?.forEach { it.delete() }
    }

    private fun isTrustedPage(): Boolean = NativeRules.sameOrigin(origin, webView.url)

    private fun respond(requestId: String?, ok: Boolean, result: JSONObject? = null, code: String? = null, error: String? = null) {
        if (requestId == null) return
        val detail = JSONObject().put("request_id", requestId).put("ok", ok)
        if (result != null) detail.put("result", result)
        if (code != null) detail.put("code", code)
        if (error != null) detail.put("error", error)
        val js = "window.dispatchEvent(new CustomEvent('mobiaid:native-response',{detail:" + detail.toString() + "}));"
        webView.post { webView.evaluateJavascript(js, null) }
    }

    fun queueDeepLink(path: String) {
        if (NativeRules.internalPath(path) == null) return
        if (!isTrustedPage() || !runtimeReady) {
            pendingDeepLink = path   // 最後に届いたものだけを残す
            if (!::webView.isInitialized || webView.url.isNullOrBlank()) {
                webView.loadUrl("$origin/")
            }
            return
        }
        deliverDeepLink(path)
    }

    fun deliverDeepLink(path: String) {
        if (NativeRules.internalPath(path) == null) return
        val now = System.currentTimeMillis()
        if (path == lastDeliveredPath && now - lastDeliveredAt < 2000) return
        lastDeliveredPath = path
        lastDeliveredAt = now
        val detail = JSONObject().put("target", path)
        val js = "window.dispatchEvent(new CustomEvent('mobiaid:native-deeplink',{detail:" + detail.toString() + "}));"
        webView.post { webView.evaluateJavascript(js, null) }
    }
}
