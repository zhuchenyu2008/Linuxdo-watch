// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

fun main() {
    var passed = 0
    fun expect(value: Boolean) {
        check(value) { "Case ${passed + 1} failed" }
        passed++
    }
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
