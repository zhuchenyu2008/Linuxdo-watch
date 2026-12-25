// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import do_.linux.lindo.core.connect.ScreenTrackEngine as Track
import do_.linux.lindo.core.connect.UserPresenceService as Presence
import do_.linux.lindo.core.model.PostItemModel
import do_.linux.lindo.core.model.TopicDetailModel
import do_.linux.lindo.core.network.AuthenticatedUserProfile
import do_.linux.lindo.core.network.LinuxDoRepository as Repo
import do_.linux.lindo.core.network.UserApiKeyAuthManager as Auth
import kotlinx.coroutines.*
import kotlin.test.*

class WatchReadingTest {
    private val fixture = ForumChallengeIsolationTest()
    private val first = PostItemModel(710, 1, 9, "author", cookedHtml = "<p>first</p>", topicId = 42)
    private val reply = first.copy(id = 862, postNumber = 17)
    private val start = System.currentTimeMillis()
    private lateinit var account: ReadingAccount
    private lateinit var reader: WatchReadingSession

    @BeforeTest fun setup() {
        fixture.setup() // Android policy, synthetic account and WebView-only transport
        Presence.setAppForeground(true)
        account = ReadingAccount("alpha", Auth.sessionGeneration)
        reader = WatchReadingSession(account, 42)
    }

    @AfterTest fun reset() {
        Presence.setAppForeground(true)
        fixture.reset()
    }

    @Test fun ordinaryAvatarsHaveAThinThemeAwareOutline() {
        val dark = AvatarFrame("reader", "", null, 20.dp, true)
        val light = AvatarFrame("reader", "", "other", 27.dp, false)
        assertNull(dark.glow)
        assertNull(light.glow)
        assertFalse(dark.square)
        assertEquals(.5.dp, dark.stroke)
        assertEquals(.5.dp, light.stroke)
        assertEquals(Color.White.copy(alpha = .1f), dark.outline)
        assertEquals(Color.Black.copy(alpha = .07f), light.outline)
    }

    @Test fun avatarGlowUsesSiteRulesAndFollowsThumbnailSize() {
        val blue = AvatarFrame("neo", "", null, 20.dp, true)
        assertTrue(blue.square)
        assertEquals(Color(0xff00aeff), blue.glow)
        assertEquals(.5.dp, blue.stroke)
        for (group in listOf("g-merchant", "g-merchant2")) {
            val gold = AvatarFrame("reader", "", group, 27.dp, false)
            assertFalse(gold.square)
            assertEquals(Color(0xfff5bf03), gold.glow)
            assertEquals(Color(0xfff5bf03).copy(alpha = .5f), gold.outline)
            assertEquals(1.dp, gold.stroke)
        }
    }

    @Test fun onlyVisibleThreadRowsWithMatchingKeysCount() = runBlocking {
        val thread = TopicDetailModel(42, "topic", "category", posts = listOf(first, reply,
            reply.copy(id = 863, isSmallAction = true), reply.copy(id = 864, topicId = 101),
            reply.copy(id = 865, cookedHtml = ""))).prepareThread(rich = true)
        fun post(index: Int, key: Any, y: Int = 0, height: Int = 300) =
            thread.visiblePost(index, key, y, height, -42, 424)
        assertNull(post(0, "header"))
        assertNull(post(1, 862)) // A prepend changed indices before the next layout.
        assertNull(post(1, 710, 420))
        assertNull(post(1, 710, -330))
        assertEquals(first, post(1, 710, -5000, 8000))
        assertEquals(reply, post(2, 862))
        assertNull(post(3, 863))
        assertNull(post(4, 864))
        assertNull(post(5, 865))
        assertNull(post(6, "more"))
    }

    @Test fun articlePartsKeepOneFloorAndStableKeysAcrossPaging() = runBlocking {
        val article = first.copy(cookedHtml = (1..16).joinToString("") { "<p>paragraph $it</p>" })
        val topic = TopicDetailModel(42, "topic", "category", posts = listOf(article, reply),
            streamIds = listOf(710, 862, 900))
        val initial = topic.copy(posts = listOf(reply)).prepareThread(true)
        assertEquals(listOf(710), initial.before)
        val thread = topic.prepareThread(true, initial)
        assertEquals(listOf(900), thread.after)
        assertTrue(thread.before.isEmpty())
        assertEquals(1, thread.floorIndex(1))
        val next = thread.floorIndex(17)
        assertTrue(next > 2)
        assertSame(initial.rows.single().part, thread.rows[next - 1].part)
        assertNull(thread.visiblePost(1, 862, 0, 300, 0, 466))
        assertEquals(reply, thread.visiblePost(next, 862, 0, 300, 0, 466))
        assertEquals(thread.rows.size, thread.rows.map { it.part.key }.distinct().size)
        assertEquals(16, thread.rows.take(next - 1).sumOf { it.part.nodes.size })
        for (index in 1 until next) {
            val key = thread.rows[index - 1].part.key
            val post = assertNotNull(thread.visiblePost(index, key, 0, 600, 0, 466))
            assertEquals(article, post)
            reader.observe(listOf(post), 0, true, start + (index - 1) * 1000L)
        }
        val elapsed = (next - 1) * 1000L
        reader.close(start + elapsed)
        assertEquals(mapOf(1 to elapsed.toInt()), assertNotNull(Track.popNextSendableBatch()).timingsMs)
    }

