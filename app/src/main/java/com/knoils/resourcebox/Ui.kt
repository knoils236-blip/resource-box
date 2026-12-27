package com.knoils.resourcebox

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavHostController
import coil3.compose.AsyncImage
import kotlin.math.PI
import kotlin.math.cos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** 屏幕宽度档位，断点取自 Material 3 */
enum class Wide(val margin: Dp) { Compact(16.dp), Medium(24.dp), Expanded(24.dp) }
val LocalWide = compositionLocalOf { Wide.Compact }
val LocalNav = staticCompositionLocalOf<NavHostController> { error("no nav") }

class DialogSpec(val title: String, val text: String, val confirm: String = "确定", val dismiss: String? = "取消", val danger: Boolean = false, val onConfirm: () -> Unit = {})

/** 全局提示、确认框、处理中遮罩、看大图 */
object Ui {
    private val scope = MainScope()
    val snack = SnackbarHostState()
    var dialog by mutableStateOf<DialogSpec?>(null)
    var busy by mutableStateOf<String?>(null)
    var preview by mutableStateOf<Pair<List<String>, Int>?>(null)

    fun toast(text: String, action: String? = null, onAction: () -> Unit = {}) {
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            if (snack.showSnackbar(text, action, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) onAction()
        }
    }

    /** 提交类操作：盖住界面直到完成，失败弹提示 */
    fun submit(scope: CoroutineScope, busyText: String = "提交中", onError: (ApiError) -> Unit = { toast(it.message!!) }, block: suspend () -> Unit): Job = scope.launch {
        busy = busyText
        try { attempt(onError, block) } finally { busy = null }
    }
}

fun Context.copy(text: String, tip: String = "已复制") {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text))
    Ui.toast(tip)
}

fun Context.share(text: String) =
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

// ---------- 分页 ----------

class PageData<T>(val items: List<T>, val hasMore: Boolean, val total: Int = -1)

class Paged<T>(private val scope: CoroutineScope, private val load: suspend (Int) -> PageData<T>) {
    var items by mutableStateOf<List<T>>(emptyList())
    var total by mutableIntStateOf(0)
    var hasMore by mutableStateOf(false); private set
    var loading by mutableStateOf(true); private set
    var loadingMore by mutableStateOf(false); private set
    var error by mutableStateOf(false); private set
    /** 新内容还没到，显示的是旧的 */
    var waiting by mutableStateOf(false); private set
    private var page = 1
    private var job: Job? = null

    /** keep：新内容到之前留着旧的，不闪骨架，换排序、换分类用。quiet 用于下拉刷新：另外失败了也留着旧的，只弹提示 */
    fun reset(quiet: Boolean = false, keep: Boolean = quiet, onDone: () -> Unit = {}): Job {
        job?.cancel()
        // 上次失败时留下的内容对不上现在的条件，不能拿来垫着
        loading = !keep || error || items.isEmpty(); error = false; loadingMore = false
        waiting = !loading && !quiet
        return scope.launch {
            val data = attempt({ if (quiet && !loading) Ui.toast(it.message!!) else error = true }) { load(1) }
            if (data != null) { items = data.items; total = data.total; hasMore = data.hasMore; page = 1 }
            loading = false; waiting = false
            onDone()
        }.also { job = it }
    }

    fun next() {
        if (job?.isActive == true || !hasMore) return
        loadingMore = true
        job = scope.launch {
            attempt({ hasMore = false; Ui.toast("加载失败", "重试") { hasMore = true; next() } }) { load(page + 1) }?.let {
                items = items + it.items; hasMore = it.hasMore; page++
                if (it.total >= 0) total = it.total
            }
            loadingMore = false
        }
    }
}

/** 列表快到底时加载下一页 */
@Composable
fun LoadMore(state: LazyListState, paged: Paged<*>) {
    val nearEnd by remember(state) { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.layoutInfo.totalItemsCount - 4 } }
    LaunchedEffect(nearEnd, paged.items) { if (nearEnd) paged.next() }
}

