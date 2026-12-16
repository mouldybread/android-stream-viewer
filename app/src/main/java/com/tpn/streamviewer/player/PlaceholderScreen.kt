package com.tpn.streamviewer.player

import android.content.Context
import android.util.Log
import android.view.View
import android.webkit.WebView
import android.widget.TextView
import com.tpn.streamviewer.net.LocalAddress

/**
 * The idle "Awaiting Stream" page. The logo is the same eye and play mark as the web page and the
 * launcher icon, drawn inline so no image file is needed. The colours are the dark set of the web
 * page: near-black background, warm white text, grey for the address.
 */
class PlaceholderScreen(
    private val context: Context,
    private val webView: WebView,
    private val ipTextView: TextView,
    private val portProvider: () -> Int
) {
    private val tag = "StreamViewer"

    fun show() {
        val ipAddress = LocalAddress.get(context)

        val html = """
            <!DOCTYPE html>
            <html>
            <head>
                <meta charset="utf-8">
                <style>
                    html, body { margin:0; padding:0; height:100%; background:#101418; color:#f5f1e8;
                        font-family:sans-serif; display:flex; flex-direction:column;
                        align-items:center; justify-content:center; }
                    svg { width:200px; height:200px; margin-bottom:24px; }
                    .tile { fill:#f5f1e8; }
                    .eye { fill:#101418; stroke:#101418; stroke-width:2; stroke-linejoin:round; }
                    .play { fill:#f5f1e8; stroke:#f5f1e8; stroke-width:2.5; stroke-linejoin:round; }
                    .title { font-size:28px; font-weight:bold; margin-bottom:8px; }
                    .hint { color:#a9a79d; }
                    .url { color:#b8bec4; margin-top:8px; }
                </style>
            </head>
            <body>
                <svg viewBox="0 0 100 100" aria-hidden="true">
                    <rect class="tile" x="4" y="4" width="92" height="92" rx="22"/>
                    <path class="eye" d="M12 50C29.1 73 70.9 73 88 50C70.9 27 29.1 27 12 50Z"/>
                    <path class="play" d="M43 38L43 62L65 50Z"/>
                </svg>
                <div class="title">Awaiting Stream</div>
                <div class="hint">Configure via web interface:</div>
                <div class="url">http://$ipAddress:${portProvider()}</div>
            </body>
            </html>
        """.trimIndent()

        try {
            Log.d(tag, "Loading placeholder HTML (${html.length} bytes)")
            webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            Log.d(tag, "Placeholder loaded successfully")
            // The address is on the page itself. The small overlay label is empty here, and its
            // translucent background would show as a grey box, so it stays hidden unless it has text.
            ipTextView.visibility = if (ipTextView.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        } catch (e: Exception) {
            Log.e(tag, "Error showing placeholder", e)
            try {
                webView.loadDataWithBaseURL(null, "", "text/html", "UTF-8", null)
            } catch (e2: Exception) {
                Log.e(tag, "Can't load fallback HTML", e2)
            }
        }
    }
}