    @Test fun plainTextAndRichGalleriesKeepPostOrder() = runBlocking {
        val images = first.copy(cookedHtml = "<p>Intro</p><p><img src=\"https://linux.do/uploads/a.jpg\" alt=\"a\">" +
            "<img src=\"https://linux.do/uploads/b.jpg\" alt=\"b\"></p><p>End</p>")
        val topic = TopicDetailModel(42, "topic", "category", posts = listOf(images, reply))
        val plain = topic.prepareThread(false)
        assertEquals(2, plain.rows.size)
        assertTrue(plain.rows.first().part.text.contains("Intro"))
        val rich = topic.prepareThread(true)
        val parts = rich.rows.filter { it.postIndex == 0 }.map { it.part }
        assertTrue(parts.size >= 4)
        assertTrue(parts.first().first && parts.last().last)
        assertEquals(listOf("https://linux.do/uploads/a.jpg", "https://linux.do/uploads/b.jpg"),
            parts.first().gallery?.fullUrls)
        assertTrue(parts.all { it.gallery === parts.first().gallery })
    }

    @Test fun newFloorSendsRealDiscourseFormAndAcceptsEmptyResponse() = runBlocking {
        val sent = mutableListOf<Map<String, String>>()
        Auth.webViewHttpExecutor = { url, method, form, headers ->
            assertEquals("POST", method)
            assertEquals("https://linux.do/topics/timings", url)
            assertEquals("true", headers["Discourse-Background"])
            assertEquals("true", headers["X-SILENCE-LOGGER"])
            sent.add(assertNotNull(form))
            200 to ""
        }
        reader.observe(listOf(reply), 0, false, start)
        reader.observe(listOf(reply), 0, false, start + 1_250)
        assertFalse(Track.isPostConfirmedReadByServer(42, 17))
        account.sendPending()
        assertEquals(listOf(mapOf("topic_id" to "42", "topic_time" to "1250", "timings[17]" to "1250")), sent)
        assertTrue(Track.isPostConfirmedReadByServer(42, 17))
        assertEquals(17, Repo.getServerConfirmedReadFloor(42))
        assertFalse(Track.hasPendingWork())
    }

    @Test fun openingTopicTracksVisitButDoesNotReadPreloadedReplies() = runBlocking {
        Auth.webViewHttpExecutor = { url, method, _, headers ->
            assertEquals("GET", method)
            assertEquals("https://linux.do/t/42/17.json?track_visit=true", url)
            assertEquals("1", headers["Discourse-Track-View"])
            assertEquals("42", headers["Discourse-Track-View-Topic-Id"])
            200 to """{"id":42,"title":"test","post_stream":{"stream":[710,862],"posts":[
                {"id":710,"post_number":1,"username":"author","cooked":"<p>first</p>"},
                {"id":862,"post_number":17,"username":"other","cooked":"<p>reply</p>"}]}}"""
        }
        val detail = Repo.fetchTopicDetail(42, trackVisit = true, targetPostNumber = 17)
        assertEquals(2, detail.posts.size)
        assertFalse(Track.hasPendingWork())
        val visible = assertNotNull(detail.prepareThread(true).visiblePost(2, 862, 15, 300, -42, 424))
        reader.observe(listOf(visible), 0, false, start)
        reader.close(start + 1_500)
        assertEquals(mapOf(17 to 1_500), assertNotNull(Track.popNextSendableBatch()).timingsMs)
    }

    @Test fun profileShowsServerTotalsWithoutAddingPendingLocalReads() = runBlocking {
        Auth.webViewHttpExecutor = { url, _, _, _ ->
            200 to when (url.substringAfter("linux.do").substringBefore('?')) {
                "/session/current.json" -> """{"current_user":{"id":1,"username":"alpha"}}"""
                "/u/alpha.json" -> """{"user":{"id":1,"username":"alpha"}}"""
                "/u/alpha/summary.json" -> """{"user_summary":{"posts_read_count":128,"time_read":7862}}"""
                else -> """{"notifications":[]}"""
            }
        }
        reader.observe(listOf(reply), 0, false, start)
        reader.close(start + 5_000)
        assertTrue(Track.hasPendingWork())
        val profile = assertNotNull(Repo.fetchCurrentUserProfile())
        assertEquals(128, profile.postsReadCount)
        assertEquals(7862, profile.timeReadSeconds)
    }

