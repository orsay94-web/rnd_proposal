package kr.rnd.benefitnote

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val db = (app as App).db
    val shortcuts = db.shortcuts().observe().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val visits = db.visits().observeDay(Urls.today()).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val reminders = db.reminders().observe().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun addShortcut(name: String, url: String) = viewModelScope.launch {
        db.shortcuts().insert(Shortcut(name = name, url = url, sortOrder = db.shortcuts().maxOrder() + 1))
    }

    fun updateShortcut(s: Shortcut) = viewModelScope.launch { db.shortcuts().update(s) }
    fun deleteShortcut(s: Shortcut) = viewModelScope.launch { db.shortcuts().delete(s) }
    fun clearVisits() = viewModelScope.launch { db.visits().clear() }

    fun addReminder(label: String, hour: Int, minute: Int) = viewModelScope.launch {
        val r = Reminder(label = label, hour = hour, minute = minute)
        ReminderScheduler.schedule(getApplication(), r.copy(id = db.reminders().insert(r)))
    }

    fun setReminderEnabled(r: Reminder, on: Boolean) = viewModelScope.launch {
        val updated = r.copy(enabled = on)
        db.reminders().update(updated)
        ReminderScheduler.schedule(getApplication(), updated)
    }

    fun deleteReminder(r: Reminder) = viewModelScope.launch {
        ReminderScheduler.cancel(getApplication(), r)
        db.reminders().delete(r)
    }
}

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private var browsing by mutableStateOf<String?>(null)
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) Toast.makeText(this, "알림 권한이 없어 알림이 표시되지 않습니다.", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding()) {
                        val url = browsing
                        if (url != null) {
                            BrowserScreen(
                                startUrl = url,
                                onClose = { browsing = null },
                                onBookmark = { name, u ->
                                    vm.addShortcut(name, u)
                                    Toast.makeText(this@MainActivity, "바로가기에 추가했습니다.", Toast.LENGTH_SHORT).show()
                                },
                            )
                        } else {
                            HomeScreen(vm, onOpen = { browsing = it }, onNeedNotifications = ::ensureNotifications)
                        }
                    }
                }
            }
        }
    }

    private fun ensureNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

@Composable
private fun HomeScreen(vm: MainViewModel, onOpen: (String) -> Unit, onNeedNotifications: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val visits by vm.visits.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Text("혜택노트", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp))
        TabRow(selectedTabIndex = tab) {
            listOf("바로가기", "오늘 본 페이지 ${visits.size}", "알림").forEachIndexed { i, label ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
            }
        }
        when (tab) {
            0 -> ShortcutsTab(vm, onOpen)
            1 -> VisitsTab(vm, onOpen)
            else -> RemindersTab(vm, onNeedNotifications)
        }
    }
}

@Composable
private fun ShortcutsTab(vm: MainViewModel, onOpen: (String) -> Unit) {
    val shortcuts by vm.shortcuts.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Shortcut?>(null) }
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Text(
            "자주 가는 혜택·적립 페이지를 모아 두는 곳입니다. 페이지는 직접 보고 직접 누릅니다. " +
                "이 앱은 클릭이나 스크롤을 대신 하지 않습니다.",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp),
        )
        LazyColumn(Modifier.weight(1f)) {
            items(shortcuts, key = { it.id }) { s ->
                Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp).clickable { onOpen(s.url) }) {
                    Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            Text(s.name, fontWeight = FontWeight.Bold)
                            Text(s.url, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { editing = s }) { Text("편집") }
                    }
                }
            }
        }
        Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth().padding(12.dp)) { Text("바로가기 추가") }
    }
    if (adding) {
        ShortcutDialog(null, onDismiss = { adding = false }, onDelete = {}) { name, url ->
            vm.addShortcut(name, url); adding = false
        }
    }
    editing?.let { s ->
        ShortcutDialog(s, onDismiss = { editing = null }, onDelete = { vm.deleteShortcut(s); editing = null }) { name, url ->
            vm.updateShortcut(s.copy(name = name, url = url)); editing = null
        }
    }
}

@Composable
private fun ShortcutDialog(existing: Shortcut?, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (String, String) -> Unit) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var url by remember { mutableStateOf(existing?.url.orEmpty()) }
    val normalized = Urls.normalizeInput(url)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "바로가기 추가" else "바로가기 편집") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("이름") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    url, { url = it }, label = { Text("주소") }, singleLine = true,
                    isError = url.isNotBlank() && normalized == null,
                )
                if (existing != null) {
                    TextButton(onClick = onDelete) { Text("이 바로가기 삭제", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = normalized != null, onClick = { onSave(name.ifBlank { Urls.host(normalized!!) }, normalized!!) }) {
                Text("저장")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

private val clock = SimpleDateFormat("HH:mm", Locale.KOREA)

@Composable
private fun VisitsTab(vm: MainViewModel, onOpen: (String) -> Unit) {
    val visits by vm.visits.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "오늘 이 앱에서 직접 연 페이지입니다. 기기에만 저장되고 7일 뒤 지워집니다.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = vm::clearVisits, enabled = visits.isNotEmpty()) { Text("모두 지우기") }
        }
        if (visits.isEmpty()) Text("아직 기록이 없습니다.", Modifier.padding(16.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(visits, key = { it.id }) { v ->
                Column(Modifier.fillMaxWidth().clickable { onOpen(v.url) }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(v.title.ifBlank { Urls.host(v.url) }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${clock.format(Date(v.lastMs))} · ${Urls.host(v.url)}" + if (v.count > 1) " · ${v.count}번" else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemindersTab(vm: MainViewModel, onNeedNotifications: () -> Unit) {
    val reminders by vm.reminders.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Text(
            "매일 정한 시각에 알림을 보냅니다. 절전 상태에서는 몇 분 늦을 수 있습니다.",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp),
        )
        LazyColumn(Modifier.weight(1f)) {
            items(reminders, key = { it.id }) { r ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("%02d:%02d".format(r.hour, r.minute), style = MaterialTheme.typography.titleLarge)
                        Text(r.label.ifBlank { "혜택 확인 시간" }, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = r.enabled, onCheckedChange = { vm.setReminderEnabled(r, it) })
                    TextButton(onClick = { vm.deleteReminder(r) }) { Text("삭제", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        Button(onClick = { onNeedNotifications(); adding = true }, modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Text("알림 추가")
        }
    }
    if (adding) {
        val time = rememberTimePickerState(initialHour = 10, initialMinute = 0, is24Hour = true)
        var label by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("알림 추가") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    TimePicker(state = time)
                    OutlinedTextField(label, { label = it }, label = { Text("메모 (예: 쇼핑라이브)") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.addReminder(label.trim(), time.hour, time.minute); adding = false }) { Text("저장") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("취소") } },
        )
    }
}
