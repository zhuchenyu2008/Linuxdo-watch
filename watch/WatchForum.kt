// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import do_.linux.lindo.core.model.*
import do_.linux.lindo.core.network.*
import do_.linux.lindo.core.network.LinuxDoRepository as Repo
import do_.linux.lindo.core.network.UserApiKeyAuthManager as Auth
import org.jsoup.Jsoup

internal class WatchFailure(message: String) : Exception(message)

internal fun Throwable.watchMessage(): String = when (this) {
    is PostSubmissionUnconfirmed -> "未确认是否送达。请先刷新主题或查看待审核，避免重复发送。"
    is ApiReadException -> when (kind) {
        ApiFailureKind.Authentication -> "请重新登录"
        ApiFailureKind.Verification -> "请完成站点验证"
        ApiFailureKind.PermissionDenied -> "当前账号没有权限"
        ApiFailureKind.RateLimited -> "操作频繁，请稍后再试"
        else -> customMessage ?: "连接未完成，请刷新重试"
    }
    is ApiMutationException, is WatchFailure -> message ?: "请求未完成"
    else -> "连接中断，请刷新确认结果"
}.take(180)

internal fun accountName() = Auth.currentUser?.username?.takeUnless { it.isBlank() || it == "linuxdo_user" }

internal fun plain(html: String): String {
    val doc = Jsoup.parseBodyFragment(html)
    doc.select("img").forEach { it.before(it.ownerDocument()!!.createElement("span")
        .text(it.attr("alt").ifBlank { "〔图片〕" })) }
    doc.select("br,p,li,pre,blockquote").forEach { it.after(org.jsoup.nodes.TextNode("\n")) }
    return doc.body().wholeText().replace(Regex("\n{3,}"), "\n\n").trim()
}

private fun TopicSummary.entry(): Entry {
    val meta = listOfNotNull(
        categoryName, "${(postsCount - 1).coerceAtLeast(0)} 回复",
        if (unreadPosts > 0) "$unreadPosts 未读" else null
    ).joinToString(" · ")
    return Entry("t$id", id, title, meta, unread = unreadPosts > 0 || unseen,
        discussion = !pinned && postsCount > 1, categoryColor = categoryColorHex,
        author = originalPoster.username, avatar = originalPoster.avatarTemplate,
        activity = lastPostedAt, pinned = pinned)
}

internal suspend fun loadBoard(board: Board, previous: Page?): Page {
    val page = (previous?.index ?: -1) + 1
    val offset = previous?.offset ?: 0
    val owner = if (board.channel.account)
        accountName() ?: throw WatchFailure("请先登录") else ""
    fun batch(rows: List<Entry>, more: Boolean = rows.isNotEmpty(), next: String? = null) =
        Page(rows, more, page, next, offset + rows.size)

    return when (board.channel) {
        Channel.SEARCH -> {
            val results = Repo.searchCommunityPage(query = board.term, page = page + 1)
            batch(results.items.map {
                Entry("s${it.topicId}/${it.postNumber}", it.topicId, it.title,
                    "${it.categoryName} · #${it.postNumber} ${it.username}", it.postNumber)
            }, results.hasMore)
        }
        Channel.NOTICES -> {
            val result = Repo.fetchUserNotificationsPage(previous?.next)
            batch(result.items.map {
                Entry("n${it.id}", it.topicId, it.title.ifBlank { it.typeLabel },
                    "${it.actingUsername} ${it.typeLabel} · ${it.createdAtText}", it.postNumber,
                    it.id, !it.read)
            }, result.hasMore, result.nextPageUrl)
        }
        Channel.BOOKMARKS, Channel.ACTIVITY, Channel.LIKED -> {
            val bookmarks = board.channel == Channel.BOOKMARKS
            val items = if (bookmarks) Repo.fetchUserBookmarks(owner, page)
                else Repo.fetchUserActivities(owner, if (board.channel == Channel.LIKED) "1" else null, offset)
            batch(items.map {
                val hint = if (bookmarks) it.bookmarkName ?: it.categoryName else it.actionLabel
                Entry("a${it.id}/${it.topicId}/${it.postNumber}", it.topicId, it.title,
                    "$hint · #${it.postNumber} · ${it.createdAtText}", it.postNumber,
                    bookmark = it.id.takeIf { bookmarks })
            })
        }
        Channel.PENDING -> batch(Repo.fetchPendingPosts(owner).map {
            Entry("p${it.id}", it.topicId ?: 0, it.title.ifBlank { "待审核" },
                "${it.createdAtText} · ${it.rawText.take(100)}")
        }, false)
        Channel.HISTORY -> batch(Repo.fetchReadHistoryTopics(page, forceRefresh = true).map { it.entry() })
        Channel.INBOX, Channel.SENT, Channel.ARCHIVE -> batch(Repo.fetchPrivateMessages(owner,
            sent = board.channel == Channel.SENT, archived = board.channel == Channel.ARCHIVE,
            page = page).map { it.entry() })
        else -> {
            val result = Repo.fetchTopicsPage(
                path = board.channel.path, categoryId = board.category, page = page,
                tag = board.term.takeIf { board.channel == Channel.TAG },
                topPeriod = board.term.ifBlank { "daily" }.takeIf { board.channel == Channel.TOP })
            batch(result.topics.map { it.entry() }, result.hasMore)
        }
    }
}

