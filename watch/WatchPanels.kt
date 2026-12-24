// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import do_.linux.lindo.core.network.UserApiKeyAuthManager as Auth
import do_.linux.lindo.ui.components.LinDoIcons as Icons
import do_.linux.lindo.ui.components.SmartAvatar

private fun LazyListScope.title(label: String) = item { Label(label, Ink, 17, true) }
private fun LazyListScope.action(label: String, icon: ImageVector? = null,
    primary: Boolean = false, click: () -> Unit) = item { Button(label, icon, primary, onClick = click) }

internal fun LazyListScope.panels(s: WatchState, screen: Panel) {
    fun choose(channel: Channel, term: String = "", label: String = channel.label) =
        s.navigate(Board(channel, term, label = label))
    val t = s.detail
    val p = s.post
    when (screen) {
        Panel.READER -> Unit
        Panel.MENU -> {
            item { Brand() }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Tool(Icons.Search, "搜索", Blue, "搜索") { s.push(Panel.SEARCH) }
                    Tool(Icons.Edit, "发布主题", Accent, "发帖") { s.newTopic() }
                    Tool(Icons.User, "我的", Ink, if (s.loggedIn) "我的" else "登录") {
                        s.push(if (s.loggedIn) Panel.ACCOUNT else Panel.LOGIN)
                    }
                }
            }
            item { PairButtons("最新", "板块", { choose(Channel.LATEST) }, { s.showCategories(false) }) }
            item { PairButtons("今日热门", "本周热门", { choose(Channel.TOP, "daily", "今日") },
                { choose(Channel.TOP, "weekly", "本周") }) }
            if (s.loggedIn) {
                item { PairButtons("新帖", "未读", { choose(Channel.NEW) }, { choose(Channel.UNREAD) }) }
                item { PairButtons("关注", "收藏", { choose(Channel.FOLLOWING) }, { choose(Channel.BOOKMARKS) }) }
                action("通知" + Auth.cachedUnreadNotificationCount.takeIf { it > 0 }?.let { " · $it" }.orEmpty(),
                    Icons.Bell) { choose(Channel.NOTICES) }
                action("私信", Icons.Inbox) { choose(Channel.INBOX) }
                action("我的账号", Icons.User) { s.push(Panel.ACCOUNT) }
            }
            action("刷新列表", Icons.Refresh) { s.back(); s.refresh(true) }
            action("外观与阅读", Icons.Palette) { s.push(Panel.OPTIONS) }
            action("站点验证", Icons.ShieldCheck) { s.web = VERIFY }
        }
        Panel.ACCOUNT -> {
            title("@${s.owner.orEmpty()}")
            action("个人资料", Icons.User) { s.owner?.let(s::showProfile) }
            item { PairButtons("关注的人", "粉丝", { s.showPeople(false) }, { s.showPeople(true) }) }
            item { PairButtons("我的收藏", "浏览历史", { choose(Channel.BOOKMARKS) }, { choose(Channel.HISTORY) }) }
            item { PairButtons("我的点赞", "我的动态", { choose(Channel.LIKED) }, { choose(Channel.ACTIVITY) }) }
            action("待审核", Icons.HistoryClock) { choose(Channel.PENDING) }
            title("私信")
            action("写私信", Icons.Edit) { s.message() }
            action("收件箱", Icons.Inbox) { choose(Channel.INBOX) }
            item { PairButtons("已发送", "已归档", { choose(Channel.SENT) }, { choose(Channel.ARCHIVE) }) }
            action("退出登录", Icons.LogOut) { s.push(Panel.LOGOUT) }
        }
        Panel.LOGIN -> Unit // The QR uses an entire inscribed square.
        Panel.OTHER_LOGIN -> item { WatchLogin(s) }
        Panel.LOGOUT -> {
            title("退出 @${s.owner}？")
            item { Label("退出后，本机当前账号和未发送的临时草稿会被清除。") }
            action("确认退出", Icons.LogOut) { s.logout() }
        }
        Panel.SEARCH -> {
            title("搜索论坛")
            fun search() {
                val term = s.query.trim()
                when {
                    term.isBlank() -> s.error = "请输入关键词"
                    topicLink(term) != null && term.contains("/t/") -> s.link(term)
                    else -> choose(Channel.SEARCH, term)
                }
            }
            item { Field("关键词或帖子链接", s.query, onDone = ::search) { s.query = it } }
            action("搜索", Icons.Search, true, ::search)
            action("按标签浏览", Icons.FaTag) {
                val tag = s.query.trim().removePrefix("#")
                if (tag.isBlank()) s.error = "请输入标签" else choose(Channel.TAG, tag)
            }
        }
        Panel.BOARD_PICKER, Panel.CATEGORY -> {
            title(if (screen == Panel.CATEGORY) "全部板块" else "选择发帖板块")
            items(s.categories, key = { "category" + it.id }) { category ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(start = if (category.parentId != null) 13.dp else 0.dp)) {
                    Swatch(category.colorHex)
                    Button(category.displayName) {
                        if (screen == Panel.BOARD_PICKER) {
                            s.draft?.let { s.update(it.copy(category = category.id, categoryName = category.displayName)) }
                            s.back()
                        } else s.navigate(Board(Channel.CATEGORY, category = category.id, label = category.displayName))
                    }
                }
            }
        }
        Panel.TOPIC -> if (t != null) {
            title("主题操作")
            if (!t.closed && !t.archived) action("回复主题", Icons.Reply, true) { s.reply() }
            action("主题通知", Icons.Bell) { s.requireLogin { s.push(Panel.ALERTS) } }
            item { PairButtons("首帖", "末楼", { s.goTo(1) }, { s.goTo(t.highestPostNumber ?: t.postsCount) }) }
            action("跳至指定楼层", Icons.ArrowRight) { s.push(Panel.JUMP) }
            t.lastReadPostNumber?.takeIf { it > 1 }?.let { n ->
                action("上次读到 #$n", Icons.BookOpen) { s.goTo(n) }
            }
            t.acceptedAnswerPostNumber?.let { n -> action("前往解答 #$n", Icons.Check) { s.goTo(n) } }
            t.originalPosterUsername?.let { name ->
                action(if (s.authorOnly == null) "只看楼主" else "查看全部楼层", Icons.User) {
                    s.open(Destination(t.id, title = t.title), if (s.authorOnly == null) name else null)
                }
            }
            if (t.archetype != "private_message") {
                action(t.categoryName, Icons.Layers) {
                    s.navigate(Board(Channel.CATEGORY, category = t.categoryId, label = t.categoryName))
                }
                items(t.tags.distinct()) { tag -> Button("#$tag") { choose(Channel.TAG, tag) } }
            } else {
                val archive = s.board.channel != Channel.ARCHIVE
                action(if (archive) "归档私信" else "移回收件箱", Icons.Archive) { s.archive(archive) }
            }
            item { CopyLink("https://linux.do/t/${t.id}") }
            action("外观与阅读", Icons.Palette) { s.push(Panel.OPTIONS) }
        }
        Panel.POST -> if (p != null && t != null) {
            title("#${p.postNumber}  ${p.username}")
            action("查看作者", Icons.User) { s.showProfile(p.username) }
            action("只看该作者", Icons.BookOpen) { s.open(Destination(t.id, title = t.title), p.username) }
            if (!p.isSmallAction) {
                if (p.canEdit && (p.yours || p.username.equals(s.owner, true))) {
                    action("编辑原文", Icons.Edit) { s.edit(p) }
                } else if (p.canLike || p.likedByMe || !s.loggedIn) {
                    action("更多表态", Icons.Smile) { s.requireLogin { s.push(Panel.REACTIONS) } }
                }
                if (!t.closed && !t.archived) action("引用回复", Icons.Quote) { s.reply(p, plain(p.cookedHtml).take(280)) }
            }
            item { CopyLink("https://linux.do/t/${t.id}/${p.postNumber}") }
            action("跳转楼层", Icons.ArrowRight) { s.push(Panel.JUMP) }
        }
        Panel.REACTIONS -> if (p != null) {
            title("对 #${p.postNumber} 表态")
            listOf("heart" to "喜欢", "+1" to "赞同", "laughing" to "笑脸",
                "clap" to "鼓掌", "hugs" to "拥抱", "confetti_ball" to "庆祝").forEach { (id, label) ->
                val count = p.reactions.firstOrNull { it.id == id }?.count ?: 0
                action((if (p.myReactionId == id) "取消" else "") + label + if (count > 0) " · $count" else "") {
                    s.reaction(p, id)
                }
            }
        }
        Panel.JUMP -> {
            title("跳至楼层")
            fun jump() { s.goTo(s.jump.trim().toIntOrNull() ?: 0) }
            item { Field("输入楼层号", s.jump, number = true, onDone = ::jump) { s.jump = it } }
            action("前往", Icons.ArrowRight, true, ::jump)
        }
        Panel.ALERTS -> {
            title("主题通知")
            listOf("免扰", "常规", "跟踪", "关注").forEachIndexed { level, name ->
                action(name, if (level == t?.notificationLevel) Icons.Check else null) { s.notifyLevel(level) }
            }
        }
        Panel.PROFILE -> s.profile?.let { profile ->
            item { SmartAvatar(profile.username, profile.avatarTemplate, null, size = 44.dp, enableAnimations = false) }
            title(profile.displayName.ifBlank { profile.username })
            item { Label("@${profile.username} · ${profile.trustLevelName}", Blue) }
            if (profile.username.equals(s.owner, true)) {
                // The profile already includes the site's summary. Missing fields default to zero.
                if (profile.postsReadCount > 0) item { Label("已阅读帖子数  ${profile.postsReadCount}", Ink, 14) }
                if (profile.timeReadSeconds > 0) item {
                    val seconds = profile.timeReadSeconds
                    val hours = if (seconds >= 3600) "${seconds / 3600} 小时 " else ""
                    Label("阅读时间  $hours${seconds / 60 % 60} 分 ${seconds % 60} 秒", Ink, 14)
                }
            }
            if (profile.bioExcerpt.isNotBlank()) item { Label(plain(profile.bioExcerpt)) }
            if (!profile.username.equals(s.owner, true)) {
                action("关注管理", Icons.Users) { s.showFollow(profile.username) }
                action("写私信", Icons.Send) { s.message(profile.username) }
            }
            action("搜索此人发言", Icons.Search) { choose(Channel.SEARCH, "@${profile.username}") }
        }
        Panel.PEOPLE -> {
            title(if (s.followers) "我的粉丝" else "我关注的人")
            if (!s.busy && s.people.isEmpty() && s.error == null) item { Label("暂无成员") }
            items(s.people.distinctBy { it.username }, key = { "user/" + it.username }) { person ->
                Button("@" + person.username, if (person.isFollowing) Icons.Check else Icons.User) {
                    s.showProfile(person.username)
                }
            }
        }
        Panel.FOLLOW -> s.profile?.let { profile ->
            title("@" + profile.username)
            s.following?.let { active ->
                item { Label(if (active) "已关注" else "未关注") }
                action(if (active) "取消关注" else "关注作者", Icons.Users, !active) {
                    s.follow(profile.username, !active)
                }
            }
        }
        Panel.COMPOSE, Panel.PREVIEW, Panel.DISCARD -> editor(s, screen)
        Panel.MARK_READ -> {
            title("将全部通知标为已读？")
            action("确认已读", Icons.Check) { s.readNotices() }
        }
        Panel.LINK -> {
            title("链接")
            item { Label(s.link, Blue) }
            item { CopyLink(s.link) }
        }
        Panel.OPTIONS -> {
            title("外观与阅读")
            action(if (s.dark) "切换到浅色" else "切换到深色", if (s.dark) Icons.Sun else Icons.Moon) { s.dark = !s.dark }
            item { Label("字号 ${(s.textScale * 100).toInt()}%") }
            item { PairButtons("缩小", "放大", { s.textScale = (s.textScale - .1f).coerceAtLeast(.9f) },
                { s.textScale = (s.textScale + .1f).coerceAtMost(1.2f) }) }
            action(if (s.avatars) "隐藏头像" else "显示头像", Icons.User) { s.avatars = !s.avatars }
            action(if (s.rich) "切换到纯文字" else "显示图文", Icons.Image) { s.rich = !s.rich }
        }
    }
}

