package com.knoils.resourcebox

import android.animation.ValueAnimator
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import org.json.JSONArray

/** 分类很少变，全局共用一份，本地缓存 1 小时 */
object Cats {
    var list by mutableStateOf<List<Category>>(emptyList())
        private set
    fun name(id: String) = list.find { it.id == id }?.name
    fun loadCache() { if (list.isEmpty()) Store.cached("categories_cache", 3_600_000L)?.let { parse(JSONArray(it)) } }
    fun update(arr: JSONArray?) {
        if (arr == null || arr.length() == 0) return
        Store.cache("categories_cache", arr.toString())
        parse(arr)
    }
    private fun parse(arr: JSONArray) { list = arr.objects().map { Category(it.str("_id"), it.str("name")) } }
}

/** 列表请求：首页、搜索、分类页共用 */
suspend fun fetchResources(page: Int, category: String, sort: String, keyword: String = "", feed: Boolean = false, onFeed: (List<Resource>, List<Resource>) -> Unit = { _, _ -> }): PageData<Resource> {
    val data = Api.data(
        "getResources", "page" to page, "pageSize" to 10, "category" to category, "sort" to sort, "keyword" to keyword,
        "withCategories" to (page == 1 && Cats.list.size <= 1), "feed" to feed, "noCount" to (page > 1)
    )
    Cats.update(data.optJSONArray("categories"))
    if (feed) onFeed(data.optJSONArray("topList").objects().map { it.toResource() }, data.optJSONArray("newList").objects().map { it.toResource() })
    return PageData(data.optJSONArray("list").objects().map { it.toResource() }, data.optBoolean("hasMore"), data.optInt("total", -1))
}

class HomeVM : ViewModel() {
    var category by mutableStateOf("all"); private set
    /** 列表里现在显示的分类，等新内容到了才跟上 category */
    var shown by mutableStateOf("all"); private set
    var sort by mutableStateOf("default"); private set
    var top by mutableStateOf<List<Resource>>(emptyList()); private set
    var latest by mutableStateOf<List<Resource>>(emptyList()); private set
    var refreshing by mutableStateOf(false); private set
    val paged = Paged(viewModelScope) { page ->
        fetchResources(page, category, sort, feed = page == 1 && category == "all") { t, n -> top = t; latest = n }
    }

    init { Cats.loadCache(); paged.reset() }

    fun pick(id: String) { category = if (category == id) "all" else id; sort = "default"; load() }
    fun sortBy(key: String) { if (key != sort) { sort = key; load() } }
    fun refresh() { refreshing = true; load(quiet = shown == category) }
    private fun load(quiet: Boolean = false) = paged.reset(quiet, keep = true) { refreshing = false; shown = category }
}

@Composable
fun Logo(size: Dp) = Image(painterResource(if (LocalExtra.current.dark) R.drawable.logo_dark else R.drawable.logo), null, Modifier.size(size))

/** 分类名由管理员定，按常见字眼配图标，配不上用通用图标 */
private fun iconFor(name: String): ImageVector = when {
    name.contains(Regex("影|视频|音|剪辑")) -> Icons.Outlined.Movie
    name.contains(Regex("系统|工具|装机|优化")) -> Icons.Outlined.Build
    name.contains(Regex("设计|绘|Adobe")) -> Icons.Outlined.Palette
    name.contains(Regex("办公|文档|Office")) -> Icons.Outlined.Description
    name.contains(Regex("素材|图片|壁纸|字体")) -> Icons.Outlined.Image
    name.contains(Regex("开发|编程|代码")) -> Icons.Outlined.Code
    name.contains(Regex("游戏")) -> Icons.Outlined.SportsEsports
    name.contains(Regex("学|教|课|书")) -> Icons.Outlined.School
    name.contains(Regex("网|浏览")) -> Icons.Outlined.Language
    else -> Icons.Outlined.Folder
}

