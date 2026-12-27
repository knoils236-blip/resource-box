package com.knoils.resourcebox

import android.content.Context
import androidx.compose.animation.*
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import kotlin.random.Random

// 详情页的评论区、「我的」里的私信

/** 评论区展开、收起用多久 */
private const val UNROLL = 420
private const val TEXT_MAX = 500
private val REASONS = listOf("违规内容", "骚扰辱骂", "广告刷屏", "其他")

/** 别人看得到的资料。tint 是没有头像时用第几种颜色 */
class Person(val uid: String, val name: String, val avatar: String, val tint: Int)
private fun JSONObject.person() = getJSONObject("user").let { Person(it.str("uid"), it.str("name"), it.str("avatar"), it.optInt("tint")) }

data class Comment(val id: String, val user: Person, val to: String, val text: String, val time: String, val mine: Boolean, val replies: List<Comment>)
private fun JSONObject.toComment(): Comment = Comment(str("_id"), person(), str("to"), str("content"), str("createTime"), optBoolean("mine"), optJSONArray("replies").objects().map { it.toComment() })

object Social {
    /** 没读的私信、没看过的回复 */
    var letters by mutableIntStateOf(0)
    var replies by mutableIntStateOf(0)
    val unread get() = letters + replies
    /** 点开聊天时先用已经知道的名字和头像，不用等加载 */
    val known = HashMap<String, Person>()

    suspend fun call(action: String, vararg args: Pair<String, Any?>): JSONObject = Api.data("social", "action" to action, *args)
    fun count(data: JSONObject) = data.optJSONObject("unread")?.let { letters = it.optInt("letters"); replies = it.optInt("replies") }

    suspend fun comment(context: Context, resource: String, over: String?, text: String): Comment {
        appear(context)
        return call("comment", "id" to resource, "parent" to over, "content" to text).toComment()
    }
}

fun NavHostController.chat(p: Person) { Social.known[p.uid] = p; navigate("chat/${p.uid}") { launchSingleTop = true } }

/** 页面停在前台时每隔一会儿做一次 */
@Composable
fun Every(ms: Long, block: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { block(); delay(ms) } } }
}

// ---------- 评论区 ----------

class CommentsVM(private val id: String) : ViewModel() {
    var open by mutableStateOf(false)
    val paged = Paged(viewModelScope) { page -> Social.call("list", "id" to id, "page" to page).let { d -> PageData(d.optJSONArray("list").objects().map { it.toComment() }, d.optBoolean("hasMore"), d.optInt("total")) } }
    /** 正在碎掉的 */
    val going = mutableStateSetOf<String>()
    /** 回复全部展开了的一级评论 */
    val unrolled = mutableStateSetOf<String>()

    init { paged.reset() }

    fun added(c: Comment, over: Comment?) {
        val root = over?.let { o -> paged.items.find { r -> r.id == o.id || r.replies.any { it.id == o.id } } }
        if (root == null) paged.items = listOf(c) + paged.items
        else { unrolled += root.id; paged.items = paged.items.map { if (it.id == root.id) it.copy(replies = it.replies + c) else it } }
        paged.total += 1
    }

    fun remove(c: Comment) {
        Ui.dialog = DialogSpec("删除评论", if (c.replies.isEmpty()) "删掉以后不能恢复。" else "下面的 ${c.replies.size} 条回复会一起删掉，不能恢复。", "删除", danger = true) {
            viewModelScope.launch {
                attempt({ Ui.toast(it.message!!) }) {
                    Social.call("remove", "id" to c.id)
                    going += c.id
                    delay(ASH_ROW + ASH_FOLD + 100L)
                    paged.items = paged.items.filter { it.id != c.id }.map { r -> if (r.replies.any { it.id == c.id }) r.copy(replies = r.replies.filter { it.id != c.id }) else r }
                    paged.total = (paged.total - 1 - c.replies.size).coerceAtLeast(0)
                    going -= c.id
                }
            }
        }
    }

    fun report(c: Comment, reason: String) = viewModelScope.launch { attempt({ Ui.toast(it.message!!) }) { Social.call("report", "id" to c.id, "reason" to reason); Ui.toast("举报已提交，我们会尽快处理") } }
}

