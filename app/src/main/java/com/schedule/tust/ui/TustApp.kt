package com.schedule.tust.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation as InputVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.schedule.tust.R
import com.schedule.tust.data.TustCourse
import com.schedule.tust.data.TustMfaRequiredException
import com.schedule.tust.data.TustLoginResult
import com.schedule.tust.data.TustRepository
import com.schedule.tust.data.TustScore
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.abs

private sealed interface AuthState {
    data object Loading : AuthState
    data object LoggedOut : AuthState
    data class LoggedIn(val account: String) : AuthState
}

@Composable
fun TustApp(repository: TustRepository) {
    var auth by remember { mutableStateOf<AuthState>(AuthState.Loading) }
    LaunchedEffect(Unit) {
        auth = if (repository.restoreSession()) AuthState.LoggedIn(repository.account) else AuthState.LoggedOut
    }
    when (val state = auth) {
        AuthState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        AuthState.LoggedOut -> LoginScreen(
            repository = repository,
            onSuccess = { auth = AuthState.LoggedIn(it) },
        )
        is AuthState.LoggedIn -> MainShell(
            repository = repository,
            account = state.account,
            onLogout = { auth = AuthState.LoggedOut },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LoginScreen(
    repository: TustRepository,
    onSuccess: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var mfaType by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    var mobile by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var browserLogin by remember { mutableStateOf(false) }

    if (browserLogin) {
        BrowserLoginScreen(onBack = { browserLogin = false }, onCookies = { cookies ->
            scope.launch {
                loading = true
                runCatching { repository.completeBrowserLogin(account.trim(), cookies); onSuccess(account.trim()) }
                    .onFailure { browserLogin = false; message = it.message ?: "浏览器登录失败" }
                loading = false
            }
        })
        return
    }

    fun submitLogin() {
        if (account.isBlank() || password.isBlank() || loading) return
        scope.launch {
            loading = true
            message = ""
            when (val result = repository.login(account.trim(), password)) {
                TustLoginResult.Success -> onSuccess(account.trim())
                is TustLoginResult.NeedMfa -> {
                    mfaType = result.typeName
                    mobile = ""
                }
                is TustLoginResult.NeedCaptcha -> {
                    message = result.message
                    browserLogin = true
                }
                is TustLoginResult.Failure -> message = result.message
            }
            loading = false
        }
    }

    fun sendCode() {
        if (sending) return
        scope.launch {
            sending = true
            val r = repository.sendMfaCode()
            if (r.optBoolean("ok")) {
                mobile = r.optString("mobile")
                message = r.optString("message", "验证码已发送")
            } else {
                message = r.optString("message", "验证码发送失败")
            }
            sending = false
        }
    }

    fun submitCode() {
        if (code.length != 6 || loading) return
        scope.launch {
            loading = true
            message = ""
            val r = repository.submitMfaCode(code)
            if (r.optBoolean("ok")) onSuccess(account.trim())
            else message = r.optString("message", "验证码错误")
            loading = false
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFFEAF1FF), MaterialTheme.colorScheme.background, Color(0xFFF7FAFF))
                )
            )
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 24.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.primary,
                shadowElevation = 12.dp,
            ) {
                Icon(
                    Icons.Outlined.School,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.padding(22.dp).size(42.dp),
                )
            }
            Spacer(Modifier.height(20.dp))
            Text("天科大校园助手", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                "统一身份认证 · 课表 · 成绩",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(28.dp))
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (mfaType == null) {
                        Text("登录教务系统", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        OutlinedTextField(
                            value = account,
                            onValueChange = { account = it },
                            label = { Text("学号") },
                            leadingIcon = { Icon(Icons.Outlined.AccountCircle, null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("密码") },
                            leadingIcon = { Icon(Icons.Outlined.Lock, null) },
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                                    )
                                }
                            },
                            singleLine = true,
                            visualTransformation = if (passwordVisible) InputVisualTransformation.None
                                else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = { submitLogin() },
                            enabled = account.isNotBlank() && password.isNotBlank() && !loading,
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                        ) {
                            if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            else Text("登录")
                        }
                        OutlinedButton(
                            onClick = { browserLogin = true },
                            enabled = account.isNotBlank() && !loading,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("使用浏览器登录") }
                    } else {
                        Text("安全验证", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(
                            "密码已通过，请输入手机收到的${mfaType}。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (mobile.isNotBlank()) {
                            Text("验证码已发送至 $mobile", style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedTextField(
                            value = code,
                            onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) code = it },
                            label = { Text("6 位验证码") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = { submitCode() },
                            enabled = code.length == 6 && !loading,
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                        ) {
                            if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            else Text("确认")
                        }
                        OutlinedButton(
                            onClick = { sendCode() },
                            enabled = !sending && !loading,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (sending) "发送中…" else "重新发送验证码")
                        }
                        TextButton(onClick = { mfaType = null; code = ""; message = "" }) {
                            Text("返回账号密码登录")
                        }
                    }
                    if (message.isNotBlank()) {
                        Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(
                "登录即表示你同意仅将账号用于本人教务信息查询。密码不会写入项目文件。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private enum class MainTab(val label: String) {
    HOME("首页"), JW("教务"), PROFILE("我的")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainShell(
    repository: TustRepository,
    account: String,
    onLogout: () -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var feature by remember { mutableStateOf<String?>(null) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                MainTab.entries.forEachIndexed { index, item ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { tab = index; feature = null },
                        icon = {
                            Icon(
                                when (item) {
                                    MainTab.HOME -> Icons.Outlined.Home
                                    MainTab.JW -> Icons.Outlined.MenuBook
                                    MainTab.PROFILE -> Icons.Outlined.Person
                                },
                                contentDescription = item.label,
                            )
                        },
                        label = { Text(item.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when (feature) {
                "zhidao" -> ZhidaoScreen(onBack = { feature = null })
                "ujing" -> UJingScreen(onBack = { feature = null })
                "cainiao" -> CainiaoScreen(onBack = { feature = null })
                else -> when (MainTab.entries[tab]) {
                    MainTab.HOME -> CampusHomeScreen(
                        account = account,
                        onJw = { tab = MainTab.JW.ordinal; feature = null },
                        onZhidao = { feature = "zhidao" },
                        onUjing = { feature = "ujing" },
                        onCainiao = { feature = "cainiao" },
                    )
                    MainTab.JW -> JwGatewayScreen(repository, refreshKey) { refreshKey++ }
                    MainTab.PROFILE -> ProfileScreen(repository, account) { refreshKey++; onLogout() }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScreenTopBar(title: String, subtitle: String, onRefresh: () -> Unit, refreshing: Boolean) {
    TopAppBar(
        title = {
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        actions = {
            IconButton(onClick = onRefresh, enabled = !refreshing) {
                if (refreshing) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                else Icon(Icons.Outlined.Refresh, contentDescription = "刷新")
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduleScreen(repository: TustRepository, refreshKey: Int, onRefresh: () -> Unit) {
    var courses by remember { mutableStateOf<List<TustCourse>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var authRequired by remember { mutableStateOf(false) }
    var selectedWeek by remember { mutableIntStateOf(1) }
    val scope = rememberCoroutineScope()

    suspend fun reload() {
        loading = true
        error = ""
        authRequired = false
        repository.loadSchedule().onSuccess {
            courses = it
            if (it.isNotEmpty()) {
                selectedWeek = (1..24).maxBy { week -> it.count { c -> week in c.weeks } }
            }
        }.onFailure {
            authRequired = it is TustMfaRequiredException
            error = it.message ?: "课表加载失败"
        }
        loading = false
    }

    LaunchedEffect(refreshKey) { reload() }

    val filtered = courses.filter { selectedWeek in it.weeks }
    val dayNames = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    Scaffold(topBar = { ScreenTopBar("我的课表", "天津科技大学 · 本学期", onRefresh, loading) }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("第 $selectedWeek 周", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "${filtered.size} 个课程时段 · ${courses.map { it.code.ifBlank { it.name } }.distinct().size} 门课",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Icon(Icons.Outlined.MenuBook, null, Modifier.size(32.dp))
                    }
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(24) { week ->
                        FilterChip(
                            selected = selectedWeek == week,
                            onClick = { selectedWeek = week },
                            label = { Text("$week") },
                        )
                    }
                }
            }
            if (authRequired) {
                item { MfaReauthCard(repository) { scope.launch { reload() } } }
            } else if (error.isNotBlank()) {
                item { ErrorCard(error) { scope.launch { reload() } } }
            } else if (loading && courses.isEmpty()) {
                item { LoadingCard() }
            } else if (filtered.isEmpty()) {
                item {
                    Card(shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Outlined.MenuBook, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(8.dp))
                            Text("本周暂无课程安排", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                for (day in 1..7) {
                    val dayCourses = filtered.filter { it.weekDay == day }.sortedBy { it.startSection }
                    if (dayCourses.isNotEmpty()) {
                        item { Text(dayNames[day - 1], style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                        items(dayCourses, key = { "${it.code}-${it.name}-${it.startSection}-${it.weekDay}" }) { course ->
                            CourseCard(course)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CourseCard(course: TustCourse) {
    val palette = listOf(
        Color(0xFFDCE7FF) to Color(0xFF16418F),
        Color(0xFFD9F3EC) to Color(0xFF0B5F54),
        Color(0xFFFFE8CC) to Color(0xFF7A4300),
        Color(0xFFF1DEFF) to Color(0xFF632A83),
        Color(0xFFFFE0E6) to Color(0xFF8A1C3B),
    )
    val index = abs(course.name.hashCode()) % palette.size
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val (bg, fg) = palette[index]
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = if (dark) MaterialTheme.colorScheme.surfaceVariant else bg),
        border = BorderStroke(1.dp, if (dark) MaterialTheme.colorScheme.outline else bg),
    ) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (dark) MaterialTheme.colorScheme.primaryContainer else bg),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "${course.startSection}",
                    color = if (dark) MaterialTheme.colorScheme.onPrimaryContainer else fg,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(course.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val section = if (course.startSection == course.endSection) "第${course.startSection}节" else "第${course.startSection}-${course.endSection}节"
                val details = listOf(section, course.teacher, course.place, course.campus, course.weeksText)
                    .filter { it.isNotBlank() }.joinToString(" · ")
                Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScoresScreen(repository: TustRepository, refreshKey: Int, onRefresh: () -> Unit) {
    var scores by remember { mutableStateOf<List<TustScore>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var authRequired by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun reload() {
        loading = true
        error = ""
        authRequired = false
        repository.loadScores().onSuccess { scores = it }.onFailure {
            authRequired = it is TustMfaRequiredException
            error = it.message ?: "成绩加载失败"
        }
        loading = false
    }

    LaunchedEffect(refreshKey) { reload() }
    val recorded = scores.count { it.score.isNotBlank() }
    Scaffold(topBar = { ScreenTopBar("我的成绩", "课程成绩与学分", onRefresh, loading) }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Row(Modifier.padding(16.dp)) {
                        SummaryCell("课程", scores.size.toString(), Modifier.weight(1f))
                        SummaryCell("已录入", recorded.toString(), Modifier.weight(1f))
                        SummaryCell("待录入", (scores.size - recorded).toString(), Modifier.weight(1f))
                    }
                }
            }
            if (authRequired) item { MfaReauthCard(repository) { scope.launch { reload() } } }
            else if (error.isNotBlank()) item { ErrorCard(error) { scope.launch { reload() } } }
            else if (loading && scores.isEmpty()) item { LoadingCard() }
            else if (scores.isEmpty()) {
                item {
                    Card(shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Outlined.Assessment, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(8.dp))
                            Text("暂无成绩数据", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                items(scores, key = { "${it.term}-${it.code}-${it.course}" }) { ScoreCard(it) }
            }
        }
    }
}

@Composable
private fun SummaryCell(label: String, value: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ScoreCard(score: TustScore) {
    Card(shape = RoundedCornerShape(18.dp), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(score.course, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (score.code.isNotBlank()) Text(score.code, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    score.score.ifBlank { "—" },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (score.score.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                )
            }
            val details = buildList {
                if (score.status.isNotBlank()) add(score.status)
                if (score.nature.isNotBlank()) add(score.nature)
                if (score.credit.isNotBlank()) add("${score.credit} 学分")
                if (score.gpa.isNotBlank()) add("绩点 ${score.gpa}")
                if (score.teacher.isNotBlank()) add(score.teacher)
                if (score.examType.isNotBlank()) add(score.examType)
            }.joinToString(" · ")
            if (details.isNotBlank()) Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (score.term.isNotBlank()) Text(score.term, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ProfileScreen(repository: TustRepository, account: String, onLogout: () -> Unit) {
    var showDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("我的", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                    Icon(Icons.Outlined.Person, null, Modifier.padding(14.dp).size(30.dp), tint = Color.White)
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(account, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("天津科技大学 · 统一身份认证", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Card(shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("应用信息", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("天科大校园助手", style = MaterialTheme.typography.bodyMedium)
                Text("当前版本：课表 / 成绩查询", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("数据仅保存在本机，退出登录会清除本地会话。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        OutlinedButton(
            onClick = { showDialog = true },
            modifier = Modifier.fillMaxWidth().height(50.dp),
        ) {
            Icon(Icons.Outlined.Logout, null)
            Spacer(Modifier.width(8.dp))
            Text("退出登录")
        }
    }
    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("退出登录") },
            text = { Text("将清除本机保存的登录会话和学号，下次使用需要重新登录。") },
            confirmButton = {
                TextButton(onClick = {
                    showDialog = false
                    scope.launch { repository.logout(); onLogout() }
                }) { Text("退出") }
            },
            dismissButton = { TextButton(onClick = { showDialog = false }) { Text("取消") } },
        )
    }
}

@Composable
internal fun MfaReauthCard(repository: TustRepository, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("需要重新完成短信验证", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("CAS 会话仍停留在多因子认证。请保持校园网 VPN 连接，获取验证码后继续。", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = code,
                onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) code = it },
                label = { Text("6 位短信验证码") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            val r = repository.sendMfaCode()
                            message = r.optString("message", if (r.optBoolean("ok")) "验证码已发送" else "发送失败")
                            if (r.optBoolean("ok") && r.optString("mobile").isNotBlank()) message += " · ${r.optString("mobile")}"
                            busy = false
                        }
                    },
                    enabled = !busy,
                ) { Text("发送验证码") }
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            val r = repository.submitMfaCode(code)
                            if (r.optBoolean("ok")) onSuccess() else message = r.optString("message", "验证失败")
                            busy = false
                        }
                    },
                    enabled = code.length == 6 && !busy,
                ) { Text("完成验证") }
            }
            if (busy) CircularProgressIndicator(Modifier.size(22.dp))
            if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun LoadingCard() {
    Card(shape = RoundedCornerShape(20.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(28.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text("正在加载…")
        }
    }
}

@Composable
internal fun ErrorCard(message: String, onRetry: () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message, color = MaterialTheme.colorScheme.onErrorContainer, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onRetry) { Text("重试") }
        }
    }
}

private fun Color.luminance(): Float = (0.2126f * red + 0.7152f * green + 0.0722f * blue)
