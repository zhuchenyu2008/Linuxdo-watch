// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import android.net.ConnectivityManager
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import do_.linux.lindo.core.network.QrLoginManager
import do_.linux.lindo.core.network.QrParseResult
import kotlinx.coroutines.*

@Composable internal fun WatchScanLogin(s: WatchState, cm: ConnectivityManager) {
    val window = (LocalContext.current as? MainActivity)?.window
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var revision by remember { mutableIntStateOf(0) }
    var invite by remember { mutableStateOf<PairInvite?>(null) }
    var deadline by remember { mutableLongStateOf(0L) }
    var grant by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var seconds by remember { mutableIntStateOf(PairInvite.LIFETIME) }
    val listener = remember(revision) { WatchListener(cm) }

    fun clear() {
        invite = null
        grant = null
        listener.close()
    }
    fun restart() {
        clear()
        s.error = null
        failed = null
        seconds = PairInvite.LIFETIME
        revision++
    }
    DisposableEffect(lifecycle, listener) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val protected = ((window?.attributes?.flags ?: 0) and flag) != 0
        if (!protected) window?.addFlags(flag)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { clear(); failed = "配对已暂停" }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (!protected) window?.clearFlags(flag)
            listener.close()
        }
    }
    LaunchedEffect(listener) {
        try {
            val received = listener.waitForGrant { data, time -> invite = data; deadline = time }
            ensureActive()
            if (failed == null) {
                invite = null
                grant = received
                deadline = SystemClock.elapsedRealtime() + 60_000
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            ensureActive()
            if (failed == null) failed = if (e is WatchFailure) e.message else "无法配对，请检查 Wi-Fi"
            invite = null
        }
    }
    LaunchedEffect(deadline, listener) {
        if (deadline == 0L || (invite == null && grant == null)) return@LaunchedEffect
        val previous = view.keepScreenOn
        try {
            view.keepScreenOn = true
            while (invite != null || grant != null) {
                seconds = ((deadline - SystemClock.elapsedRealtime() + 999) / 1000).toInt()
                if (seconds <= 0) { failed = "配对已过期"; clear(); break }
                delay(400)
            }
        } finally { view.keepScreenOn = previous }
    }

    val qr = invite
    val pending = grant
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
        Box(Modifier.fillMaxSize().background(Background), contentAlignment = Alignment.Center) {
            when {
                s.writing -> Label("正在向 Linux.do 登录…", Ink, 15)
                pending != null -> {
                    val decoded = remember(pending) { QrLoginManager.parsePayload(pending) as? QrParseResult.Valid }
                    Column(Modifier.fillMaxWidth(.72f), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Label("手机已确认", Accent)
                        Label("@" + decoded?.payload?.username.orEmpty(), Ink, 15, true)
                        Button("登录此账号", primary = true, enabled = !s.busy && decoded != null) {
                            grant = null
                            failed = "请重新扫码"
                            s.signIn(pending)
                        }
                        Button("取消", onClick = s::back)
                    }
                }
                qr != null -> {
                    val bits = remember(qr) { QrLoginManager.encodeQrBooleanMatrix(qr.encode(), quietZone = 4) }
                    Text("核对  " + qr.displayCode, modifier = Modifier.align(Alignment.TopCenter).padding(top = 11.dp),
                        color = Accent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Canvas(Modifier.fillMaxWidth(.668f).aspectRatio(1f).background(Color.White)) {
                        val unit = (size.width / bits.size).toInt().coerceAtLeast(1).toFloat()
                        val offset = ((size.width - unit * bits.size) * .5f).toInt().toFloat()
                        for (y in bits.indices) for (x in bits[y].indices) if (bits[y][x]) {
                            drawRect(Color.Black, Offset(offset + x * unit, offset + y * unit), Size(unit, unit))
                        }
                    }
                    Box(Modifier.align(Alignment.BottomCenter).height(38.dp).width(126.dp)
                        .clickable { s.push(Panel.OTHER_LOGIN) }, contentAlignment = Alignment.Center) {
                        Text("其他方式  ·  ${seconds}s", color = Blue, fontSize = 12.sp)
                    }
                }
                failed != null -> Column(Modifier.fillMaxWidth(.72f), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Label((s.error ?: failed.orEmpty()).take(40), Ink, 13)
                    Button("重新生成", primary = true, onClick = ::restart)
                    Button("其他方式") { s.push(Panel.OTHER_LOGIN) }
                }
                else -> Label("正在生成配对码…", Grey)
            }
        }
    }
}