/** 默认收着，只露出标题和条数；点开后同一块玻璃往下长 */
@Composable
fun Talk(id: String, margin: Dp) {
    val vm: CommentsVM = viewModel(key = "talk_$id") { CommentsVM(id) }
    val scheme = MaterialTheme.colorScheme
    val turn by animateFloatAsState(if (vm.open) 180f else 0f, tween(UNROLL, easing = Glide), label = "turn")
    var writing by remember { mutableStateOf<Writing?>(null) }
    var reporting by remember { mutableStateOf<Comment?>(null) }
    Column(Modifier.padding(top = 32.dp).padding(horizontal = margin).fillMaxWidth().prism(28.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = if (vm.open) "收起" else "展开", role = Role.Button) { vm.open = !vm.open }
                .semantics { stateDescription = if (vm.open) "已展开" else "已收起" }.heightIn(min = 60.dp).padding(start = 20.dp, end = 16.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Forum, null, Modifier.size(22.dp), scheme.onSurfaceVariant)
            Text("评论区", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            AnimatedContent(if (vm.paged.loading || vm.paged.error) "" else if (vm.paged.total == 0) "还没有评论" else "${vm.paged.total} 条", transitionSpec = { fadeIn(tween(240, 80)) togetherWith fadeOut(tween(120)) }, label = "count") { Hint(it) }
            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.rotate(turn), scheme.onSurfaceVariant)
        }
        AnimatedVisibility(
            vm.open, enter = expandVertically(tween<IntSize>(UNROLL, easing = Glide), Alignment.Top) + fadeIn(tween(UNROLL - 140, 140)),
            exit = shrinkVertically(tween<IntSize>(UNROLL - 60, easing = Glide), Alignment.Top) + fadeOut(tween(200))
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                Box(
                    Modifier.fillMaxWidth().padding(bottom = 4.dp).glass(24.dp).clickable(role = Role.Button) { writing = Writing(id, null) }.height(48.dp).padding(horizontal = 18.dp), Alignment.CenterStart
                ) { Text("说点什么", style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant) }
                val stage = when { vm.paged.loading -> 0; vm.paged.error -> 1; vm.paged.items.isEmpty() -> 2; else -> 3 }
                AnimatedContent(
                    stage, transitionSpec = { fadeIn(tween(260, 100)) togetherWith fadeOut(tween(140)) using SizeTransform(clip = false) { _, _ -> tween(UNROLL, easing = Glide) } }, label = "stage"
                ) {
                    when (it) {
                        0 -> Box(Modifier.fillMaxWidth().height(96.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), scheme.onSurfaceVariant, 2.5.dp) }
                        1 -> Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) { Hint("评论没加载出来"); SmallButton("重试", { vm.paged.reset() }, tonal = true) }
                        2 -> Hint("还没有人评论，来说第一句。", Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 20.dp))
                        else -> Thread(vm, { c -> writing = Writing(id, c) }) { reporting = it }
                    }
                }
            }
        }
    }
    writing?.let { w -> WriteSheet(w, { writing = null }) { vm.added(it, w.over) } }
    reporting?.let { c -> ActionSheet("举报这条评论", REASONS, { reporting = null }) { vm.report(c, REASONS[it]) } }
}

