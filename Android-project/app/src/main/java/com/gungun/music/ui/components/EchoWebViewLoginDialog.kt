package com.gungun.music.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.gungun.music.data.extension.CookiePasteLogic
import com.gungun.music.data.extension.GoogleAuthLogic
import com.gungun.music.data.extension.OAuthCallbackLogic
import com.gungun.music.ui.theme.GungunSpacing
import com.gungun.music.ui.theme.GungunTheme
import dev.brahmkshatriya.echo.common.helpers.WebViewRequest
import dev.brahmkshatriya.echo.common.models.NetworkRequest
import dev.brahmkshatriya.echo.common.models.User
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Proven Google ServiceLogin entry for YouTube Music (the same shape other
 * YouTube Music clients load in a plain WebView). The extension's own
 * `v3/signin?...GlifWebSignIn` URL is the one users get stuck on, so for
 * Google flows Stereo loads this instead; the extension's stop-URL regex
 * (`music.youtube.com/...`) and cookie capture work unchanged.
 */
private const val GOOGLE_YOUTUBE_LOGIN_URL =
    "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube" +
        "&passive=true&continue=https%3A%2F%2Fmusic.youtube.com%2F"

/**
 * Expires only the Google/YouTube session cookies in the WebView jar, so
 * retrying YouTube sign-in does not sign the user out of other installed
 * cookie-authenticated sources. CookieManager cannot enumerate cookies, so
 * the known Google auth cookie names are expired on each Google/YouTube
 * host (host-only and domain variants).
 */
private fun clearGoogleYouTubeCookies() {
    val cm = CookieManager.getInstance()
    val names = listOf(
        "SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID", "APISID",
        "SID", "__Secure-3PSID", "__Secure-1PSID", "HSID", "SSID",
        "LOGIN_INFO", "SIDCC", "__Secure-3PSIDCC", "__Secure-1PSIDCC",
        "LSID", "ACCOUNT_CHOOSER", "GAPS", "OTZ", "NID", "CONSENT",
        "VISITOR_INFO1_LIVE", "PREF", "YSC", "DEVICE_INFO"
    )
    val hosts = listOf(
        "https://accounts.google.com", "https://www.google.com",
        "https://music.youtube.com", "https://www.youtube.com",
        "https://youtube.com"
    )
    val domains = listOf(".google.com", ".youtube.com")
    for (host in hosts) {
        for (name in names) {
            cm.setCookie(host, "$name=; Max-Age=0; Path=/")
            for (domain in domains) {
                cm.setCookie(host, "$name=; Max-Age=0; Path=/; Domain=$domain")
            }
        }
    }
    cm.flush()
}

/**
 * Decodes an inline `data:text/html` URL (base64 or URL-encoded) into plain HTML.
 * WebView can block top-level navigations to `data:` URLs on some versions, so the dialog
 * loads this HTML with [WebView.loadDataWithBaseURL] instead of [WebView.loadUrl].
 */
private fun decodeDataHtmlUrl(url: String): String? {
    if (!url.startsWith("data:", ignoreCase = true)) return null
    val comma = url.indexOf(',')
    if (comma <= 5) return null
    val header = url.substring(5, comma).lowercase()
    if (!header.startsWith("text/html")) return null
    val body = url.substring(comma + 1)
    return runCatching {
        if (header.contains(";base64")) {
            String(Base64.decode(body, Base64.DEFAULT), Charsets.UTF_8)
        } else {
            Uri.decode(body)
        }
    }.getOrNull()
}

