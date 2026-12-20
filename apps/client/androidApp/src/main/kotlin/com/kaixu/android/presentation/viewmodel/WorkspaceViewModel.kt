package com.kaixu.android.presentation.viewmodel

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaixu.android.data.*
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.data.datasource.remote.*
import com.kaixu.domain.model.workspaces.WorkspaceKind
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal sealed interface Content {
    data class Login(val message: String? = null) : Content
    data object Loading : Content
    data object Offline : Content
    data class Devices(val items: List<Device>) : Content
    data class Schedule(val items: List<Slot>) : Content
    data object Failed : Content
    data class Directory(val page: ReadPage<ReadWorkspace>) : Content
    data class Details(val workspace: ReadWorkspace, val page: ReadPage<ReadTask>) : Content
    data class Task(val workspace: ReadWorkspace, val task: ReadTask) : Content
}

internal data class WorkspaceState(
    val content: Content = Content.Offline,
    val signedIn: Boolean = false,
    val nested: Boolean = false,
    val filter: DirectoryFilter = DirectoryFilter(),
    val search: String = "",
    val message: String? = null,
    val focus: Focus? = null,
    val user: String? = null,
    val displayName: String? = null,
    val draft: Action.Edit? = null,
    val laterPage: Boolean = false,
)

/** 返回路径只持有 ID。任何跳转、重连、前台恢复都重新授权，不回放页面。 */
private enum class Panel { DEVICES, SCHEDULE }
private data class Target(val root: String? = null, val course: String? = null, val task: String? = null, val panel: Panel? = null) {
    fun parent() = when {
        task != null -> copy(task = null)
        course != null -> copy(course = null)
        else -> Target()
    }
}

