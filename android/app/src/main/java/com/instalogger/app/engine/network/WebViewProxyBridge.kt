package com.instalogger.app.engine.network

import android.os.Handler
import android.os.Looper
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.instalogger.app.util.AppLogger
import java.util.concurrent.Executor

/**
 * Isolates Android WebView traffic (`HeadlessInstagramScraper`, `InstagramSessionScreen`)
 * inside the app using `androidx.webkit.ProxyController` so WebView honors the active
 * Network Shield route (Tor, Proxy, Smart, or Kill-Switch fail-closed) while bypassing
 * local daemon and LAN addresses.
 */
object WebViewProxyBridge {
    private const val TAG = "WebViewProxyBridge"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { runnable -> mainHandler.post(runnable) }

    @Volatile
    private var lastAppliedSignature: String = "DIRECT"

    fun applyRoute(route: EffectiveRoute, scopeEnabled: Boolean) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            return
        }

        val signature = when {
            !scopeEnabled -> "DIRECT"
            route is EffectiveRoute.Direct -> "DIRECT"
            route is EffectiveRoute.Tor -> "SOCKS5://${route.host}:${route.port}"
            route is EffectiveRoute.Proxy -> {
                val scheme = if (route.node.protocol.isSocks) "socks5" else route.node.protocol.scheme
                "$scheme://${route.node.host}:${route.node.port}"
            }
            route is EffectiveRoute.Blocked -> "BLOCKED_SINKHOLE"
            else -> "DIRECT"
        }

        if (signature == lastAppliedSignature) return
        lastAppliedSignature = signature

        mainHandler.post {
            try {
                val controller = ProxyController.getInstance()
                if (signature == "DIRECT") {
                    controller.clearProxyOverride(mainExecutor) {
                        AppLogger.d(TAG, "WebView proxy cleared (DIRECT)")
                    }
                    return@post
                }

                val proxyRule = if (signature == "BLOCKED_SINKHOLE") {
                    // Fail-closed loopback sinkhole so WebView cannot leak the real IP when Kill-Switch blocks
                    "socks5://127.0.0.1:1"
                } else {
                    signature.lowercase()
                }

                val config = ProxyConfig.Builder()
                    .addProxyRule(proxyRule)
                    .addBypassRule("127.0.0.1")
                    .addBypassRule("localhost")
                    .addBypassRule("::1")
                    .addBypassRule("10.*")
                    .addBypassRule("192.168.*")
                    .addBypassRule("<local>")
                    .build()

                controller.setProxyOverride(config, mainExecutor) {
                    AppLogger.d(TAG, "WebView proxy applied: $signature")
                }
            } catch (e: Throwable) {
                AppLogger.w(TAG, "Failed to update WebView ProxyController: ${e.message}")
            }
        }
    }
}
