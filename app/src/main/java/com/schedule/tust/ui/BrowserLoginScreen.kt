package com.schedule.tust.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URLEncoder

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserLoginScreen(onBack: () -> Unit, onCookies: (Map<String, String>) -> Unit) {
    var progress by remember { mutableStateOf(0) }
    var finished by remember { mutableStateOf(false) }
    val loginUrl = remember {
        val service = URLEncoder.encode("https://jwxtxs.tust.edu.cn/", "UTF-8")
        "https://id.tust.edu.cn/authserver/login?service=$service"
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text("浏览器登录教务系统") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") }
        })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            if (finished) CircularProgressIndicator()
            AndroidView(modifier = Modifier.weight(1f), factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
                    CookieManager.getInstance().setAcceptCookie(true)
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) {
                            val manager = CookieManager.getInstance()
                            manager.flush()
                            val idCookies = manager.getCookie("https://id.tust.edu.cn").orEmpty()
                            if (idCookies.contains("CASTGC=") && !finished) {
                                finished = true
                                val cookies = parseCookies(idCookies).toMutableMap()
                                manager.getCookie("https://jwxtxs.tust.edu.cn")?.let { jw ->
                                    parseCookies(jw).forEach { (name, value) -> cookies["@jw:$name"] = value }
                                }
                                onCookies(cookies)
                            }
                        }
                    }
                    loadUrl(loginUrl)
                }
            })
        }
    }
}

private fun parseCookies(header: String): Map<String, String> = header.split(";")
    .mapNotNull { item ->
        val name = item.substringBefore("=").trim()
        if (name.isBlank() || !item.contains("=")) null else name to item.substringAfter("=").trim()
    }.toMap()
