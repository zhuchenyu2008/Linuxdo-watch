// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import do_.linux.lindo.core.connect.ScreenTrackEngine as Track
import do_.linux.lindo.core.connect.UserPresenceService as Presence
import do_.linux.lindo.core.model.PostItemModel
import do_.linux.lindo.core.network.LinuxDoRepository as Repo
import do_.linux.lindo.core.network.UserApiKeyAuthManager as Auth
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

internal class ReadingAccount(private val owner: String, private val generation: Long) {
    fun current() = generation == Auth.sessionGeneration && owner == accountName() && Auth.isAuthorized()

    suspend fun sendPending() {
        if (!current() || !Presence.isForeground) return
        // The repository shares rate limits and a dispatch slot with MainActivity.onPause.
        val batch = Repo.pollReadingTimings() ?: return
        var status: Int? = null
        try {
            status = Repo.sendTopicTimings(batch)
        } catch (_: CancellationException) {
            // The WebView may cancel a request on sleep without cancelling the sender.
            currentCoroutineContext().ensureActive()
        } catch (_: Exception) {
            // A transport failure is retryable. Never interrupt the reader with a dialog.
        } finally {
            // Logout clears the engine. A late failure must not requeue under the next login.
            if (current()) Track.onBatchSendResult(batch, status)
        }
    }
}

internal fun WatchThread.visiblePost(index: Int, key: Any, offset: Int, size: Int,
                                     start: Int, end: Int): PostItemModel? {
    if (size <= 0 || end <= start) return null
    val overlap = minOf(offset + size, end) - maxOf(offset, start)
    // Ignore slivers along the curved edge, including for posts taller than the screen.
    if (overlap * 4 < minOf(size, end - start)) return null
    return postAt(index, key)?.takeIf {
        it.id > 0 && (it.topicId == 0 || it.topicId == detail.id) && it.postNumber > 0 &&
            !it.isSmallAction && it.cookedHtml.isNotBlank()
    }
}

internal class WatchReadingSession(private val account: ReadingAccount, private val topic: Int) {
    private val visibleSince = mutableMapOf<Int, Long>()

    // Charge the preceding interval to its own floors before applying a new layout.
    // A floor that just flashed past while flinging never reaches the one-second tick.
    private fun tick(now: Long) {
        val stable = visibleSince.filterValues { now - it >= 1_000L }.keys
        Track.updateVisiblePosts(stable, now)
        Track.tickAndEnqueue(now)
    }

    fun observe(posts: List<PostItemModel>, lastRead: Int, scrolling: Boolean,
                now: Long = System.currentTimeMillis()) {
        if (posts.isEmpty() || !Presence.isForeground || !account.current()) {
            close(now)
            return
        }
        if (visibleSince.isEmpty()) {
            Track.onTopicEntered(topic, initialVisiblePosts = emptySet(), nowMs = now,
                initialLastReadPostNumber = lastRead)
        } else tick(now)
        if (scrolling) Track.onUserScrolled(now)
        Track.markAlreadyReadPosts(topic, posts.filter { it.isRead }.map { it.postNumber }, lastRead)
        val numbers = posts.map { it.postNumber }
        visibleSince.keys.retainAll(numbers)
        for (number in numbers) visibleSince.putIfAbsent(number, now)
    }

    fun close(now: Long = System.currentTimeMillis(), interactive: Boolean = true) {
        if (visibleSince.isEmpty()) return
        if (account.current()) {
            if (interactive && Presence.isForeground) tick(now)
            // We sampled the last interval ourselves. Suppress the engine's fallback dwell.
            Track.updateVisiblePosts(emptySet(), now)
            Track.onTopicExited(topic, now)
        }
        visibleSince.clear()
    }
}

@Composable internal fun WatchReadingSync(s: WatchState) {
    val boot = remember { SystemClock.elapsedRealtime() }
    val owner = s.owner ?: return
    val account = remember(owner, s.session) { ReadingAccount(owner, s.session) }
    // This sender outlives the topic, including when navigating back to a list.
    // Observe the queue so an empty queue never wakes the watch on a timer.
    LaunchedEffect(account) {
        while (isActive && account.current()) {
            snapshotFlow { Presence.isForegroundState && s.web == null && Track.pendingBatchesCount > 0 }
                .first { it }
            if (SystemClock.elapsedRealtime() - boot >= 15_000L || !Repo.getCachedCsrfToken().isNullOrBlank()) {
                account.sendPending()
            }
            delay(2_000L)
        }
    }

    val topic = s.target?.id ?: return
    if (s.panel != Panel.READER || s.web != null) return
    val list = s.threadScroll
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val window = LocalWindowInfo.current
    val power = LocalContext.current.getSystemService(PowerManager::class.java)
    LaunchedEffect(account, topic, list, lifecycle, window) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val session = WatchReadingSession(account, topic)
            try {
                snapshotFlow {
                    val thread = s.thread ?: return@snapshotFlow null
                    val detail = thread.detail
                    if (!window.isWindowFocused || !Presence.isForegroundState ||
                        detail.id != topic || detail.unavailable || detail.loadError != null) return@snapshotFlow null
                    val layout = list.layoutInfo
                    val posts = buildList<PostItemModel> {
                        for (item in layout.visibleItemsInfo) {
                            val post = thread.visiblePost(item.index, item.key, item.offset, item.size,
                                layout.viewportStartOffset, layout.viewportEndOffset) ?: continue
                            if (lastOrNull()?.id != post.id) add(post)
                        }
                    }
                    if (posts.isEmpty()) null
                    else Triple(posts, detail.lastReadPostNumber ?: 0, list.isScrollInProgress)
                }.collectLatest { view ->
                    if (view == null) {
                        session.close(interactive = power.isInteractive)
                        return@collectLatest
                    }
                    val (posts, lastRead, scrolling) = view
                    while (isActive && account.current()) {
                        if (power.isInteractive) session.observe(posts, lastRead, scrolling)
                        else session.close(interactive = false)
                        delay(1_000L)
                    }
                }
            } finally {
                session.close(interactive = power.isInteractive)
            }
        }
    }
}
