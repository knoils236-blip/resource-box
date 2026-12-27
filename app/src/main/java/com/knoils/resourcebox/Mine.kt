package com.knoils.resourcebox

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MineVM : ViewModel() {
    var favs by mutableStateOf(Store.saved(Store.FAV)); private set
    var history by mutableStateOf<List<Saved>>(emptyList()); private set
    /** 收藏至少取过一次，之前不能当成空的 */
    var loaded by mutableStateOf(false); private set
    var name by mutableStateOf(nickname()); private set
    var photo by mutableStateOf<ImageBitmap?>(null); private set
    /** 刚清空的内容（是不是收藏、有哪些），数据已经删了，留着给湮灭动画用，放完置空 */
    var ashes by mutableStateOf<Pair<Boolean, List<Saved>>?>(null)
    /** 正在碎掉的那几条收藏，碎完才从 favs 里拿走 */
    val going = mutableStateSetOf<String>()
    val kept get() = favs.count { it.id !in going }
    private var job: Job? = null
    /** 连点版本号的进度。写在那一行里，不弹提示：提示条会盖住版本号，挡住后面的点击 */

    fun refresh() {
        history = Store.saved(Store.HISTORY)
        name = nickname()
        job?.cancel()
        job = viewModelScope.launch {
            attempt({ if (favs.isEmpty()) favs = Store.saved(Store.FAV) }) {
                var cloud = cloudFavs()
                // 断网时存在本机的收藏，补传到云端
                val pending = Store.saved(Store.FAV).filter { l -> cloud.none { it.id == l.id } }
                pending.forEach { toggle(it.id) }
                Store.setSaved(Store.FAV, emptyList())
                if (pending.isNotEmpty()) cloud = cloudFavs()
                favs = cloud
            }
            loaded = true
            attempt { Api.resolve((favs + history).map { it.cover }) }
        }
    }

    /** 没起昵称时用邮箱 @ 前面的部分 */
    private fun nickname() = Store["name_${Account.email}"] ?: Account.email.substringBefore('@')
    fun rename(text: String) {
        Store["name_${Account.email}"] = text.trim().ifEmpty { null }
        name = nickname()
        viewModelScope.launch { attempt({ Ui.toast("昵称没同步上去，联网后再保存一次") }) { publishName() } }
    }
    suspend fun loadProfile(context: Context) { if (photo == null) photo = loadPhoto(context) }
    fun setPhoto(context: Context, uri: Uri?) = viewModelScope.launch {
        try { photo = savePhoto(context, uri) } catch (e: IOException) { Ui.toast("这张图片打不开，换一张试试"); return@launch }
        attempt({ Ui.toast("头像没同步上去，联网后再换一次") }) { publishPhoto(context) }
    }

    /** 接口每页最多 20 条，翻完为止 */
    private suspend fun cloudFavs(): List<Saved> {
        val all = mutableListOf<Saved>()
        var page = 1
        do {
            val data = Api.data("favorite", "action" to "list", "page" to page++, "pageSize" to 20)
            all += data.optJSONArray("list").objects().map { Saved(it.str("_id"), it.str("title"), it.str("cover")) }
        } while (data.optBoolean("hasMore"))
        return all
    }

    private suspend fun toggle(id: String) = Api.data("favorite", "action" to "toggle", "id" to id)

    fun unfav(item: Saved) {
        if (item.id in going) return
        val before = favs
        val last = kept == 1
        // 最后一条连卡片一起碎，否则会剩一块空玻璃
        if (last) { ashes = true to favs; favs = emptyList() } else going += item.id
        val leave = viewModelScope.launch { delay(ASH_ROW + ASH_FOLD + 100L); favs = favs - item; going -= item.id }
        val gather = { leave.cancel(); going -= item.id; if (last) ashes = null }
        viewModelScope.launch {
            attempt({ gather(); favs = before; Ui.toast(it.message!!) }) {
                toggle(item.id)
                Ui.toast("已取消收藏", "撤销") {
                    gather()
                    viewModelScope.launch { attempt({ favs = favs - item; Ui.toast(it.message!!) }) { toggle(item.id); refresh() } }
                }
            }
        }
    }

    fun clear(fav: Boolean) {
        val label = if (fav) "收藏" else "历史记录"
        Ui.dialog = DialogSpec("清空$label", "全部${label}都会删掉，不能恢复。", "清空") {
            if (!fav) { Store[Store.HISTORY] = null; ashes = false to history; history = emptyList(); Ui.toast("已清空") }
            else Ui.submit(viewModelScope, "正在清空", { Ui.toast("没有清完，请重试"); refresh() }) {
                favs.filter { it.id !in going }.forEach { toggle(it.id) }
                ashes = true to favs
                favs = emptyList()
                Ui.toast("已清空")
            }
        }
    }
}

