// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import do_.linux.lindo.core.model.PostItemModel
import do_.linux.lindo.core.render.DiscourseAstParser
import do_.linux.lindo.ui.LocalPalette
import do_.linux.lindo.ui.PostRichContent
import do_.linux.lindo.ui.components.LinDoIcons as Icons
import do_.linux.lindo.ui.components.SmartAvatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

@Composable internal fun Swatch(hex: String) {
    val color = remember(hex) { runCatching { Color(android.graphics.Color.parseColor("#" + hex.trimStart('#'))) }
        .getOrDefault(Gold) }
    Box(Modifier.size(8.dp).clip(RoundedCornerShape(1.dp)).background(color))
}

@Composable private fun FeedBar(s: WatchState) {
    val b = s.board
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Brand()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Tool(Icons.ListBullet, "论坛菜单", onClick = { s.push(Panel.MENU) })
            Row(Modifier.weight(1f).heightIn(min = 40.dp).clickable { s.push(Panel.MENU) },
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Text(b.label, Modifier.weight(1f, fill = false), color = Ink, fontSize = 15.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.ChevronDown, "切换列表", Modifier.size(13.dp), tint = Accent)
            }
            Tool(Icons.Search, "搜索", onClick = { s.push(Panel.SEARCH) })
            Tool(Icons.Refresh, "刷新", enabled = !s.busy, onClick = { s.refresh(true) })
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Rule()
            Box(Modifier.width(38.dp).height(2.dp).background(Gold))
        }
        when (b.channel) {
            Channel.NOTICES -> if (s.page.rows.any { it.unread }) Button("全部标为已读", Icons.Check) { s.push(Panel.MARK_READ) }
            Channel.INBOX, Channel.SENT, Channel.ARCHIVE -> Button("写私信", Icons.Edit) { s.message() }
            Channel.SEARCH, Channel.TAG -> Label(b.term, Blue)
            else -> Unit
        }
    }
}

internal fun LazyListScope.feed(s: WatchState) {
    item("header") { FeedBar(s) }
    items(s.page.rows, key = { it.key }) { row ->
        Column(Modifier.fillMaxWidth().clickable(enabled = row.topic > 0 && !s.writing) {
            s.open(Destination(row.topic, row.floor.coerceAtLeast(1), row.title))
        }.padding(vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (s.avatars && row.author.isNotBlank()) SmartAvatar(row.author, row.avatar, null,
                    size = 20.dp, enableAnimations = false, retryOnFailure = false)
                if (row.pinned) Icon(Icons.PinFilled, "置顶", Modifier.size(12.dp), tint = Accent)
                if (row.unread) Box(Modifier.size(6.dp).background(Blue, RoundedCornerShape(3.dp)))
                if (row.categoryColor.isNotBlank()) Swatch(row.categoryColor)
                Text(if (row.categoryColor.isNotBlank()) row.meta.substringBefore(" · ") else row.meta,
                    Modifier.weight(1f), fontSize = 11.sp, color = Grey, lineHeight = 15.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                if (row.activity.isNotBlank()) Text(row.activity, color = Grey, fontSize = 10.sp,
                    maxLines = 1, modifier = Modifier.widthIn(max = 56.dp), overflow = TextOverflow.Ellipsis)
            }
            Text(row.title, color = Ink, fontWeight = FontWeight.Medium, fontSize = 15.sp,
                lineHeight = 21.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (row.categoryColor.isNotBlank()) Row(Modifier.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(row.author, Modifier.weight(1f), color = Grey, fontSize = 11.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.MessageCircle, null, Modifier.size(13.dp), tint = Blue)
                Text(" " + row.meta.substringAfter(" · "), color = Blue, fontSize = 11.sp)
            }
            if (row.unread && row.notice != null) Button("标为已读", Icons.Check) { s.readNotices(row.notice) }
            if (row.bookmark != null) Button("取消收藏", Icons.BookmarkFilled, color = Accent) { s.removeBookmark(row) }
            Rule()
        }
    }
    if (!s.busy && s.error == null) {
        if (s.page.rows.isEmpty()) item { Label("暂无内容", Grey, 15) }
        if (s.page.more) item { Button("加载更多", Icons.ChevronDown) { s.refresh(more = true) } }
        item { Button("刷新列表", Icons.Refresh) { s.refresh(true) } }
        item { Button("回到顶部", Icons.ChevronUp) { s.feedScroll.requestScrollToItem(0) } }
        item {
            val time = remember(s.lastUpdate) { SimpleDateFormat("HH:mm", Locale.CHINA).apply {
                timeZone = TimeZone.getTimeZone("Asia/Shanghai") }.format(Date(s.lastUpdate)) }
            Label("$time 更新" + if (s.evidence?.accepted == true) " · DoH · ECH" else "")
        }
    }
}

internal fun LazyListScope.thread(s: WatchState) {
    val t = s.detail
    val dest = s.target ?: return
    // The first item includes all topic controls, so post indices always start at 1.
    item("header") {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Tool(Icons.ArrowLeft, "回列表", onClick = s::back)
                Tool(Icons.Refresh, "刷新帖子", enabled = !s.busy, onClick = { s.refresh(true) })
                Tool(Icons.MoreHoriz, "主题选项", enabled = t != null, onClick = { s.push(Panel.TOPIC) })
            }
            Label(t?.title ?: dest.title, Ink, 17, true)
            if (t != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Swatch(t.categoryColorHex)
                    Text(t.categoryName, color = Grey, fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Text("${t.postsCount} 楼", color = Grey, fontSize = 12.sp)
                }
                if (t.closed || t.archived) Label("主题已关闭或归档")
                else Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button("回复", Icons.Reply, primary = true, modifier = Modifier.weight(1f)) { s.reply() }
                    val first = t.posts.firstOrNull { it.postNumber == 1 }
                    if (first != null) {
                        val marked = first.bookmarkedByMe || first.bookmarkId != null
                        Button(if (marked) "已收藏" else "收藏", if (marked) Icons.BookmarkFilled else Icons.Bookmark,
                            modifier = Modifier.weight(1f), color = if (marked) Accent else Ink) { s.bookmark(first) }
                    }
                }
                s.authorOnly?.let { Button("取消只看 $it") { s.open(dest) } }
                if (remainingIds(t.streamIds, t.posts.map { it.id }.toSet(), false).isNotEmpty()) {
                    Button("前面的楼层", Icons.ChevronUp) { s.loadFloors(false) }
                }
                Rule()
            }
        }
    }
    if (t == null) return
    items(t.posts, key = { it.id }) { post -> Post(s, post) }
    if (!s.busy && remainingIds(t.streamIds, t.posts.map { it.id }.toSet(), true).isNotEmpty())
        item { Button("加载更多楼层", Icons.ChevronDown) { s.loadFloors(true) } }
    item { Button("刷新帖子", Icons.Refresh) { s.refresh(true) } }
    if (!t.closed && !t.archived) item { Button("回复主题", Icons.Reply, true) { s.reply() } }
    item { PairButtons("跳转楼层", "回列表", { s.push(Panel.JUMP) }, s::back) }
}