@Composable
private fun Key(label: String, icon: ImageVector, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val extra = LocalExtra.current
    val color = if (on) scheme.onPrimary else extra.keyText
    val source = remember { MutableInteractionSource() }
    Column(
        modifier.height(if (LocalWide.current == Wide.Compact) 76.dp else 88.dp).squish(source).prism(24.dp, if (on) scheme.primary.copy(alpha = 0.88f) else extra.lens)
            .selectable(on, source, ripple(), role = Role.Tab, onClick = onClick).padding(horizontal = 4.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally
    ) {
        Icon(icon, null, tint = color)
        // 窄屏或系统字体调大时，四个字放不下就缩一点，不截断
        val style = MaterialTheme.typography.labelMedium
        Text(label, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = style.fontSize))
    }
}

/** 分类键：4 个以内连同“全部分类”平分一整行；再多就横滑，“全部分类”固定在最右 */
@Composable
private fun CategoryKeys(active: String, onPick: (String) -> Unit, onAll: () -> Unit) {
    val key: @Composable (Category, Modifier) -> Unit = { it, m -> Key(it.name, iconFor(it.name), it.id == active, m) { onPick(it.id) } }
    val all: @Composable (Modifier) -> Unit = { Key("全部分类", Icons.Outlined.GridView, false, it, onAll) }
    if (Cats.list.size <= 4) Row(Modifier.padding(top = 25.dp, bottom = 3.dp), Arrangement.spacedBy(8.dp)) {
        Cats.list.forEach { key(it, Modifier.weight(1f)) }
        all(Modifier.weight(1f))
    } else BoxWithConstraints(Modifier.padding(top = 24.dp)) {
        val w = (maxWidth - 32.dp) / 5
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LazyRow(Modifier.weight(1f).height(if (LocalWide.current == Wide.Compact) 80.dp else 92.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(1.dp)) {
                items(Cats.list, { it.id }) { key(it, Modifier.width(w)) }
            }
            all(Modifier.padding(top = 1.dp).width(w))
        }
    }
}

/** 问候语、求资源和搜索。搜索平时是标题右边的圆钮，点开后同一块玻璃往下落、向左铺成整条搜索框；没输入就搜索则去搜索页 */
@Composable
private fun Greeting(open: Boolean, onRequest: () -> Unit, onOpen: (Boolean) -> Unit, onSearch: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val large = if (LocalWide.current == Wide.Compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium
    val t by animateFloatAsState(if (open) 1f else 0f, tween(UNFOLD, easing = LinearEasing), label = "search")
    // 先落下，再铺开；两段各自缓起缓停
    val drop = { Glide.transform((t / 0.65f).coerceAtMost(1f)) }
    val spread = { Glide.transform(((t - 0.2f) / 0.8f).coerceAtLeast(0f)) }
    val focus = remember { FocusRequester() }
    var word by remember(open) { mutableStateOf("") }
    LaunchedEffect(open) { if (open) focus.requestFocus() }
    Layout({
        Text(
            "今天想找点什么？", Modifier.semantics { heading() }, style = large, maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = large.fontSize)
        )
        Box(Modifier.prism(28.dp, LocalExtra.current.lens, lift = true).tapRow(Role.Button, onRequest).semantics { contentDescription = "求资源" }, Alignment.Center) { Icon(Icons.Outlined.AddBox, null) }
        Box(
            Modifier.prism(28.dp, LocalExtra.current.lens, lift = true).then(if (open) Modifier else Modifier.clickable(onClickLabel = "展开", role = Role.Button) { onOpen(true) }.semantics { contentDescription = "打开搜索" }),
            Alignment.CenterStart
        ) {
            Icon(Icons.Rounded.Search, null, Modifier.offset { IntOffset((12.dp + 8.dp * spread()).roundToPx(), 0) })
            if (open) Row(Modifier.fillMaxWidth().graphicsLayer { alpha = spread() * spread() }.padding(start = 60.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    word, { word = it.take(30) }, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "搜名称或用途" },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface), singleLine = true, cursorBrush = SolidColor(scheme.onSurface),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { onSearch(word) }
                ) { inner ->
                    Box {
                        if (word.isEmpty()) Text("搜名称或用途", style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, maxLines = 1)
                        inner()
                    }
                }
                IconBtn(Icons.Rounded.Close, "收起搜索", { onOpen(false) })
            }
        }
    }, Modifier.padding(top = 20.dp)) { (title, ask, glass), c ->
        val dot = 48.dp.roundToPx()
        val gap = 8.dp.roundToPx()
        val text = title.measure(Constraints(maxWidth = c.maxWidth - (dot + gap) * 2))
        val line = maxOf(text.height, dot)
        val button = ask.measure(Constraints.fixed(dot, dot))
        val bar = glass.measure(Constraints.fixed(lerp(dot, c.maxWidth, spread()), lerp(dot, 56.dp.roundToPx(), drop())))
        layout(c.maxWidth, line + lerp(0, 68.dp.roundToPx(), drop())) {
            text.place(0, (line - text.height) / 2)
            button.place(c.maxWidth - dot * 2 - gap, (line - dot) / 2)
            bar.place(c.maxWidth - bar.width, lerp((line - dot) / 2, line + 12.dp.roundToPx(), drop()))
        }
    }
}