@Composable
fun MineScreen() {
    val vm: MineVM = viewModel { MineVM() }
    val nav = LocalNav.current
    val context = LocalContext.current
    val wide = LocalWide.current
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val pull = remember { Pull(scope, scroll) { haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) } }
    var editing by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { vm.refresh(); onPauseOrDispose {} }
    LaunchedEffect(Unit) { vm.loadProfile(context) }
    pull.away = with(density) { FOLD_AWAY.roundToPx() }
    BackHandler(pull.open) { pull.go(false) }
    val top = statusBar()

    BoxWithConstraints(Modifier.fillMaxSize().nestedScroll(pull.link)) {
        val tall = maxHeight
        val cover = coverHeight(maxWidth, tall)
        pull.range = with(density) { (cover + COVER_FOOT - headHeight(top)).toPx() }
        Column(
            Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                drawContent()
                // 列表滚到名字那一栏就淡出
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), (top + 48.dp).toPx(), (top + 72.dp).toPx()), blendMode = BlendMode.DstIn)
            }.verticalScroll(scroll).offset { IntOffset(0, (minOf(scroll.value, pull.away) * (1f - FOLD_RISE / FOLD_AWAY)).roundToInt()) }, horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.fillMaxWidth().layout { m, limits ->
                    val h = headHeight(top).roundToPx() + (pull.range * pull.e).roundToInt()
                    val p = m.measure(limits.copy(minHeight = h, maxHeight = h))
                    layout(p.width, h) { p.place(0, 0) }
                }, Alignment.TopCenter
            ) {
                Box((if (pull.open) Modifier.matchParentSize() else Modifier.padding(top = top + 8.dp).size(96.dp)).clip(if (pull.open) RectangleShape else CircleShape).clickable(null, null, onClickLabel = if (pull.open) "收起头像" else "展开头像", role = Role.Image) { pull.go(!pull.open) })
            }
            // 至少比屏幕高出一截，头像才收得完
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().heightIn(min = tall - headHeight(top) + FOLD_AWAY + 1.dp).padding(horizontal = wide.margin).navigationBarsPadding().padding(bottom = (if (wide == Wide.Compact) TAB_BAR + 16.dp else 16.dp) + FOLD_AWAY - FOLD_RISE), Arrangement.spacedBy(12.dp)) {
                Group {
                    MenuRow(Icons.Rounded.Star, "收藏", { nav.navigate("saved/fav") }, if (vm.loaded) "${vm.kept}" else "")
                    MenuRow(Icons.Rounded.History, "历史记录", { nav.navigate("saved/history") }, "${vm.history.size}")
                    MenuRow(Icons.AutoMirrored.Rounded.Chat, "我的留言", { nav.navigate("mymessages") })
                }
                Group {
                    Appearance()
                    MenuRow(Icons.Rounded.Update, "更新日志", { nav.navigate("changelog") })
                    MenuRow(Icons.Rounded.Mail, "意见反馈 / 版权投诉", {
                        Ui.dialog = DialogSpec("意见反馈与版权投诉", "请发送邮件至：\n$CONTACT_EMAIL\n我们会在 3 个工作日内处理。", "复制邮箱", "关闭") { context.copy(CONTACT_EMAIL) }
                    })
                }
                Group {
                    MenuRow(Icons.Rounded.Lock, "隐私政策", { nav.navigate("privacy") })
                    MenuRow(Icons.Rounded.Description, "用户协议与免责声明", { nav.navigate("agreement") })
                    MenuRow(Icons.Rounded.Sell, "当前版本", null, "v${BuildConfig.VERSION_NAME}", arrow = false)
                    MenuRow(Icons.Rounded.SystemUpdate, "检查与更新", { Updater.tap(context) }, Updater.hint)
                    MenuRow(Icons.AutoMirrored.Rounded.Logout, "退出登录", {
                        Ui.dialog = DialogSpec("退出登录", "收藏和留言留在账号里，下次登录还在。这台手机上的历史记录和搜索记录会清掉。", "退出") { Account.leave() }
                    }, arrow = false)
                }
                Text("PickBox 只提供资源信息索引", Modifier.align(Alignment.CenterHorizontally).padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
        ProfileHead(vm.name, vm.photo, scroll, pull, cover, top)
        Row(Modifier.fillMaxWidth().padding(top = top + 8.dp).padding(horizontal = wide.margin), Arrangement.SpaceBetween) {
            Box {
                SmallButton("私信", { nav.navigate("inbox") }, Modifier.semantics { if (Social.unread > 0) stateDescription = "${Social.unread} 条未读" }, tonal = true)
                Count(Social.unread, Modifier.align(Alignment.TopEnd).offset(4.dp, 0.dp))
            }
            SmallButton("编辑", { editing = true }, tonal = true)
        }
    }
    if (editing) ProfileSheet(vm) { editing = false }
}

