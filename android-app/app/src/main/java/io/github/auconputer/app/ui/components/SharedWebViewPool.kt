package io.github.auconputer.app.ui.components

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/** 只共享初始化和释放逻辑，不跨页面持有 Activity、浏览历史或脚本上下文。 */
internal object SharedWebViewPool {
    @Suppress("DEPRECATION")
    fun create(context: Context): WebView = WebView(context).apply {
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        settings.apply {
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
    }

    // AndroidView.onRelease 在视图退出组合时调用，包括阅读器切到加载或错误界面。
    fun release(view: WebView) {
        with(view) {
            setOnScrollChangeListener(null)
            webChromeClient = null
            webViewClient = WebViewClient()
            stopLoading()
            loadUrl("about:blank")
            clearHistory()
            removeAllViews()
            destroy()
        }
    }
}