internal class WorkspaceViewModel(
    private val auth: SignIn,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val store: SessionStore = SessionStore(),
) : ViewModel() {
    private val current = MutableStateFlow(WorkspaceState())
    val state = current.asStateFlow()
    private var active = false
    private var session: OnlineSession?
        get() = store.current
        set(value) { store.current = value }
    private var focus: Focus? = null
    private var message: String? = null
    private var submitting = false
    private var draft: Action.Edit? = null
    private var expires = 0L
    private var timer: Job? = null
    private var request: Job? = null
    private var round = 0L
    private var target = Target()
    private val filters = mutableMapOf<String, DirectoryFilter>()
    private val searches = mutableMapOf<String, String>()
    private val filter get() = filters[session?.context?.accountId] ?: DirectoryFilter()

    private fun show(content: Content, later: Boolean = false) {
        val directory = content is Content.Directory
        val user = session?.context?.accountId
        current.value = WorkspaceState(
            content = content,
            signedIn = session != null,
            nested = target.root != null || target.panel != null,
            filter = if (directory) filter else DirectoryFilter(),
            search = if (directory) searches[user].orEmpty() else "",
            message = message,
            focus = focus.takeIf { active },
            user = user,
            displayName = session?.account?.displayName ?: session?.displayName,
            draft = draft?.takeIf { content is Content.Task && it.task.id == content.task.id },
            laterPage = later,
        )
    }

    private fun invalidate() {
        round++
        request?.cancel()
        request = null
    }

    fun availability(foregroundAndOnline: Boolean) {
        if (active == foregroundAndOnline) return
        active = foregroundAndOnline
        if (active) refresh() else {
            if (submitting) message = "提交结果待确认，请重新查看后再操作"
            submitting = false
            invalidate()
            show(Content.Offline)
        }
    }

    fun login(email: String, password: String) = authenticate(email, password, null)
    fun register(email: String, password: String, name: String) = authenticate(email, password, name)

    private fun authenticate(email: String, password: String, name: String?) {
        if (!active || session != null || current.value.content !is Content.Login) return
        invalidate()
        val generation = round
        val started = now()
        show(Content.Loading)
        request = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val next = if (name == null) auth.login(email, password, generation)
                    else auth.register(email, password, name, generation)
                if (generation != round || !isActive) return@launch
                session = next
                expires = if (next.account == null) started + next.lifetimeMs else Long.MAX_VALUE
                timer = viewModelScope.launch {
                    if (next.account != null) {
                        while (session === next) {
                            delay(next.account.ttl.coerceAtLeast(1000))
                            if (!active) continue
                            try {
                                next.account.renew()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                break
                            }
                        }
                    } else delay((expires - now()).coerceAtLeast(1))
                    if (session === next) signOut(expired = true)
                }
                refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (generation == round) show(Content.Login(
                    when ((failure as? SyncProblem)?.status) {
                        401 -> "邮箱或密码不正确，请重新登录"
                        409 -> "此邮箱已注册，请登录"
                        400, 422 -> "请检查邮箱、显示名称和密码格式"
                        429 -> "操作过于频繁，请稍后重试"
                        else -> "认证失败，请检查网络和服务后重试"
                    }
                ))
            }
        }
        request?.start()
    }

    fun signOut(expired: Boolean = false) {
        invalidate()
        timer?.cancel()
        timer = null
        val previous = session?.account
        session = null
        focus = null
        draft = null
        message = null
        submitting = false
        val logoutRound = round
        if (previous != null && !expired) viewModelScope.launch {
            try {
                previous.logout()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (round == logoutRound && session == null && current.value.content is Content.Login)
                    show(Content.Login("本机已退出，未能确认远端撤销"))
            }
        }
        target = Target()
        show(if (active) Content.Login("会话已过期，请重新登录".takeIf { expired }) else Content.Offline)
    }

    fun search(text: String) {
        val id = session?.context?.accountId ?: return
        if (current.value.content !is Content.Directory || text.length > 120) return
        searches[id] = text
        current.value = current.value.copy(search = text)
    }

    fun applyFilter(value: DirectoryFilter) {
        val id = session?.context?.accountId ?: return
        if (current.value.content !is Content.Directory) return
        filters[id] = value.copy(query = value.query.trim())
        refresh()
    }

    fun openWorkspace(id: String) {
        val directory = current.value.content as? Content.Directory ?: return
        if (directory.page.items.any { it.space.id == id }) read(Target(id))
    }

    fun openCourse() {
        val details = current.value.content as? Content.Details ?: return
        val course = details.workspace.space.linkedCourseId ?: return
        read(target.copy(course = course))
    }

    fun openTask(id: String) {
        val details = current.value.content as? Content.Details ?: return
        if (details.page.items.any { it.id == id }) read(target.copy(task = id))
    }

    fun next() {
        val cursor = when (val content = current.value.content) {
            is Content.Directory -> content.page.next
            is Content.Details -> content.page.next
            else -> null
        }
        if (cursor != null) read(target, cursor)
    }

    fun back() {
        if (submitting) return
        message = null
        draft = null
        if (active) read(target.parent()) else {
            target = target.parent()
            show(Content.Offline)
        }
    }
    fun refresh() {
        if (!submitting) read(target)
    }

    fun perform(action: Action) {
        val owner = session ?: return
        val api = owner.account ?: return
        if (!active || submitting || current.value.content == Content.Loading) return
        if (action is Action.Start && focus?.status in setOf("ACTIVE", "PAUSED")) return
        invalidate()
        val ticket = round
        submitting = true
        if (action is Action.Edit) draft = action
        message = null
        show(Content.Loading)
        request = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val id = api.submit(action)
                if (ticket != round || owner !== session || !isActive) return@launch
                when (action) {
                    is Action.Edit -> draft = null
                    is Action.NewProject -> target = Target(requireNotNull(id))
                    is Action.Create -> target = target.copy(task = requireNotNull(id))
                    is Action.Join -> target = Target(requireNotNull(id))
                    is Action.Leave -> target = Target()
                    is Action.Paste -> message = "已保存至候选列表"
                    is Action.Start -> focus = api.focus(requireNotNull(id))
                    is Action.ChangeFocus -> focus = api.focus(action.focus.id)
                    is Action.Revoke -> if (action.device.current) return@launch signOut(expired = true)
                    Action.Devices -> target = Target(panel = Panel.DEVICES)
                    Action.Schedule -> target = Target(panel = Panel.SCHEDULE)
                    else -> Unit
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (ticket != round || owner !== session || !isActive) return@launch
                message = when ((failure as? SyncProblem)?.status) {
                    401 -> return@launch signOut(expired = true)
                    403, 404 -> {
                        draft = null
                        target = Target()
                        "记录已不可访问，请检查权限"
                    }
                    409 -> "存在版本或状态冲突，请核对最新记录后再提交"
                    400, 422 -> "输入不符合要求，请检查后再提交"
                    429 -> "操作过于频繁，请稍后再试"
                    else -> "提交结果待确认，请重新查看后再操作"
                }
            }
            if (ticket == round && owner === session && isActive) {
                submitting = false
                read(target)
            }
        }
        request?.start()
    }

    fun poll() {
        if (!active || submitting || request?.isActive == true || session == null ||
            current.value.laterPage || current.value.content == Content.Failed) return
        read(target, background = true)
    }

    private fun read(destination: Target, cursor: String? = null, background: Boolean = false) {
        if (!active) return
        val owner = session ?: return show(Content.Login())
        if (now() >= expires) return signOut(expired = true)
        invalidate()
        val ticket = round
        target = destination
        if (!background) show(Content.Loading)
        request = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = when (destination.panel) {
                    Panel.DEVICES -> Content.Devices(requireNotNull(owner.account).devices())
                    Panel.SCHEDULE -> Content.Schedule(requireNotNull(owner.account).schedule())
                    null -> owner.reads.load(destination, cursor)
                }
                if (ticket != round || owner !== session || !isActive) return@launch
                if (now() >= expires) return@launch signOut(expired = true)
                val previous = current.value.content
                if (background && result is Content.Task && previous is Content.Task &&
                    result.task.version != previous.task.version) {
                    message = "任务已在其他设备修改，请刷新核对后再提交"
                    show(previous.copy(workspace = result.workspace))
                    return@launch
                }
                // 关联在进入课程或其子页时已改变，只保留项目本次返回的投影。
                if (destination.course != null && result is Content.Details &&
                    result.workspace.space.id == destination.root) {
                    target = Target(destination.root)
                    show(result)
                } else show(result, cursor != null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (ticket != round || owner !== session || !isActive) return@launch
                when ((failure as? SyncProblem)?.status) {
                    401 -> signOut(expired = true)
                    403, 404 -> {
                        draft = null
                        // 四个 GET 均不能证明范围撤权。丢弃返回路径和游标，首页失败不循环。
                        if (destination.root != null || cursor != null) read(Target())
                        else show(Content.Failed)
                    }
                    else -> show(Content.Failed)
                }
            }
        }
        request?.start()
    }

    private suspend fun WorkspaceReads.load(path: Target, cursor: String?): Content {
        val root = path.root ?: return Content.Directory(directory(filter, cursor))
        val parent = workspace(root)
        currentCoroutineContext().ensureActive()
        val space = when {
            path.course == null -> parent
            parent.space.linkedCourseId != path.course -> return Content.Details(parent, tasks(root, null))
            else -> workspace(path.course).also { require(it.space.kind == WorkspaceKind.COURSE) }
        }
        currentCoroutineContext().ensureActive()
        val id = space.space.id
        return if (path.task == null) Content.Details(space, tasks(id, cursor))
        else Content.Task(space, task(id, path.task))
    }
}
