// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

fun main() {
    var passed = 0
    fun expect(value: Boolean) {
        check(value) { "Case ${passed + 1} failed" }
        passed++
    }
    fun start(dx: Float, dy: Float, held: Boolean = false) = backSwipeStart(dx, dy, 16f, held)
    expect(start(0f, 0f) == SwipeStart.WAIT)
    expect(start(16f, 3f) == SwipeStart.WAIT)
    expect(start(17f, 3f) == SwipeStart.DRAG)
    expect(start(-42f, 0f) == SwipeStart.PASS)
    expect(start(4f, 28f) == SwipeStart.PASS)
    expect(start(4f, -28f) == SwipeStart.PASS)
    expect(start(24f, 20f) == SwipeStart.PASS)
    expect(start(30f, -20f) == SwipeStart.DRAG)
    expect(start(90f, 0f, held = true) == SwipeStart.PASS)
    // Distances are measured from the initial touch, including when the finger reverses.
    fun swipe(dx: Float, speed: Float = 0f) = shouldSwipeBack(backSwipeProgress(dx, 466), speed)
    expect(!swipe(139f))
    expect(swipe(140f))
    expect(!swipe(55f, 1600f))
    expect(!swipe(56f, 799f))
    expect(swipe(56f, 800f))
    expect(!swipe(90f, -1200f))
    expect(!swipe(-100f, 1200f))
    expect(!swipe(-200f, -1600f))
    expect(!shouldSwipeBack(.12f, 900f))
    expect(shouldSwipeBack(.30f, 0f))
    expect(backSwipeProgress(500f, 466) == 1f)
    expect(backSwipeProgress(100f, 0) == 0f)
    expect(listOf(20f, 165f, 65f, -8f).map { swipe(it) } == listOf(false, true, false, false))

    val reply = Draft(Writing.REPLY, "me", topicId = 5, floor = 17, to = "other", body = "text")
    expect(reply.invalid("me", 5) == null)
    expect(reply.invalid("changed", 5) != null)
    expect(reply.invalid(null, 5) != null)
    expect(reply.invalid("me", 6) != null)
    expect(reply.copy(body = "  ").invalid("me", 5) != null)
    expect(reply.copy(floor = 0).invalid("me", 5) != null)
    expect(reply.copy(floor = null).invalid("me", 5) == null)
    expect(reply.copy(floor = null).key != reply.key)
    expect(reply.copy(owner = "someone").key != reply.key)
    expect(reply.target.contains("#17") && reply.target.contains("@other"))
    expect(reply.copy(privateThread = true).target.contains("私信"))
    expect(reply.copy(kind = Writing.EDIT).invalid("me", 5) != null)
    val topic = Draft(Writing.TOPIC, "me", body = "text", title = "Hello", tags = "a，b b, c")
    expect(topic.invalid("me", null) != null)
    expect(topic.copy(category = 4).invalid("me", null) == null)
    expect(topic.tagList == listOf("a", "b", "c"))
    val pm = topic.copy(kind = Writing.MESSAGE)
    expect(pm.invalid("me", null) != null)
    expect(pm.copy(to = "@someone").invalid("me", null) == null)
    expect(!mayLike(true, true, true))
    expect(!mayLike(false, false, false))
    expect(mayLike(false, false, true))
    expect(changedLikes(3, false, true) == 4)
    expect(changedLikes(3, true, true) == 3)
    expect(changedLikes(0, true, false) == 0)
    expect(changedLikes(1, true, false) == 0)
    val stream = (1..50).toList()
    expect(remainingIds(stream, (20..25).toSet(), true) == (26..40).toList())
    expect(remainingIds(stream, (20..25).toSet(), false) == (5..19).toList())
    expect(remainingIds(stream, stream.toSet(), true).isEmpty())
    expect(remainingIds(stream, (1..10).toSet(), false).isEmpty())
    expect(remainingIds(stream, setOf(2, 4), true).first() == 3)
    expect(remainingIds(stream, emptySet(), true) == (1..15).toList())
    expect(remainingIds(stream, setOf(-1), false).isEmpty())
    val large = object : AbstractList<Int>() {
        override val size = 100_000
        override fun get(index: Int): Int {
            check(index < 16) { "Paging scanned the rest of the stream" }
            return index + 1
        }
    }
    expect(remainingIds(large, setOf(1), true) == (2..16).toList())
    val first = Entry("a", 1, "Test", "")
    val old = Page(listOf(first), more = true)
    expect(!old.append(old).more)
    val mixed = old.append(Page(listOf(first, first.copy(key = "b")), true, 1, "next"))
    expect(mixed.rows.size == 2 && mixed.more && mixed.next == "next")
    expect(topicLink("/t/42") == Destination(42))
    expect(topicLink("https://linux.do/t/slug/42/2#link") == Destination(42, 2))
    expect(topicLink("https://linux.do/t/42/12") == Destination(42, 12))
    listOf("https://linux.do.other.test/t/42", "//test.invalid/t/42", "http://linux.do/t/3",
        "https://user@linux.do/t/2", "/t/0", "/t/1/-3", "/t/2/4/6", "javascript:alert(1)",
        "/login", "/t/1/0", "https://linux.do:8000/t/9", "/t/not-a-number").forEach {
            expect(topicLink(it) == null)
        }
    println("$passed watch rules passed")
}
