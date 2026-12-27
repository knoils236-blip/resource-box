package com.knoils.resourcebox

import android.app.Application
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.crossfade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

class App : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Store.pruneDetails()
        ThemePref.load()
        Account.load()
    }

    /** 图片地址可以直接写 cloud:// 编号，这里换成临时地址；磁盘缓存按编号存，地址过期也不会重下 */
    override fun newImageLoader(context: coil3.PlatformContext) = ImageLoader.Builder(context).components {
        add(object : Interceptor {
            override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                val id = (chain.request.data as? String)?.takeIf { it.startsWith("cloud://") } ?: return chain.proceed()
                val url = attempt { Api.resolve(listOf(id))[id] } ?: "https://localhost/missing"
                return chain.withRequest(chain.request.newBuilder().data(url).diskCacheKey(id).memoryCacheKey(id).build()).proceed()
            }
        })
    }.crossfade(true).build()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                val dark = LocalExtra.current.dark
                LaunchedEffect(dark) {
                    val bar = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                    enableEdgeToEdge(bar, bar)
                    if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
                }
                Surface(Modifier.fillMaxSize()) {
                    BoxWithConstraints {
                        val wide = when { maxWidth < 600.dp -> Wide.Compact; maxWidth < 840.dp -> Wide.Medium; else -> Wide.Expanded }
                        CompositionLocalProvider(LocalWide provides wide) { Root() }
                    }
                }
            }
        }
    }
}

@Composable
private fun Root() {
    // 按账号记，换人登录要重新同意
    var agreed by remember(Account.session) { mutableStateOf(Store["agreed_${Account.email}"] != null) }
    val all = rememberBackdrop()
    val folds = rememberFolds()
    val dark = LocalExtra.current.dark
    val scope = rememberCoroutineScope()
    val sky = remember { Daylight(dark, scope, all.layer) }
    LaunchedEffect(dark) { sky.follow(dark) }
    // 只在打开应用时放一次，转屏和从后台回来都不重放；主页趁这段时间先在底下加载。没登录时要点 Get Started 才走
    var covered by rememberSaveable { mutableStateOf(true) }
    val greet = rememberSaveable { Account.session == null }
    var started by rememberSaveable { mutableStateOf(!greet) }
    val leave = remember { Animatable(0f) }
    LaunchedEffect(started) {
        if (!covered || !started) return@LaunchedEffect
        withFrameNanos { }
        if (!greet) delay(COVER_STAY)
        leave.animateTo(1f, tween(COVER_OPEN, easing = FastOutSlowInEasing))
        covered = false
    }
    // 进了主页背景一定回到原色
    LaunchedEffect(Account.session) { if (Account.session != null) folds.mood = null }
    val behind = if (covered) Modifier.graphicsLayer { alpha = leave.value }.clearAndSetSemantics { } else Modifier
    CompositionLocalProvider(LocalBackdrop provides all, LocalFolds provides folds, LocalDaylight provides sky) {
        Box(Modifier.fillMaxSize().paintFolds(folds).backdrop(all).ambient()) {
            Box(behind) {
                // 按账号分开：换人登录时导航和各页数据都从头来
                Crossfade(if (Account.session == null) "auth" else if (agreed) Account.email else "terms", Modifier.fillMaxSize(), tween(500), label = "door") {
                    when (it) {
                        "auth" -> AuthScreen()
                        "terms" -> PrivacyGate { Store["agreed_${Account.email}"] = "1"; agreed = true }
                        else -> {
                            val nav = rememberNavController()
                            CompositionLocalProvider(LocalNav provides nav) { Shell(nav) }
                        }
                    }
                }
            }
        }
        if (covered) Box(Modifier.fillMaxSize()) {
            Cover { leave.value }
            if (greet) GetStarted({ leave.value }, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 10.dp)) { started = true }
        }
        NightAndDay(sky)
        GlobalOverlays()
    }
}

private class Tab(val route: String, val label: String, val icon: ImageVector, val on: ImageVector)
private val TABS = listOf(
    Tab("home", "首页", Icons.Outlined.Home, Icons.Rounded.Home), Tab("search", "搜索", Icons.Rounded.Search, Icons.Rounded.Search), Tab("mine", "我的", Icons.Outlined.PersonOutline, Icons.Rounded.Person)
)
/** 悬浮导航条占用的高度：条高 64，离底 12 */
val TAB_BAR = 76.dp