fun LazyListScope.pagedFooter(paged: Paged<*>) = item(key = "footer") {
    Text(
        if (paged.loadingMore) "正在加载…" else if (paged.hasMore) "继续上滑加载更多" else "已经到底了",
        Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

// ---------- 页面骨架 ----------

@Composable
fun BackButton(onClick: () -> Unit) = IconBtn(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onClick, MaterialTheme.colorScheme.onSurface)

@Composable
fun IconBtn(icon: ImageVector, label: String, onClick: () -> Unit, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, modifier: Modifier = Modifier) =
    IconButton(onClick, modifier.size(48.dp)) { Icon(icon, label, tint = tint) }

@Composable
fun PageBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) =
    Row(Modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.prism()) { BackButton(onBack) }
        Text(title, Modifier.weight(1f).padding(start = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }

/** 二级页面：顶栏 + 居中限宽的内容 + 可选底部操作 */
@Composable
fun Page(
    title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {},
    bottom: (@Composable () -> Unit)? = null, fade: Boolean = true, content: @Composable ColumnScope.() -> Unit
) {
    // 同意协议那一步还没有导航，要自己传 onBack
    val back = onBack ?: LocalNav.current.let { nav -> { nav.popBackStack(); Unit } }
    Column(Modifier.fillMaxSize().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        PageBar(title, back, actions)
        Column(Modifier.weight(1f).widthIn(max = 720.dp).fillMaxWidth().then(if (fade) Modifier.fadeEdges(bottom = if (bottom != null) 16.dp else 0.dp) else Modifier), content = content)
        if (bottom != null) Box(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = LocalWide.current.margin, vertical = 12.dp).navigationBarsPadding()) { bottom() }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) =
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        trailing()
    }

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

// ---------- 按钮 ----------

/** 胶囊形玻璃按钮，点按区不小于 48 */
@Composable
private fun Pill(onClick: () -> Unit, modifier: Modifier, height: Dp, pad: Dp, fill: Color, ink: Color, enabled: Boolean, content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    CompositionLocalProvider(LocalContentColor provides ink) {
        Row(
            modifier.minimumInteractiveComponentSize().height(height).graphicsLayer { alpha = if (enabled) 1f else 0.38f }.squish(source).glass(height / 2, fill)
                .clickable(source, ripple(), enabled, role = Role.Button, onClick = onClick).padding(horizontal = pad),
            Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically, content
        )
    }
}

@Composable
fun MainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Pill(onClick, modifier, 56.dp, 24.dp, if (danger) scheme.error else scheme.primary.copy(alpha = 0.92f), if (danger) scheme.onError else scheme.onPrimary, enabled) {
        Text(text, style = MaterialTheme.typography.titleMedium, maxLines = 1)
    }
}

@Composable
fun LineButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) =
    Pill(onClick, modifier, 56.dp, 24.dp, LocalExtra.current.glass, MaterialTheme.colorScheme.onSurface, true) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, maxLines = 1)
    }

@Composable
fun SmallButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, tonal: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Pill(onClick, modifier, 40.dp, 16.dp, if (tonal) LocalExtra.current.thumb else scheme.primary.copy(alpha = 0.92f), if (tonal) scheme.onSurface else scheme.onPrimary, true) {
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun TextBtn(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface, enabled: Boolean = true) =
    TextButton(onClick, modifier.heightIn(min = 48.dp), enabled, CircleShape, ButtonDefaults.textButtonColors(contentColor = color, disabledContentColor = color.copy(alpha = 0.85f))) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }

@Composable
fun Chip(label: String, on: Boolean, onClick: () -> Unit, badge: Int = 0) {
    val scheme = MaterialTheme.colorScheme
    val ink = if (on) scheme.onPrimary else scheme.onSurface
    Box(Modifier.height(48.dp).clip(CircleShape).selectable(on, role = Role.Tab, onClick = onClick), Alignment.Center) {
        Row(
            Modifier.height(36.dp).glass(18.dp, if (on) scheme.primary.copy(alpha = 0.92f) else LocalExtra.current.glass).padding(start = if (on) 10.dp else 16.dp, end = 16.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically
        ) {
            if (on) Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), ink)
            Text(label, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1)
            if (badge > 0) Badge(containerColor = scheme.tertiary, contentColor = scheme.onTertiary) { Text("$badge") }
        }
    }
}

@Composable
fun ChipRow(modifier: Modifier = Modifier, padding: Dp = LocalWide.current.margin, content: @Composable RowScope.() -> Unit) =
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().padding(horizontal = padding), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)

