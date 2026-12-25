// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import android.net.ConnectivityManager
import android.util.Log
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.runtime.*
import do_.linux.lindo.core.model.*
import do_.linux.lindo.core.network.*
import do_.linux.lindo.core.network.LinuxDoRepository as Repo
import do_.linux.lindo.core.network.UserApiKeyAuthManager as Auth
import kotlinx.coroutines.*

internal const val LOGIN = "https://linux.do/login"
internal const val VERIFY = "https://linux.do/challenge#lindo-verify"

@OptIn(ExperimentalFoundationApi::class)
private fun readerList() = LazyListState(cacheWindow = LazyLayoutCacheWindow(1f, .5f))

internal enum class Panel {
    READER, MENU, ACCOUNT, LOGIN, OTHER_LOGIN, LOGOUT, SEARCH, CATEGORY, TOPIC, POST, JUMP, ALERTS, PROFILE,
    COMPOSE, PREVIEW, BOARD_PICKER, MARK_READ, LINK, REACTIONS, DISCARD, OPTIONS, PEOPLE, FOLLOW
}

internal class WatchState(
    private val scope: CoroutineScope, private val cm: ConnectivityManager,
    private val toast: (String) -> Unit, private var autoRead: Boolean
) {
    val smokeTest = autoRead
    val feedScroll = readerList()
    var threadScroll by mutableStateOf(readerList())
    var board by mutableStateOf(Board())
        private set
    var page by mutableStateOf(Page())
        private set
    var target by mutableStateOf<Destination?>(null)
        private set
    var thread by mutableStateOf<WatchThread?>(null, referentialEqualityPolicy())
        private set
    val detail get() = thread?.detail
    var authorOnly by mutableStateOf<String?>(null)
        private set
    var owner by mutableStateOf(accountName())
        private set
    var evidence by mutableStateOf<Route?>(null)
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
        private set
    var writing by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
    var web by mutableStateOf<String?>(null)
    var profile by mutableStateOf<UserFullProfileSummary?>(null)
    var people by mutableStateOf<List<FollowUserEntry>>(emptyList())
    var followers by mutableStateOf(false)
    var following by mutableStateOf<Boolean?>(null)
    var categories by mutableStateOf<List<LinuxDoCategoryMeta>>(emptyList())
    var query by mutableStateOf("")
    var jump by mutableStateOf("")
    var link by mutableStateOf("")
    var focusPostId by mutableIntStateOf(0)
    var rich by mutableStateOf(true)
    var dark by mutableStateOf(true)
    var avatars by mutableStateOf(true)
    var textScale by mutableFloatStateOf(1f)
    var draft by mutableStateOf<Draft?>(null)
        private set
    val drafts = mutableStateMapOf<String, Draft>()
    var lastUpdate by mutableLongStateOf(0L)
    var session by mutableLongStateOf(Auth.sessionGeneration)
        private set
    private var authenticating = false
    private var task: Job? = null
    private var serial = 0L
    private var dirty = false
    private val stack = mutableStateListOf<Panel>()
    val panel get() = stack.lastOrNull() ?: Panel.READER
    val post get() = detail?.posts?.firstOrNull { it.id == focusPostId }
    val loggedIn get() = owner != null
    val state get() = if (target == null) feedScroll else threadScroll

    fun push(screen: Panel) {
        if (writing || panel == screen) return
        error = null
        stack.add(screen)
    }

    private fun reader() {
        stack.clear()
        error = null
    }

    private fun stopLoading() {
        serial++
        task?.cancel()
        busy = false
        refreshing = false
    }

    fun back() {
        if (writing) { toast("正在提交，请稍候"); return }
        if (panel != Panel.READER) {
            if (panel in setOf(Panel.PROFILE, Panel.CATEGORY, Panel.BOARD_PICKER, Panel.PEOPLE, Panel.FOLLOW) && busy) stopLoading()
            stack.removeAt(stack.lastIndex)
            error = null
        } else if (target != null) {
            stopLoading()
            target = null
            thread = null
            authorOnly = null
            error = null
            if (dirty || page.rows.isEmpty()) refresh()
        } else if (board != Board()) navigate(Board())
    }

    // Account-bound data never crosses a login boundary. Authentication refreshes
    // the current public discussion but never replays the tap that requested login.
    fun syncAccount() {
        if (authenticating) return
        val name = accountName()
        if (name == owner && session == Auth.sessionGeneration) return
        stopLoading()
        writing = false
        val wasPrivate = board.channel.account || detail?.archetype == "private_message" || owner != null
        owner = name
        session = Auth.sessionGeneration
        drafts.clear()
        draft = null
        profile = null
        people = emptyList()
        following = null
        categories = emptyList()
        query = ""
        link = ""
        page = Page()
        thread = null
        dirty = true
        reader()
        if (wasPrivate) { target = null; authorOnly = null; board = Board() }
        if (web == null) refresh()
    }

    fun webDone(success: Boolean) {
        val login = web == LOGIN
        web = null
        if (success && !login) {
            Repo.clearChallengeCooldown()
            Repo.clearLocalChallengeRateLimitCooldown()
            Repo.armPostVerifyBackgroundQuietWindow()
        }
        val changed = owner != accountName() || session != Auth.sessionGeneration
        syncAccount()
        if (success && !changed) {
            if (login && loggedIn) reader()
            if (panel == Panel.READER) refresh()
        }
        if (success) toast(if (!login) "验证已完成" else if (loggedIn) "登录成功" else "请确认登录状态")
    }

    // Accept only an explicit, locally confirmed LinDo grant. Never read an
    // authorization URI from an Intent or display the grant in a diagnostic.
    fun signIn(token: String) {
        if (busy || authenticating || panel !in setOf(Panel.LOGIN, Panel.OTHER_LOGIN)) return
        val parsed = QrLoginManager.parsePayload(token) as? QrParseResult.Valid
        if (parsed == null) { error = "口令已过期或无效，请重新生成"; return }
        if (Auth.isAuthorized() || loggedIn) { error = "已有登录会话，请先在账号页确认"; return }
        stopLoading()
        authenticating = true
        writing = true
        busy = true
        error = null
        scope.launch {
            val grant = parsed.payload
            try {
                awaitRoute(cm)
                if (Auth.isAuthorized()) throw WatchFailure("登录状态已改变，请返回确认")
                if (QrLoginManager.acceptScannedQrPayload(token).isFailure ||
                    Auth.consumePendingOtpToken() != grant.otp) throw WatchFailure("口令无效或已经使用")
                var challenge = false
                var rejected = false
                var accepted = false
                val confirmed = Repo.redeemOtpSilently(grant.otp, onSessionAccepted = { accepted = true },
                    onOtpRejected = { rejected = true }, onSiteChallenge = { challenge = true })
                val actual = accountName()
                if (confirmed && actual != null && grant.username.equals(actual, true)) {
                    Repo.completeQrLogin(grant.otp)
                    toast("已登录 @"+actual)
                } else if (actual != null && !grant.username.equals(actual, true)) {
                    Auth.logout()
                    throw WatchFailure("站点返回的账号不一致，已退出")
                } else throw WatchFailure(when {
                    rejected -> "口令已过期或已使用，请重新生成"
                    challenge -> "请先在手表上完成站点验证，再重新登录"
                    accepted -> "站点已接受口令，正在等待会话确认，请先刷新"
                    else -> "未能确认登录，请检查网络或尝试站点验证"
                })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = if (e is WatchFailure) e.message else "未能确认登录，请检查网络后重试"
                toast(error ?: "登录未完成")
            } finally {
                QrLoginManager.dismiss(grant.otp)
                authenticating = false
                writing = false
                busy = false
                if (currentCoroutineContext().isActive) syncAccount()
            }
        }
    }

    fun logout() {
        if (busy) return
        Auth.logout()
        syncAccount()
        toast("已退出本机账号")
    }

    fun requireLogin(block: () -> Unit) {
        if (writing) return
        if (owner == null || !Auth.isAuthorized()) push(Panel.LOGIN) else block()
    }

    private fun runTask(write: Boolean = false, action: suspend () -> Unit) {
        if (writing || (write && busy)) { toast("正在处理，请稍候"); return }
        stopLoading()
        val id = serial
        val who = owner
        val generation = session
        error = null
        busy = true
        writing = write
        task = scope.launch {
            try {
                awaitRoute(cm)
                currentCoroutineContext().ensureActive()
                if (write) {
                    if (who == null || !Auth.isAuthorized() || who != accountName() ||
                        generation != Auth.sessionGeneration) throw WatchFailure("请先重新登录")
                    Repo.requireConfirmedWriteSession()
                }
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: Exception) {
                if (serial == id) {
                    evidence = route(cm, "error-" + ex.javaClass.simpleName)
                    error = if (evidence?.blocked == true) "请完成站点验证" else ex.watchMessage()
                    toast(error!!)
                }
            } finally {
                if (serial == id) {
                    busy = false
                    writing = false
                    refreshing = false
                }
            }
        }
    }

    fun navigate(to: Board) {
        if (writing) return
        if (to.channel.account && !loggedIn) { push(Panel.LOGIN); return }
        target = null
        thread = null
        authorOnly = null
        page = Page()
        board = to
        reader()
        refresh()
    }

    fun open(where: Destination, author: String? = null) {
        if (where.id <= 0 || writing) return
        reader()
        thread = null
        threadScroll = readerList()
        target = where
        authorOnly = author
        refresh()
    }

    fun refresh(manual: Boolean = false, more: Boolean = false) {
        if (writing || (manual && busy)) return
        val dest = target
        if (manual) toast("正在刷新")
        runTask {
            if (dest == null) {
                val board = this.board
                val previous = page
                val part = withContext(Dispatchers.Default) {
                    loadBoard(board, if (more) previous else null)
                }
                evidence = route(cm, if (board == Board()) "list" else "feed", part.rows.size)
                page = if (more) previous.append(part) else part.copy(rows = part.rows.distinctBy { it.key })
                dirty = false
                if (!more && feedScroll.canScrollBackward) feedScroll.requestScrollToItem(0)
                if (autoRead && !Auth.isAuthorized()) {
                    autoRead = false
                    val choice = page.rows.firstOrNull { it.topic > 0 && it.discussion }
                    (choice ?: page.rows.firstOrNull())?.let { open(Destination(it.topic, it.floor, it.title)) }
                }
            } else {
                val focus = if (manual) visibleFloor() ?: dest.floor else dest.floor
                val loaded = Repo.fetchTopicDetail(dest.id, trackVisit = loggedIn,
                    filterUsername = authorOnly, targetPostNumber = focus.takeIf { it > 1 })
                if (loaded.posts.isEmpty()) throw WatchFailure(loaded.loadError ?: "这里还没有可见楼层")
                val prepared = loaded.prepareThread(rich)
                val chars = if (smokeTest) withContext(Dispatchers.Default) {
                    loaded.posts.firstOrNull { it.postNumber == 1 }?.let { plain(it.cookedHtml).length } ?: 0
                } else 0
                evidence = route(cm, "detail", loaded.posts.size, chars)
                thread = prepared
                Log.i("WristRead", "op=floors replies=" + loaded.posts.count {
                    it.postNumber > 1 && !it.isSmallAction && it.cookedHtml.isNotBlank() })
                if (focus > 1) scrollToFloor(focus)
                else if (manual) threadScroll.requestScrollToItem(0)
            }
            lastUpdate = System.currentTimeMillis()
            if (manual) toast("已刷新")
        }
        refreshing = manual && busy
    }

    private fun visibleFloor(): Int? {
        val current = thread ?: return null
        return threadScroll.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull {
            current.postAt(it.index, it.key)?.postNumber
        }
    }

    private fun scrollToFloor(floor: Int) {
        val index = thread?.floorIndex(floor) ?: 0
        if (index == 0) { toast("未找到这一楼"); return }
        threadScroll.requestScrollToItem(index)
    }

    fun goTo(floor: Int) {
        val where = target ?: return
        if (floor <= 0) { error = "请输入正整数楼层"; return }
        reader()
        if (detail?.posts?.any { it.postNumber == floor } == true) {
            scrollToFloor(floor)
        } else open(where.copy(floor = floor))
    }

    fun loadFloors(after: Boolean) {
        val current = thread ?: return
        val t = current.detail
        val ids = if (after) current.after else current.before
        if (ids.isEmpty() || busy) return
        runTask {
            val added = Repo.fetchMoreTopicPosts(t.id, ids)
            val updated = withContext(Dispatchers.Default) {
                t.copy(posts = (t.posts + added).distinctBy { it.id }.sortedBy { it.postNumber },
                    streamIds = t.streamIds - (ids.toSet() - added.map { it.id }.toSet()))
            }
            thread = updated.prepareThread(rich, current)
            if (added.isEmpty()) toast("部分楼层暂不可见")
        }
    }

    fun showPost(p: PostItemModel) {
        focusPostId = p.id
        push(Panel.POST)
    }

    fun showCategories(picker: Boolean) {
        push(if (picker) Panel.BOARD_PICKER else Panel.CATEGORY)
        fun catalog(parents: List<LinuxDoCategoryMeta>) = parents.flatMap { parent ->
            listOf(parent) + Repo.getSubCategoriesForParent(parent.id)
        }.filter { it.id > 0 && (!picker || it.isVerifiedFromServer) }.distinctBy { it.id }
        categories = catalog(Repo.categories)
        runTask {
            categories = catalog(Repo.syncSiteCategories(background = false))
        }
    }

    fun showProfile(user: String) {
        push(Panel.PROFILE)
        profile = null
        runTask {
            profile = if (user == owner) Repo.fetchCurrentUserProfile() else Repo.fetchPublicUserCard(user)
            if (profile == null) throw WatchFailure("暂时读不到用户资料")
        }
    }

    fun showPeople(fans: Boolean) = requireLogin {
        followers = fans
        people = emptyList()
        push(Panel.PEOPLE)
        runTask { people = Repo.fetchUserFollowList(requireNotNull(owner), followers = fans) }
    }

    fun showFollow(user: String) = requireLogin {
        following = null
        push(Panel.FOLLOW)
        runTask {
            following = Repo.fetchUserFollowList(requireNotNull(owner)).any { it.username.equals(user, true) }
        }
    }

    fun follow(user: String, enable: Boolean) = requireLogin {
        if (panel != Panel.FOLLOW || following == null || following == enable || user.equals(owner, true)) return@requireLogin
        runTask(write = true) {
            if (!Repo.toggleFollowUser(user, enable)) throw WatchFailure(Repo.lastMutationErrorOr("未能修改关注"))
            following = enable
            people = if (!followers && !enable) people.filterNot { it.username.equals(user, true) }
                else people.map { if (it.username.equals(user, true)) it.copy(isFollowing = enable) else it }
            dirty = true
            toast(if (enable) "已关注" else "已取消关注")
        }
    }

    fun archive(archived: Boolean) = requireLogin {
        val t = detail?.takeIf { it.archetype == "private_message" } ?: return@requireLogin
        runTask(write = true) {
            if (!Repo.archivePrivateMessage(t.id, archived)) throw WatchFailure("操作未完成")
            dirty = true
            reader()
            toast(if (archived) "私信已归档" else "已移回收件箱")
        }
    }

    private fun replacePost(p: PostItemModel) {
        val t = detail ?: return
        thread = thread?.copy(detail = t.copy(posts = t.posts.map { if (it.id == p.id) p else it }))
    }

    fun reaction(p: PostItemModel, type: String) = requireLogin {
        if (!mayLike(p.yours || owner.equals(p.username, true), p.canLike, p.likedByMe)) {
            toast("这一楼暂不能表态")
        } else runTask(write = true) {
            val updated = react(p, type)
            replacePost(updated)
            dirty = board.channel == Channel.LIKED || dirty
            reader()
            toast(when (updated.myReactionId) { null -> "已取消表态"; "heart" -> "已点赞"; else -> "已表态" })
        }
    }

    fun bookmark(p: PostItemModel) = requireLogin {
        runTask(write = true) {
            val id = changeBookmark(p.id, p.bookmarkId, p.bookmarkedByMe || p.bookmarkId != null)
            replacePost(p.copy(bookmarkedByMe = id != null, bookmarkId = id))
            dirty = true
            toast(if (id == null) "已取消收藏" else "已收藏 #${p.postNumber}")
        }
    }

    fun removeBookmark(entry: Entry) = requireLogin {
        val id = entry.bookmark ?: return@requireLogin
        runTask(write = true) {
            changeBookmark(entry.topic, id, true)
            page = page.copy(rows = page.rows.filterNot { it.key == entry.key })
            toast("已取消收藏")
        }
    }

    fun notifyLevel(level: Int) = requireLogin {
        val topic = detail ?: return@requireLogin
        runTask(write = true) {
            if (!Repo.setTopicNotificationLevel(topic.id, level)) throw WatchFailure(Repo.lastMutationErrorOr("设置未成功"))
            thread = thread?.copy(detail = topic.copy(notificationLevel = level))
            reader()
            toast("已更改主题通知")
        }
    }

    fun readNotices(id: Int? = null) = requireLogin {
        runTask(write = true) {
            val ok = if (id != null) Repo.markSingleNotificationRead(id) else Repo.markNotificationsRead()
            if (!ok) throw WatchFailure(Repo.lastMutationErrorOr("标记未成功"))
            page = page.copy(rows = page.rows.map { if (id == null || it.notice == id) it.copy(unread = false) else it })
            reader()
            toast("已标为已读")
        }
    }

    fun update(d: Draft) {
        draft = d
        drafts[d.key] = d
        error = null
    }

    private fun compose(d: Draft) {
        draft = drafts[d.key] ?: d
        push(Panel.COMPOSE)
    }

    fun newTopic() = requireLogin {
        compose(Draft(Writing.TOPIC, owner!!, category = board.category,
            categoryName = if (board.category == null) "" else board.label))
    }

    fun message(user: String = "") = requireLogin {
        val existing = drafts.values.firstOrNull { it.kind == Writing.MESSAGE }
        if (existing != null && user.isNotBlank() && user != existing.to) toast("已恢复私信草稿，请核对收件人")
        compose(Draft(Writing.MESSAGE, owner!!, to = user))
    }

    fun reply(p: PostItemModel? = null, quote: String? = null) = requireLogin {
        val t = detail ?: return@requireLogin
        if (t.closed || t.archived) { toast("话题已关闭或归档"); return@requireLogin }
        val prefix = if (p != null && !quote.isNullOrBlank())
            "[quote=\"${p.username}, post:${p.postNumber}, topic:${t.id}\"]\n$quote\n[/quote]\n\n" else ""
        compose(Draft(Writing.REPLY, owner!!, t.id, p?.postNumber, to = p?.username.orEmpty(), title = t.title,
            privateThread = t.archetype == "private_message", cost = t.replyCost, body = prefix))
    }

    fun edit(p: PostItemModel) = requireLogin {
        if (!p.canEdit || !(p.yours || p.username.equals(owner, true))) return@requireLogin
        val t = detail ?: return@requireLogin
        runTask {
            val source = Repo.fetchPostForEditing(p.id).raw?.takeIf { it.isNotBlank() }
                ?: throw WatchFailure("读不到原文，未进入编辑")
            compose(Draft(Writing.EDIT, owner!!, t.id, p.postNumber, p.id, title = t.title, body = source,
                privateThread = t.archetype == "private_message"))
        }
    }

    fun discard() {
        draft?.let { drafts.remove(it.key) }
        draft = null
        back()
        back()
    }

    fun preview(d: Draft) {
        val reason = d.invalid(owner, detail?.id)
        if (reason == null) push(Panel.PREVIEW) else { error = reason; toast(reason) }
    }

    fun send(d: Draft) {
        if (d != draft || panel != Panel.PREVIEW || busy) return
        d.invalid(owner, detail?.id)?.let { error = it; return }
        runTask(write = true) {
            val result = publish(d)
            currentCoroutineContext().ensureActive()
            drafts.remove(d.key)
            draft = null
            dirty = true
            reader()
            when (result) {
                Delivery.Pending -> toast("已提交审核，可在「我的」查看待审核内容")
                is Delivery.Posted -> {
                    toast(if (d.kind == Writing.EDIT) "已修改" else "已发送")
                    writing = false
                    open(result.where)
                }
            }
        }
    }

    fun link(url: String) {
        if (writing) return
        val destination = topicLink(url)
        if (destination != null) {
            if (target?.id == destination.id) goTo(destination.floor) else open(destination)
        } else {
            link = url
            push(Panel.LINK)
        }
    }
}