fun NavHostController.goTab(route: String) = navigate(route) { popUpTo("home"); launchSingleTop = true }
fun NavHostController.web(url: String) = navigate("web/${Uri.encode(url)}")

/** 提示：随文字长短收缩的玻璃胶囊 */
@Composable
private fun Capsule(tip: SnackbarData, page: Backdrop) {
    val action = tip.visuals.actionLabel
    Row(
        Modifier.padding(horizontal = 16.dp).liquidGlass(page, 24.dp, LocalExtra.current.thick, 14.dp).heightIn(min = 48.dp).padding(start = 20.dp, end = if (action == null) 20.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(tip.visuals.message, Modifier.weight(1f, false).padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
        if (action != null) TextButton(tip::performAction, Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {
            Text(action, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** 页面是不是正在上下滑。左右滑的轮播和滑不动的页面不算 */
class Sliding(private val scope: CoroutineScope) {
    var on by mutableStateOf(false); private set
    /** 手指还按着。这时停顿久一点才算停下，免得慢慢拖的时候导航条来回闪 */
    var touching = false
    private var last = 0L
    val link = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (consumed.y != 0f) {
                last = System.nanoTime()
                if (!on) { on = true; scope.launch { while (System.nanoTime() - last < (if (touching) 500 else 120) * 1_000_000L) delay(30); on = false } }
            }
            return Offset.Zero
        }
    }
}

/** 滑动时导航条往下沉出屏幕，边沉边缩一点，走得干脆；停下后像浮上水面一样回来，轻轻过头一点再落稳 */
@Composable
private fun Modifier.sink(down: Boolean): Modifier {
    val away = animateFloatAsState(if (down) 1f else 0f, if (down) spring(1f, 500f) else spring(0.75f, 260f), label = "sink")
    val gone by remember { derivedStateOf { away.value == 1f } }
    return layout { m, c ->
        val p = m.measure(c)
        layout(p.width, p.height) {
            // 多走 24，把影子和光晕也带出去
            p.placeWithLayer(0, (away.value * (p.height + 24.dp.toPx())).roundToInt()) {
                transformOrigin = TransformOrigin(0.5f, 1f)
                scaleX = 1f - 0.1f * away.value
                scaleY = scaleX
            }
        }
    }.drawWithContent { if (!gone) drawContent() }   // 沉下去以后不画，省得玻璃跟着列表每帧重新取景
}

@Composable
private fun Shell(nav: NavHostController) {
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    val onTab = TABS.any { it.route == route }
    val compact = LocalWide.current == Wide.Compact
    val page = rememberBackdrop()
    val context = LocalContext.current.applicationContext
    LaunchedEffect(Unit) { Social.letters = 0; Social.replies = 0 }
    Every(30_000) { attempt { Social.call("me").let { Social.count(it); adopt(context, it) } } }
    val scope = rememberCoroutineScope()
    val sliding = remember { Sliding(scope) }
    val rail = !compact && (onTab || route?.startsWith("detail") == true)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().nestedScroll(sliding.link).pointerInput(sliding) {
            awaitPointerEventScope { while (true) sliding.touching = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } }
        }.backdrop(page).ambient().padding(start = if (rail) 96.dp else 0.dp)) { Pages(nav) }
        if (rail) Rail(route, page) { nav.goTab(it) }
        // 离开后还要滑出去，所以记住最后停在哪一项
        var tab by remember { mutableStateOf("home") }
        if (onTab) SideEffect { tab = route!! }
        AnimatedVisibility(compact && onTab, Modifier.align(Alignment.BottomCenter), slideInVertically(settle(IntOffset.VisibilityThreshold)) { it }, slideOutVertically(settle(IntOffset.VisibilityThreshold)) { it }) {
            BottomBar(if (onTab) route else tab, page, Modifier.sink(sliding.on)) { nav.goTab(it) }
        }
        SnackbarHost(Ui.snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(bottom = if (route?.startsWith("detail") == true) 16.dp else if (compact && !onTab) 80.dp else if (compact) TAB_BAR + 8.dp else 16.dp).widthIn(max = 600.dp)) {
            Capsule(it, page)
        }
    }
}

/** 页面往哪边走：1 是新页从右边来，-1 是从左边来。标签页之间按导航条上的左右顺序，其余前进向右、返回向左 */
fun heading(from: String?, to: String?, back: Boolean): Int {
    val a = TABS.indexOfFirst { it.route == from }
    val b = TABS.indexOfFirst { it.route == to }
    return if (a >= 0 && b >= 0) (b - a).sign else if (back) -1 else 1
}

@Composable
private fun Pages(nav: NavHostController) {
    val folds = LocalFolds.current
    LaunchedEffect(nav) { nav.currentBackStackEntryFlow.drop(1).collect { folds.rest() } }
    // 新旧两页像同一张纸一样一起平移一小段。页面是透明的，旧页淡得快些，两页文字才不会糊在一起
    val shift = with(LocalDensity.current) { 56.dp.roundToPx() }
    fun AnimatedContentTransitionScope<NavBackStackEntry>.way(back: Boolean) = shift * heading(initialState.destination.route, targetState.destination.route, back)
    fun AnimatedContentTransitionScope<NavBackStackEntry>.come(back: Boolean) = way(back).let { x -> fadeIn(tween(320, 70)) + slideInHorizontally(settle(IntOffset.VisibilityThreshold)) { x } }
    fun AnimatedContentTransitionScope<NavBackStackEntry>.go(back: Boolean) = way(back).let { x -> fadeOut(tween(150)) + slideOutHorizontally(settle(IntOffset.VisibilityThreshold)) { -x } }
    NavHost(
        nav, "home", Modifier.fillMaxSize(),
        enterTransition = { come(false) },
        // 卡片展开时，底下的列表留在原地慢慢淡出；收拢时提前淡入
        exitTransition = { if (targetState.origin != null) fadeOut(tween(420)) else go(false) },
        popEnterTransition = { if (initialState.origin != null) fadeIn(tween(360)) else come(true) },
        popExitTransition = { go(true) }
    ) {
        composable("home") { HomeScreen() }
        composable("search") { SearchScreen() }
        composable("mine") { MineScreen() }
        composable("password") { PasswordScreen() }
        composable("close") { CloseScreen() }
        composable("saved/{kind}") { SavedScreen(it.arguments!!.getString("kind") == "fav") }
        unfolding(DETAIL) { entry, unfold -> DetailScreen(entry.arguments!!.getString("id")!!, item = entry.origin?.item, unfold = unfold) }
        // 普通页面是透明的，展开时要自带背景才盖得住底下的首页
        unfolding(REQUEST) { _, _ -> Box(Modifier.fillMaxSize().ambient()) { RequestScreen() } }
        composable("category") { CategoryScreen() }
        composable("relink/{id}") { RelinkScreen(it.arguments!!.getString("id")!!) }
        composable("changelog") { ChangelogScreen() }
        composable("mymessages") { MyMessagesScreen() }
        composable("inbox") { InboxScreen() }
        composable("chat/{uid}") { ChatScreen(it.arguments!!.getString("uid")!!) }
        composable("privacy") { PrivacyScreen({ nav.popBackStack() }) { nav.navigate("agreement") } }
        composable("agreement") { AgreementScreen({ nav.popBackStack() }) { nav.navigate("privacy") } }
        composable("web/{url}") { WebScreen(it.arguments!!.getString("url")!!) }
    }
}

private val ROUND = 56.dp
private val PILL = 136.dp
private val GAP = 4.dp

/** 底部导航：选中的是一滴霓虹绿的液体，带图标和文字；其余收成小圆钮。切换时液体流过去，流到哪个图标哪个图标变黑 */
@Composable
private fun BottomBar(route: String?, page: Backdrop, modifier: Modifier, go: (String) -> Unit) {
    val index = TABS.indexOfFirst { it.route == route }
    val blob = remember { Blob() }
    var bar by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val spot = with(LocalDensity.current) { Rect(Offset((GAP + (ROUND + GAP) * index).toPx(), GAP.toPx()), Size(PILL.toPx(), ROUND.toPx())) }
    Box(modifier.navigationBarsPadding().padding(bottom = 12.dp).size(PILL + ROUND * 2 + GAP * 4, 64.dp)) {
        Spacer(Modifier.matchParentSize().liquidGlass(page, 32.dp, LocalExtra.current.bar, 14.dp))
        Row(Modifier.matchParentSize().onGloballyPositioned { bar = it }.goo(blob, spot, LocalExtra.current.neon).padding(GAP).selectableGroup(), Arrangement.spacedBy(GAP)) {
            TABS.forEachIndexed { i, t -> Drop(t, i == index, t.route == "mine" && Social.unread > 0, blob, { bar }) { go(t.route) } }
        }
    }
}

@Composable
private fun Drop(tab: Tab, on: Boolean, news: Boolean, blob: Blob, bar: () -> LayoutCoordinates?, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    // 三项用同一套弹簧，一个变宽另一个就变窄，总宽始终不变
    val open by animateFloatAsState(if (on) 1f else 0f, spring(0.6f, 324f), label = "open")
    val shown = { ((open - 0.4f) / 0.6f).coerceIn(0f, 1f) }
    val source = remember { MutableInteractionSource() }
    val icon = rememberVectorPainter(tab.on)
    var x by remember { mutableFloatStateOf(0f) }
    Row(
        Modifier.layout { m, c ->
            val w = (ROUND + (PILL - ROUND) * open).roundToPx()
            val p = m.measure(c.copy(minWidth = w, maxWidth = w))
            layout(w, p.height) { p.place(0, 0) }
        }.fillMaxHeight().squish(source).drawBehind {
            val ring = scheme.onSurface.copy(alpha = 0.08f * (1f - open).coerceIn(0f, 1f))
            listOf(0.5.dp, 5.dp).forEach { val e = it.toPx(); drawRoundRect(ring, Offset(e, e), Size(size.width - e * 2, size.height - e * 2), CornerRadius(size.height / 2 - e), style = Stroke(1.dp.toPx())) }
        }.selectable(on, source, null, role = Role.Tab, onClick = onClick).semantics { contentDescription = if (news) "${tab.label}，有未读私信" else tab.label },
        Arrangement.Center, Alignment.CenterVertically
    ) {
        Spacer(
            Modifier.size(24.dp).onGloballyPositioned { c -> bar()?.takeIf { it.isAttached }?.let { x = it.localPositionOf(c, Offset(c.size.width / 2f, 0f)).x } }
                .dot(news && !on).graphicsLayer { val s = 1f + 0.16f * sin(PI.toFloat() * open.coerceIn(0f, 1f)); scaleX = s; scaleY = s }
                .drawBehind { with(icon) { draw(size, colorFilter = ColorFilter.tint(lerp(scheme.onSurfaceVariant, OnNeon, blob.cover(x, ROUND.toPx() / 2, 8.dp.toPx())))) } }
        )
        Text(
            tab.label, Modifier.clearAndSetSemantics { }.layout { m, c ->
                val p = m.measure(c.copy(minWidth = 0, maxWidth = Constraints.Infinity))
                val gap = 8.dp.roundToPx()
                layout(((p.width + gap) * shown()).roundToInt(), p.height) { p.placeWithLayer(gap, 0) {
                    alpha = shown()
                    val blur = 6.dp.toPx() * (1f - shown())
                    renderEffect = if (blur > 0.5f) BlurEffect(blur, blur, TileMode.Decal) else null
                } }
            }, style = MaterialTheme.typography.titleSmall, color = OnNeon, maxLines = 1, softWrap = false
        )
    }
}

@Composable
private fun Rail(route: String?, page: Backdrop, go: (String) -> Unit) {
    val spots = remember { mutableStateMapOf<String, Rect>() }
    val blob = remember { Blob() }
    Column(Modifier.statusBarsPadding().padding(start = 16.dp, top = 12.dp).width(80.dp).liquidGlass(page, 32.dp, LocalExtra.current.bar, 14.dp).padding(top = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Logo(36.dp)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.goo(blob, spots[route]?.deflate(with(LocalDensity.current) { GAP.toPx() }), LocalExtra.current.neon, vertical = true).selectableGroup()) {
            TABS.forEach { t ->
                val on = t.route == route
                val source = remember { MutableInteractionSource() }
                val ink by animateColorAsState(if (on) OnNeon else MaterialTheme.colorScheme.onSurfaceVariant, tween(180), label = "ink")
                Column(
                    Modifier.fillMaxWidth().onPlaced { spots[t.route] = it.boundsInParent() }.height(64.dp).squish(source).selectable(on, source, null, role = Role.Tab) { go(t.route) },
                    Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally
                ) {
                    Icon(if (on) t.on else t.icon, null, Modifier.dot(t.route == "mine" && Social.unread > 0), ink)
                    Text(t.label, style = MaterialTheme.typography.labelMedium, color = ink)
                }
            }
        }
    }
}