@Composable private fun Post(s: WatchState, p: PostItemModel) {
    val mine = p.yours || p.username.equals(s.owner, true)
    val saved = p.bookmarkedByMe || p.bookmarkId != null
    val t = s.detail ?: return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().clickable { s.showPost(p) }.heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (s.avatars) SmartAvatar(p.username, p.avatarTemplate, null, size = 27.dp,
                enableAnimations = false, retryOnFailure = false)
            Column(Modifier.weight(1f)) {
                Text(p.username, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p.createdAtText, fontSize = 10.sp, color = Grey, maxLines = 1)
            }
            Text("#${p.postNumber}", fontSize = 12.sp, color = if (p.isTopicOwner) Accent else Grey)
            Icon(Icons.MoreHoriz, "楼层选项", Modifier.size(15.dp), tint = Grey)
        }
        p.replyToPostNumber?.takeIf { it > 0 && it != p.postNumber }?.let { n ->
            Text("↳ 回复 #$n  ${p.replyToUsername.orEmpty()}", color = Blue, fontSize = 12.sp,
                modifier = Modifier.clickable { s.goTo(n) }.padding(vertical = 4.dp))
        }
        if (p.acceptedAnswer) Label("已采纳的解答", Blue)
        if (s.rich && !p.isSmallAction) {
            val nodes by produceState<List<do_.linux.lindo.core.render.PostBlockNode>?>(null, p.id, p.cookedHtml) {
                value = withContext(Dispatchers.Default) {
                    runCatching { DiscourseAstParser.parseOrGetCached(p.id, p.cookedHtml) }.getOrDefault(emptyList())
                }
            }
            val parsed = nodes
            if (parsed == null) Label("…")
            else if (parsed.isNotEmpty()) PostRichContent(parsed, LocalPalette.current, s::link,
                originalUrl = "https://linux.do/t/${t.id}/${p.postNumber}", postId = p.id,
                onRequestLogin = { s.push(Panel.LOGIN) }, onJumpToFloorNumber = s::goTo,
                onQuoteSelection = { s.reply(p, it) })
            else BodyText(p)
        } else BodyText(p)
        if (!p.isSmallAction) {
            Row(Modifier.fillMaxWidth().background(Surface, RoundedCornerShape(21.dp)),
                horizontalArrangement = Arrangement.SpaceEvenly) {
                Tool(if (p.likedByMe) Icons.HeartFilled else Icons.Heart,
                    if (p.likedByMe) "取消表态" else "点赞", if (p.likedByMe) Red else Grey,
                    if (p.likeCount > 0) p.likeCount.toString() else "赞", Modifier.weight(1f),
                    enabled = !s.busy && (!s.loggedIn || mayLike(mine, p.canLike, p.likedByMe))) {
                    s.reaction(p, p.myReactionId ?: "heart")
                }
                Tool(if (saved) Icons.BookmarkFilled else Icons.Bookmark,
                    if (saved) "取消收藏" else "收藏", if (saved) Accent else Grey,
                    if (saved) "已藏" else "收藏", Modifier.weight(1f), !s.busy) { s.bookmark(p) }
                Tool(Icons.Reply, "回复这一楼", Blue, "回复", Modifier.weight(1f),
                    !t.closed && !t.archived && !s.busy) { s.reply(p) }
            }
        }
        Rule()
    }
}

@Composable private fun BodyText(post: PostItemModel) {
    val text = remember(post.cookedHtml) { plain(post.cookedHtml) }
    Text(text.ifBlank { "该楼层没有可显示的文字" }, color = Ink, fontSize = 15.sp, lineHeight = 23.sp)
}
