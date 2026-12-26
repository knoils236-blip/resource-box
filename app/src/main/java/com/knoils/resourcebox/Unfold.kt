package com.knoils.resourcebox

import android.net.Uri
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder
import androidx.navigation.compose.composable
import kotlinx.coroutines.flow.first

// 点卡片进详情、点圆钮去求资源：卡片或圆钮原地长大成整页，返回时缩回去。

const val DETAIL = "detail/{id}"
const val REQUEST = "request"
const val UNFOLD = 560
val Glide = CubicBezierEasing(0.4f, 0f, 0.1f, 1f)

/** 页面过渡共用的弹簧：不回弹，起步柔、收尾长。中途返回时会顺着当前速度折回去，不会突然变速 */
fun <T> settle(threshold: T? = null) = spring(1f, 150f, threshold)

/** 页面是从哪张卡片点开的。item 是列表里已有的信息，详情没加载完时先显示 */
class Origin(val card: Rect, val item: Resource?) {
    /** 进入和返回时才展开、收拢；从详情再打开别的页面时不动 */
    var folding = true
}

private val origins = HashMap<String, Origin>()
private var tapped: Rect? = null

/** 详情按资源编号记，求资源页只有一个，按路由记 */
val NavBackStackEntry.origin get() = when (destination.route) { DETAIL -> origins[arguments!!.getString("id")]; REQUEST -> origins[REQUEST]; else -> null }

/** 执行点击，其间打开的页面会从 card 展开 */
fun fromCard(card: Rect?, onClick: () -> Unit) { tapped = card; onClick(); tapped = null }

fun NavHostController.detail(id: String, item: Resource? = null, options: NavOptionsBuilder.() -> Unit = {}) {
    mark(id, item)
    navigate("detail/${Uri.encode(id)}", options)
}

fun NavHostController.request() { mark(REQUEST, null); navigate(REQUEST) }

private fun mark(key: String, item: Resource?) {
    val card = tapped
    if (card == null) origins.remove(key) else origins[key] = Origin(card, item)
}

/** 能从卡片展开的页面 */
fun NavGraphBuilder.unfolding(route: String, page: @Composable (NavBackStackEntry, Unfolding) -> Unit) = composable(
    route,
    enterTransition = { targetState.origin?.let { it.folding = true; EnterTransition.None } },
    exitTransition = { initialState.origin?.folding = false; null },
    popEnterTransition = { targetState.origin?.folding = false; null },
    popExitTransition = { initialState.origin?.let { it.folding = true; ExitTransition.None } }
) { entry -> Unfold(entry.origin) { page(entry, it) } }

/** 大卡片里的一行、圆钮：点开的页面从这里展开 */
@Composable
fun Modifier.tapRow(role: Role? = null, onClick: () -> Unit): Modifier {
    var card by remember { mutableStateOf<Rect?>(null) }
    return onGloballyPositioned { card = it.boundsInRoot() }.clickable(role = role) { fromCard(card, onClick) }
}

/** left 从 1 到 0：离完全展开还差多少。settled 之后再放正文，免得排版和创建网页时卡住动画 */
class Unfolding(val card: Rect?, val settled: Boolean, val left: () -> Float)

val Unfolded = Unfolding(null, true) { 0f }

private class Window(val r: Rect, val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rounded(RoundRect(r, CornerRadius(radius)))
}

@Composable
private fun AnimatedVisibilityScope.Unfold(origin: Origin?, page: @Composable (Unfolding) -> Unit) {
    if (origin == null) return page(Unfolded)
    val away = if (origin.folding) 0f else 1f
    // 默认剩 1% 就算到位，整页的 1% 有二十多像素，会看到最后跳一下
    val open by transition.animateFloat({ settle(0.0005f) }, "open") { if (it == EnterExitState.Visible) 1f else away }
    var settled by remember { mutableStateOf(!origin.folding) }
    // 剩下的几像素肉眼看不出在动，不必等弹簧完全停住才放正文
    LaunchedEffect(Unit) { snapshotFlow { open > 0.99f }.first { it }; settled = true }
    var at by remember { mutableStateOf(Offset.Zero) }
    val extra = LocalExtra.current
    val window = { size: Size -> Window(lerp(origin.card.translate(-at), size.toRect(), open), 24f * (1f - open)) }
    Box(
        Modifier.fillMaxSize().onGloballyPositioned { at = it.positionInRoot() }.graphicsLayer {
            // 刚离开和快回到卡片时，与原来的卡片互相淡入淡出
            alpha = (open / 0.3f).coerceAtMost(1f)
            clip = open < 1f
            if (open < 1f) shape = window(size).let { Window(it.r, it.radius * density) }
        }.drawWithContent {
            drawContent()
            if (open < 1f) {
                val w = window(size)
                val round = CornerRadius(w.radius.dp.toPx())
                drawRoundRect(extra.glass.copy(alpha = extra.glass.alpha * (1f - open)), w.r.topLeft, w.r.size, round)
                drawRoundRect(extra.rim.copy(alpha = extra.rim.alpha * (1f - open)), w.r.topLeft, w.r.size, round, style = Stroke(2.dp.toPx()))
            }
        }
    ) { page(Unfolding(origin.card.translate(-at), settled) { 1f - open }) }
}