internal suspend fun react(post: PostItemModel, id: String): PostItemModel {
    val result = Repo.togglePostReactionDetailed(post.id, id)
    if (!result.ok) throw WatchFailure(result.errorMessage ?: "表态失败，请刷新确认")
    val mine = if (result.reactions != null) result.myReactionId
        else id.takeUnless { (post.myReactionId ?: "heart".takeIf { post.likedByMe }) == it }
    return post.copy(myReactionId = mine, likedByMe = mine != null,
        reactions = result.reactions ?: post.reactions,
        likeCount = result.reactions?.sumOf { it.count }
            ?: changedLikes(post.likeCount, post.likedByMe, mine != null))
}

internal suspend fun changeBookmark(id: Int, existing: Int?, saved: Boolean): Int? {
    if (saved) {
        val key = existing?.takeIf { it > 0 } ?: throw WatchFailure("未找到收藏编号，请刷新后再取消")
        if (!Repo.deleteBookmarkById(key)) throw WatchFailure(Repo.lastMutationErrorOr("取消收藏失败"))
        return null
    }
    return Repo.saveBookmarkWithReminder(id) ?: throw WatchFailure("未确认收藏结果，请刷新后查看")
}

internal sealed interface Delivery {
    data class Posted(val where: Destination) : Delivery
    data object Pending : Delivery
}

internal suspend fun publish(d: Draft): Delivery = when (d.kind) {
    Writing.REPLY -> when (val result = Repo.createPost(d.topicId, d.body, d.floor)) {
        PostSubmission.PendingReview -> Delivery.Pending
        is PostSubmission.Published -> Delivery.Posted(Destination(d.topicId, result.value.postNumber, d.title))
    }
    Writing.TOPIC -> when (val result = Repo.createTopic(d.title, d.body, requireNotNull(d.category), d.tagList)) {
        PostSubmission.PendingReview -> Delivery.Pending
        is PostSubmission.Published -> Delivery.Posted(Destination(result.value, title = d.title))
    }
    Writing.MESSAGE -> {
        val result = Repo.sendPrivateMessageDetailed(d.to.trim().removePrefix("@"), d.title, d.body)
        when (result.outcome) {
            PrivateMessageSendOutcome.SENT -> Delivery.Posted(Destination(requireNotNull(result.topicId), title = d.title))
            PrivateMessageSendOutcome.ENQUEUED -> Delivery.Pending
            else -> throw WatchFailure(result.errorMessage ?: "私信未确认送达，请检查已发送")
        }
    }
    Writing.EDIT -> {
        val result = Repo.updatePost(d.postId, d.body) ?: throw WatchFailure("未确认修改结果，请刷新查看")
        Delivery.Posted(Destination(d.topicId, result.postNumber, d.title))
    }
}
