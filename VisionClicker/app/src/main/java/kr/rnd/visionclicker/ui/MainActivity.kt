package kr.rnd.visionclicker.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kr.rnd.visionclicker.App
import kr.rnd.visionclicker.service.AutomationService

enum class Screen { DASHBOARD, TEMPLATES, CROP, SETTINGS, LOGS }

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private var screen by mutableStateOf(Screen.DASHBOARD)
    private var cropSource by mutableStateOf<Bitmap?>(null)

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val data = r.data
            if (r.resultCode == RESULT_OK && data != null) {
                AutomationService.start(this, r.resultCode, data)
                toast("자동화를 시작했습니다. 승인한 앱 화면으로 이동하세요.")
            } else {
                toast("화면 캡처 권한이 승인되지 않아 시작하지 않았습니다.")
            }
        }

    private val notificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { requestProjection() }

    private val pickImage =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                val bmp = decode(this, uri)
                if (bmp == null) toast("이미지를 열 수 없습니다.") else {
                    cropSource = bmp
                    screen = Screen.CROP
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding()) {
                        val consent by vm.consent.collectAsStateWithLifecycle()
                        if (!consent) {
                            ConsentScreen(onAccept = vm::acceptConsent, onDecline = ::finish)
                        } else {
                            BackHandler(enabled = screen != Screen.DASHBOARD) {
                                screen = if (screen == Screen.CROP) Screen.TEMPLATES else Screen.DASHBOARD
                            }
                            when (screen) {
                                Screen.DASHBOARD -> DashboardScreen(
                                    vm = vm,
                                    onStart = ::startAutomation,
                                    onStop = { AutomationService.stop(this@MainActivity) },
                                    onOpenAccessibility = {
                                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                    },
                                    onNavigate = { screen = it },
                                    onOpenTest = {
                                        startActivity(Intent(this@MainActivity, TestTargetActivity::class.java))
                                    },
                                )
                                Screen.TEMPLATES -> TemplatesScreen(
                                    vm = vm,
                                    onBack = { screen = Screen.DASHBOARD },
                                    onPickImage = {
                                        pickImage.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                )
                                Screen.CROP -> {
                                    val src = cropSource
                                    if (src == null) screen = Screen.TEMPLATES else CropScreen(
                                        source = src,
                                        onSave = { name, cropped ->
                                            vm.addImage(name, cropped, minOf(src.width, src.height))
                                            cropSource = null
                                            screen = Screen.TEMPLATES
                                        },
                                        onCancel = { cropSource = null; screen = Screen.TEMPLATES },
                                    )
                                }
                                Screen.SETTINGS -> SettingsScreen(vm = vm, onBack = { screen = Screen.DASHBOARD })
                                Screen.LOGS -> LogsScreen(vm = vm, onBack = { screen = Screen.DASHBOARD })
                            }
                        }
                    }
                }
            }
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    /** 시작 전 점검. 조건이 하나라도 빠지면 시작하지 않고 이유를 알려준다. */
    private fun startAutomation() {
        val problem = when {
            !(application as App).openCvReady -> "이미지 인식 엔진(OpenCV)을 불러오지 못했습니다."
            !vm.accessibilityOn.value -> "접근성 서비스를 먼저 켜 주세요."
            vm.templates.value.none { it.enabled } -> "활성화된 템플릿이 없습니다."
            vm.config.value.allowedPackages.isEmpty() -> "자동화를 허용할 앱을 먼저 선택해 주세요."
            vm.running.value -> "이미 실행 중입니다."
            else -> null
        }
        if (problem != null) {
            toast(problem)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            requestProjection()
        }
    }

    private fun requestProjection() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    companion object {
        fun decode(context: Context, uri: Uri): Bitmap? = runCatching {
            val src = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
            }.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
        }.getOrNull()
    }
}
