package kr.rnd.visionclicker.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kr.rnd.visionclicker.data.LogEntity
import kr.rnd.visionclicker.data.TemplateEntity
import kr.rnd.visionclicker.data.TemplateType
import kr.rnd.visionclicker.engine.AutoState
import kr.rnd.visionclicker.engine.LogLevel
import kr.rnd.visionclicker.engine.RunMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun Header(title: String, onBack: (() -> Unit)? = null, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) TextButton(onClick = onBack) { Text("← 뒤로") }
        Text(
            title, style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        action?.invoke()
    }
}

// ---------------------------------------------------------------- 이용 동의

@Composable
fun ConsentScreen(onAccept: () -> Unit, onDecline: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState())) {
        Text("이용 전 확인", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        Text(
            "이 앱은 화면을 분석해 사용자가 등록한 대상을 대신 탭하는 자동화 도구입니다. " +
                "아래 원칙에 동의해야 사용할 수 있습니다."
        )
        Spacer(Modifier.height(12.dp))
        listOf(
            "사용자가 직접 선택해 승인한 앱 화면에서만 동작합니다.",
            "로그인 정보·인증 정보를 수집하지 않으며, 비밀번호 입력 화면이 보이면 자동으로 멈춥니다.",
            "CAPTCHA 등 보안 인증 화면이 보이면 자동으로 멈춥니다. 이를 우회하는 용도로 쓸 수 없습니다.",
            "광고 클릭, 포인트·리워드 적립 등 대상 서비스의 이용약관이 금지하는 자동화에 사용하지 않습니다. " +
                "약관 준수 책임은 사용자에게 있습니다.",
            "화면 데이터는 기기 밖으로 전송되지 않습니다. 이 앱에는 인터넷 권한이 없습니다.",
            "템플릿 이미지와 실행 로그는 기기 내부 저장소에만 저장됩니다.",
        ).forEach { Text("• $it", Modifier.padding(vertical = 4.dp)) }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onAccept) { Text("동의하고 시작") }
            OutlinedButton(onClick = onDecline) { Text("동의하지 않음") }
        }
    }
}

// ---------------------------------------------------------------- 대시보드

@Composable
fun DashboardScreen(
    vm: MainViewModel,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onOpenTest: () -> Unit,
) {
    val status by vm.status.collectAsStateWithLifecycle()
    val running by vm.running.collectAsStateWithLifecycle()
    val accessibility by vm.accessibilityOn.collectAsStateWithLifecycle()
    val templates by vm.templates.collectAsStateWithLifecycle()
    val config by vm.config.collectAsStateWithLifecycle()
    val logs by vm.logs.collectAsStateWithLifecycle()
    var showApps by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Header("비전클리커")

        Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("상태", Modifier.width(96.dp))
                    Text(status.state.label, fontWeight = FontWeight.Bold, color = stateColor(status.state))
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { status.progress }, modifier = Modifier.fillMaxWidth())
                Text(
                    "진행률 ${(status.progress * 100).toInt()}% · 작업 ${status.taskNo}/${status.taskTotal}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                StatRow("인식된 이미지", status.templateName)
                StatRow("매칭 점수", "%.3f".format(status.score))
                StatRow("클릭 좌표", if (status.clickX >= 0) "(${status.clickX}, ${status.clickY})" else "-")
                StatRow("실행 횟수", "${status.runCount}회")
                StatRow("오류 횟수", "${status.errorCount}회")
                if (status.message.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(status.message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(onClick = onStart, enabled = !running, modifier = Modifier.weight(1f)) { Text("자동화 시작") }
            Button(
                onClick = onStop, enabled = running, modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) { Text("정지") }
        }

        Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text("실행 조건", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                CheckRow("접근성 서비스", accessibility, if (accessibility) "켜짐" else "꺼짐", "설정 열기", onOpenAccessibility)
                val enabled = templates.count { it.enabled }
                CheckRow("활성 템플릿", enabled > 0, "${enabled}개", "관리") { onNavigate(Screen.TEMPLATES) }
                CheckRow(
                    "허용한 앱", config.allowedPackages.isNotEmpty(),
                    "${config.allowedPackages.size}개", "선택",
                ) { showApps = true }
                Text(
                    "화면 캡처 권한은 시작할 때마다 시스템 창에서 직접 승인합니다.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { onNavigate(Screen.SETTINGS) }, modifier = Modifier.weight(1f)) { Text("설정") }
            OutlinedButton(onClick = { onNavigate(Screen.LOGS) }, modifier = Modifier.weight(1f)) { Text("로그") }
            OutlinedButton(onClick = onOpenTest, modifier = Modifier.weight(1f)) { Text("테스트 화면") }
        }

        Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text("최근 로그", style = MaterialTheme.typography.titleMedium)
                if (logs.isEmpty()) Text("아직 기록이 없습니다.", style = MaterialTheme.typography.bodySmall)
                logs.take(8).forEach { LogLine(it) }
            }
        }
    }

    if (showApps) {
        AppPickerDialog(
            selected = config.allowedPackages,
            onDismiss = { showApps = false },
            onConfirm = {
                vm.updateConfig(config.copy(allowedPackages = it))
                showApps = false
            },
        )
    }
}