/**
 * Full-screen WebView sign-in screen driven by an Echo [WebViewRequest]
 * (`Cookie`, `Headers`, or `Evaluate`). Renders as an in-app overlay in the
 * Activity window (not a Compose Dialog, where WebView can stay blank).
 *
 * Google/YouTube sign-in runs in a plain WebView with the default user
 * agent (no UA spoofing, no JS bridges — Google rejects those), captures
 * cookies from both youtube.com origins, and only completes once the
 * `SAPISID` cookie the source requires is present. If Google still blocks
 * the page, a cookie-paste route is offered so login can always complete.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EchoWebViewLoginDialog(
    title: String,
    request: WebViewRequest<List<User>>,
    onSuccess: (User) -> Unit,
    onDismiss: () -> Unit,
    onError: (String) -> Unit
) {
    val palette = GungunTheme.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var completingSignIn by remember { mutableStateOf(false) }
    var inFlight by remember { mutableStateOf(false) }
    var completed by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var googleBlocked by remember { mutableStateOf(false) }
    var showCookiePaste by remember { mutableStateOf(false) }
    var cookiePasteText by remember { mutableStateOf("") }
    var cookiePasteError by remember { mutableStateOf<String?>(null) }
    var cookiePasteBusy by remember { mutableStateOf(false) }
    val googleFlow = remember(request, title) {
        GoogleAuthLogic.isGoogleFlow(
            initialUrl = request.initialUrl.url,
            stopUrlPattern = request.stopUrlRegex.pattern,
            title = title
        )
    }
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    val intercepted = remember { CopyOnWriteArrayList<NetworkRequest>() }

    BackHandler(enabled = true) {
        when {
            showCookiePaste -> showCookiePaste = false
            googleBlocked -> googleBlocked = false
            else -> onDismiss()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                val view = webViewRef.value
                webViewRef.value = null
                view?.stopLoading()
                view?.removeAllViews()
                view?.destroy()
            }
        }
    }

    fun collectCookieString(url: String): String {
        val cm = CookieManager.getInstance()
        cm.flush()
        val direct = cm.getCookie(url).orEmpty()
        val relatedUrls = if (url.contains("youtube.com", ignoreCase = true) || googleFlow) {
            // SAPISID lives on .youtube.com; merge both origins, deduped.
            listOf("https://music.youtube.com", "https://www.youtube.com", url)
        } else {
            return direct
        }
        val merged = LinkedHashMap<String, String>()
        for (origin in relatedUrls) {
            cm.getCookie(origin).orEmpty().split(";").forEach { pair ->
                val trimmed = pair.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    merged[trimmed.substring(0, eq).trim()] = trimmed.substring(eq + 1).trim()
                }
            }
        }
        return if (merged.isNotEmpty()) {
            merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
        } else {
            direct
        }
    }

    fun needsMoreCookies(url: String, cookie: String): Boolean {
        // OAuth redirects carry the result in the URL (code/error), typically
        // on a loopback callback that never has cookies. Waiting for cookies
        // there hangs sign-in forever, so complete immediately instead.
        if (OAuthCallbackLogic.shouldSkipCookieGate(url)) return false
        if (googleFlow) {
            // The YouTube source rejects login without SAPISID; capturing
            // cookies before it is set is a silent login failure.
            return !CookiePasteLogic.hasSapisid(cookie)
        }
        return cookie.isBlank()
    }

    fun finishWithUsers(view: WebView?, users: List<User>?) {
        val chosen = users?.firstOrNull()
        if (chosen != null) {
            completed = true
            view?.stopLoading()
            onSuccess(chosen)
        } else {
            inFlight = false
            completingSignIn = false
        }
    }

    fun tryComplete(view: WebView?, url: String, allowEval: Boolean) {
        if (completed || inFlight) return
        if (!request.stopUrlRegex.containsMatchIn(url)) return

        completingSignIn = true
        inFlight = true
        val netReq = NetworkRequest(url = url)

        when (request) {
            is WebViewRequest.Cookie -> {
                scope.launch {
                    if (OAuthCallbackLogic.shouldSkipCookieGate(url)) {
                        val res = runCatching {
                            withContext(Dispatchers.IO) { request.onStop(netReq, "") }
                        }
                        res.onSuccess { finishWithUsers(view, it) }
                            .onFailure { err ->
                                inFlight = false
                                completingSignIn = false
                                if (!completed) onError(err.message ?: "Sign-in failed.")
                            }
                        return@launch
                    }
                    // Cookies are set asynchronously after the redirect;
                    // poll for up to ~6s until the required cookie exists.
                    delay(250L)
                    var cookie = collectCookieString(url)
                    var attempts = 0
                    while (needsMoreCookies(url, cookie) && attempts < 24) {
                        delay(250L)
                        cookie = collectCookieString(url)
                        attempts++
                    }
                    if (needsMoreCookies(url, cookie)) {
                        // Not signed in yet (or cookies never arrived). Keep
                        // the dialog open; for Google flows offer the
                        // cookie-paste route instead of failing silently.
                        inFlight = false
                        completingSignIn = false
                        if (googleFlow) googleBlocked = true
                        return@launch
                    }
                    val res = runCatching {
                        withContext(Dispatchers.IO) { request.onStop(netReq, cookie) }
                    }
                    res.onSuccess { finishWithUsers(view, it) }
                        .onFailure { err ->
                            inFlight = false
                            completingSignIn = false
                            if (completed) return@onFailure
                            // Google flow: keep the cookie-paste fallback
                            // open; onError would close the whole dialog.
                            if (googleFlow) googleBlocked = true
                            else onError(err.message ?: "Sign-in failed.")
                        }
                }
            }
            is WebViewRequest.Headers -> {
                scope.launch {
                    delay(250L)
                    val res = runCatching {
                        withContext(Dispatchers.IO) { request.onStop(intercepted.toList()) }
                    }
                    res.onSuccess { finishWithUsers(view, it) }
                        .onFailure { err ->
                            inFlight = false
                            completingSignIn = false
                            if (!completed) onError(err.message ?: "Sign-in failed.")
                        }
                }
            }
            is WebViewRequest.Evaluate -> {
                if (!allowEval) {
                    inFlight = false
                    completingSignIn = false
                    return
                }
                view?.evaluateJavascript(request.javascriptToEvaluate) { raw ->
                    scope.launch {
                        val res = runCatching {
                            withContext(Dispatchers.IO) { request.onStop(netReq, raw) }
                        }
                        res.onSuccess { finishWithUsers(view, it) }
                            .onFailure { err ->
                                inFlight = false
                                completingSignIn = false
                                if (!completed) onError(err.message ?: "Sign-in failed.")
                            }
                    }
                }
            }
        }
    }

    fun submitPastedCookies() {
        val cookieRequest = request as? WebViewRequest.Cookie ?: return
        val normalized = CookiePasteLogic.normalize(cookiePasteText)
        when {
            normalized == null -> {
                cookiePasteError = "Cookie samajh nahi aayi. Poora cookie text paste karo " +
                    "(Header String ya Cookie-Editor JSON)."
                return
            }
            googleFlow && !CookiePasteLogic.hasSapisid(normalized) -> {
                cookiePasteError = "Is cookie me SAPISID= nahi hai — YouTube login iske bina " +
                    "nahi hoga. music.youtube.com par login karke wahi se cookie export karo."
                return
            }
        }
        cookiePasteError = null
        cookiePasteBusy = true
        scope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) {
                    cookieRequest.onStop(
                        NetworkRequest(url = "https://music.youtube.com/"),
                        normalized
                    )
                }
            }
            cookiePasteBusy = false
            res.onSuccess { users ->
                val chosen = users?.firstOrNull()
                if (chosen != null) {
                    completed = true
                    cookiePasteText = ""
                    onSuccess(chosen)
                } else {
                    cookiePasteError = "Cookie accept nahi hui — shayad expire ho gayi hai. " +
                        "Browser me dobara login karke fresh cookie paste karo."
                }
            }.onFailure { err ->
                cookiePasteError = err.message
                    ?: "Login fail ho gaya. Fresh cookie paste karke dobara try karo."
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GungunSpacing.md, vertical = GungunSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.primaryText,
                    modifier = Modifier.weight(1f)
                )
                if (request is WebViewRequest.Cookie) {
                    TextButton(onClick = { showCookiePaste = true }) {
                        Text("Cookie paste", color = palette.accent)
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close sign in",
                        tint = palette.primaryText
                    )
                }
            }
            if (loading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = palette.accent,
                    trackColor = palette.divider
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            ) {
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds(),
                    factory = { ctx ->
                        val webView = WebView(ctx).apply {
                            setBackgroundColor(palette.background.toArgb())
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.setSupportMultipleWindows(false)
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.cacheMode =
                                if (request.dontCache) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
                            // Plain WebView, default user agent: Google
                            // rejects spoofed/desktop UAs and JS bridges on
                            // its sign-in page. Only an extension-provided
                            // UA (non-Google flows) is honoured.
                            val initialUserAgent = request.initialUrl.headers.entries
                                .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                                ?.value
                            if (!googleFlow && !initialUserAgent.isNullOrBlank()) {
                                settings.userAgentString = initialUserAgent
                            }
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                            webChromeClient = WebChromeClient()

                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    loading = true
                                    loadError = null
                                    if (request is WebViewRequest.Evaluate) {
                                        request.javascriptToEvaluateOnPageStart?.let { js ->
                                            view?.evaluateJavascript(js, null)
                                        }
                                    }
                                    val u = url ?: return
                                    if (request.stopUrlRegex.containsMatchIn(u)) {
                                        completingSignIn = true
                                        if (OAuthCallbackLogic.isLoopbackCallback(u)) {
                                            view?.stopLoading()
                                        }
                                        if (request !is WebViewRequest.Evaluate) {
                                            tryComplete(view, u, allowEval = false)
                                        }
                                    }
                                }

                                override fun doUpdateVisitedHistory(
                                    view: WebView?,
                                    url: String?,
                                    isReload: Boolean
                                ) {
                                    super.doUpdateVisitedHistory(view, url, isReload)
                                    val u = url ?: return
                                    tryComplete(view, u, allowEval = true)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    loading = false
                                    val u = url ?: return
                                    if (googleFlow && GoogleAuthLogic.isGoogleAuthUrl(u)) {
                                        // Detect Google's "browser or app may
                                        // not be secure" block page and offer
                                        // the cookie-paste route.
                                        view?.evaluateJavascript(
                                            "(document.body ? document.body.innerText : '').slice(0, 4000)"
                                        ) { raw ->
                                            val text = raw
                                                ?.removeSurrounding("\"")
                                                ?.replace("\\n", " ")
                                            if (GoogleAuthLogic.looksLikeBlockedPage(text)) {
                                                googleBlocked = true
                                            }
                                        }
                                    }
                                    tryComplete(view, u, allowEval = true)
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    resourceRequest: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    super.onReceivedError(view, resourceRequest, error)
                                    val failedUrl = resourceRequest?.url?.toString().orEmpty()
                                    if (OAuthCallbackLogic.isLoopbackCallback(failedUrl) ||
                                        request.stopUrlRegex.containsMatchIn(failedUrl)
                                    ) {
                                        return
                                    }
                                    if (resourceRequest?.isForMainFrame == true) {
                                        loading = false
                                        loadError = error?.description?.toString()
                                            ?.takeIf { it.isNotBlank() }
                                            ?: "Could not load the sign-in page."
                                    }
                                }

                                override fun onReceivedHttpError(
                                    view: WebView?,
                                    resourceRequest: WebResourceRequest?,
                                    errorResponse: WebResourceResponse?
                                ) {
                                    super.onReceivedHttpError(view, resourceRequest, errorResponse)
                                    if (resourceRequest?.isForMainFrame == true) {
                                        val code = errorResponse?.statusCode ?: 0
                                        if (code >= 400) {
                                            loading = false
                                            loadError = "Sign-in page returned error $code."
                                        }
                                    }
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    resourceRequest: WebResourceRequest?
                                ): Boolean {
                                    val u = resourceRequest?.url?.toString() ?: return false
                                    if (request is WebViewRequest.Headers &&
                                        request.interceptUrlRegex.containsMatchIn(u)
                                    ) {
                                        val headers = resourceRequest.requestHeaders?.toMap().orEmpty()
                                        intercepted += NetworkRequest(url = u, headers = headers)
                                    }
                                    if (request.stopUrlRegex.containsMatchIn(u)) {
                                        completingSignIn = true
                                        if (OAuthCallbackLogic.shouldSkipCookieGate(u)) {
                                            tryComplete(view, u, allowEval = false)
                                            return true
                                        }
                                    }
                                    return false
                                }

                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    resourceRequest: WebResourceRequest?
                                ): WebResourceResponse? {
                                    val u = resourceRequest?.url?.toString()
                                    if (u != null && request is WebViewRequest.Headers &&
                                        request.interceptUrlRegex.containsMatchIn(u)
                                    ) {
                                        val headers = resourceRequest.requestHeaders?.toMap().orEmpty()
                                        intercepted += NetworkRequest(url = u, headers = headers)
                                    }
                                    return super.shouldInterceptRequest(view, resourceRequest)
                                }
                            }

                            webViewRef.value = this
                        }

                        val initialUrl = request.initialUrl.url
                        val inlineHtml = decodeDataHtmlUrl(initialUrl)
                        when {
                            inlineHtml != null -> {
                                webView.loadDataWithBaseURL(
                                    "https://example.com/", inlineHtml, "text/html", "utf-8", null
                                )
                            }
                            googleFlow && GoogleAuthLogic.isGoogleAuthUrl(initialUrl) -> {
                                webView.loadUrl(GOOGLE_YOUTUBE_LOGIN_URL)
                            }
                            else -> {
                                val extraHeaders = if (initialUrl.startsWith("http", ignoreCase = true)) {
                                    request.initialUrl.headers.filterKeys {
                                        !it.equals("User-Agent", ignoreCase = true)
                                    }
                                } else {
                                    emptyMap()
                                }
                                webView.loadUrl(initialUrl, extraHeaders)
                            }
                        }

                        FrameLayout(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            addView(
                                webView,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                    }
                )

                loadError?.let { message ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(palette.background),
                        contentAlignment = Alignment.Center
                    ) {
                        GlassCard(elevated = true) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(
                                    horizontal = GungunSpacing.lg,
                                    vertical = GungunSpacing.md
                                )
                            ) {
                                Text(
                                    text = "Sign-in page did not load",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.primaryText
                                )
                                Spacer(modifier = Modifier.height(GungunSpacing.xs))
                                Text(
                                    text = message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.secondaryText,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(GungunSpacing.md))
                                GlassButton(
                                    text = "Retry",
                                    primary = true,
                                    onClick = {
                                        loadError = null
                                        loading = true
                                        webViewRef.value?.reload()
                                    }
                                )
                                if (request is WebViewRequest.Cookie) {
                                    Spacer(modifier = Modifier.height(GungunSpacing.xs))
                                    GlassButton(
                                        text = "Cookie paste karke login karo",
                                        primary = false,
                                        onClick = { showCookiePaste = true }
                                    )
                                }
                            }
                        }
                    }
                }

                if (googleBlocked && !showCookiePaste) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(palette.background),
                        contentAlignment = Alignment.Center
                    ) {
                        GlassCard(elevated = true) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(
                                    horizontal = GungunSpacing.lg,
                                    vertical = GungunSpacing.md
                                )
                            ) {
                                Text(
                                    text = "Google ne app ke andar login roka",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.primaryText,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(GungunSpacing.xs))
                                Text(
                                    text = "Koi baat nahi — cookie paste wala rasta pakka kaam " +
                                        "karta hai. Browser me YouTube Music login karke cookie " +
                                        "copy karo, yahan paste karo, login ho jayega. " +
                                        "Steps agli screen par hain.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.secondaryText,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(GungunSpacing.md))
                                GlassButton(
                                    text = "Cookie paste karke login karo",
                                    primary = true,
                                    onClick = { showCookiePaste = true }
                                )
                                Spacer(modifier = Modifier.height(GungunSpacing.xs))
                                GlassButton(
                                    text = "Cookies clear karke dobara try karo",
                                    primary = false,
                                    onClick = {
                                        googleBlocked = false
                                        loading = true
                                        // Only Google/YouTube cookies: other
                                        // sources stay signed in.
                                        clearGoogleYouTubeCookies()
                                        webViewRef.value?.loadUrl(GOOGLE_YOUTUBE_LOGIN_URL)
                                    }
                                )
                                Spacer(modifier = Modifier.height(GungunSpacing.xs))
                                GlassButton(
                                    text = "Wapas jao",
                                    primary = false,
                                    onClick = {
                                        googleBlocked = false
                                        val view = webViewRef.value
                                        if (view != null && view.canGoBack()) view.goBack()
                                    }
                                )
                            }
                        }
                    }
                }

                if (showCookiePaste) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(palette.background)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = GungunSpacing.lg, vertical = GungunSpacing.md),
                            verticalArrangement = Arrangement.spacedBy(GungunSpacing.sm)
                        ) {
                            Text(
                                text = "Cookie paste karke login karo",
                                style = MaterialTheme.typography.titleLarge,
                                color = palette.primaryText
                            )
                            Text(
                                text = "Phone par steps:\n" +
                                    "1. Play Store se Firefox browser install karo.\n" +
                                    "2. Firefox me music.youtube.com kholo aur Google account se login karo.\n" +
                                    "3. Firefox menu (⋮) → Extensions → Cookie-Editor add karo " +
                                    "(Christophe Gagnier wala hi lena).\n" +
                                    "4. music.youtube.com tab par ⋮ → Extensions → Cookie-Editor → " +
                                    "Export → Header String. Cookie copy ho jayegi.\n" +
                                    "5. Yahan neeche paste karke Login dabao. Text me SAPISID= dikhna chahiye.\n\n" +
                                    "PC hai toh: Chrome me music.youtube.com login → F12 → Network → " +
                                    "koi request → Headers me cookie copy karke yahan paste karo.\n\n" +
                                    "⚠️ Cookie password jaisi hai — kisi ko mat bhejo, screenshot mat lo. " +
                                    "Login ke baad clipboard clear kar do.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.secondaryText
                            )
                            OutlinedTextField(
                                value = cookiePasteText,
                                onValueChange = {
                                    cookiePasteText = it
                                    cookiePasteError = null
                                },
                                label = { Text("Cookie yahan paste karo") },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(160.dp),
                                minLines = 4
                            )
                            cookiePasteError?.let { error ->
                                Text(
                                    text = error,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.error
                                )
                            }
                            if (cookiePasteBusy) {
                                CircularProgressIndicator(color = palette.accent)
                            }
                            GlassButton(
                                text = "Login karo",
                                primary = true,
                                onClick = { if (!cookiePasteBusy) submitPastedCookies() }
                            )
                            GlassButton(
                                text = "Browser me music.youtube.com kholo",
                                primary = false,
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Intent.ACTION_VIEW,
                                                Uri.parse("https://music.youtube.com/")
                                            )
                                        )
                                    }
                                }
                            )
                            GlassButton(
                                text = "Wapas jao",
                                primary = false,
                                onClick = { showCookiePaste = false }
                            )
                        }
                    }
                }

                if (completingSignIn && !googleBlocked && !showCookiePaste) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(palette.background.copy(alpha = 0.94f)),
                        contentAlignment = Alignment.Center
                    ) {
                        GlassCard(elevated = true) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(horizontal = GungunSpacing.lg, vertical = GungunSpacing.md)
                            ) {
                                CircularProgressIndicator(color = palette.accent)
                                Spacer(modifier = Modifier.height(GungunSpacing.md))
                                Text(
                                    text = "Returning to Stereo…",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.primaryText
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
