// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import do_.linux.lindo.core.links.PlatformDeepLinkBridge
import do_.linux.lindo.core.model.*
import do_.linux.lindo.core.network.*
import do_.linux.lindo.ech.EchGatewayManager
import do_.linux.lindo.ech.NativeEchBridge
import do_.linux.lindo.ui.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.jsoup.Jsoup

private val Mint = Color(0xff80edc8)
private val Soft = Color(0xffa6bdbc)
private val Panel = Color(0xff122322)
private val Amber = Color(0xffffc278)
private const val VERIFY = "https://linux.do/challenge#lindo-verify"
private const val LOGIN = "https://linux.do/login"

private enum class Feed(val label: String, val path: String, val account: Boolean = false) {
    Latest("最新", "latest.json"), Top("今日热门", "top.json"),
    New("新帖", "new.json", true), Unread("未读", "unread.json", true),
    Following("关注", "follow", true)
}

private data class Route(val wifi: Boolean, val active: Boolean, val accepted: Boolean, val blocked: Boolean)
private fun route(manager: ConnectivityManager, operation: String, count: Int = 0, body: Int = 0): Route {
    val status = runCatching { JSONObject(NativeEchBridge.nativeGetStatusJson()) }.getOrNull() ?: JSONObject()
    val handle = status.optLong("netHandle")
    val caps = runCatching { manager.getNetworkCapabilities(Network.fromNetworkHandle(handle)) }.getOrNull()
    val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)
    val active = status.optString("routeMode") == "ech_direct" && status.optBoolean("bypassVpnRequested") && handle != 0L
    val stats = status.optJSONObject("watch") ?: JSONObject()
    val accepted = active && status.optLong("echHandshakeCount") > 0 && status.optBoolean("lastEchAccepted")
    // No browsing identifiers, credentials, URLs, addresses or text enter this diagnostic.
    Log.i("WristRead", "op=$operation bits=" + (if (android.os.Process.is64Bit()) 64 else 32) +
        " wifi=$wifi bound=" + status.optBoolean("bypassVpnBound") + " ech=$accepted" +
        " count=$count chars=$body stats=$stats")
    return Route(wifi, active, accepted, stats.optBoolean("challenge"))
}

@Composable
private fun WatchNetwork(manager: ConnectivityManager) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, manager) {
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        val cb = object : ConnectivityManager.NetworkCallback() {}
        var held = false
        fun release() {
            if (held) runCatching { manager.unregisterNetworkCallback(cb) }
            held = false
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START && !held) {
                held = runCatching { manager.requestNetwork(request, cb) }.isSuccess
            } else if (event == Lifecycle.Event.ON_STOP) release()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); release() }
    }
}

