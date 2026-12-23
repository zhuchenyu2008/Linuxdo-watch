// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import android.net.ConnectivityManager
import android.system.ErrnoException
import android.system.OsConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import do_.linux.lindo.core.network.LinuxDoRepository as Repo
import do_.linux.lindo.core.network.UserApiKeyAuthManager as Auth
import do_.linux.lindo.core.network.ApiFailureKind
import do_.linux.lindo.core.network.ApiMutationException
import do_.linux.lindo.core.network.ApiReadException
import do_.linux.lindo.ech.EchGatewayManager
import do_.linux.lindo.ui.*
import java.net.URLEncoder
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import kotlinx.coroutines.*
import lindo.composeapp.generated.resources.Res
import lindo.composeapp.generated.resources.lindo_linuxdo_mark
import org.jetbrains.compose.resources.painterResource

private val Gold = Color(0xffffb003)
private val Base = Color(0xff111113)
private val Muted = Color(0xffc0c0c6)
private const val SITE_LOGIN = "https://linux.do/login"
private const val SITE_VERIFY = "https://linux.do/challenge#lindo-verify"
private enum class Step { HOME, SCAN, CHECKING, BLOCKED, CONFIRM, SENT, LOGOUT }

private fun pairingNotice(e: Exception): String {
    if (e is WatchFailure) return e.message.orEmpty()
    val causes = generateSequence<Throwable>(e) { it.cause }.take(8).toList()
    val errno = causes.filterIsInstance<ErrnoException>().firstOrNull()?.errno
    return when ((e as? PairLinkFailure)?.stage) {
        PairStage.WIFI, PairStage.CONNECT -> when {
            causes.any { it is SecurityException } || errno == OsConstants.EACCES || errno == OsConstants.EPERM ->
                "W2 · 手机系统拒绝了本地连接。请检查腕读配对的 WLAN、局域网权限和 VPN 的局域网设置。"
            errno == OsConstants.ECONNREFUSED ->
                "W3 · 手表拒绝了连接。请重新进入手表登录页，扫描新码。"
            causes.any { it is SocketTimeoutException } || errno == OsConstants.ETIMEDOUT ->
                "W4 · 手表没有响应。请保持二维码亮屏，确认 Wi-Fi 允许设备互访。"
            else -> "W5 · 手机无法通过 Wi-Fi 连接手表。请确认设备能互访，再重试。"
        }
        PairStage.TLS -> when {
            causes.any { it is CertificateExpiredException || it is CertificateNotYetValidException } ->
                "T1 · 配对证书时间无效。请同步手机和手表时间，再扫描新码。"
            causes.any { it is CertificateException } ->
                "T2 · 证书和二维码不匹配，已停止连接。请扫描自己手表上的新码。"
            else -> "T3 · 未能与手表建立加密连接。请保持登录页打开，重新检查。"
        }
        PairStage.TICKET -> "T4 · 手表未确认配对码。请返回手表登录页，扫描新码。"
        PairStage.SEND -> "D1 · 传输中断。请先看手表是否已显示账号，未显示时再扫描新码。"
        PairStage.RECEIPT -> "D2 · 未收到手表回执。如表上已显示账号，请直接在表上核对，否则再扫新码。"
        null -> "P1 · 配对未完成。请返回首页，检查登录状态后重试。"
    }
}

private fun forumNotice(error: Throwable): String {
    val failure = error as? ApiReadException
    return when {
        failure?.kind == ApiFailureKind.Verification || failure?.isChallenge429 == true ->
            "F1 · 手表已连通。请先在手机点「站点验证」，完成后重新扫码。"
        failure?.kind == ApiFailureKind.Authentication -> "F2 · 手机登录已失效，请重新登录。"
        failure?.kind == ApiFailureKind.RateLimited -> "F3 · 论坛限制了请求频率，请稍后再试。"
        failure?.kind == ApiFailureKind.PermissionDenied -> "F4 · 论坛拒绝了当前账号的跨设备授权。"
        failure?.kind == ApiFailureKind.Connection -> "F5 · 手表已连通，手机未能访问论坛。请检查手机网络。"
        else -> "F6 · 手表已连通，论坛未能签发登录码。请检查手机账号和站点验证。"
    }
}

private suspend fun checkPhoneSession() {
    try {
        Repo.requireConfirmedWriteSession()
    } catch (_: ApiMutationException) {
        if (Repo.hasAccountMismatch()) throw WatchFailure("A1 · 手机登录账号不一致，请退出并重新登录。")
        // A newly restored browser session can still be awaiting confirmation.
        // Retry its read-only check, never the grant request.
        try {
            Repo.confirmHomeSession()
            withTimeoutOrNull(3000) {
                while (Repo.isBrowserSessionPending() && !Repo.hasAccountMismatch()) delay(150)
            }
            Repo.requireConfirmedWriteSession()
        } catch (e: CancellationException) { throw e }
        catch (e: ApiReadException) { throw WatchFailure(forumNotice(e)) }
        catch (_: Exception) { throw WatchFailure("A2 · 手机登录状态尚未确认。请完成站点验证后再试。") }
    }
}