/** 改头像和昵称 */
@Composable
private fun ProfileSheet(vm: MineVM, onClose: () -> Unit) = Sheet("编辑资料", onClose) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val close = LocalClose.current
    var name by rememberSaveable { mutableStateOf(vm.name) }
    val album = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) vm.setPhoto(context, it) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Field("昵称", name, { name = it }, Modifier.padding(top = 16.dp), 20)
        LineButton(if (vm.photo == null) "从相册选头像" else "换一张头像", { album.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.fillMaxWidth().padding(top = 12.dp), Icons.Outlined.Image)
        if (vm.photo != null) TextBtn("恢复默认头像", { vm.setPhoto(context, null) }, Modifier.align(Alignment.CenterHorizontally))
        Hint("发过评论或私信后，大家会看到你的头像和昵称；没起昵称会显示成「盒友」加编号，不会露出邮箱。没发过的话，它们只存在这台手机上。", Modifier.padding(top = 12.dp))
        MainButton("保存", { vm.rename(name); close() }, Modifier.fillMaxWidth().padding(top = 16.dp))
        Column(Modifier.padding(top = 20.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(LocalExtra.current.glass)) {
            MenuRow(Icons.Rounded.Key, "修改密码", { onClose(); nav.navigate("password") })
            MenuRow(Icons.Rounded.PersonRemove, "注销账号", { onClose(); nav.navigate("close") })
        }
    }
}

