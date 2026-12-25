// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import java.net.URI
import kotlin.math.abs

internal const val BACK_SWIPE_DISTANCE = .30f
internal enum class SwipeStart { WAIT, PASS, DRAG }

// Decide once, before consuming any movement. Leave diagonal drags to the list.
internal fun backSwipeStart(dx: Float, dy: Float, slop: Float, longPress: Boolean): SwipeStart = when {
    longPress -> SwipeStart.PASS
    maxOf(abs(dx), abs(dy)) <= slop -> SwipeStart.WAIT
    dx >= 1.5f * abs(dy) -> SwipeStart.DRAG
    else -> SwipeStart.PASS
}

internal fun backSwipeProgress(dx: Float, width: Int): Float =
    if (width > 0) (dx / width).coerceIn(0f, 1f) else 0f

internal fun shouldSwipeBack(progress: Float, velocityXDp: Float): Boolean =
    progress >= BACK_SWIPE_DISTANCE || (progress > .12f && velocityXDp >= 800f)

internal enum class Channel(val label: String, val path: String = "", val account: Boolean = false) {
    LATEST("最新", "latest.json"), TOP("热门", "top.json"), CATEGORY("板块", "latest.json"),
    TAG("标签", "latest.json"), SEARCH("搜索"),
    NEW("新帖", "new.json", true), UNREAD("未读", "unread.json", true),
    FOLLOWING("关注", "follow", true), BOOKMARKS("收藏", account = true),
    INBOX("收件箱", account = true), SENT("已发送", account = true),
    ARCHIVE("已归档", account = true), NOTICES("通知", account = true),
    HISTORY("历史", account = true), ACTIVITY("我的动态", account = true),
    LIKED("我的点赞", account = true), PENDING("待审核", account = true)
}

internal data class Board(
    val channel: Channel = Channel.LATEST,
    val term: String = "",
    val category: Int? = null,
    val label: String = channel.label
)

internal data class Entry(
    val key: String, val topic: Int, val title: String, val meta: String,
    val floor: Int = 1, val notice: Int? = null, val unread: Boolean = false,
    val discussion: Boolean = false, val bookmark: Int? = null, val categoryColor: String = "",
    val author: String = "", val avatar: String = "", val activity: String = "", val pinned: Boolean = false,
    val primaryGroupName: String? = null
)

internal data class Page(
    val rows: List<Entry> = emptyList(), val more: Boolean = false,
    val index: Int = 0, val next: String? = null, val offset: Int = 0
) {
    fun append(nextPage: Page): Page {
        val combined = (rows + nextPage.rows).distinctBy { it.key }
        return nextPage.copy(rows = combined, more = nextPage.more && combined.size > rows.size)
    }
}

internal data class Destination(val id: Int, val floor: Int = 1, val title: String = "")
internal enum class Writing(val label: String) {
    REPLY("回复"), TOPIC("发布主题"), MESSAGE("发私信"), EDIT("保存修改")
}

internal data class Draft(
    val kind: Writing, val owner: String, val topicId: Int = 0, val floor: Int? = null,
    val postId: Int = 0, val to: String = "", val title: String = "", val body: String = "",
    val category: Int? = null, val categoryName: String = "", val tags: String = "",
    val privateThread: Boolean = false, val cost: Int = 0
) {
    val key get() = listOf(owner, kind, topicId, floor, postId).joinToString("/")
    val tagList get() = tags.split(Regex("[,，\\s]+")).filter { it.isNotBlank() }.distinct()
    val target get() = when (kind) {
        Writing.MESSAGE -> "私信 · @${to.trim().removePrefix("@")}"
        Writing.TOPIC -> "公开发布 · $categoryName"
        Writing.EDIT -> "修改自己的 #$floor"
        Writing.REPLY -> (if (privateThread) "私信回复" else "回复") +
            (floor?.let { " #$it · @$to" } ?: "主题")
    }

    fun invalid(user: String?, currentId: Int?): String? = when {
        user.isNullOrBlank() || user != owner -> "登录状态已变化，请重新打开编辑器"
        kind in setOf(Writing.REPLY, Writing.EDIT) &&
            (topicId <= 0 || currentId != topicId || (floor != null && floor <= 0)) -> "请重新打开目标主题"
        kind == Writing.EDIT && (postId <= 0 || floor == null) -> "找不到要编辑的楼层"
        kind == Writing.MESSAGE && to.trim().removePrefix("@").isBlank() -> "请填写收件人"
        kind in setOf(Writing.MESSAGE, Writing.TOPIC) && title.isBlank() -> "请填写标题"
        kind == Writing.TOPIC && (category ?: 0) <= 0 -> "请选择板块"
        body.isBlank() -> "请填写正文"
        else -> null
    }
}

// Only in-app linux.do topics are handled here. Never load a post-supplied
// external URL into the authentication WebView.
internal fun topicLink(input: String): Destination? {
    val uri = runCatching { URI("https://linux.do/").resolve(input.trim()) }.getOrNull() ?: return null
    if (uri.scheme != "https" || !uri.host.equals("linux.do", true) || uri.userInfo != null ||
        uri.port !in setOf(-1, 443)) return null
    val parts = uri.path.trim('/').split("/")
    if (parts.size !in 2..4 || parts.first() != "t") return null
    val at = if (parts[1].toIntOrNull() != null) 1 else 2
    if (parts.size !in (at + 1)..(at + 2)) return null
    val topic = parts[at].toIntOrNull()?.takeIf { it > 0 } ?: return null
    val floor = if (parts.size == at + 1) 1 else parts[at + 1].toIntOrNull()?.takeIf { it > 0 } ?: return null
    return Destination(topic, floor)
}

internal fun mayLike(ownPost: Boolean, allowed: Boolean, reacted: Boolean) =
    !ownPost && (allowed || reacted)

internal fun changedLikes(oldCount: Int, wasLiked: Boolean, isLiked: Boolean): Int =
    (oldCount + (if (isLiked) 1 else 0) - (if (wasLiked) 1 else 0)).coerceAtLeast(0)

internal fun remainingIds(stream: List<Int>, loaded: Set<Int>, after: Boolean): List<Int> {
    val first = stream.indexOfFirst { it in loaded }
    if (!after) return if (first <= 0) emptyList() else stream.subList(maxOf(first - 15, 0), first).toList()
    return stream.asSequence().drop(first + 1).filterNot(loaded::contains).take(15).toList()
}
