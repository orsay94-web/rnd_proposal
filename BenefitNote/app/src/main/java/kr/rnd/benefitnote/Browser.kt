package kr.rnd.benefitnote

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 앱 내 브라우저. 페이지를 보여 주기만 한다.
 * - 클릭·스크롤·입력을 대신 하지 않는다(스크립트 주입, 자동 동작 없음).
 * - 쿠키·로그인 정보를 읽지 않는다. 로그인은 해당 사이트 페이지에서 사용자가 직접 한다.
 * - 사용자가 연 페이지의 제목·주소·시각만 기기 안에 기록한다.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(startUrl: String, onClose: () -> Unit, onBookmark: (String, String) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val scope = rememberCoroutineScope()

    var title by remember { mutableStateOf("") }
    var url by remember { mutableStateOf(startUrl) }
    var progress by remember { mutableIntStateOf(0) }
    var earlierVisits by remember { mutableIntStateOf(0) }
    var seconds by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }

    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true // 대상 사이트가 동작하려면 필요. 앱이 스크립트를 넣지는 않는다.
            settings.domStorageEnabled = true
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    progress = newProgress
                }

                override fun onReceivedTitle(view: WebView, t: String?) {
                    title = t.orEmpty()
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val scheme = request.url.scheme?.lowercase()
                    if (scheme == "http" || scheme == "https") return false
                    // 앱 실행 링크(intent:// 등)는 사용자가 누른 경우에만 외부 앱으로 넘긴다.
                    if (request.hasGesture()) {
                        runCatching {
                            val intent = Intent.parseUri(request.url.toString(), Intent.URI_INTENT_SCHEME)
                                .addCategory(Intent.CATEGORY_BROWSABLE)
                            intent.component = null
                            intent.selector = null
                            context.startActivity(intent)
                        }
                    }
                    return true
                }

                override fun onPageStarted(view: WebView, u: String, favicon: Bitmap?) {
                    url = u
                    seconds = 0
                    earlierVisits = 0
                    canGoBack = view.canGoBack()
                }

                override fun onPageFinished(view: WebView, u: String) {
                    canGoBack = view.canGoBack()
                    val pageTitle = view.title.orEmpty()
                    scope.launch { earlierVisits = app.recordVisit(u, pageTitle) }
                }
            }
            loadUrl(startUrl)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            webView.stopLoading()
            webView.destroy()
        }
    }
    // 현재 페이지에 머문 시간 표시(표시만 하며 아무 동작도 하지 않는다).
    LaunchedEffect(url) {
        while (true) {
            delay(1000)
            seconds++
        }
    }
    BackHandler { if (webView.canGoBack()) webView.goBack() else onClose() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("닫기") }
            TextButton(onClick = { webView.goBack() }, enabled = canGoBack) { Text("←") }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(title.ifBlank { Urls.host(url) }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    buildString {
                        append("머문 시간 %d:%02d".format(seconds / 60, seconds % 60))
                        if (earlierVisits > 0) append(" · 오늘 ${earlierVisits}번 본 페이지")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (earlierVisits > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { onBookmark(title.ifBlank { Urls.host(url) }, url) }) { Text("★ 추가") }
        }
        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        }
        AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
    }
}