@Composable
private fun WristButton(label: String, color: Color = Color.White, action: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Panel)
        .clickable(onClick = action).heightIn(min = 42.dp).padding(10.dp, 7.dp), Alignment.Center) {
        Text(label, color = color, fontSize = 15.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun WristLabel(label: String, color: Color = Soft, big: Boolean = false) {
    Text(label, color = color, fontSize = if (big) 17.sp else 12.sp,
        lineHeight = if (big) 22.sp else 17.sp, fontWeight = if (big) FontWeight.Bold else FontWeight.Medium,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp))
}

private fun plain(html: String): String {
    val doc = Jsoup.parseBodyFragment(html)
    doc.select("img").forEach { it.before(it.ownerDocument()!!.createElement("span").text(it.attr("alt").ifBlank { "〔图片〕" })) }
    doc.select("br,p,li,pre,blockquote").forEach { it.after(org.jsoup.nodes.TextNode("\n")) }
    return doc.body().wholeText().replace(Regex("\n{3,}"), "\n\n").trim()
}

@Composable
internal fun WatchShell(original: @Composable () -> Unit) {
    val context = LocalContext.current
    val cm = context.getSystemService(ConnectivityManager::class.java)
    // Opt-in guest smoke test opens a visible thread using the same handler as a tap.
    // No caller-supplied URL, account action, ID or content is accepted.
    var checkReading by remember {
        mutableStateOf((context as? MainActivity)?.intent?.action == "dev.linuxdo.watch.READ_LATEST")
    }
    WatchNetwork(cm)
    var full by remember { mutableStateOf(PlatformDeepLinkBridge.pendingIncomingDeepLinkUrl.value != null) }
    var modal by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var feed by remember { mutableStateOf(Feed.Latest) }
    var rows by remember { mutableStateOf(emptyList<TopicSummary>()) }
    var selected by remember { mutableStateOf<TopicSummary?>(null) }
    var detail by remember { mutableStateOf<TopicDetailModel?>(null) }
    var more by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    var append by remember { mutableStateOf(false) }
    var reuseList by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    var evidence by remember { mutableStateOf<Route?>(null) }
    val feedList = rememberLazyListState()
    val threadList = rememberLazyListState()
    val menuList = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }

    fun refresh() { reuseList = false; append = false; attempt++; menu = false }
    fun back() {
        if (menu) menu = false else {
            selected = null; detail = null; issue = null; append = false
            reuseList = rows.isNotEmpty()
            if (rows.isEmpty()) refresh()
        }
    }
    fun openFull(topic: TopicSummary? = null) {
        if (topic != null) {
            if (!UserApiKeyAuthManager.isAuthorized()) GuestStartup.select(GuestChoice.BROWSE)
            PlatformDeepLinkBridge.pendingIncomingDeepLinkUrl.value = "https://linux.do/t/topic/" + topic.id
        }
        full = true
        menu = false
    }
    BackHandler(!full && modal == null && (menu || selected != null)) { back() }

    LaunchedEffect(attempt, selected?.id, full) {
        if (full) return@LaunchedEffect
        if (selected == null && reuseList && !append) {
            reuseList = false
            return@LaunchedEffect
        }
        busy = true
        issue = null
        val topic = selected
        val adding = append
        try {
            EchGatewayManager.awaitReconcileAndProxyReady()
            var link = route(cm, "ready")
            var left = 18
            while (!link.active && left-- > 0) {
                delay(500)
                link = route(cm, "wait")
            }
            if (!link.active) { issue = "请连接手表 Wi-Fi"; return@LaunchedEffect }
            if (topic == null) {
                val next = if (adding) page + 1 else 0
                val result = LinuxDoRepository.fetchTopicsPage(path = feed.path, page = next,
                    topPeriod = if (feed == Feed.Top) "daily" else null)
                rows = ((if (adding) rows else emptyList()) + result.topics).distinctBy { it.id }
                more = result.hasMore && result.topics.isNotEmpty()
                page = next
                if (!adding) feedList.scrollToItem(0)
                evidence = route(cm, "list", result.topics.size)
                if (checkReading && !UserApiKeyAuthManager.isAuthorized()) {
                    checkReading = false
                    selected = result.topics.firstOrNull { !it.pinned && it.postsCount > 1 }
                        ?: result.topics.firstOrNull()
                }
                if (rows.isEmpty()) issue = "暂无可见主题"
            } else {
                val old = detail
                if (adding && old != null) {
                    val seen = old.posts.map { it.id }.toSet()
                    val ids = old.streamIds.filterNot { it in seen }.take(15)
                    val morePosts = LinuxDoRepository.fetchMoreTopicPosts(topic.id, ids)
                    detail = old.copy(posts = (old.posts + morePosts).distinctBy { it.id }.sortedBy { it.postNumber },
                        streamIds = old.streamIds - ids.toSet())
                } else {
                    detail = LinuxDoRepository.fetchTopicDetail(topic.id, topic, trackVisit = false)
                    threadList.scrollToItem(0)
                }
                val posts = detail?.posts.orEmpty()
                evidence = route(cm, "detail", posts.size,
                    posts.firstOrNull { it.postNumber == 1 }?.let { plain(it.cookedHtml).length } ?: 0)
                Log.i("WristRead", "op=floors replies=" + posts.count { it.postNumber > 1 && !it.isSmallAction && it.cookedHtml.isNotBlank() })
                if (posts.isEmpty()) issue = if (evidence?.blocked == true) "需要站点验证" else "暂未读到楼层"
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            evidence = route(cm, "error-" + failure.javaClass.simpleName)
            issue = when ((failure as? ApiReadException)?.kind) {
                ApiFailureKind.Authentication -> "请先登录"
                ApiFailureKind.PermissionDenied -> "当前账号没有阅读权限"
                ApiFailureKind.Verification -> "需要站点验证"
                ApiFailureKind.RateLimited -> "请求较多，请稍后再试"
                else -> if (evidence?.blocked == true) "需要站点验证" else "连接未完成"
            }
        } finally { busy = false; append = false }
    }

    if (full) {
        Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
            // Keep all four corners of phone controls inside a 466 px circle.
            CompositionLocalProvider(LocalDensity provides Density(0.92f, 1f)) {
                Box(Modifier.fillMaxSize(0.70f)) { original() }
            }
            Text("返回腕读", color = Mint, fontSize = 11.sp, modifier = Modifier.align(Alignment.TopCenter)
                .padding(top = 5.dp).clickable { full = false }.padding(6.dp))
        }
        return
    }
    val state = if (menu) menuList else if (selected == null) feedList else threadList
    LaunchedEffect(state, modal) { if (modal == null) focus.requestFocus() }
    LaunchedEffect(detail, full) {
        if (detail != null && !full) {
            withFrameNanos { }
            withFrameNanos { }
            Log.i("WristRead", "op=layout items=" + threadList.layoutInfo.totalItemsCount +
                " viewport=" + threadList.layoutInfo.viewportSize.width + "x" + threadList.layoutInfo.viewportSize.height)
        }
    }
    LazyColumn(state = state, modifier = Modifier.fillMaxSize().background(Color.Black)
        .onRotaryScrollEvent { event -> scope.launch { state.scrollBy(event.verticalScrollPixels) }; true }
        .focusRequester(focus).focusable(),
        contentPadding = PaddingValues(horizontal = 23.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val topic = selected
        if (menu) {
            item { WristLabel("LINUX DO", Mint, true) }
            items(Feed.entries.filter { !it.account || UserApiKeyAuthManager.isAuthorized() }) { choice ->
                WristButton(choice.label, if (feed == choice) Mint else Color.White) {
                    feed = choice; selected = null; detail = null; rows = emptyList(); refresh()
                }
            }
            item { WristButton("刷新主题") { refresh() } }
            if (!UserApiKeyAuthManager.isAuthorized()) item { WristButton("登录") { modal = LOGIN } }
            item { WristButton("站点验证") { modal = VERIFY } }
            item { WristButton("完整 LinDo", Mint) { openFull() } }
            item { WristButton("返回") { menu = false } }
        } else {
            if (topic == null) {
                item { WristButton(feed.label + "   ⌄", Mint) { menu = true } }
            } else {
                item { WristButton("‹   主题列表", Mint) { back() } }
                item { WristLabel(topic.title, Color.White, true) }
                item { WristLabel(topic.categoryName + "  ·  " + topic.postsCount + " 楼") }
            }
            if (busy && !append) item { WristLabel("正在读取…", Soft, true) }
            issue?.let { error ->
                item { WristLabel(error, Amber, true) }
                item { WristButton("站点验证", Mint) { modal = VERIFY } }
                item { WristButton("重新加载") { refresh() } }
                item { WristButton("完整 LinDo") { openFull(topic) } }
            }
            if (topic == null) {
                items(rows, key = { "t" + it.id }) { row ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel)
                        .clickable { selected = row; detail = null; issue = null; append = false }.padding(12.dp, 10.dp)) {
                        Text(row.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp)
                        Spacer(Modifier.height(5.dp))
                        Text(row.categoryName + "   ·   " + (row.postsCount - 1).coerceAtLeast(0) + " 回复",
                            color = Mint, fontSize = 11.sp, lineHeight = 15.sp)
                    }
                }
            } else {
                val posts = detail?.posts.orEmpty()
                items(posts, key = { "p" + it.id }) { post ->
                    val value = remember(post.id, post.version) { plain(post.cookedHtml) }
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text("#" + post.postNumber + "   " + post.username, color = Mint, fontSize = 13.sp)
                        Spacer(Modifier.height(5.dp))
                        Text(value.ifBlank { "请用完整模式查看附件" }, color = Color.White, fontSize = 15.sp, lineHeight = 23.sp)
                        if (post.likeCount > 0) Text("♥  " + post.likeCount, color = Amber, fontSize = 12.sp)
                        Spacer(Modifier.height(7.dp))
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Panel))
                    }
                }
                item { WristButton("原帖与互动", Mint) { openFull(topic) } }
            }
            val hasMore = if (topic == null) more else detail?.let { t ->
                val seen = t.posts.map { it.id }.toSet()
                t.streamIds.any { it !in seen }
            } == true
            if (hasMore && !busy && issue == null) item { WristButton("加载更多") { append = true; attempt++ } }
            if (busy && append) item { WristLabel("加载中…") }
            if (topic != null) item { WristButton("回到列表") { back() } }
            evidence?.let { info ->
                if (info.accepted) item { WristLabel(if (info.wifi) "Wi-Fi · DoH · ECH" else "DoH · ECH", Mint) }
            }
        }
    }
    modal?.let { target ->
        CompositionLocalProvider(LocalLinDoDarkTheme provides true, LocalPalette provides remember { buildLinDoPalette(true) }) {
            PlatformWebLoginHost.webLoginRenderer?.invoke(target, { modal = null }, {
                modal = null; refresh()
            }, { modal = null; refresh() })
        }
    }
}
