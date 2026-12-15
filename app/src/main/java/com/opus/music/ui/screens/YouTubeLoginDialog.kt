package com.opus.music.ui.screens

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.opus.music.ui.theme.LocalOpusColors

private fun collectYouTubeCookies(): String {
    val cm = CookieManager.getInstance()
    cm.flush()
    val merged = LinkedHashMap<String, String>()
    for (domain in listOf("https://www.youtube.com", "https://music.youtube.com")) {
        val raw = cm.getCookie(domain) ?: continue
        for (part in raw.split(";")) {
            val idx = part.indexOf('=')
            if (idx > 0) {
                val k = part.substring(0, idx).trim()
                val v = part.substring(idx + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) merged[k] = v
            }
        }
    }
    return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
}

private fun hasAuthCookie(cookies: String): Boolean =
    cookies.contains("SAPISID=") || cookies.contains("__Secure-3PAPISID=") || cookies.contains("SID=")

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeLoginDialog(
    onCookiesCaptured: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalOpusColors.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.bg)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text("Sign in to YouTube Music", color = colors.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    val cookies = collectYouTubeCookies()
                    if (hasAuthCookie(cookies)) {
                        onCookiesCaptured(cookies)
                    } else {
                        onDismiss()
                    }
                }) {
                    Text("Done", color = colors.accent)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = colors.text)
                }
            }
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString =
                            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (url != null && (url.contains("music.youtube.com") || url.contains("www.youtube.com"))) {
                                    val cookies = collectYouTubeCookies()
                                    if (hasAuthCookie(cookies)) {
                                        onCookiesCaptured(cookies)
                                    }
                                }
                            }
                        }
                        loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&continue=https://music.youtube.com/")
                    }
                }
            )
        }
    }
}