@Composable
private fun stateColor(s: AutoState): Color = when (s) {
    AutoState.ERROR -> MaterialTheme.colorScheme.error
    AutoState.STOPPED, AutoState.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.primary
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(Modifier.padding(vertical = 1.dp)) {
        Text(label, Modifier.width(96.dp), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun CheckRow(label: String, ok: Boolean, value: String, action: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "✓" else "✕", Modifier.width(24.dp), color = if (ok) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error)
        Text(label, Modifier.width(110.dp))
        Text(value, Modifier.weight(1f))
        TextButton(onClick = onClick) { Text(action) }
    }
}

private class AppEntry(val label: String, val pkg: String)

private fun launchableApps(context: Context): List<AppEntry> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .map { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
        .distinctBy { it.pkg }
        .sortedBy { it.label.lowercase() }
}

@Composable
private fun AppPickerDialog(selected: Set<String>, onDismiss: () -> Unit, onConfirm: (Set<String>) -> Unit) {
    val context = LocalContext.current
    val apps = remember { launchableApps(context) }
    var chosen by remember { mutableStateOf(selected) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("자동화를 허용할 앱") },
        text = {
            Column {
                Text(
                    "선택한 앱이 화면 맨 앞에 있을 때만 화면을 분석하고 클릭합니다. " +
                        "해당 앱의 이용약관이 자동화를 금지하지 않는지 직접 확인하세요.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.height(360.dp)) {
                    items(apps, key = { it.pkg }) { app ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = app.pkg in chosen,
                                onCheckedChange = { on -> chosen = if (on) chosen + app.pkg else chosen - app.pkg },
                            )
                            Column {
                                Text(app.label)
                                Text(app.pkg, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(chosen) }) { Text("확인") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

// ---------------------------------------------------------------- 템플릿 관리

@Composable
fun TemplatesScreen(vm: MainViewModel, onBack: () -> Unit, onPickImage: () -> Unit) {
    val templates by vm.templates.collectAsStateWithLifecycle()
    var addText by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<TemplateEntity?>(null) }

    Column(Modifier.fillMaxSize()) {
        Header("템플릿 관리", onBack)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = onPickImage, modifier = Modifier.weight(1f)) { Text("이미지 등록") }
            OutlinedButton(onClick = { addText = true }, modifier = Modifier.weight(1f)) { Text("텍스트(OCR) 등록") }
        }
        Text(
            "이미지 등록: 대상 앱의 전체 화면 스크린샷을 고른 뒤 찾을 부분을 드래그해 잘라냅니다.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
        )
        if (templates.isEmpty()) {
            Text("등록된 템플릿이 없습니다.", Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(templates, key = { it.id }) { t ->
                TemplateCard(
                    t = t,
                    onChange = vm::update,
                    onMove = { up -> vm.move(t, up) },
                    onDelete = { deleting = t },
                )
            }
        }
    }

    if (addText) {
        var name by remember { mutableStateOf("") }
        var keyword by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addText = false },
            title = { Text("텍스트 템플릿") },
            text = {
                Column {
                    OutlinedTextField(name, { name = it }, label = { Text("이름") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(keyword, { keyword = it }, label = { Text("화면에서 찾을 키워드") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = keyword.isNotBlank(),
                    onClick = {
                        vm.addText(name.ifBlank { keyword.trim() }, keyword.trim())
                        addText = false
                    },
                ) { Text("등록") }
            },
            dismissButton = { TextButton(onClick = { addText = false }) { Text("취소") } },
        )
    }

    deleting?.let { t ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("템플릿 삭제") },
            text = { Text("'${t.name}' 템플릿을 삭제합니다.") },
            confirmButton = {
                TextButton(onClick = { vm.delete(t); deleting = null }) { Text("삭제") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("취소") } },
        )
    }
}

@Composable
private fun TemplateCard(
    t: TemplateEntity,
    onChange: (TemplateEntity) -> Unit,
    onMove: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (t.type == TemplateType.IMAGE) {
                    val bmp = remember(t.imagePath) { t.imagePath?.let { BitmapFactory.decodeFile(it) } }
                    if (bmp != null) {
                        Image(
                            bmp.asImageBitmap(), contentDescription = t.name,
                            modifier = Modifier.size(56.dp).background(Color(0x11000000)),
                            contentScale = ContentScale.Fit,
                        )
                    }
                } else {
                    Text("가", Modifier.size(56.dp).background(Color(0x11000000)).padding(14.dp), fontWeight = FontWeight.Bold)
                }
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(t.name, fontWeight = FontWeight.Bold)
                    Text(
                        if (t.type == TemplateType.TEXT) "텍스트: ${t.keyword}" else "이미지",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = t.enabled, onCheckedChange = { onChange(t.copy(enabled = it)) })
            }

            if (t.type == TemplateType.IMAGE) {
                // 슬라이더는 손을 뗄 때만 저장한다.
                var threshold by remember(t.id, t.threshold) { mutableStateOf(t.threshold) }
                Text("유사도 임계값 ${"%.2f".format(threshold)}", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = threshold,
                    onValueChange = { threshold = it },
                    onValueChangeFinished = { onChange(t.copy(threshold = threshold)) },
                    valueRange = 0.5f..0.99f,
                )
                var required by remember(t.id) { mutableStateOf(t.requiredText.orEmpty()) }
                OutlinedTextField(
                    value = required,
                    onValueChange = {
                        required = it
                        onChange(t.copy(requiredText = it.trim().ifEmpty { null }))
                    },
                    label = { Text("함께 있어야 하는 텍스트 (선택, OCR)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                NumberField(
                    label = "클릭 전 대기(ms)",
                    value = t.preClickDelayMs,
                    range = 0L..60000L,
                    modifier = Modifier.width(150.dp),
                ) { onChange(t.copy(preClickDelayMs = it)) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { onMove(true) }) { Text("▲") }
                TextButton(onClick = { onMove(false) }) { Text("▼") }
                TextButton(onClick = onDelete) { Text("삭제", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun NumberField(
    label: String,
    value: Long,
    range: LongRange,
    modifier: Modifier = Modifier,
    onChange: (Long) -> Unit,
) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { s ->
            text = s.filter { it.isDigit() }.take(7)
            text.toLongOrNull()?.let { if (it in range && it != value) onChange(it) }
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

// ---------------------------------------------------------------- 설정

@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit) {
    val c by vm.config.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("설정", onBack)
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("실행 방식", style = MaterialTheme.typography.titleMedium)
            RunMode.entries.forEach { m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = c.mode == m, onClick = { vm.updateConfig(c.copy(mode = m)) })
                    Text(m.label)
                }
            }
            val field = Modifier.fillMaxWidth()
            NumberField(
                if (c.mode == RunMode.SEQUENTIAL) "전체 목록 반복 횟수 (1~1000)" else "최대 클릭 횟수 (1~1000)",
                c.maxCycles.toLong(), 1L..1000L, field,
            ) { vm.updateConfig(c.copy(maxCycles = it.toInt())) }
            NumberField("실패 시 최대 재시도 횟수 (0~10)", c.maxRetries.toLong(), 0L..10L, field) {
                vm.updateConfig(c.copy(maxRetries = it.toInt()))
            }
            NumberField("대상을 못 찾을 때 대기 한도(초, 3~600)", c.searchTimeoutSec.toLong(), 3L..600L, field) {
                vm.updateConfig(c.copy(searchTimeoutSec = it.toInt()))
            }
            NumberField("화면 분석 간격(ms, 100~5000)", c.pollIntervalMs, 100L..5000L, field) {
                vm.updateConfig(c.copy(pollIntervalMs = it))
            }
            NumberField("클릭 후 결과 확인 대기(ms, 200~10000)", c.verifyDelayMs, 200L..10000L, field) {
                vm.updateConfig(c.copy(verifyDelayMs = it))
            }
            NumberField("같은 대상 재인식 금지 시간(ms, 0~60000)", c.dedupeWindowMs, 0L..60000L, field) {
                vm.updateConfig(c.copy(dedupeWindowMs = it))
            }
            Text(
                "반복 횟수와 재시도 횟수에는 항상 상한이 있어 무한 반복이 일어나지 않습니다. " +
                    "클릭 후 화면이 변하지 않으면 실패로 처리하고, 재시도 한도를 넘으면 오류 상태로 멈춥니다.",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

// ---------------------------------------------------------------- 로그

private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.KOREA)

@Composable
private fun LogLine(l: LogEntity) {
    val color = when (l.level) {
        LogLevel.ERROR.name -> MaterialTheme.colorScheme.error
        LogLevel.WARN.name -> Color(0xFFB26A00)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val state = runCatching { AutoState.valueOf(l.state).label }.getOrDefault(l.state)
    Text(
        "${timeFormat.format(Date(l.timeMs))} [$state] ${l.message}",
        color = color, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(vertical = 2.dp),
    )
}

@Composable
fun LogsScreen(vm: MainViewModel, onBack: () -> Unit) {
    val logs by vm.logs.collectAsStateWithLifecycle()
    var errorsOnly by remember { mutableStateOf(false) }
    val problems = logs.filter { it.level != LogLevel.INFO.name }
    Column(Modifier.fillMaxSize()) {
        Header("실행 로그", onBack) { TextButton(onClick = vm::clearLogs) { Text("지우기") } }
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !errorsOnly, onClick = { errorsOnly = false }, label = { Text("전체 ${logs.size}") })
            FilterChip(selected = errorsOnly, onClick = { errorsOnly = true }, label = { Text("경고·오류 ${problems.size}") })
        }
        if (problems.isNotEmpty()) {
            // 오류 분석: 같은 원인끼리 묶어 빈도순으로 보여 준다.
            Card(Modifier.fillMaxWidth().padding(12.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("오류 분석 (최근 ${logs.size}건 기준)", style = MaterialTheme.typography.titleSmall)
                    problems.groupingBy { it.message.substringBefore(" — ").substringBefore(" (") }
                        .eachCount().entries.sortedByDescending { it.value }.take(5)
                        .forEach { Text("${it.value}회 · ${it.key}", style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        HorizontalDivider()
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            items(if (errorsOnly) problems else logs, key = { it.id }) { LogLine(it) }
        }
    }
}