@Composable
private fun FeatureCard(item: Resource, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().tapCard(28.dp, onClick = onClick).padding(8.dp)
    ) {
        Box(Modifier.fillMaxWidth().height(168.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), Alignment.Center) {
            Icon(Icons.Outlined.Inventory2, null, Modifier.size(48.dp), MaterialTheme.colorScheme.outline)
            if (item.cover.isNotEmpty()) AsyncImage(item.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Column(Modifier.padding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.tags.joinToString("，").ifEmpty { "${formatCount(item.views)} 次浏览" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 精选轮播：每 5 秒换一张，手指按着或离开首页时停。手机上一次一张、首尾相接；宽屏并排几张，到头后回到第一张 */
@Composable
private fun Carousel(list: List<Resource>, onClick: (Resource) -> Unit) {
    val wide = LocalWide.current
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val loop = wide == Wide.Compact && list.size > 1
    val state = rememberPagerState(if (loop) Int.MAX_VALUE / 2 / list.size * list.size else 0) { if (loop) Int.MAX_VALUE else list.size }
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(held, loop) {
        // 关了系统动画或开着读屏时不自动换，免得内容突然跳走
        if (held || !ValueAnimator.areAnimatorsEnabled() || context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(5000)
                state.animateScrollToPage(if (state.canScrollForward) state.currentPage + 1 else 0, animationSpec = tween(800, easing = Glide))
            }
        }
    }
    HorizontalPager(
        state, Modifier.padding(top = 8.dp).pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(false, PointerEventPass.Initial)
                held = true
                try { do { val e = awaitPointerEvent(PointerEventPass.Initial) } while (e.changes.any { it.pressed }) } finally { held = false }
            }
        },
        PaddingValues(horizontal = wide.margin), if (wide == Wide.Compact) PageSize.Fill else PageSize.Fixed(316.dp), pageSpacing = 8.dp
    ) { list[it % list.size].let { item -> FeatureCard(item) { onClick(item) } } }
    if (loop) Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        list.indices.forEach { i ->
            val on by animateFloatAsState(if (state.currentPage % list.size == i) 1f else 0f, tween(300), label = "dot")
            Box(Modifier.size(6.dp + 12.dp * on, 6.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f + 0.65f * on), CircleShape))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen() {
    val vm: HomeVM = viewModel { HomeVM() }
    val search = searchVM()
    val nav = LocalNav.current
    val context = LocalContext.current
    val wide = LocalWide.current
    val scheme = MaterialTheme.colorScheme
    val all = vm.shown == "all"
    val dim = dimming(vm.paged.waiting)
    val columns = if (wide == Wide.Compact) 1 else 2
    val list = rememberLazyListState()
    var searching by remember { mutableStateOf(false) }
    BackHandler(searching) { searching = false }
    if (!all) LoadMore(list, vm.paged)
    val row: @Composable (Resource, Modifier) -> Unit = { it, m ->
        ResourceRow(it, Cats.name(it.category), { nav.detail(it.id, it) }, { tag -> search.submit(tag); nav.navigate("search") { launchSingleTop = true } }, m)
    }

    val pull = rememberPullToRefreshState()
    PullToRefreshBox(vm.refreshing, vm::refresh, Modifier.fillMaxSize(), pull, indicator = {
        PullToRefreshDefaults.Indicator(pull, vm.refreshing, Modifier.align(Alignment.TopCenter).statusBarsPadding(), LocalExtra.current.thick, scheme.onSurface)
    }) {
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = (if (wide == Wide.Compact) TAB_BAR else 0.dp) + 16.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) {
            item(key = "head") {
                Column(Modifier.statusBarsPadding().padding(horizontal = wide.margin)) {
                    Row(Modifier.padding(top = 12.dp).height(64.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        if (wide == Wide.Compact) Logo(36.dp)
                        Text("PickBox", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        IconBtn(Icons.Rounded.Share, "分享 PickBox", { context.share("PickBox By Knoils · 好资源都在这里") }, scheme.onSurface)
                    }
                    Greeting(searching, nav::request, { searching = it }) { word ->
                        searching = false
                        if (word.isBlank()) search.wantFocus = true else search.submit(word)
                        nav.goTab("search")
                    }
                    // 一个分类都没有就不占这一行；还没加载完先留着位置，免得下面的内容跳一下
                    if (Cats.list.isNotEmpty()) CategoryKeys(vm.category, vm::pick) { nav.navigate("category") }
                    else if (vm.paged.loading) Spacer(Modifier.height(if (wide == Wide.Compact) 104.dp else 116.dp))
                }
            }
            when {
                all && vm.paged.loading -> item(key = "skeleton") { Skeleton(modifier = glide().padding(top = 32.dp)) }
                all && vm.paged.error -> item(key = "error") { EmptyState(Empty.Error) { vm.paged.reset() } }
                all -> {
                    if (vm.top.isEmpty() && vm.latest.isEmpty()) item(key = "empty") { EmptyState() }
                    if (vm.top.isNotEmpty()) item(key = "top") {
                        Column(glide(dim)) {
                            SectionTitle("精选", Modifier.padding(top = 32.dp).padding(horizontal = wide.margin))
                            Carousel(vm.top) { nav.detail(it.id, it) }
                        }
                    }
                    if (vm.latest.isNotEmpty()) {
                        item(key = "latest") { SectionTitle("最新上架", glide(dim).padding(top = 24.dp).padding(horizontal = wide.margin)) { Hint("${vm.latest.size} 个") } }
                        resourceRows(vm.latest, columns, dim, "n_", row)
                    }
                }
                else -> {
                    // 加载时这一行也留着，换掉再重建的话排序滑块就没有动画了
                    item(key = "cat") {
                        Row(glide().fillMaxWidth().padding(top = 24.dp).padding(horizontal = wide.margin), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            // 名称和数量分两行，正好和排序一样高；名称长了先缩一点，再长才截断
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                val style = MaterialTheme.typography.titleLarge
                                Text(Cats.name(vm.shown).orEmpty(), Modifier.semantics { heading() }, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = style.fontSize))
                                if (!vm.paged.error) Hint("共 ${vm.paged.total} 个")
                            }
                            Segments(SORTS, vm.sort, vm::sortBy)
                        }
                    }
                    when {
                        vm.paged.loading -> item(key = "skeleton") { Skeleton(modifier = glide()) }
                        vm.paged.error -> item(key = "error") { EmptyState(Empty.Error) { vm.paged.reset() } }
                        vm.paged.items.isEmpty() -> item(key = "empty") { Box(glide()) { EmptyState() } }
                        else -> { resourceRows(vm.paged.items, columns, dim, "c_", row); pagedFooter(vm.paged) }
                    }
                }
            }
        }
        // 滚动后给状态栏垫底，免得内容和时间、电量叠在一起
        val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 200 } }
        if (scrolled) TopFade()
    }
}
