package com.schedule.tust.ui

import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.oned.Code128Writer
import com.schedule.tust.cainiao.core.model.ExpressItem
import com.schedule.tust.cainiao.core.model.IdentityCode
import com.schedule.tust.data.CainiaoRepository
import kotlinx.coroutines.launch

@androidx.compose.material3.ExperimentalMaterial3Api
@Composable
fun CainiaoScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { CainiaoRepository(context) }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var loggedIn by remember { mutableStateOf(repo.credential != null) }
    var mobile by remember { mutableStateOf(repo.mobile) }
    var code by remember { mutableStateOf("") }
    var identity by remember { mutableStateOf<IdentityCode?>(null) }
    var packages by remember { mutableStateOf<List<ExpressItem>>(emptyList()) }
    var selected by remember { mutableStateOf<ExpressItem?>(null) }
    var pickup by remember { mutableStateOf("") }
    var riskUrl by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun refresh() {
        scope.launch {
            loading = true
            message = ""
            runCatching {
                identity = repo.identity()
                packages = repo.packages()
            }.onFailure { message = it.message ?: "加载失败" }
            loading = false
        }
    }

    if (riskUrl != null) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(title = { Text("淘宝身份验证") }, navigationIcon = {
                IconButton(onClick = { riskUrl = null }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") }
            })
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
                WebView(ctx).apply {
                    webViewClient = WebViewClient()
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    val cookies = repo.run { adapterLoginCookies() }
                    if (cookies.isNotBlank()) CookieManager.getInstance().setCookie("https://login.m.taobao.com", cookies)
                    loadUrl(riskUrl!!)
                }
            })
            Button(onClick = {
                scope.launch {
                    loading = true
                    val cookie = CookieManager.getInstance().getCookie("https://login.m.taobao.com").orEmpty()
                    runCatching { repo.finishRiskCheck(cookie); riskUrl = null; loggedIn = true; refresh() }
                        .onFailure { message = it.message ?: "验证未完成" }
                    loading = false
                }
            }, modifier = Modifier.fillMaxWidth().padding(12.dp)) { Text("我已完成验证") }
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("菜鸟驿站") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") }
        })
        LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!loggedIn) {
                item {
                    Card {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("淘宝账号登录", style = MaterialTheme.typography.titleLarge)
                            Text("菜鸟驿站使用淘宝登录态。账号仅用于读取本人身份码和待取包裹，不读取短信、不代收件。", style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(mobile, { mobile = it.filter(Char::isDigit).take(11) }, label = { Text("淘宝手机号") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) }, label = { Text("短信验证码") }, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { scope.launch { message = runCatching { repo.sendCode(mobile); "验证码已发送" }.getOrElse { it.message ?: "发送失败" } } }) { Text("发送验证码") }
                                Button(onClick = {
                                    scope.launch {
                                        loading = true
                                        runCatching { repo.login(mobile, code); loggedIn = true; refresh() }
                                            .onFailure {
                                                message = it.message ?: "登录失败"
                                                repo.pendingRiskUrl?.let { url -> riskUrl = url }
                                            }
                                        loading = false
                                    }
                                }) { Text("登录") }
                            }
                        }
                    }
                }
            } else {
                item {
                    Card {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("驿站身份码", style = MaterialTheme.typography.titleMedium)
                            identity?.let { id ->
                                val bmp = remember(id.content) { barcode(id.content) }
                                if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.fillMaxWidth().padding(vertical = 12.dp), contentScale = ContentScale.FillWidth)
                                else Text(id.content)
                                Text("身份码会定期刷新，请勿截图外传", style = MaterialTheme.typography.bodySmall)
                            } ?: Text("点击刷新获取身份码", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { refresh() }) { Text("刷新") }
                                OutlinedButton(onClick = { scope.launch { repo.logout(); loggedIn = false; identity = null; packages = emptyList() } }) { Text("退出") }
                            }
                        }
                    }
                }
                item { Text("待取包裹", style = MaterialTheme.typography.titleMedium) }
                if (packages.isEmpty()) item { Text("暂无待取包裹", style = MaterialTheme.typography.bodySmall) }
                items(packages, key = { it.id }) { item ->
                    Card {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(item.summary ?: "菜鸟驿站包裹", style = MaterialTheme.typography.titleSmall)
                            Text(item.station, style = MaterialTheme.typography.bodySmall)
                            Text(item.trackingNo.orEmpty(), style = MaterialTheme.typography.bodySmall)
                            Button(onClick = {
                                selected = item
                                pickup = item.pickupCode.orEmpty()
                                if (pickup.isBlank()) scope.launch {
                                    loading = true
                                    runCatching { pickup = repo.pickupCode(item.id)?.code.orEmpty() }.onFailure { message = it.message ?: "取件码查询失败" }
                                    loading = false
                                }
                            }) { Text("查看取件码") }
                        }
                    }
                }
            }
            if (loading) item { CircularProgressIndicator() }
            if (message.isNotBlank()) item { Text(message, style = MaterialTheme.typography.bodySmall) }
        }
    }

    selected?.let { item ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text("取件码") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.station)
                Text(if (pickup.isBlank()) "正在获取取件码…" else pickup, style = MaterialTheme.typography.headlineMedium)
                Text(item.trackingNo.orEmpty())
            }
        }, confirmButton = {
            TextButton(onClick = { clipboard.setText(AnnotatedString(pickup)) }) { Text("复制") }
        }, dismissButton = { TextButton(onClick = { selected = null }) { Text("关闭") } })
    }
}

private fun barcode(content: String): Bitmap? = runCatching {
    val matrix = Code128Writer().encode(content, BarcodeFormat.CODE_128, 900, 240, mapOf(EncodeHintType.MARGIN to 1))
    Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).apply {
        for (x in 0 until matrix.width) for (y in 0 until matrix.height) setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    }
}.getOrNull()
