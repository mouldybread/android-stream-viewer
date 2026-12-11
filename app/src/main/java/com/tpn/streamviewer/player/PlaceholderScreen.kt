package com.tpn.streamviewer.player

import android.content.Context
import android.util.Base64
import android.util.Log
import android.view.View
import android.webkit.WebView
import android.widget.TextView
import com.tpn.streamviewer.net.LocalAddress

/** The idle "Awaiting Stream" page. Moved from MainActivity.showPlaceholder and getLogoBase64. */
class PlaceholderScreen(
    private val context: Context,
    private val webView: WebView,
    private val ipTextView: TextView,
    private val portProvider: () -> Int
) {
    private val tag = "StreamViewer"

    private fun getLogoBase64(): String {
        return try {
            context.assets.open("logo.png").use { inputStream ->
                val bytes = inputStream.readBytes()
                "data:image/png;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
            }
        } catch (e: Exception) {
            Log.e(tag, "Error loading logo.png from assets", e)
            ""
        }
    }

    fun show() {
        val ipAddress = LocalAddress.get(context)
        val logoSrc = getLogoBase64()

        val html = """
            <!DOCTYPE html>
            <html>
            <head>
                <meta charset="utf-8">
                <style>
                    html, body { margin:0; padding:0; height:100%; background:#000; color:#ccc;
                        font-family:sans-serif; display:flex; flex-direction:column;
                        align-items:center; justify-content:center; }
                    img { max-width:200px; margin-bottom:24px; opacity:0.85; }
                    .url { color:#4da6ff; margin-top:8px; }
                </style>
            </head>
            <body>
                ${if (logoSrc.isNotEmpty()) "<img src=\"$logoSrc\" />" else ""}
                <div>Awaiting Stream</div>
                <div>Configure via web interface:</div>
                <div class="url">http://$ipAddress:${portProvider()}</div>
            </body>
            </html>
        """.trimIndent()

        try {
            Log.d(tag, "Loading placeholder HTML (${html.length} bytes)")
            webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            Log.d(tag, "Placeholder loaded successfully")
            ipTextView.visibility = View.VISIBLE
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