/** 收藏或历史记录的完整列表 */
@Composable
fun SavedScreen(fav: Boolean) {
    val nav = LocalNav.current
    // 和「我的」共用数据，进来时不用重新加载
    val vm: MineVM = viewModel(remember { nav.getBackStackEntry("mine") }) { MineVM() }
    LifecycleResumeEffect(Unit) { vm.refresh(); onPauseOrDispose {} }
    val gone = vm.ashes?.takeIf { it.first == fav }?.second
    val list = gone ?: if (fav) vm.favs else vm.history
    val ash = remember { Animatable(0f) }
    LaunchedEffect(vm.ashes) {
        if (vm.ashes == null) return@LaunchedEffect
        ash.snapTo(0f)
        delay(150)   // 等确认框收起
        ash.animateTo(1f, tween(1300, easing = LinearEasing))
        vm.ashes = null
        ash.snapTo(0f)
    }
    Page(if (fav) "收藏" else "历史记录", actions = { if (list.isNotEmpty() && gone == null) TextBtn(if (fav) "清空收藏" else "清空记录", { vm.clear(fav) }) }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = LocalWide.current.margin, vertical = 8.dp).navigationBarsPadding()) {
            AnimatedVisibility(list.isEmpty() && (vm.loaded || !fav), enter = fadeIn(tween(400, 200)), exit = ExitTransition.None) {
                if (fav) EmptyState(text = "还没有收藏", tip = "在资源页点星星，就会存到这里") else EmptyState(text = "还没有历史记录", tip = "看过的资源会记在这里")
            }
            if (list.isNotEmpty()) Column((if (gone == null) Modifier else Modifier.ash { ash.value }).fillMaxWidth().prism(28.dp)) {
                list.forEach { item ->
                    key(item.id) {
                        val leaving = fav && item.id in vm.going
                        AnimatedVisibility(!leaving, enter = EnterTransition.None, exit = shrinkVertically(tween<IntSize>(ASH_FOLD, ASH_ROW, Glide), Alignment.Top, clip = false)) {
                            val crumble by transition.animateFloat({ tween(ASH_ROW, easing = LinearEasing) }, "crumble") { if (it == EnterExitState.PostExit && leaving) 1f else 0f }
                            SavedRow(item, fav, if (leaving) Modifier.ash(36.dp) { crumble } else Modifier, { nav.detail(item.id) }) { vm.unfav(item) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedRow(item: Saved, fav: Boolean, modifier: Modifier, onClick: () -> Unit, onUnfav: () -> Unit) =
    Row(modifier.fillMaxWidth().tapRow(onClick = onClick).heightIn(min = 76.dp).padding(start = 12.dp, end = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        ResIcon(item.cover, 56.dp)
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!fav) Hint("看于 ${formatDate(item.time)}")
        }
        if (fav) IconBtn(Icons.Rounded.Star, "取消收藏 ${item.title}", onUnfav, MaterialTheme.colorScheme.onSurface)
    }

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().prism(28.dp).padding(vertical = 6.dp), content = content)

/** 图标垫一小块渐变的圆角方块 */
@Composable
private fun Tile(icon: ImageVector) {
    val dark = LocalExtra.current.dark
    Box(Modifier.size(32.dp).background(Brush.verticalGradient(if (dark) listOf(Color(0xFF5A5F6B), Color(0xFF353942)) else listOf(Color(0xFFA3A9B4), Color(0xFF7C838F))), RoundedCornerShape(10.dp)), Alignment.Center) {
        Icon(icon, null, Modifier.size(19.dp), Color.White)
    }
}

@Composable
private fun Appearance() {
    val dark = LocalExtra.current.dark
    val sky = LocalDaylight.current
    val pick = { it: String ->
        ThemePref.set(it)
        Ui.toast(if (it == "dark") "已切换为深色" else "已切换为浅色")
    }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Tile(Icons.Rounded.Contrast)
        Text("外观", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        // Android 13 以下画不了玻璃开关，用两段选择
        if (Build.VERSION.SDK_INT < 33) Segments(listOf("light" to "浅色", "dark" to "深色"), if (dark) "dark" else "light", pick)
        else EclipseSwitch(sky) { day -> sky.go(day) { pick(if (day) "light" else "dark") } }
    }
}

@Composable
private fun MenuRow(icon: ImageVector, text: String, onClick: (() -> Unit)?, value: String = "", arrow: Boolean = true) =
    Row(Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)).heightIn(min = 56.dp).padding(start = 16.dp, end = if (arrow) 10.dp else 18.dp), verticalAlignment = Alignment.CenterVertically) {
        val soft = MaterialTheme.colorScheme.onSurfaceVariant
        Tile(icon)
        Text(text, Modifier.weight(1f).padding(horizontal = 14.dp), style = MaterialTheme.typography.titleMedium)
        if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodyMedium, color = soft)
        if (arrow) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(24.dp), soft.copy(alpha = 0.6f))
    }
