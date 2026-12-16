package io.github.auconputer.app.ui.screens

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream

private const val VIRTUAL_HOST = "appassets.androidplatform.net"

/**
 * 60fps 离线 WebGL 透明 3D 舞台：
 * - 通过虚拟同源 HTTPS 拦截器离线加载 assets/pet3d/ 与 files/hub_clock_pet/，零外网依赖、零 CORS 限制
 * - 退出时钟或关闭 3D 小人开关时立即 destroy() WebView 释放全部渲染内存
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HubPet3DStage(
    modelPath: String,
    scale: Float,
    targetFps: Int,
    remindTriggerTick: Int,
    onPetTapped: (String) -> Unit,
    onModelLoadError: (String) -> Unit,
    onRenderCrash: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageReady by remember { mutableStateOf(false) }
    var renderCrashed by remember { mutableStateOf(false) }
    if (renderCrashed) return

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, webViewRef, pageReady) {
        val view = webViewRef
        fun syncPlayback(resumed: Boolean) {
            if (view == null || view !== webViewRef) return
            if (resumed) view.onResume()
            if (pageReady) {
                view.evaluateJavascript("window.setPetPaused && window.setPetPaused(${!resumed});", null)
            }
            if (!resumed) view.onPause()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> syncPlayback(false)
                Lifecycle.Event.ON_RESUME -> syncPlayback(true)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        // 页面可能在退到后台之后才加载完成，此时不会再收到暂停事件。
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) syncPlayback(false)
        onDispose { lifecycle.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.removeJavascriptInterface("AndroidPetBridge")
                    wv.destroy()
                }
            }
            webViewRef = null
        }
    }

    // 同步配置参数（帧率 / 大小）
    LaunchedEffect(pageReady, scale, targetFps) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!pageReady) return@LaunchedEffect
        val json = JSONObject()
            .put("scale", scale.toDouble())
            .put("fps", targetFps)
            .toString()
        wv.evaluateJavascript("window.setPetConfig && window.setPetConfig($json);", null)
    }

    // 每 30 分钟喝水/活动提醒触发流萤主动挥手微笑
    LaunchedEffect(pageReady, remindTriggerTick) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!pageReady || remindTriggerTick <= 0) return@LaunchedEffect
        wv.evaluateJavascript("window.triggerRemindAction && window.triggerRemindAction();", null)
    }

    // 同步自定义 .glb / .gltf / .vrm 模型或恢复默认流萤小人
    LaunchedEffect(pageReady, modelPath) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!pageReady) return@LaunchedEffect
        if (modelPath.isBlank()) {
            wv.evaluateJavascript("window.resetDefaultPet && window.resetDefaultPet();", null)
        } else {
            val f = File(modelPath)
            if (f.exists() && f.length() > 0L) {
                val virtualUrl = "https://$VIRTUAL_HOST/user_model/${f.name}"
                wv.evaluateJavascript("window.loadCustomModel && window.loadCustomModel(${JSONObject.quote(virtualUrl)});", null)
            } else {
                wv.evaluateJavascript("window.resetDefaultPet && window.resetDefaultPet();", null)
            }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(AndroidColor.TRANSPARENT)
                isHorizontalScrollBarEnabled = false
                isVerticalScrollBarEnabled = false
                overScrollMode = WebView.OVER_SCROLL_NEVER

                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    allowFileAccess = false
                    allowContentAccess = false
                    mediaPlaybackRequiresUserGesture = true
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                        if (cm != null) Log.d("HubPet3D", "${cm.message()} @${cm.lineNumber()}")
                        return true
                    }
                }

                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun onPetTapped(mood: String) {
                            post { onPetTapped(mood) }
                        }

                        @JavascriptInterface
                        fun onModelLoaded(ok: Boolean, err: String) {
                            if (!ok) post { onModelLoadError(err) }
                        }
                    },
                    "AndroidPetBridge"
                )

                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val uri = request?.url ?: return null
                        if (uri.host != VIRTUAL_HOST) return null
                        val p = uri.path ?: return null
                        val corsHeaders = mapOf("Access-Control-Allow-Origin" to "https://$VIRTUAL_HOST")
                        return when {
                            p.startsWith("/assets/") -> {
                                val assetPath = p.removePrefix("/assets/")
                                runCatching {
                                    val stream = ctx.assets.open(assetPath)
                                    val mime = guessAssetMime(assetPath)
                                    WebResourceResponse(mime, "utf-8", 200, "OK", corsHeaders, stream)
                                }.getOrNull()
                            }
                            p.startsWith("/user_model/") -> {
                                val fileName = p.removePrefix("/user_model/").substringAfterLast("/")
                                val file = File(File(ctx.filesDir, "hub_clock_pet"), fileName)
                                if (file.exists() && file.isFile) {
                                    runCatching {
                                        val mime = guessAssetMime(fileName)
                                        WebResourceResponse(mime, null, 200, "OK", corsHeaders, FileInputStream(file))
                                    }.getOrNull()
                                } else null
                            }
                            else -> null
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        pageReady = true
                    }

                    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                        Log.e("HubPet3D", "WebView render process gone (didCrash=${detail?.didCrash()}), fallback to pure clock")
                        pageReady = false
                        renderCrashed = true
                        webViewRef = null
                        runCatching {
                            (view?.parent as? ViewGroup)?.removeView(view)
                            view?.destroy()
                        }
                        onRenderCrash("3D 渲染进程异常，已自动降级为纯时钟")
                        return true
                    }
                }

                loadUrl("https://$VIRTUAL_HOST/assets/pet3d/pet_stage.html")
                webViewRef = this
            }
        }
    )
}

private fun guessAssetMime(name: String): String {
    val l = name.lowercase()
    return when {
        l.endsWith(".html") -> "text/html"
        l.endsWith(".js") -> "application/javascript"
        l.endsWith(".json") || l.endsWith(".gltf") -> "application/json"
        l.endsWith(".glb") || l.endsWith(".vrm") -> "model/gltf-binary"
        l.endsWith(".png") -> "image/png"
        l.endsWith(".jpg") || l.endsWith(".jpeg") -> "image/jpeg"
        else -> "application/octet-stream"
    }
}