    @Test fun skipFlashesAndChargeOnlyTheFloorsPresentDuringEachInterval() {
        reader.observe(listOf(first), 0, false, start)
        reader.observe(listOf(reply), 0, true, start + 200)
        reader.observe(listOf(reply), 0, false, start + 1_200)
        reader.observe(emptyList(), 0, false, start + 2_000)
        reader.close(start + 28_000)
        val batch = assertNotNull(Track.popNextSendableBatch())
        assertEquals(mapOf(17 to 1_800), batch.timingsMs)
        assertEquals(2_000, batch.topicTimeMs)
        assertFalse(Track.hasPendingWork())
    }

    @Test fun rereadingTwoVisibleFloorsCountsTopicTimeOnceAndFlushesPeriodically() {
        val posts = listOf(first, reply.copy(isRead = true))
        for (second in 0L..59L) reader.observe(posts, 1, false, start + second * 1_000)
        assertFalse(Track.hasPendingWork())
        reader.observe(posts, 1, false, start + 60_000)
        val batch = assertNotNull(Track.popNextSendableBatch())
        assertEquals(mapOf(1 to 60_000, 17 to 60_000), batch.timingsMs)
        assertEquals(60_000, batch.topicTimeMs)
        reader.close(start + 60_500)
        assertEquals(500, assertNotNull(Track.popNextSendableBatch()).topicTimeMs)
    }

    @Test fun pauseAndIdleTimeDoNotLeakIntoTheNextInterval() {
        reader.observe(listOf(reply), 0, false, start - 2_000)
        reader.close(start - 500, interactive = false)
        assertFalse(Track.hasPendingWork())
        reader.observe(listOf(first), 0, false, start)
        reader.observe(listOf(first), 0, false, start + 1_000)
        Presence.setAppForeground(false)
        reader.close(start + 3_000)
        reader.observe(listOf(reply), 0, false, start + 100_000)
        assertEquals(mapOf(1 to 1_000), assertNotNull(Track.popNextSendableBatch()).timingsMs)
        Presence.setAppForeground(true)
        reader.observe(listOf(reply), 0, false, start + 200_000)
        reader.observe(listOf(reply), 0, false, start + 381_000)
        reader.close(start + 382_000)
        assertFalse(Track.hasPendingWork())
    }

    @Test fun sleepInterruptingTheTransportDefersUploadWithoutKillingTheSender() = runBlocking {
        Auth.webViewHttpExecutor = { _, _, _, _ ->
            Presence.setAppForeground(false)
            throw CancellationException("WebView paused")
        }
        reader.observe(listOf(reply), 0, false, start)
        reader.close(start + 1_500)
        account.sendPending()
        assertTrue(Track.hasPendingWork())
        Presence.setAppForeground(true)
        assertNull(Repo.pollReadingTimings())
        val retry = assertNotNull(Repo.pollReadingTimings(System.currentTimeMillis() + 16_000))
        assertEquals(mapOf(17 to 1_500), retry.timingsMs)
    }

    @Test fun failedUploadStaysInTheAccountQueue() = runBlocking {
        Auth.webViewHttpExecutor = { _, _, _, _ -> 503 to "unavailable" }
        reader.observe(listOf(reply), 0, false, start)
        reader.close(start + 1_200)
        account.sendPending()
        assertFalse(Track.isPostConfirmedReadByServer(42, 17))
        assertTrue(Track.hasPendingWork())
        assertNull(Repo.pollReadingTimings())
        val saved = assertNotNull(Track.exportPendingQueueJson("alpha"))
        Track.resetSessionState()
        assertEquals(0, Track.restorePendingQueueJson(saved, "beta"))
        assertEquals(1, Track.restorePendingQueueJson(saved, "alpha"))
        Auth.webViewHttpExecutor = { _, _, form, _ ->
            assertEquals("1200", form?.get("timings[17]"))
            200 to ""
        }
        account.sendPending()
        assertTrue(Track.isPostConfirmedReadByServer(42, 17))
        assertFalse(Track.hasPendingWork())
    }

    @Test fun lateFailureCannotRequeueForAnotherAccount() = switchDuringUpload(503)

    @Test fun lateSuccessCannotMarkAnotherAccountsPostsRead() = switchDuringUpload(200)

    private fun switchDuringUpload(status: Int) = runBlocking {
        val sending = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        Auth.webViewHttpExecutor = { _, _, _, _ ->
            sending.complete(Unit)
            resume.await()
            status to ""
        }
        reader.observe(listOf(reply), 0, false, start)
        reader.close(start + 1_000)
        val job = launch { account.sendPending() }
        withTimeout(5_000L) { sending.await() }
        Auth.logout()
        reader.observe(listOf(first), 0, false, start + 2_000)
        Auth.restorePersistedSession(AuthenticatedUserProfile(2, "beta", "B"), null, "_t=fixture")
        resume.complete(Unit)
        job.join()
        reader.close(start + 5_000)
        assertFalse(account.current())
        assertFalse(Track.hasPendingWork())
        assertNull(Repo.getServerConfirmedReadFloor(42))
    }
}
