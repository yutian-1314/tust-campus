package com.schedule.tust.ui

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.schedule.tust.data.ZhidaoReminder
import com.schedule.tust.data.ZhidaoReminderStore
import com.schedule.tust.notify.ZhidaoAlarmReceiver
import java.text.DateFormat
import java.util.Calendar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZhidaoScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { ZhidaoReminderStore(context) }
    var reminders by remember { mutableStateOf(store.all()) }
    var showWeb by remember { mutableStateOf(false) }
    var showDate by remember { mutableStateOf(false) }
    var showTime by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var selectedDate by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var message by remember { mutableStateOf("") }
    val dateState = rememberDatePickerState(initialSelectedDateMillis = selectedDate)
    val timeState = rememberTimePickerState(initialHour = 20, initialMinute = 0)
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        message = if (it) "通知权限已开启" else "未开启通知权限，提醒可能无法显示"
    }

    fun schedule(item: ZhidaoReminder) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ZhidaoAlarmReceiver::class.java).putExtra("title", item.title)
        val pi = PendingIntent.getBroadcast(context, item.id.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms()) {
            message = "请允许“闹钟和提醒”权限后再保存"
            context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
        } else {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.timeMillis, pi)
        }
    }

    if (showWeb) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(title = { Text("知到 · 智慧树") }, navigationIcon = {
                IconButton(onClick = { showWeb = false }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") }
            })
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx -> WebView(ctx).apply {
                    webViewClient = WebViewClient()
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    loadUrl("https://www.zhihuishu.com/")
                } },
            )
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("知到") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") }
        })
        LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Card {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("智慧树课程学习", style = MaterialTheme.typography.titleLarge)
                        Text("可打开官方网页或已安装的知到 App。此处只提供入口与本地提醒，不读取账号密码、不代做作业、不自动签到。", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { showWeb = true }) { Text("打开网页") }
                            OutlinedButton(onClick = {
                                val intent = context.packageManager.getLaunchIntentForPackage("com.able.wisdomtree")
                                if (intent != null) context.startActivity(intent) else message = "未安装知到 App，请使用网页版"
                            }) { Text("打开知到 App") }
                        }
                    }
                }
            }
            item {
                Card {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("添加学习提醒", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(title, { title = it }, label = { Text("提醒内容，如：完成军事理论章测试") }, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { showDate = true }) { Text(DateFormat.getDateInstance().format(selectedDate)) }
                            OutlinedButton(onClick = { showTime = true }) { Text("%02d:%02d".format(timeState.hour, timeState.minute)) }
                        }
                        Button(
                            onClick = {
                                if (title.isBlank()) message = "请先填写提醒内容"
                                else {
                                    val cal = Calendar.getInstance().apply {
                                        timeInMillis = selectedDate
                                        set(Calendar.HOUR_OF_DAY, timeState.hour)
                                        set(Calendar.MINUTE, timeState.minute)
                                        set(Calendar.SECOND, 0)
                                    }
                                    if (cal.timeInMillis <= System.currentTimeMillis()) message = "请选择未来的时间"
                                    else {
                                        if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                        val item = store.add(title, cal.timeInMillis)
                                        reminders = store.all()
                                        schedule(item)
                                        message = "提醒已保存"
                                        title = ""
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("保存提醒") }
                        if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            items(reminders, key = { it.id }) { item ->
                Card {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.title, style = MaterialTheme.typography.titleSmall)
                            Text(DateFormat.getDateTimeInstance().format(item.timeMillis), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { store.remove(item.id); reminders = store.all() }) { Text("删除") }
                    }
                }
            }
        }
    }

    if (showDate) DatePickerDialog(onDismissRequest = { showDate = false }, confirmButton = {
        TextButton(onClick = { dateState.selectedDateMillis?.let { selectedDate = it }; showDate = false }) { Text("确定") }
    }, dismissButton = { TextButton(onClick = { showDate = false }) { Text("取消") } }) {
        DatePicker(state = dateState)
    }
    if (showTime) DatePickerDialog(onDismissRequest = { showTime = false }, confirmButton = {
        TextButton(onClick = { showTime = false }) { Text("确定") }
    }, dismissButton = { TextButton(onClick = { showTime = false }) { Text("取消") } }) {
        TimePicker(state = timeState)
    }
}