/** 两三个互斥选项：排序、外观、收藏/浏览。玻璃滑块在凹槽里流动 */
@Composable
fun <T : Any> Segments(options: List<Pair<T, String>>, value: T, onPick: (T) -> Unit, modifier: Modifier = Modifier, fill: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val extra = LocalExtra.current
    val spots = remember { mutableStateMapOf<T, Rect>() }
    Row(modifier.clip(CircleShape).background(extra.track).goo(remember { Blob() }, spots[value]?.deflate(4f * LocalDensity.current.density), Liquid(extra.thumb, extra.thumb, extra.thumb)).selectableGroup()) {
        options.forEach { (key, label) ->
            val on = key == value
            Box(
                (if (fill) Modifier.weight(1f) else Modifier).onPlaced { spots[key] = it.boundsInParent() }.height(48.dp).clip(CircleShape).selectable(on, role = Role.Tab) { onPick(key) }.padding(horizontal = 16.dp),
                Alignment.Center
            ) { Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) scheme.onSurface else scheme.onSurfaceVariant, maxLines = 1) }
        }
    }
}

val SORTS = listOf("default" to "综合", "latest" to "最新", "views" to "最热")

/** 单选、勾选的记号：没选时是一圈玻璃槽，选中后一滴霓虹液体弹出来填满。点按和读屏说明由所在的整行负责 */
@Composable
fun Mark(on: Boolean, modifier: Modifier = Modifier, square: Boolean = false) {
    val extra = LocalExtra.current
    val ring = MaterialTheme.colorScheme.onSurfaceVariant
    val t by animateFloatAsState(if (on) 1f else 0f, spring(0.55f, 500f), label = "mark")
    Spacer(modifier.size(24.dp).drawBehind {
        val e = 1.dp.toPx()
        val round = CornerRadius(if (square) 8.dp.toPx() else size.width / 2)
        val edge = { color: Color -> drawRoundRect(color, Offset(e, e), Size(size.width - e * 2, size.height - e * 2), round, Stroke(1.5.dp.toPx())) }
        drawRoundRect(extra.track, cornerRadius = round)
        edge(ring)
        if (t > 0f) scale(t) {
            drawRoundRect(Brush.linearGradient(listOf(extra.neon.left, extra.neon.mid, extra.neon.right)), cornerRadius = round)
            edge(OnNeon.copy(alpha = 0.4f))
            if (square) {
                val bend = Offset(size.width * 0.44f, size.height * 0.67f)
                drawLine(OnNeon, Offset(size.width * 0.28f, size.height * 0.52f), bend, 2.5.dp.toPx(), StrokeCap.Round)
                drawLine(OnNeon, bend, Offset(size.width * 0.73f, size.height * 0.35f), 2.5.dp.toPx(), StrokeCap.Round)
            } else drawCircle(OnNeon, 4.5.dp.toPx())
        }
    })
}

// ---------- 输入框 ----------