@Composable private fun CopyLink(url: String) {
    val context = LocalContext.current
    Button("复制链接", Icons.Copy) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Linux.do", url))
        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
    }
}

private fun LazyListScope.editor(s: WatchState, screen: Panel) {
    val d = s.draft ?: return
    if (screen == Panel.DISCARD) {
        title("丢弃当前草稿？")
        action("丢弃", Icons.Trash) { s.discard() }
        return
    }
    val preview = screen == Panel.PREVIEW
    title(if (preview) "确认发送" else d.kind.label)
    item { Label(d.target, Blue, 14, true) }
    if (d.cost > 0) item { Label("回复将扣除 ${d.cost} 社区点数", Red, 14, true) }
    if (preview) {
        item { Label(d.title, Ink, 15, true) }
        if (d.kind == Writing.TOPIC && d.tagList.isNotEmpty()) item { Label(d.tagList.joinToString(" · ")) }
        item { Text(d.body, color = Ink, fontSize = 15.sp, lineHeight = 22.sp) }
        item { Label("发送账号  @${d.owner}") }
        item { Button(if (s.writing) "提交中…" else "确认" + d.kind.label, Icons.Send, primary = true,
            enabled = !s.busy) { s.send(d) } }
        return
    }
    if (d.kind == Writing.MESSAGE) item { Field("收件人用户名", d.to) { s.update(d.copy(to = it)) } }
    if (d.kind in setOf(Writing.TOPIC, Writing.MESSAGE)) {
        item { Field("标题", d.title) { s.update(d.copy(title = it)) } }
    } else item { Label(d.title) }
    if (d.kind == Writing.TOPIC) {
        action(d.categoryName.ifBlank { "选择板块" }, Icons.Layers) { s.showCategories(true) }
        item { Field("标签，用空格隔开", d.tags) { s.update(d.copy(tags = it)) } }
    }
    if (d.kind == Writing.REPLY) s.detail?.minWordCountRule?.takeIf { it > 0 }?.let {
        item { Label("本主题要求至少 $it 字") }
    }
    item { Field("点击输入正文", d.body, multiline = true) { s.update(d.copy(body = it)) } }
    item { Label("${d.body.length} 字符 · 支持 Markdown") }
    action("预览并确认", Icons.Eye, true) { s.preview(d) }
    item { Label("返回保留本次草稿，关闭应用后不保留。") }
    action("丢弃草稿", Icons.Trash) { s.push(Panel.DISCARD) }
}
