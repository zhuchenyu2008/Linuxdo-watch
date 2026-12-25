// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import do_.linux.lindo.core.links.PlatformDeepLinkBridge
import do_.linux.lindo.core.network.LinuxDoRepository as Repo
import do_.linux.lindo.core.network.UserApiKeyAuthManager as Auth
import do_.linux.lindo.ui.*
import do_.linux.lindo.ui.components.LinDoIcons as Icons
import kotlinx.coroutines.*

@Composable internal fun WatchShell() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cm = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
    val prefs = remember { context.getSharedPreferences("watch_display", Context.MODE_PRIVATE) }
    val check = remember { (context as? MainActivity)?.intent?.action == "dev.linuxdo.watch.READ_LATEST" }
    val s = remember {
        WatchState(scope, cm, { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }, check).apply {
            dark = prefs.getBoolean("dark", true)
            avatars = prefs.getBoolean("avatars", true)
            rich = prefs.getBoolean("rich", true)
            textScale = prefs.getFloat("scale", 1f).coerceIn(.9f, 1.2f)
        }
    }
    WatchNetwork(cm)
    WatchReadingSync(s)
    LaunchedEffect(s.dark, s.rich, s.avatars, s.textScale) {
        prefs.edit().putBoolean("dark", s.dark).putBoolean("avatars", s.avatars)
            .putBoolean("rich", s.rich).putFloat("scale", s.textScale).apply()
    }
    val tick by Auth.authStateTick.collectAsState()
    LaunchedEffect(tick) { s.syncAccount() }
    LaunchedEffect(Unit) {
        if (PlatformDeepLinkBridge.pendingIncomingDeepLinkUrl.value == null) s.refresh()
        if (Auth.isAuthorized()) {
            try { Repo.confirmHomeSession() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Server confirmation is still mandatory before writes. */ }
            s.syncAccount()
        }
    }
    val external by PlatformDeepLinkBridge.pendingIncomingDeepLinkUrl.collectAsState()
    LaunchedEffect(external, s.web, s.writing, s.panel) {
        val incoming = external ?: return@LaunchedEffect
        if (s.web == null && !s.writing && s.panel == Panel.READER) {
            PlatformDeepLinkBridge.consume(incoming)?.let(s::link)
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && s.lastUpdate > 0L &&
                System.currentTimeMillis() - s.lastUpdate > 300_000L && s.web == null && !s.busy &&
                s.panel == Panel.READER && s.target == null && s.feedScroll.firstVisibleItemIndex == 0) {
                s.refresh()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val palette = remember(s.dark) { buildLinDoPalette(s.dark, BrandThemeOption.OFFICIAL_GOLD) }
    val density = LocalDensity.current
    val primary = if (s.dark) Gold else Blue
    val colors = remember(s.dark, primary) {
        if (s.dark) darkColorScheme(primary = primary) else lightColorScheme(primary = primary)
    }
    CompositionLocalProvider(LocalLinDoDarkTheme provides s.dark, LocalPalette provides palette,
        LocalLinDoAnimations provides false,
        LocalDensity provides Density(density.density, s.textScale)) {
        MaterialTheme(colorScheme = colors) {
            val browser = s.web
            if (browser != null || s.panel == Panel.OTHER_LOGIN || s.panel == Panel.COMPOSE) {
                KeepAwakeDuringInput()
            }
            if (browser != null) {
                val renderer = PlatformWebLoginHost.webLoginRenderer
                if (renderer != null) renderer(browser, { s.webDone(false) },
                    { s.webDone(true) }, { s.webDone(true) })
                else Box(Modifier.fillMaxSize().background(Background), contentAlignment = Alignment.Center) {
                    Button("登录页暂不可用，返回") { s.webDone(false) }
                }
            } else WatchSwipeBack(s) {
                if (s.panel == Panel.LOGIN) WatchScanLogin(s, cm)
                else key(s.panel) { WatchScreen(s) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun WatchScreen(s: WatchState) {
    val screen = s.panel
    val main = screen == Panel.READER
    val list = if (main) s.state else rememberLazyListState()
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(list) { focus.requestFocus() }
    if (s.smokeTest) LaunchedEffect(s.detail?.id, main) {
        if (main && s.detail != null) {
            withFrameNanos { }
            withFrameNanos { }
            val layout = list.layoutInfo
            Log.i("WristRead", "op=layout items=${layout.totalItemsCount} viewport=" +
                "${layout.viewportSize.width}x${layout.viewportSize.height}")
        }
    }
    val content: @Composable () -> Unit = {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize()
            .onRotaryScrollEvent { event -> scope.launch { list.scrollBy(event.verticalScrollPixels) }; true }
            .focusRequester(focus).focusable().imePadding(),
            contentPadding = PaddingValues(start = 21.dp, end = 21.dp, top = 21.dp, bottom = 56.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (main) {
                if (s.target == null) feed(s) else thread(s)
            } else {
                item("back") {
                    Row(Modifier.fillMaxWidth(.72f), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center) {
                        Tool(Icons.ArrowLeft, "返回", caption = "返回", onClick = s::back, enabled = !s.writing)
                    }
                }
                panels(s, screen)
            }
            if (s.busy) item("busy") { Label(if (s.writing) "正在提交…" else "正在加载…", Accent) }
            s.error?.let { message ->
                item("error") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Label(message, Red, 14)
                        if (main) Button("重新加载", Icons.Refresh, onClick = { s.refresh(true) })
                        Button("站点验证", Icons.ShieldCheck) { s.web = VERIFY }
                        if (s.loggedIn) Button("账号管理", Icons.User) { s.push(Panel.ACCOUNT) }
                        else if (s.panel != Panel.LOGIN) Button("登录", Icons.User) { s.push(Panel.LOGIN) }
                    }
                }
            }
            if (!main) item("return") { Button("返回", Icons.ArrowLeft, enabled = !s.writing, onClick = s::back) }
        }
    }
    Box(Modifier.fillMaxSize().background(Background)) {
        if (main) {
            val pull = rememberPullToRefreshState()
            val pulling by remember(pull) { derivedStateOf { pull.distanceFraction > 0f } }
            val threshold = 42.dp
            Box(Modifier.fillMaxSize().pullToRefresh(isRefreshing = s.refreshing, state = pull,
                enabled = !s.busy || s.refreshing, threshold = threshold, onRefresh = { s.refresh(true) })) {
                content()
                if (pulling || s.refreshing) PullToRefreshDefaults.Indicator(state = pull, isRefreshing = s.refreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = Surface, color = Accent)
            }
        } else content()
        // The empty reader already has a loading label. Avoid animating a
        // second indicator throughout startup and while waiting for Wi-Fi.
        if (s.busy && !s.refreshing && (!main || s.detail != null ||
                (s.target == null && s.page.rows.isNotEmpty()))) LinearProgressIndicator(Modifier.align(Alignment.TopCenter)
            .padding(top = 10.dp).width(60.dp).height(2.dp), color = Gold)
    }
}
