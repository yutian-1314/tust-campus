package com.schedule.tust.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.schedule.tust.data.TustRepository

@Composable
internal fun CampusHomeScreen(account: String, onJw: () -> Unit, onZhidao: () -> Unit, onUjing: () -> Unit, onCainiao: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("校园中转", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("$account · 选择一个服务继续", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("无需始终连接 VPN", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("知到、U净和本页不依赖教务 VPN。只有进入课表或成绩时，才需要连接校园网 VPN。", style = MaterialTheme.typography.bodyMedium)
            }
        }
        ServiceCard("课表与成绩", "需连接校园网 VPN，进入后才加载教务数据", Icons.Outlined.MenuBook, onJw)
        ServiceCard("知到", "智慧树官方入口、学习提醒与知到 App 跳转", Icons.Outlined.School, onZhidao)
        ServiceCard("U净", "独立手机号登录，查询余额、饮水与洗衣订单", Icons.Outlined.Assessment, onUjing)
        ServiceCard("菜鸟驿站", "淘宝登录，查看驿站身份码、待取包裹与取件码", Icons.Outlined.School, onCainiao)
        Text("不代签到、不代做作业、不绕过验证码。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ServiceCard(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    Card(onClick = onClick, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Outlined.ArrowForward, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun JwGatewayScreen(repository: TustRepository, refreshKey: Int, onRefresh: () -> Unit) {
    var entered by remember { mutableStateOf(false) }
    var section by remember { mutableIntStateOf(0) }
    if (!entered) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(36.dp))
            Icon(Icons.Outlined.Lock, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
            Text("教务系统需要 VPN", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("本页尚未连接教务系统。请先连接学校校园网 VPN，再选择课表或成绩。知到与 U净不受影响。", textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            val labels = listOf("课表", "成绩", "考试安排", "空闲教室", "使用状况")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.forEachIndexed { index, label -> FilterChip(selected = section == index, onClick = { section = index }, label = { Text(label) }) }
            }
            Button(onClick = { entered = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("已连接 VPN，进入${labels[section]}")
            }
        }
    } else {
        when (section) {
            0 -> ScheduleScreen(repository, refreshKey, onRefresh)
            1 -> ScoresScreen(repository, refreshKey, onRefresh)
            2 -> ExamScheduleScreen(repository, refreshKey, onRefresh)
            3 -> FreeClassroomScreen(repository, refreshKey, onRefresh)
            else -> ClassroomUseScreen(repository, refreshKey, onRefresh)
        }
    }
}