@Composable
private fun Thread(vm: CommentsVM, onReply: (Comment) -> Unit, onReport: (Comment) -> Unit) = Column {
    // 列表第一次出现时整体淡入，之后新来的才一条条长出来
    val old = remember { booleanArrayOf(false) }
    SideEffect { old[0] = true }
    val item: @Composable (Comment, Dp) -> Unit = { c, size -> CommentRow(c, size, { onReply(c) }, { onReport(c) }) { vm.remove(c) } }
    vm.paged.items.distinctBy { it.id }.forEach { c ->
        key(c.id) {
            Living(old[0], c.id in vm.going) {
                Column {
                    item(c, 44.dp)
                    val rest = c.replies.size - 2
                    val all = rest <= 1 || c.id in vm.unrolled
                    Column(Modifier.padding(start = 40.dp)) {
                        val seen = remember { booleanArrayOf(false) }
                        SideEffect { seen[0] = true }
                        (if (all) c.replies else c.replies.take(2)).forEach { r -> key(r.id) { Living(seen[0], r.id in vm.going) { item(r, 32.dp) } } }
                        AnimatedVisibility(!all) { TextBtn("展开其余 $rest 条回复", { vm.unrolled += c.id }, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
    }
    AnimatedVisibility(vm.paged.hasMore, Modifier.align(Alignment.CenterHorizontally)) {
        TextBtn(if (vm.paged.loadingMore) "正在加载…" else "更多评论", vm.paged::next, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 新来的往下长出来，删掉的湮灭后收拢 */
@Composable
private fun Living(grow: Boolean, leaving: Boolean, content: @Composable () -> Unit) {
    val state = remember { MutableTransitionState(!grow) }
    state.targetState = !leaving
    AnimatedVisibility(
        state, enter = expandVertically(tween<IntSize>(UNROLL, easing = Glide), Alignment.Top) + fadeIn(tween(UNROLL - 140, 140)),
        exit = shrinkVertically(tween<IntSize>(ASH_FOLD, ASH_ROW, Glide), Alignment.Top, clip = false)
    ) {
        val crumble by transition.animateFloat({ tween(ASH_ROW, easing = LinearEasing) }, "crumble") { if (it == EnterExitState.PostExit && leaving) 1f else 0f }
        Box(if (leaving) Modifier.ash(36.dp) { crumble } else Modifier) { content() }
    }
}

/** 圆头像，下面是昵称 */
@Composable
private fun Who(p: Person, size: Dp, onClick: (() -> Unit)?) = Column(
    Modifier.width(size + 16.dp).clip(MaterialTheme.shapes.small).then(if (onClick == null) Modifier else Modifier.clickable(onClickLabel = "给${p.name}发私信", role = Role.Button, onClick = onClick)).padding(vertical = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally
) {
    Face(p, size)
    Text(p.name, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Word(text: String, onClick: () -> Unit) = Text(
    text, Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Remark(p: Person, size: Dp, text: String, to: String, time: String, mine: Boolean, above: @Composable () -> Unit = {}, words: @Composable () -> Unit) {
    val nav = LocalNav.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
        Who(p, size, if (mine) null else ({ nav.chat(p) }))
        Column(Modifier.weight(1f).padding(top = 4.dp)) {
            above()
            SelectionContainer {
                Text(buildAnnotatedString {
                    if (to.isNotEmpty()) withStyle(SpanStyle(MaterialTheme.colorScheme.onSurfaceVariant)) { append("回复 $to：") }
                    append(text)
                }, style = MaterialTheme.typography.bodyLarge)
            }
            FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                Text(clock(time), Modifier.padding(end = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                words()
            }
        }
    }
}

@Composable
private fun CommentRow(c: Comment, size: Dp, onReply: () -> Unit, onReport: () -> Unit, onRemove: () -> Unit) {
    val nav = LocalNav.current
    Remark(c.user, size, c.text, c.to, c.time, c.mine) {
        Word("回复", onReply)
        if (!c.mine) { Word("私信") { nav.chat(c.user) }; Word("举报", onReport) }
        if (c.mine) Word("删除", onRemove)
    }
}

/** 要写的评论：over 为空是直接评论资源，否则是回复它 */
private class Writing(val resource: String, val over: Comment?)

@Composable
private fun WriteSheet(w: Writing, onClose: () -> Unit, onSent: (Comment) -> Unit) = Sheet(if (w.over == null) "发表评论" else "回复 ${w.over.user.name}", onClose) {
    val context = LocalContext.current.applicationContext
    val close = LocalClose.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var text by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(220); focus.requestFocus() }   // 等弹层升起来再出键盘
    if (w.over != null) Text(w.over.text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Field("评论", text, { text = it }, Modifier.padding(top = 12.dp).focusRequester(focus), TEXT_MAX, "友善一点", lines = 4, counter = true)
    Hint("大家会看到你的头像和昵称，可以在「我的」-「编辑」里改。", Modifier.padding(top = 4.dp))
    MainButton(if (sending) "正在发表…" else "发表", {
        sending = true
        scope.launch {
            attempt({ Ui.toast(it.message!!) }) { val c = Social.comment(context, w.resource, w.over?.id, text); close(); onSent(c) }
            sending = false
        }
    }, Modifier.fillMaxWidth().padding(top = 12.dp), enabled = text.isNotBlank() && !sending)
}

// ---------- 私信列表 ----------

private class Chat(val user: Person, val text: String, val time: String, val unread: Int)
private class Reply(val comment: Comment, val fresh: Boolean, val resource: String, val title: String)

private class InboxVM : ViewModel() {
    var chats by mutableStateOf<List<Chat>>(emptyList()); private set
    var replies by mutableStateOf<List<Reply>>(emptyList()); private set
    var stage by mutableIntStateOf(0); private set   // 0 加载中，1 出错，2 好了
    var tab by mutableStateOf("letters")

    suspend fun load() {
        attempt({ if (stage != 2) stage = 1 }) {
            val d = Social.call("inbox")
            chats = d.optJSONArray("chats").objects().map { Chat(it.person(), it.str("content"), it.str("createTime"), it.optInt("unread")) }
            replies = d.optJSONArray("replies").objects().map { Reply(it.toComment(), it.optBoolean("fresh"), it.str("resourceId"), it.str("resourceTitle")) }
            Social.count(d)
            stage = 2
        }
    }
    fun retry() { stage = 0; viewModelScope.launch { load() } }
    suspend fun seen() { attempt { Social.call("seen"); Social.replies = 0 } }
}

@Composable
fun InboxScreen() {
    val vm: InboxVM = viewModel { InboxVM() }
    val nav = LocalNav.current
    var writing by remember { mutableStateOf<Writing?>(null) }
    Every(8000) { vm.load() }
    LaunchedEffect(vm.tab, Social.replies) { if (vm.tab == "replies" && Social.replies > 0) { delay(1500); vm.seen() } }
    val name = { label: String, n: Int -> if (n > 0) "$label $n" else label }
    Page("私信") {
        Segments(listOf("letters" to name("私信", Social.letters), "replies" to name("回复我的", Social.replies)), vm.tab, { vm.tab = it }, Modifier.padding(horizontal = LocalWide.current.margin, vertical = 8.dp).fillMaxWidth(), fill = true)
        AnimatedContent(
            vm.tab to vm.stage, Modifier.weight(1f).fillMaxWidth(), {
                val way = if (targetState.first == initialState.first) 0 else if (targetState.first == "replies") 1 else -1
                ContentTransform(fadeIn(tween(260, 80)) + slideInHorizontally(tween(UNROLL, easing = Glide)) { it / 6 * way }, fadeOut(tween(140)) + slideOutHorizontally(tween(UNROLL, easing = Glide)) { -it / 6 * way }, sizeTransform = null)
            }, label = "tab"
        ) { (tab, stage) ->
            LazyColumn(Modifier.fillMaxSize(), contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
                when {
                    stage == 0 -> item { Skeleton() }
                    stage == 1 -> item { EmptyState(Empty.Error) { vm.retry() } }
                    tab == "letters" -> if (vm.chats.isEmpty()) item(key = "none") { EmptyState(text = "还没有私信", tip = "在资源的评论区点别人的头像，就能给他发私信") }
                    else items(vm.chats, { it.user.uid }) { ChatRow(it, glide()) { nav.chat(it.user) } }
                    vm.replies.isEmpty() -> item(key = "none") { EmptyState(text = "还没有人回复你", tip = "别人回复你的评论后，会出现在这里") }
                    else -> items(vm.replies, { it.comment.id }) { r ->
                        Box(glide().fillMaxWidth().padding(horizontal = LocalWide.current.margin, vertical = 4.dp).prism().padding(horizontal = 12.dp, vertical = 6.dp)) {
                            Remark(r.comment.user, 44.dp, r.comment.text, "", r.comment.time, false, {
                                Text(r.title, Modifier.padding(bottom = 2.dp).dot(r.fresh, start = true), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }) {
                                if (r.resource.isNotEmpty()) { Word("回复") { writing = Writing(r.resource, r.comment) }; Word("看资源") { nav.detail(r.resource) } }
                                Word("私信") { nav.chat(r.comment.user) }
                            }
                        }
                    }
                }
            }
        }
    }
    writing?.let { WriteSheet(it, { writing = null }) { Ui.toast("回复已发出") } }
}

@Composable
private fun ChatRow(chat: Chat, modifier: Modifier, onClick: () -> Unit) = Row(
    modifier.fillMaxWidth().padding(horizontal = LocalWide.current.margin, vertical = 4.dp).tapCard(onClick = onClick).heightIn(min = 76.dp).padding(horizontal = 14.dp, vertical = 10.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically
) {
    Face(chat.user, 52.dp)
    Column(Modifier.weight(1f)) {
        Text(chat.user.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(chat.text.replace('\n', ' '), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(clock(chat.time), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Count(chat.unread)
    }
}

/** 右上角（或开头）的未读小红点，冒出来和收回去都有过渡 */
@Composable
fun Modifier.dot(on: Boolean, start: Boolean = false): Modifier {
    val s by animateFloatAsState(if (on) 1f else 0f, spring(0.6f, 420f), label = "dot")
    val color = MaterialTheme.colorScheme.error
    val base = if (start) padding(start = 12.dp * s.coerceIn(0f, 1f)) else this
    return base.drawWithContent { drawContent(); if (s > 0f) drawCircle(color, 3.5.dp.toPx() * s, if (start) Offset(-8.dp.toPx(), size.height / 2) else Offset(size.width, 2.dp.toPx())) }
}

/** 未读数。冒出来、收回去都有弹性 */
@Composable
fun Count(n: Int, modifier: Modifier = Modifier) {
    val last = remember { intArrayOf(0) }
    if (n > 0) last[0] = n   // 收回去的途中还显示原来的数
    AnimatedVisibility(n > 0, modifier, scaleIn(settle()) + fadeIn(tween(160)), scaleOut(tween(200, easing = Glide)) + fadeOut(tween(160))) {
        Badge(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError) { Text(if (last[0] > 99) "99+" else "${last[0]}") }
    }
}

// ---------- 聊天 ----------

private data class Letter(val id: String, val text: String, val time: String, val mine: Boolean, val sending: Boolean = false)

private class ChatVM(private val uid: String) : ViewModel() {
    var peer by mutableStateOf(Social.known[uid]); private set
    /** 新的在前。发出去还没被服务器列出来的放在 outbox，轮询结果晚到也不会让它闪一下 */
    var letters by mutableStateOf<List<Letter>>(emptyList()); private set
    private var outbox = emptyList<Letter>()
    private var saved = emptyList<Letter>()
    var stage by mutableIntStateOf(0); private set
    var blocked by mutableStateOf(false); private set
    var gone by mutableStateOf(false); private set
    var text by mutableStateOf("")
    val list = LazyListState()
    private var limit = 50
    private var more = false

    suspend fun load() {
        attempt({ if (it is BizError && it.code == 404) gone = true; if (stage != 2) stage = 1 }) {
            val d = Social.call("chat", "uid" to uid, "limit" to limit)
            peer = d.person().also { Social.known[uid] = it }
            blocked = d.optBoolean("blocked")
            more = d.optBoolean("hasMore")
            saved = d.optJSONArray("list").objects().map { Letter(it.str("_id"), it.str("content"), it.str("createTime"), it.optBoolean("mine")) }.reversed()
            outbox = outbox.filter { o -> saved.none { it.id == o.id } }
            show()
            stage = 2
        }
    }
    private fun show(follow: Boolean = list.firstVisibleItemIndex == 0) {
        val next = outbox + saved
        if (next == letters) return
        // 停在底部时跟着新消息走；在往上翻旧消息就不打扰
        if (follow) list.requestScrollToItem(0)
        letters = next
    }

    fun older() { if (more) { more = false; limit += 50; viewModelScope.launch { load() } } }
    fun retry() { stage = 0; viewModelScope.launch { load() } }

    fun send(context: Context) {
        val words = text.trim().ifEmpty { return }
        val letter = Letter(List(24) { "0123456789abcdef"[Random.nextInt(16)] }.joinToString(""), words, Instant.now().toString(), true, true)
        text = ""
        outbox = listOf(letter) + outbox
        show(true)
        viewModelScope.launch {
            attempt({ e ->
                outbox = outbox.filter { it.id != letter.id }
                show()
                if (text.isEmpty()) text = words
                Ui.toast(e.message!!)
            }) {
                appear(context)
                Social.call("send", "uid" to uid, "id" to letter.id, "content" to words)
                outbox = outbox.map { if (it.id == letter.id) it.copy(sending = false) else it }
                show()
            }
        }
    }

    fun block(on: Boolean) = viewModelScope.launch { attempt({ Ui.toast(it.message!!) }) { Social.call("block", "uid" to uid, "on" to on); blocked = on } }
}

@Composable
fun ChatScreen(uid: String) {
    val vm: ChatVM = viewModel { ChatVM(uid) }
    val name = vm.peer?.name ?: "私信"
    Every(4000) { vm.load() }
    val top by remember { derivedStateOf { (vm.list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= vm.letters.size - 5 } }
    LaunchedEffect(top, vm.letters.size) { if (top) vm.older() }
    Page(name, actions = {
        AnimatedVisibility(vm.stage == 2 && !vm.blocked && !vm.gone, enter = fadeIn(), exit = fadeOut()) {
            TextBtn("屏蔽", { Ui.dialog = DialogSpec("屏蔽$name", "以后收不到对方的私信，你也不能给对方发。随时可以解除。", "屏蔽", danger = true) { vm.block(true) } }, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }, bottom = {
        AnimatedContent(if (vm.gone) 2 else if (vm.blocked) 1 else 0, transitionSpec = { fadeIn(tween(240, 100)) togetherWith fadeOut(tween(140)) }, contentAlignment = Alignment.Center, label = "foot") {
            when (it) {
                0 -> Composer(vm)
                1 -> Row(Modifier.fillMaxWidth().height(56.dp), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { Hint("你已屏蔽对方"); SmallButton("解除屏蔽", { vm.block(false) }, tonal = true) }
                else -> Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) { Hint("这个账号已经注销了") }
            }
        }
    }) {
        AnimatedContent(if (vm.letters.isNotEmpty()) 3 else vm.stage, Modifier.weight(1f).fillMaxWidth(), { ContentTransform(fadeIn(tween(260, 60)), fadeOut(tween(140)), sizeTransform = null) }, label = "stage") { stage ->
            when (stage) {
                0 -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), MaterialTheme.colorScheme.onSurfaceVariant, 2.5.dp) }
                1 -> Box(Modifier.fillMaxSize(), Alignment.Center) { if (!vm.gone) EmptyState(Empty.Error) { vm.retry() } }
                2 -> Box(Modifier.fillMaxSize(), Alignment.Center) { EmptyState(text = "打个招呼吧", tip = "对方回复之前，最多能发 3 条") }
                else -> LazyColumn(Modifier.fillMaxSize(), vm.list, PaddingValues(horizontal = LocalWide.current.margin, vertical = 12.dp), reverseLayout = true) {
                    items(vm.letters.size, { vm.letters[it].id }) { i ->
                        val m = vm.letters[i]
                        val before = vm.letters.getOrNull(i + 1)
                        Column(glide().fillMaxWidth()) {
                            if (before == null || far(before.time, m.time)) Text(clock(m.time), Modifier.fillMaxWidth().padding(vertical = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                            Bubble(m, vm.peer)
                        }
                    }
                }
            }
        }
    }
}

/** 隔了 5 分钟以上才再写一次时间 */
private fun far(a: String, b: String) = Duration.between(Instant.parse(a), Instant.parse(b)).toMinutes() >= 5

@Composable
private fun Bubble(m: Letter, peer: Person?) {
    val scheme = MaterialTheme.colorScheme
    val solid by animateFloatAsState(if (m.sending) 0.6f else 1f, tween(240), label = "sent")
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), if (m.mine) Arrangement.End else Arrangement.spacedBy(8.dp), Alignment.Bottom) {
        if (!m.mine && peer != null) Face(peer, 36.dp)
        Box(Modifier.widthIn(max = 280.dp).graphicsLayer { alpha = solid }.glass(20.dp, if (m.mine) scheme.primary.copy(alpha = 0.92f) else LocalExtra.current.thumb).padding(horizontal = 14.dp, vertical = 9.dp)) {
            SelectionContainer { Text(m.text, style = MaterialTheme.typography.bodyLarge, color = if (m.mine) scheme.onPrimary else scheme.onSurface) }
        }
    }
}

@Composable
private fun Composer(vm: ChatVM) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current.applicationContext
    val ready = vm.text.isNotBlank()
    val on by animateFloatAsState(if (ready) 1f else 0.4f, tween(200), label = "ready")
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
        BasicTextField(
            vm.text, { vm.text = it.take(TEXT_MAX) }, Modifier.weight(1f).semantics { contentDescription = "写私信" },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface), maxLines = 5, cursorBrush = SolidColor(scheme.onSurface)
        ) { inner ->
            Box(Modifier.glass(24.dp).heightIn(min = 48.dp).padding(horizontal = 18.dp, vertical = 12.dp), Alignment.CenterStart) {
                if (vm.text.isEmpty()) Text("写私信", style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
                inner()
            }
        }
        IconButton({ vm.send(context) }, Modifier.size(48.dp).graphicsLayer { alpha = on }.glass(24.dp, scheme.primary.copy(alpha = 0.92f)), ready) { Icon(Icons.AutoMirrored.Rounded.Send, "发送", Modifier.size(20.dp), scheme.onPrimary) }
    }
}
