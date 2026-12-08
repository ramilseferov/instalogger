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
    private val mainHandler: Handler? by lazy {
        runCatching { Looper.getMainLooper()?.let { Handler(it) } }.getOrNull()
    }

    @Volatile
    private var lastAppliedSignature: String = "DIRECT"

    fun applyRoute(route: EffectiveRoute, scopeEnabled: Boolean) {
        val supported = runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
        }.getOrDefault(false)
        if (!supported) {
            return
        }

        val handler = mainHandler ?: return
        val mainExecutor = Executor { runnable -> handler.post(runnable) }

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

        handler.post {
            try {
                val controller = ProxyController.getInstance()
                if (signature == "DIRECT") {
                    controller.clearProxyOverride(mainExecutor) {
                        lastAppliedSignature = "DIRECT"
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

                val builder = ProxyConfig.Builder()
                    .addProxyRule(proxyRule)
                    .addBypassRule("127.0.0.1")
                    .addBypassRule("localhost")
                    .addBypassRule("::1")
                    .addBypassRule("10.*")
                    .addBypassRule("192.168.*")
                    .addBypassRule("169.254.*")
                    .addBypassRule("<local>")

                for (octet in 16..31) {
                    builder.addBypassRule("172.$octet.*")
                }

                controller.setProxyOverride(builder.build(), mainExecutor) {
                    lastAppliedSignature = signature
                    AppLogger.d(TAG, "WebView proxy applied: $signature")
                }
            } catch (e: Throwable) {
                AppLogger.w(TAG, "Failed to update WebView ProxyController: ${e.message}")
            }
        }
    }
}