@Composable
fun Field(
    label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, max: Int = Int.MAX_VALUE, hint: String = "",
    lines: Int = 1, error: String? = null, keyboard: KeyboardOptions = KeyboardOptions.Default, counter: Boolean = false, onDone: (() -> Unit)? = null, fillAs: ContentType? = null,
    /** 传了 onShow 就是密码框，右侧有显示密码的按钮 */
    shown: Boolean = true, onShow: (() -> Unit)? = null,
    /** 名称（有 hint 就用 hint）放在框内正中的一行，开始输入就让开，不再占顶上那行 */
    inside: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    Column(modifier) {
        BasicTextField(
            value, { onChange(it.take(max)) },
            Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label; if (error != null) error(error); if (fillAs != null) contentType = fillAs },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface), singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else lines * 3,
            cursorBrush = SolidColor(scheme.onSurface), keyboardOptions = keyboard, keyboardActions = KeyboardActions(onDone = onDone?.let { { it() } }),
            visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation()
        ) { inner ->
            Row(
                Modifier.glass(20.dp)
                    .border(if (focused) 2.dp else 1.dp, if (error != null) scheme.error else if (focused) scheme.onSurface else scheme.outline.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
                    .padding(end = if (onShow == null) 16.dp else 4.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                if (inside) Box(Modifier.weight(1f).heightIn(min = 60.dp).padding(start = 16.dp), Alignment.CenterStart) {
                    // 走得快、来得慢：出去时要给刚敲下的第一个字让位
                    val prompt by animateFloatAsState(if (value.isEmpty()) 1f else 0f, if (value.isEmpty()) tween(320, 60) else tween(180), label = "prompt")
                    Text(hint.ifEmpty { label }, Modifier.graphicsLayer { alpha = prompt; translationX = 16.dp.toPx() * (1f - prompt) }, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                } else Column(Modifier.weight(1f).padding(start = 16.dp, top = 10.dp, bottom = 10.dp)) {
                    Text(label, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    Box {
                        if (value.isEmpty() && hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, maxLines = if (lines == 1) 1 else lines, overflow = TextOverflow.Ellipsis)
                        inner()
                    }
                }
                if (onShow != null) IconBtn(if (shown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (shown) "隐藏密码" else "显示密码", onShow)
            }
        }
        if (error != null) Text(error, Modifier.padding(start = 16.dp, top = 4.dp), style = MaterialTheme.typography.bodySmall, color = scheme.error)
        else if (counter) Text("${value.length} / $max", Modifier.align(Alignment.End).padding(top = 4.dp), style = Mono, color = scheme.onSurfaceVariant)
    }
}

// ---------- 资源行 ----------

@Composable
fun ResIcon(cover: String, size: Dp) = Box(
    Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).border(1.dp, LocalExtra.current.ring.copy(alpha = 0.05f), CircleShape), Alignment.Center
) {
    Icon(Icons.Outlined.Inventory2, null, Modifier.size(size * 0.43f), LocalExtra.current.keyText)
    if (cover.isNotEmpty()) AsyncImage(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}

@Composable
fun Tag(text: String, solid: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text, (if (solid) Modifier.background(scheme.inverseSurface, RoundedCornerShape(6.dp)) else Modifier.border(1.dp, scheme.outline, RoundedCornerShape(6.dp))).padding(horizontal = 6.dp, vertical = 1.dp),
        style = MaterialTheme.typography.labelMedium, color = if (solid) scheme.inverseOnSurface else scheme.onSurfaceVariant, maxLines = 1
    )
}

@Composable
fun Highlighted(text: String, keyword: String) = Text(
    buildAnnotatedString {
        append(text)
        highlightRanges(text, keyword).forEach { addStyle(SpanStyle(background = MaterialTheme.colorScheme.tertiaryContainer, color = MaterialTheme.colorScheme.onTertiaryContainer, fontWeight = FontWeight.Medium), it.first, it.last + 1) }
    }, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResourceRow(
    item: Resource, category: String?, onClick: () -> Unit, onTag: (String) -> Unit, modifier: Modifier = Modifier, keyword: String = "", selected: Boolean = false, margin: Dp = if (LocalWide.current == Wide.Compact) 16.dp else 8.dp
) {
    val scheme = MaterialTheme.colorScheme
    val sub = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant
    Row(
        modifier.fillMaxWidth().padding(horizontal = margin, vertical = 4.dp).tapCard(tint = if (selected) scheme.secondaryContainer else LocalExtra.current.glass, onClick = onClick)
            .testTag("res").heightIn(min = 76.dp).padding(horizontal = 12.dp, vertical = 10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically
    ) {
        ResIcon(item.cover, 56.dp)
        Column(Modifier.weight(1f)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Highlighted(item.title, keyword)
                if (isNew(item.createTime)) Tag("新", solid = true)
                if (item.isTop) Tag("置顶")
                if (item.hasSite) Tag("官网")
            }
            Text(
                listOfNotNull(category, item.version.takeIf { it.isNotEmpty() }?.let { "v$it" }, "${formatCount(item.views)} 次浏览").joinToString(" | "),
                style = MaterialTheme.typography.bodyMedium, color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (item.tags.isNotEmpty()) FlowRow(Modifier.padding(top = 2.dp), Arrangement.spacedBy(4.dp), Arrangement.spacedBy(4.dp)) {
                item.tags.take(3).forEach { tag ->
                    Text(
                        tag, Modifier.clip(CircleShape).clickable(onClickLabel = "搜索$tag") { onTag(tag) }.background(LocalExtra.current.track).padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium, color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (item.size.isNotEmpty()) Text(item.size, style = Mono, color = sub)
    }
}

/** 等新内容时旧列表慢慢变暗；很快就到的话看不出来 */
@Composable
fun dimming(waiting: Boolean): State<Float> = animateFloatAsState(if (waiting) 0.4f else 1f, if (waiting) tween(300, 250) else tween(200), label = "dim")

/** 列表内容换了时：还在的卡片滑到新位置，走的淡出，新来的淡入 */
fun LazyItemScope.glide(dim: State<Float>? = null) =
    Modifier.animateItem(tween(300), tween(420, easing = Glide), tween(180)).then(if (dim == null) Modifier else Modifier.graphicsLayer { alpha = dim.value })

/** 宽屏时两列 */
fun LazyListScope.resourceRows(items: List<Resource>, columns: Int, dim: State<Float>, prefix: String = "", row: @Composable (Resource, Modifier) -> Unit) =
    items.chunked(columns).forEach { pair ->
        item(prefix + pair[0].id, "row") {
            if (columns == 1) row(pair[0], glide(dim)) else Row(glide(dim).padding(horizontal = 16.dp)) {
                pair.forEach { row(it, Modifier.weight(1f)) }
                if (pair.size < columns) Spacer(Modifier.weight(1f))
            }
        }
    }

// ---------- 状态 ----------

enum class Empty(val icon: ImageVector, val text: String, val tip: String) {
    None(Icons.Outlined.Inventory2, "这里还是空的", "管理员正在整理资源，过会儿再来看"),
    Search(Icons.Rounded.SearchOff, "没有找到相关资源", "换个说法，或者换个分类试试"),
    Error(Icons.Rounded.CloudOff, "加载失败", "检查一下网络，再试一次")
}

@Composable
fun EmptyState(kind: Empty = Empty.None, text: String = kind.text, tip: String = kind.tip, action: String? = if (kind == Empty.Error) "重新加载" else null, onAction: () -> Unit = {}) =
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // 一大一小两颗玻璃泡，和启动封面呼应
        Box(Modifier.size(116.dp, 100.dp)) {
            Box(Modifier.size(92.dp).prism(46.dp), Alignment.Center) { Icon(kind.icon, null, Modifier.size(32.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
            Spacer(Modifier.align(Alignment.BottomEnd).size(28.dp).prism(14.dp))
        }
        Text(text, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(tip, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) SmallButton(action, onAction, Modifier.padding(top = 20.dp))
    }

/** 占位的玻璃卡片，大小和资源卡片一样，内容到了不会跳。明暗从上往下一张张荡过去 */
@Composable
fun Skeleton(rows: Int = 5, modifier: Modifier = Modifier) {
    val bar = LocalExtra.current.track.let { it.copy(alpha = it.alpha * 1.8f) }
    val wave by rememberInfiniteTransition(label = "wave").animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), "wave")
    Column(modifier.semantics { contentDescription = "正在加载" }) {
        repeat(rows) { i ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = LocalWide.current.margin, vertical = 4.dp).prism().height(96.dp).padding(horizontal = 12.dp)
                    .graphicsLayer { alpha = 0.7f + 0.3f * cos(2 * PI.toFloat() * (wave - i * 0.13f)) },
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically
            ) {
                Box(Modifier.size(56.dp).background(bar, CircleShape))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.fillMaxWidth(0.5f).height(16.dp).background(bar, CircleShape))
                    Box(Modifier.fillMaxWidth(0.8f).height(12.dp).background(bar, CircleShape))
                }
            }
        }
    }
}

/** 分页列表页的通用外形：骨架 / 出错 / 空 / 列表 */
@Composable
fun <T> PagedColumn(
    paged: Paged<T>, key: (T) -> String, emptyText: String, emptyTip: String, state: LazyListState = rememberLazyListState(),
    header: (@Composable () -> Unit)? = null, bottomPadding: Dp = 0.dp, row: @Composable (T) -> Unit
) {
    LoadMore(state, paged)
    val dim = dimming(paged.waiting)
    LazyColumn(
        Modifier.fillMaxSize(), state,
        PaddingValues(bottom = bottomPadding + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
    ) {
        if (header != null) item(key = "header") { header() }
        when {
            paged.loading -> item(key = "skeleton") { Skeleton(modifier = glide()) }
            paged.error -> item(key = "error") { EmptyState(Empty.Error) { paged.reset() } }
            paged.items.isEmpty() -> item(key = "empty") { Box(glide(dim)) { EmptyState(text = emptyText, tip = emptyTip) } }
            else -> {
                items(paged.items.size, { key(paged.items[it]) }, { "row" }) { Box(glide(dim)) { row(paged.items[it]) } }
                pagedFooter(paged)
            }
        }
    }
}


// ---------- 弹层 ----------

/** 在弹层里调用：先滑下去再关，直接改状态会一下子消失 */
val LocalClose = staticCompositionLocalOf<() -> Unit> { error("不在弹层里") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val extra = LocalExtra.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(
        onClose, sheetState = state, containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface,
        scrimColor = extra.scrim, tonalElevation = 0.dp, dragHandle = null
    ) {
        // 离开屏幕边缘，浮起来的一整片玻璃
        Column(Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp).fillMaxWidth().liquidGlass(LocalBackdrop.current, 36.dp, extra.thick, 18.dp, lift = false).padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp, bottom = 14.dp).size(36.dp, 5.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f), CircleShape))
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            CompositionLocalProvider(LocalClose provides { scope.launch { state.hide() }.invokeOnCompletion { onClose() } }) { content() }
        }
    }
}

/** 从底部弹出的一列选项 */
@Composable
fun ActionSheet(title: String, options: List<String>, onClose: () -> Unit, danger: Int = -1, onPick: (Int) -> Unit) = Sheet(title, onClose) {
    val close = LocalClose.current
    LazyColumn(Modifier.padding(top = 8.dp)) {
        items(options.size) { i ->
            Box(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { close(); onPick(i) }.heightIn(min = 56.dp).padding(horizontal = 8.dp), Alignment.CenterStart) {
                Text(options[i], style = MaterialTheme.typography.bodyLarge, color = if (i == danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
fun GlobalOverlays() {
    val extra = LocalExtra.current
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
    Ui.dialog?.let { d ->
        Dialog({ Ui.dialog = null }) {
            Column(Modifier.widthIn(max = 360.dp).fillMaxWidth().liquidGlass(LocalBackdrop.current, 32.dp, extra.thick, 18.dp, lift = false).padding(24.dp)) {
                Text(d.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                Text(d.text, Modifier.padding(top = 12.dp).weight(1f, false).verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(top = 24.dp), Arrangement.spacedBy(8.dp)) {
                    if (d.dismiss != null) LineButton(d.dismiss, { Ui.dialog = null }, Modifier.weight(1f))
                    MainButton(d.confirm, { Ui.dialog = null; d.onConfirm() }, Modifier.weight(1f), danger = d.danger)
                }
            }
        }
    }
    Ui.preview?.let { (urls, start) -> ImagePreview(urls, start) { Ui.preview = null } }
    Ui.busy?.let { text ->
        Dialog({}, DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
            Row(Modifier.liquidGlass(LocalBackdrop.current, 28.dp, extra.thick, 18.dp, lift = false).padding(24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp), MaterialTheme.colorScheme.onSurface, 2.5.dp)
                Text(text, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
}

/** 看大图：左右滑切换，双指或双击放大 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ImagePreview(urls: List<String>, start: Int, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    val pager = rememberPagerState(start) { urls.size }
    var zoomed by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, userScrollEnabled = !zoomed) { i ->
            var scale by remember { mutableFloatStateOf(1f) }
            var pan by remember { mutableStateOf(Offset.Zero) }
            fun zoom(to: Float) { scale = to.coerceIn(1f, 5f); if (scale == 1f) pan = Offset.Zero; zoomed = scale > 1f }
            LaunchedEffect(pager.settledPage) { if (pager.settledPage != i) { scale = 1f; pan = Offset.Zero } }
            val transform = rememberTransformableState { z, p, _ -> zoom(scale * z); if (scale > 1f) pan += p }
            AsyncImage(
                urls[i], "第 ${i + 1} 张图",
                Modifier.fillMaxSize().transformable(transform, canPan = { scale > 1f })
                    .pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoom(if (scale > 1f) 1f else 2.5f) }, onTap = { onClose() }) }
                    .graphicsLayer { scaleX = scale; scaleY = scale; translationX = pan.x; translationY = pan.y },
                contentScale = ContentScale.Fit
            )
        }
        IconBtn(Icons.Rounded.Close, "关闭", onClose, Color.White, Modifier.statusBarsPadding().padding(4.dp))
        if (urls.size > 1) Text("${pager.currentPage + 1} / ${urls.size}", Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(24.dp), Color.White, style = Mono)
    }
}