@Composable internal fun PhoneShell() {
    val palette = remember { buildLinDoPalette(true, BrandThemeOption.OFFICIAL_GOLD) }
    CompositionLocalProvider(LocalLinDoDarkTheme provides true, LocalPalette provides palette) {
        MaterialTheme(colorScheme = darkColorScheme(primary = Gold, background = Base)) {
            PhoneScreen()
        }
    }
}

private fun username() = Auth.currentUser?.username?.takeUnless { it.isBlank() || it == "linuxdo_user" }

@Composable private fun PhoneScreen() {
    val cm = LocalContext.current.getSystemService(ConnectivityManager::class.java)
    val scope = rememberCoroutineScope()
    val tick by Auth.authStateTick.collectAsState()
    var account by remember { mutableStateOf(username()) }
    var browser by remember { mutableStateOf<String?>(null) }
    var step by remember { mutableStateOf(Step.HOME) }
    var notice by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf<PairInvite?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun home(message: String = "") {
        step = Step.HOME
        notice = message
        invite = null
    }
    LaunchedEffect(step, invite) {
        val endpoint = invite ?: return@LaunchedEffect
        if (step != Step.CHECKING) return@LaunchedEffect
        try {
            probeWatch(cm, endpoint)
            ensureActive()
            if (invite === endpoint && step == Step.CHECKING) step = Step.CONFIRM
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            ensureActive()
            if (invite === endpoint && step == Step.CHECKING) {
                notice = pairingNotice(e)
                step = Step.BLOCKED
            }
        }
    }
    fun browserDone(ok: Boolean) {
        if (ok && browser == SITE_VERIFY) {
            Repo.clearChallengeCooldown()
            Repo.clearLocalChallengeRateLimitCooldown()
        }
        browser = null
        account = username()
        home(if (ok) "已完成，请继续配对。" else "")
    }

    LaunchedEffect(Unit) {
        EchGatewayManager.awaitReconcileAndProxyReady()
        if (Auth.isAuthorized()) {
            try { Repo.confirmHomeSession() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { notice = "请检查手机网络，稍后重新登录。" }
        }
    }
    LaunchedEffect(tick) {
        val current = username()
        if (account != current) {
            account = current
            home()
        }
    }
    // LinDo's own browser handoff checks the nonce and decrypts the return on the phone.
    LaunchedEffect(Unit) {
        Auth.authStateTick.collect {
            val otp = Auth.consumePendingOtpToken() ?: return@collect
            if (!Auth.isAuthorized() && browser == null) {
                Auth.onPrepareFreshAuthExchange?.invoke()
                browser = "https://linux.do/session/otp/" + URLEncoder.encode(otp, "UTF-8").replace("+", "%20")
            }
        }
    }
    val page = browser
    if (page != null) {
        val renderer = PlatformWebLoginHost.webLoginRenderer
        if (renderer != null) renderer(page, { browserDone(false) }, { browserDone(true) }, { browserDone(true) })
        else LaunchedEffect(page) { browserDone(false) }
        return
    }

    fun approve() {
        val endpoint = invite ?: return
        val user = account ?: return
        if (step != Step.CONFIRM || busy) return
        val generation = Auth.sessionGeneration
        busy = true
        notice = ""
        scope.launch {
            var revokeIfFailed: String? = null
            try {
                checkPhoneSession()
                deliverToWatch(cm, endpoint) {
                    ensureActive()
                    if (generation != Auth.sessionGeneration || user != username() || !Auth.isAuthorized())
                        throw WatchFailure("账号已变化，请重新扫码。")
                    try { Repo.requireConfirmedWriteSession() }
                    catch (_: ApiMutationException) { throw WatchFailure("A3 · 手机会话已变化，请检查登录状态后重试。") }
                    val (uri, grant) = Repo.createCrossDeviceQrLoginUri().getOrElse {
                        if (it is CancellationException) throw it
                        throw WatchFailure(forumNotice(it))
                    }
                    revokeIfFailed = grant.apiKey
                    if (generation != Auth.sessionGeneration || grant.username != user)
                        throw WatchFailure("账号已变化，已停止配对。")
                    ensureActive()
                    uri
                }
                revokeIfFailed = null
                invite = null
                step = Step.SENT
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                home(pairingNotice(e))
            } finally {
                revokeIfFailed?.let { token ->
                    withContext(NonCancellable) { withTimeoutOrNull(5500) { Repo.revokeUserApiKeySilently(token) } }
                }
                busy = false
            }
        }
    }
    BackHandler(step != Step.HOME || busy) { if (!busy) home() }
    val user = account
    val target = invite
    Column(Modifier.fillMaxSize().background(Base).systemBarsPadding().verticalScroll(rememberScrollState())
        .padding(horizontal = 25.dp, vertical = 27.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(Res.drawable.lindo_linuxdo_mark), null, Modifier.size(34.dp))
            Spacer(Modifier.width(8.dp))
            Text("LINUX", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text(" DO", color = Gold, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.weight(1f))
            Text("腕读配对", color = Muted, fontSize = 14.sp)
        }
        Spacer(Modifier.height(12.dp))
        Text(when {
            step == Step.LOGOUT -> "退出手机账号？"
            step == Step.SENT -> "已送达手表"
            step == Step.CHECKING -> "正在检查连接"
            step == Step.BLOCKED -> "暂时连不上手表"
            step == Step.CONFIRM -> "确认是你的手表"
            step == Step.SCAN -> "扫描手表上的码"
            user == null -> "先登录 Linux.do"
            else -> "连接你的手表"
        }, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 28.sp)
        user?.let { Text("@$it", color = Gold, fontSize = 19.sp) }
        if (notice.isNotBlank()) Text(notice, color = Gold, lineHeight = 23.sp)
        when {
            busy -> {
                CircularProgressIndicator(color = Gold)
                Text("正在处理，请保持页面打开。", color = Muted)
            }
            user == null -> {
                Text("首次配对需要在手机上授权。完成后，用这里的扫码功能对准手表即可。", color = Muted,
                    fontSize = 16.sp, lineHeight = 25.sp)
                Primary("在应用内登录") { Auth.cancelPendingBrowserAuthorization(); browser = SITE_LOGIN }
                Secondary("使用手机浏览器授权") {
                    busy = true
                    scope.launch {
                        try {
                            val url = withContext(Dispatchers.Default) {
                                Auth.generateAuthorizationUrl("Linux.do 腕读配对").first
                            }
                            requireNotNull(Auth.openAuthTabLauncher).invoke(url)
                            notice = "授权后请选择用「腕读配对」打开。"
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { notice = "请改用应用内登录。" }
                        finally { busy = false }
                    }
                }
            }
            step == Step.SCAN -> {
                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(22.dp)).background(Color.Black)) {
                    AndroidQrScannerPreview({ raw ->
                        if (step == Step.SCAN) {
                            val data = PairInvite.decode(raw)
                            if (data == null) home("无法识别这个码，请重新扫描手表「Linux.do 腕读」的配对码。")
                            else {
                                invite = data
                                step = Step.CHECKING
                                notice = ""
                            }
                        }
                    }, { notice = "请在系统设置允许相机权限，或重新进入扫码。" })
                }
                Secondary("取消") { home() }
            }
            step == Step.CHECKING -> {
                CircularProgressIndicator(color = Gold)
                Text("正在核对手表和配对码，尚未申请登录授权。", color = Muted)
                Secondary("取消") { home() }
            }
            step == Step.BLOCKED -> {
                Text("未申请登录授权。手表仍显示原来的码时可以直接重试。", color = Muted)
                Primary("重新检查连接") { notice = ""; step = Step.CHECKING }
                Secondary("重新扫码") { home(); step = Step.SCAN }
                Secondary("取消") { home() }
            }
            step == Step.CONFIRM && target != null -> {
                Column(Modifier.fillMaxWidth().background(Color(0xff222226), RoundedCornerShape(20.dp))
                    .padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("已连接手表，请核对表盘上方的六位码", color = Muted, textAlign = TextAlign.Center)
                    Text(target.displayCode, color = Gold, fontWeight = FontWeight.Bold, fontSize = 38.sp,
                        letterSpacing = 5.sp, modifier = Modifier.padding(vertical = 12.dp))
                }
                Text("确认后，这块手表可用你的账号阅读、发帖和查看私信。只确认本人手中的设备。不要扫描别人发来的图片。",
                    color = Color.White, fontSize = 16.sp, lineHeight = 25.sp)
                Primary("核对一致，授权手表") { approve() }
                Secondary("取消配对") { home() }
            }
            step == Step.SENT -> {
                Text("在手表核对账号并点「登录此账号」。登录成功后即可独立使用。", color = Muted, lineHeight = 25.sp)
                Primary("完成") { home() }
            }
            step == Step.LOGOUT -> {
                Text("这只会清除配对端的登录状态。", color = Muted)
                Primary("确认退出") { Auth.logout(); account = null; home() }
                Secondary("返回") { home() }
            }
            else -> {
                Text("让手机和手表连接同一个 Wi-Fi。在手表打开「Linux.do 腕读」，点左上角菜单 → 登录。", color = Muted,
                    fontSize = 16.sp, lineHeight = 26.sp)
                Primary("扫描手表二维码") { notice = ""; step = Step.SCAN }
                Secondary("退出手机账号") { step = Step.LOGOUT }
            }
        }
        if (!busy && step == Step.HOME) Secondary("站点验证") { browser = SITE_VERIFY }
    }
}

@Composable private fun Primary(text: String, action: () -> Unit) {
    Button(action, Modifier.fillMaxWidth().heightIn(min = 54.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Base)) {
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

@Composable private fun Secondary(text: String, action: () -> Unit) {
    OutlinedButton(action, Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
        Text(text, color = Color.White, fontSize = 16.sp, textAlign = TextAlign.Center)
    }
}
