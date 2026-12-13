package com.schedule.tust.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.schedule.tust.data.ClassroomCatalog
import com.schedule.tust.data.ClassroomUseResult
import com.schedule.tust.data.FreeClassroomGroup
import com.schedule.tust.data.TustExam
import com.schedule.tust.data.TustMfaRequiredException
import com.schedule.tust.data.TustRepository
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
internal fun ExamScheduleScreen(repository: TustRepository, refreshKey: Int, onRefresh: () -> Unit) {
    var exams by remember { mutableStateOf<List<TustExam>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var authRequired by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    suspend fun reload() {
        loading = true; error = ""; authRequired = false
        repository.loadExams().onSuccess { exams = it }.onFailure {
            authRequired = it is TustMfaRequiredException; error = it.message ?: "考试安排加载失败"
        }
        loading = false
    }
    LaunchedEffect(refreshKey) { reload() }
    Column(Modifier.fillMaxSize()) {
    ScreenTopBar("考试安排", "教务系统 · 本学期", onRefresh, loading)
    LazyColumn(Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (authRequired) item { MfaReauthCard(repository) { scope.launch { reload() } } }
        else if (error.isNotBlank()) item { ErrorCard(error) { scope.launch { reload() } } }
        else if (loading && exams.isEmpty()) item { LoadingCard() }
        else if (exams.isEmpty()) item { Text("暂无考试安排", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        else items(exams, key = { it.course + it.date + it.start }) { exam ->
            Card {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(exam.course, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("${exam.date} ${exam.start}-${exam.end} ${exam.week}".trim(), style = MaterialTheme.typography.titleSmall)
                    Text(listOf(exam.examType, exam.place, exam.seat.takeIf { it.isNotBlank() }?.let { "座位号 $it" }).filterNotNull().joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    if (exam.notice.isNotBlank()) Text(exam.notice, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    }
}

@Composable
internal fun FreeClassroomScreen(repository: TustRepository, refreshKey: Int, onRefresh: () -> Unit) {
    var catalog by remember { mutableStateOf(ClassroomCatalog(emptyList(), emptyList())) }
    var campus by remember { mutableStateOf("") }
    var building by remember { mutableStateOf("") }
    var sections by remember { mutableStateOf("3,4,5") }
    var selectedSections by remember { mutableStateOf(setOf(3, 4, 5)) }
    var dayplus by remember { mutableIntStateOf(0) }
    var groups by remember { mutableStateOf<List<FreeClassroomGroup>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var authRequired by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val campuses = catalog.campuses
    val buildings = catalog.buildings.filter { it.campus == campus }

    suspend fun reload(loadRooms: Boolean) {
        loading = true; error = ""; authRequired = false
        if (loadRooms) {
            repository.loadFreeClassrooms(campus, campuses.firstOrNull { it.code == campus }?.name.orEmpty(), building, sections, dayplus)
                .onSuccess { groups = it; loaded = true }.onFailure {
                    authRequired = it is TustMfaRequiredException; error = it.message ?: "空闲教室加载失败"
                }
        } else {
            repository.loadClassroomCatalog().onSuccess {
                catalog = it
                if (campus.isBlank()) campus = it.campuses.firstOrNull { it.code == "04" }?.code ?: it.campuses.firstOrNull()?.code.orEmpty()
                if (building.isBlank()) building = it.buildings.firstOrNull { it.campus == campus }?.code.orEmpty()
            }.onFailure { authRequired = it is TustMfaRequiredException; error = it.message ?: "教室目录加载失败" }
        }
        loading = false
    }
    LaunchedEffect(refreshKey) { reload(false) }
    Column(Modifier.fillMaxSize()) {
    ScreenTopBar("空闲教室查询", "按校区、教学楼与节次查询", onRefresh, loading)
    LazyColumn(Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("校区", style = MaterialTheme.typography.titleSmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(campuses, key = { it.code }) { option -> FilterChip(selected = campus == option.code, onClick = { campus = option.code; building = catalog.buildings.firstOrNull { it.campus == campus }?.code.orEmpty() }, label = { Text(option.name) }) }
                    }
                    Text("教学楼", style = MaterialTheme.typography.titleSmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(buildings, key = { it.campus + it.code }) { option -> FilterChip(selected = building == option.code, onClick = { building = option.code }, label = { Text(option.name) }) }
                    }
                    Text("节次（可多选）", style = MaterialTheme.typography.titleSmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items((1..13).toList()) { section ->
                            FilterChip(
                                selected = section in selectedSections,
                                onClick = {
                                    selectedSections = if (section in selectedSections) selectedSections - section else selectedSections + section
                                    sections = selectedSections.sorted().joinToString(",")
                                },
                                label = { Text("$section") },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("今天", "明天", "后天").forEachIndexed { index, label -> FilterChip(selected = dayplus == index, onClick = { dayplus = index }, label = { Text(label) }) }
                    }
                    Button(onClick = { scope.launch { reload(true) } }, enabled = campus.isNotBlank() && building.isNotBlank() && sections.isNotBlank() && !loading) { Text("查询空闲教室") }
                }
            }
        }
        if (authRequired) item { MfaReauthCard(repository) { scope.launch { reload(true) } } }
        else if (error.isNotBlank()) item { ErrorCard(error) { scope.launch { reload(true) } } }
        else if (loading) item { LoadingCard() }
        else if (!loaded) item { Text("选择条件后查询", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        else if (groups.all { it.items.isEmpty() }) item { Text("当前条件下暂无空闲教室", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        else {
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Box(Modifier.width(92.dp), contentAlignment = androidx.compose.ui.Alignment.Center) { Text("节次", style = MaterialTheme.typography.titleSmall) }
                    Text("空闲教室（座位数）", style = MaterialTheme.typography.titleSmall)
                }
            }
            items(groups, key = { it.section }) { group ->
                Card {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                        Column(Modifier.width(92.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                            Text("第${group.section}节", fontWeight = FontWeight.Bold)
                            Text("${group.items.size} 间", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (group.items.isEmpty()) Text("无空闲教室", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            else group.items.groupBy { it.floor }.toSortedMap().forEach { (floor, rooms) ->
                                val text = rooms.joinToString("，") { room -> "${room.room} (${room.seats})" }
                                Text(if (floor.isBlank()) text else "${floor}层：$text", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
internal fun ClassroomUseScreen(repository: TustRepository, refreshKey: Int, onRefresh: () -> Unit) {
    var catalog by remember { mutableStateOf(ClassroomCatalog(emptyList(), emptyList())) }
    var campus by remember { mutableStateOf("") }
    var building by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now().toString()) }
    var result by remember { mutableStateOf<ClassroomUseResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var authRequired by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val buildings = catalog.buildings.filter { it.campus == campus }

    suspend fun reload(loadRooms: Boolean) {
        loading = true; error = ""; authRequired = false
        if (loadRooms) {
            repository.loadClassroomUse(campus, building, date).onSuccess { result = it; loaded = true }.onFailure {
                authRequired = it is TustMfaRequiredException; error = it.message ?: "教室使用状况加载失败"
            }
        } else {
            repository.loadClassroomCatalog().onSuccess {
                catalog = it
                if (campus.isBlank()) campus = it.campuses.firstOrNull { it.code == "04" }?.code ?: it.campuses.firstOrNull()?.code.orEmpty()
                if (building.isBlank()) building = it.buildings.firstOrNull { it.campus == campus }?.code.orEmpty()
            }.onFailure { authRequired = it is TustMfaRequiredException; error = it.message ?: "教室目录加载失败" }
        }
        loading = false
    }
    LaunchedEffect(refreshKey) { reload(false) }
    Column(Modifier.fillMaxSize()) {
    ScreenTopBar("教室使用状况", "查看教室占用节次", onRefresh, loading)
    LazyColumn(Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("校区", style = MaterialTheme.typography.titleSmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(catalog.campuses, key = { it.code }) { option -> FilterChip(selected = campus == option.code, onClick = { campus = option.code; building = catalog.buildings.firstOrNull { it.campus == campus }?.code.orEmpty() }, label = { Text(option.name) }) }
                    }
                    Text("教学楼", style = MaterialTheme.typography.titleSmall)
                    LazyRow(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(buildings, key = { it.campus + it.code }) { option -> FilterChip(selected = building == option.code, onClick = { building = option.code }, label = { Text(option.name) }) }
                    }
                    OutlinedTextField(date, { date = it }, label = { Text("日期 YYYY-MM-DD") }, modifier = Modifier.fillMaxWidth())
                    Button(onClick = { scope.launch { reload(true) } }, enabled = campus.isNotBlank() && building.isNotBlank() && date.isNotBlank() && !loading) { Text("查询使用状况") }
                }
            }
        }
        if (authRequired) item { MfaReauthCard(repository) { scope.launch { reload(true) } } }
        else if (error.isNotBlank()) item { ErrorCard(error) { scope.launch { reload(true) } } }
        else if (loading) item { LoadingCard() }
        else if (!loaded || result == null) item { Text("选择条件后查询", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        else {
            val data = result!!
            val weekName = when (data.week) { 1 -> "星期一"; 2 -> "星期二"; 3 -> "星期三"; 4 -> "星期四"; 5 -> "星期五"; 6 -> "星期六"; else -> "星期日" }
            item {
                Card {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${data.date} · $weekName", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("共 ${data.rooms.size} 间教室 · ${data.sectionCount} 节", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text("■ 占用", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                            Text("□ 空闲", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth()) {
                    Box(Modifier.width(112.dp).padding(4.dp)) { Text("教室 / 座位", style = MaterialTheme.typography.bodySmall) }
                    LazyRow(Modifier.weight(1f)) {
                        items((1..data.sectionCount.coerceAtLeast(1)).toList()) { section ->
                            Box(Modifier.width(46.dp).padding(2.dp), contentAlignment = androidx.compose.ui.Alignment.Center) { Text("$section", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
            items(data.rooms, key = { it.code }) { room ->
                Card {
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Column(Modifier.width(112.dp).padding(horizontal = 8.dp)) {
                            Text(room.room, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                            Text("${room.seats} 座", style = MaterialTheme.typography.bodySmall)
                        }
                        LazyRow(Modifier.weight(1f)) {
                            items((1..data.sectionCount.coerceAtLeast(1)).toList()) { section ->
                                val busy = section in room.occupied
                                Box(
                                    Modifier.width(42.dp).height(34.dp).padding(2.dp)
                                        .background(if (busy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp)),
                                    contentAlignment = androidx.compose.ui.Alignment.Center,
                                ) { Text(if (busy) "占" else "闲", style = MaterialTheme.typography.bodySmall, color = if (busy) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}
