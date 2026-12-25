// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import do_.linux.lindo.core.model.PostItemModel
import do_.linux.lindo.core.model.TopicDetailModel
import do_.linux.lindo.core.render.DiscourseAstParser
import do_.linux.lindo.core.render.PostBlockNode
import do_.linux.lindo.ui.collectAllImagesFromPostNodes
import kotlinx.coroutines.*

// Keep quotes, code, lists and tables intact. A long article should not lay out
// every paragraph or start every image request when only its top is visible.
internal class PostPart(
    val key: Any, val first: Boolean, val last: Boolean,
    val nodes: List<PostBlockNode>, val text: String,
    val gallery: PostBlockNode.ImageGallery?
)

private fun PostBlockNode.ImageGallery.imageAt(i: Int) = PostBlockNode.ImageGallery(
    listOf(urls[i]), listOf(captions.getOrNull(i).orEmpty()), listOf(fullUrls.getOrElse(i) { urls[i] }),
    listOf(linkUrls.getOrNull(i)), listOf(aspectRatios.getOrNull(i)),
    listOf(widths.getOrNull(i)), listOf(heights.getOrNull(i))
)

private fun PostItemModel.parts(rich: Boolean): List<PostPart> {
    val nodes = if (rich && !isSmallAction) {
        try { DiscourseAstParser.parseOrGetCached(id, cookedHtml) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { emptyList() }
    } else emptyList()
    if (nodes.isEmpty()) return listOf(PostPart(id, true, true, emptyList(), plain(cookedHtml), null))

    val groups = mutableListOf<List<PostBlockNode>>()
    var block = mutableListOf<PostBlockNode>()
    fun finish() {
        if (block.isNotEmpty()) groups.add(block)
        block = mutableListOf()
    }
    for (node in nodes) {
        if (node is PostBlockNode.ImageGallery && node.urls.isNotEmpty()) {
            finish()
            for (i in node.urls.indices) groups.add(listOf(if (node.urls.size == 1) node else node.imageAt(i)))
        } else {
            block.add(node)
            if (block.size == 4) finish()
        }
    }
    finish()
    val gallery = if (groups.size > 1) collectAllImagesFromPostNodes(nodes) else null
    return groups.mapIndexed { i, group ->
        // Compose keys must be unique and Bundle-saveable across prepends.
        val key: Any = if (i == 0) id else (id.toLong() shl 32) or i.toLong()
        PostPart(key, i == 0, i == groups.lastIndex, group, "", gallery)
    }
}

internal class ThreadRow(val postIndex: Int, val part: PostPart)

internal data class WatchThread(
    val detail: TopicDetailModel,
    val rows: List<ThreadRow>,
    val before: List<Int>,
    val after: List<Int>
) {
    // The header occupies item zero. A previous layout may still be visible
    // during a refresh, so always check the key as well as the row number.
    fun postAt(index: Int, key: Any): PostItemModel? {
        val row = rows.getOrNull(index - 1) ?: return null
        return if (row.part.key == key) detail.posts[row.postIndex] else null
    }

    fun floorIndex(number: Int): Int =
        rows.indexOfFirst { it.part.first && detail.posts[it.postIndex].postNumber == number } + 1
}

internal suspend fun TopicDetailModel.prepareThread(rich: Boolean, previous: WatchThread? = null) =
    withContext(Dispatchers.Default) {
        // Only a pagination request passes a previous layout. Its posts are
        // retained verbatim and can reuse their parsed bodies, even in text mode.
        val reused = previous?.rows?.groupBy({ previous.detail.posts[it.postIndex].id }, { it.part })
        val rows = buildList {
            posts.forEachIndexed { index, post ->
                ensureActive()
                for (part in reused?.get(post.id) ?: post.parts(rich)) add(ThreadRow(index, part))
            }
        }
        val loaded = posts.mapTo(HashSet()) { it.id }
        WatchThread(this@prepareThread, rows, remainingIds(streamIds, loaded, false),
            remainingIds(streamIds, loaded, true))
    }
