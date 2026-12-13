package com.schedule.tust.ui

import android.content.Intent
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.schedule.tust.data.ujing.UJingOrder
import com.schedule.tust.data.ujing.UJingRepository
import kotlinx.coroutines.launch

@androidx.compose.material3.ExperimentalMaterial3Api
@Composable
fun UJingScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { UJingRepository(context) }
    val scope = rememberCoroutineScope()
    var account by remember { mutableStateOf(repo.account) }
    var mobile by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var deviceCode by remember { mutableStateOf("") }
    var balance by remember { mutableStateOf("—") }
    var orders by remember { mutableStateOf<List<UJingOrder>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var confirmWater by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            loading = true
            message = ""
            runCatching {
                balance = repo.balance()
                orders = repo.runningOrders() + repo.waterOrders()
            }.onFailure { message = it.message ?: "加载失败" }
            loading = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("U净") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") }
        })
        LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (account == null) {
                item {
                    Card {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("登录 U净", style = MaterialTheme.typography.titleLarge)
                            Text("U净使用独立手机号验证码，与教务账号互不影响，也不需要教务 VPN。", style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(mobile, { mobile = it.filter(Char::isDigit).take(11) }, label = { Text("手机号") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) }, label = { Text("短信验证码") }, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        message = runCatching { repo.sendCode(mobile) }.getOrDefault("发送失败")
                                    }
                                }) { Text("发送验证码") }
                                Button(onClick = {
                                    scope.launch {
                                        loading = true
                                        runCatching { repo.login(mobile, code).also { account = it; refresh() } }
                                            .onFailure { message = it.message ?: "登录失败" }
                                        loading = false
                                    }
                                }) { Text("登录") }
                            }
                            if (loading) CircularProgressIndicator()
                            if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            } else {
                item {
                    Card {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(account?.mobile.orEmpty(), style = MaterialTheme.typography.titleLarge)
                            Text("余额 $balance", style = MaterialTheme.typography.headlineSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { refresh() }) { Text("刷新") }
                                OutlinedButton(onClick = {
                                    val intent = context.packageManager.getLaunchIntentForPackage("com.midea.vm.washer")
                                    if (intent != null) context.startActivity(intent)
                                    else message = "未安装官方 U净，请先安装后使用扫码洗衣"
                                }) { Text("官方 U净") }
                                TextButton(onClick = {
                                    scope.launch { repo.logout(); account = null; balance = "—"; orders = emptyList() }
                                }) { Text("退出") }
                            }
                            if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                item {
                    Card {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("饮水设备", style = MaterialTheme.typography.titleMedium)
                            Text("可粘贴饮水机二维码中的 cd 设备码。启动取水会创建真实订单，请确认设备在身边。", style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(deviceCode, { deviceCode = it.trim() }, label = { Text("饮水机设备码 cd") }, modifier = Modifier.fillMaxWidth())
                            Button(onClick = { confirmWater = true }, enabled = deviceCode.isNotBlank() && !loading) { Text("确认取水") }
                        }
                    }
                }
                if (orders.isNotEmpty()) item { Text("最近订单", style = MaterialTheme.typography.titleMedium) }
                items(orders, key = { it.id + it.title }) { order ->
                    Card {
                        Column(Modifier.padding(16.dp)) {
                            Text(order.title, style = MaterialTheme.typography.titleSmall)
                            Text("订单 ${order.id} · 状态 ${order.status}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }

    if (confirmWater) AlertDialog(
        onDismissRequest = { confirmWater = false },
        title = { Text("确认启动取水") },
        text = { Text("将为设备 ${deviceCode} 创建真实取水订单，可能产生扣费。请确认二维码无误且设备就在身边。") },
        confirmButton = {
            TextButton(onClick = {
                confirmWater = false
                scope.launch {
                    loading = true
                    message = runCatching { repo.startWater(deviceCode); refresh(); "取水请求已提交" }.getOrElse { it.message ?: "取水失败" }
                    loading = false
                }
            }) { Text("确认启动") }
        },
        dismissButton = { TextButton(onClick = { confirmWater = false }) { Text("取消") } },
    )
}
