package com.knoils.resourcebox

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy as LayerCompositing
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.graphics.RenderEffect as AndroidEffect

// 液态玻璃。浮在内容上方的（导航、搜索框、弹层）用 liquidGlass，边缘会折射背后的画面；
// 直接铺在流动背景上的卡片用 prism，边缘折射靠重算背景，不用逐个取景，要磨砂效果时用 frost；卡片里面的按钮、输入框用 glass。

/** 一层可以被玻璃折射的画面 */
class Backdrop(val layer: GraphicsLayer) {
    var at by mutableStateOf(Offset.Zero)
    /** 滚动只移动列表项，不会重画这一层，所以要主动通知玻璃重新取景 */
    var tick by mutableIntStateOf(0)
    val onScroll = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset { if (consumed != Offset.Zero) tick++; return Offset.Zero }
    }
}

@Composable
fun rememberBackdrop(): Backdrop { val layer = rememberGraphicsLayer(); return remember(layer) { Backdrop(layer) } }

/** 整个界面，给弹层和对话框折射用 */
val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

private val CAN_BLUR = Build.VERSION.SDK_INT >= 31

/** 把自己画的内容同时录进 b。折射它的玻璃必须放在外面，不能放在它里面 */
fun Modifier.backdrop(b: Backdrop): Modifier = if (!CAN_BLUR) this else onGloballyPositioned { b.at = it.positionOnScreen() }.nestedScroll(b.onScroll).drawWithContent {
    b.layer.record { this@drawWithContent.drawContent() }
    drawLayer(b.layer)
}

/** 圆角玻璃片当成凸透镜：越靠边弯得越厉害，红蓝光偏折略有差别，边上会带一点色散 */
private const val LENS = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float depth;
uniform float bend;
half4 main(float2 xy) {
    float2 c = size * 0.5;
    float2 p = xy - c;
    float2 q = abs(p) - c + float2(radius);
    float d = min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - radius;
    float t = clamp(1.0 + d / depth, 0.0, 1.0);
    float2 n = (q.x > 0.0 && q.y > 0.0) ? normalize(q) : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    float2 shift = -n * sign(p) * (1.0 - sqrt(1.0 - t * t)) * bend;
    half4 g = content.eval(xy + shift);
    g.r = content.eval(xy + shift * 1.15).r;
    g.b = content.eval(xy + shift * 0.85).b;
    half gray = dot(g.rgb, half3(0.2126, 0.7152, 0.0722));
    g.rgb = clamp(mix(half3(gray), g.rgb, 1.35), 0.0, 1.0);
    return g;
}
"""

@RequiresApi(31)
private fun lensEffect(size: Size, radius: Float, blur: Float, depth: Float, bend: Float): RenderEffect {
    val blurred = AndroidEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)
    if (Build.VERSION.SDK_INT < 33) return blurred.asComposeRenderEffect()
    val shader = lensShader!!
    shader.setFloatUniform("size", size.width, size.height)
    shader.setFloatUniform("radius", radius)
    shader.setFloatUniform("depth", depth)
    shader.setFloatUniform("bend", bend)
    return AndroidEffect.createChainEffect(AndroidEffect.createRuntimeShaderEffect(shader, "content"), blurred).asComposeRenderEffect()
}

/** 玻璃表面：染色、顶部反光、左上和右下最亮的边缘高光。渐变只在大小变化时重建，滚动时直接复用 */
private fun CacheDrawScope.surface(radius: Float, tint: Color, extra: Extra, edge: Color = extra.edge): DrawScope.() -> Unit {
    val r = size.toRect()
    val round = CornerRadius(minOf(radius, r.minDimension / 2))
    val line = 1.dp.toPx()
    val shine = Brush.verticalGradient(0f to extra.shine, 1f to extra.shine.copy(alpha = 0f), endY = minOf(r.center.y, 64.dp.toPx()))
    val rim = Brush.linearGradient(0f to extra.rim, 0.3f to edge, 0.7f to edge, 1f to extra.rim.copy(alpha = extra.rim.alpha * 0.7f), start = r.topLeft, end = r.bottomRight)
    val stroke = Stroke(line)
    return {
        drawRoundRect(tint, cornerRadius = round)
        drawRoundRect(shine, cornerRadius = round)
        drawRoundRect(rim, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(round.x - line / 2), style = stroke)
    }
}

/** 页面里的玻璃片 */
@Composable
fun Modifier.glass(radius: Dp = 24.dp, tint: Color = LocalExtra.current.glass): Modifier {
    val extra = LocalExtra.current
    return clip(RoundedCornerShape(radius)).drawWithCache { val face = surface(radius.toPx(), tint, extra); onDrawBehind { face() } }
}

// 编译一次着色器要几毫秒，每张卡片各编一份，滚出新卡片时就会顿一下。每次画之前都会重设全部参数，所以可以共用
private val prismShader by lazy { if (Build.VERSION.SDK_INT >= 33) RuntimeShader(PRISM) else null }
private val lensShader by lazy { if (Build.VERSION.SDK_INT >= 33) RuntimeShader(LENS) else null }

/** 直接铺在流动背景上的玻璃：边缘会把背后的褶皱掰弯。叠在别的玻璃上时用 glass。Android 13 以下没有折射 */
@Composable
fun Modifier.prism(radius: Dp = 24.dp, tint: Color = LocalExtra.current.glass, lift: Boolean = false, squeeze: () -> Float = { 0f }): Modifier {
    val extra = LocalExtra.current
    val base = if (lift) shade(radius, extra.shade) else this
    if (Build.VERSION.SDK_INT < 33) return base.glass(radius, tint)
    val folds = LocalFolds.current
    var at by remember { mutableStateOf(Offset.Zero) }
    return base.onGloballyPositioned { at = it.positionInRoot() }.clip(RoundedCornerShape(radius)).drawWithCache {
        val shader = prismShader!!
        val brush = ShaderBrush(shader)
        val face = surface(radius.toPx(), tint, extra, extra.rim.copy(alpha = extra.rim.alpha * 0.6f))
        onDrawBehind {
            shader.cloth(folds.window, folds.seconds, folds.hues(extra))
            shader.setFloatUniform("at", at.x, at.y)
            shader.setFloatUniform("card", size.width, size.height)
            shader.setFloatUniform("radius", minOf(radius.toPx(), size.minDimension / 2))
            shader.setFloatUniform("depth", minOf(22.dp.toPx(), size.minDimension / 2))
            shader.setFloatUniform("bend", minOf(44.dp.toPx(), size.minDimension / 2) * (1f + 0.3f * squeeze()))
            drawRect(brush)
            face()
        }
    }
}

/** 磨砂面的细颗粒，一小块随机明暗点平铺 */
private val grain by lazy {
    val side = 128
    val random = Random(7)
    val dots = IntArray(side * side) { val v = random.nextInt(-14, 15); if (v > 0) v shl 24 or 0xFFFFFF else -v shl 24 }
    ShaderBrush(ImageShader(Bitmap.createBitmap(dots, side, side, Bitmap.Config.ARGB_8888).asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
}

/** 直接铺在流动背景上的磨砂玻璃：背后的褶皱糊成柔光，看不清轮廓。Android 12 以下糊不了，用更实的底色代替 */
@Composable
fun Modifier.frost(radius: Dp): Modifier {
    val extra = LocalExtra.current
    val folds = LocalFolds.current
    val haze = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }
    val tint = if (CAN_BLUR) extra.glass.copy(alpha = extra.glass.alpha * 1.6f) else extra.thick
    return shade(radius, extra.shade).onGloballyPositioned { at = it.positionInRoot() }.clip(RoundedCornerShape(radius)).drawWithCache {
        val face = surface(radius.toPx(), tint, extra)
        val blur = 30.dp.toPx() / COARSE
        haze.renderEffect = if (CAN_BLUR) BlurEffect(blur, blur, TileMode.Clamp) else null
        onDrawBehind {
            folds.seconds   // 背景每动一下就重新取景
            haze.record(size = IntSize(ceil(size.width / COARSE).toInt(), ceil(size.height / COARSE).toInt())) { translate(-at.x / COARSE, -at.y / COARSE) { drawLayer(folds.layer) } }
            scale(COARSE, COARSE, Offset.Zero) { drawLayer(haze) }
            face()
            drawRect(grain)
        }
    }
}

/** 可以点的 prism 卡片：按下时微微往里沉，手指那一侧略深，玻璃跟着弯一点，松手平稳回来 */
@Composable
fun Modifier.tapCard(radius: Dp = 24.dp, tint: Color = LocalExtra.current.glass, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val scope = rememberCoroutineScope()
    val press = remember { Animatable(0f) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var click by remember { mutableStateOf<Job?>(null) }
    var card by remember { mutableStateOf<Rect?>(null) }
    LaunchedEffect(source) {
        val down = suspend { if (press.value < 1f) press.animateTo(1f, tween(90)) }
        val up = suspend { press.animateTo(0f, spring(0.85f, 380f)) }
        source.interactions.collect {
            when (it) {
                is PressInteraction.Press -> { finger = it.pressPosition; launch { down() } }
                // 轻点时按下和松开几乎同时到，先沉到底再弹回，否则看不出来
                is PressInteraction.Release -> launch { down(); up() }
                is PressInteraction.Cancel -> launch { up() }
            }
        }
    }
    return onGloballyPositioned { card = it.boundsInRoot() }.graphicsLayer {
        val p = press.value
        scaleX = 1f - 0.018f * p
        scaleY = scaleX
        rotationX = -1.2f * p * (finger.y / size.height * 2 - 1).coerceIn(-1f, 1f)
        rotationY = 1.2f * p * (finger.x / size.width * 2 - 1).coerceIn(-1f, 1f)
    }.prism(radius, tint, squeeze = { press.value }).clickable(source, ripple()) {
        // 等卡片沉下去再跳转，页面切得太快就看不到按压了
        if (click?.isActive != true) click = scope.launch { if (press.value < 0.9f) delay(60); fromCard(card, onClick) }
    }
}

/** 屏幕上有几个网页。网页同一帧只能画一次：玻璃取景时再画一遍，系统会按玻璃的大小裁掉网页的其余部分，正文就会一闪一闪 */
private var webs by mutableIntStateOf(0)

/** 网页在屏幕上时，浮在上方的玻璃只折射流动背景，不去取网页的画面 */
@Composable
fun WebOnScreen() = DisposableEffect(Unit) { webs++; onDispose { webs-- } }

/** 浮在 source 上方的玻璃。Android 13 起有折射，12 只有模糊，更早的版本用更实的底色代替 */
@Composable
fun Modifier.liquidGlass(source: Backdrop?, radius: Dp, tint: Color = LocalExtra.current.lens, blur: Dp = 5.dp, lift: Boolean = true): Modifier {
    val extra = LocalExtra.current
    val lens = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }
    // 自成一层：玻璃跟着滚动重画时，不会连累整个界面重录一遍
    val base = graphicsLayer().then(if (lift) Modifier.shade(radius, extra.shade) else Modifier).clip(RoundedCornerShape(radius))
    if (source == null || !CAN_BLUR) return base.drawWithCache { val face = surface(radius.toPx(), tint.copy(alpha = 0.94f), extra); onDrawBehind { face() } }
    val folds = LocalFolds.current
    val root = LocalBackdrop.current ?: source
    return base.onGloballyPositioned { at = it.positionOnScreen() }.drawWithCache {
        val r = minOf(radius.toPx(), size.minDimension / 2)
        lens.renderEffect = lensEffect(size, r, blur.toPx(), minOf(20.dp.toPx(), size.minDimension / 2), 26.dp.toPx())
        val face = surface(r, tint, extra)
        onDrawBehind {
            if (webs > 0) {
                folds.seconds   // 背景每动一下就重新取景
                val shift = root.at - at
                lens.record { translate(shift.x, shift.y) { scale(COARSE, COARSE, Offset.Zero) { drawLayer(folds.layer) } } }
            } else {
                source.tick
                val shift = source.at - at
                lens.record { translate(shift.x, shift.y) { drawLayer(source.layer) } }
            }
            drawLayer(lens)
            face()
        }
    }
}

/** 玻璃投下的柔和阴影，只画在外侧，免得透过玻璃看见一块黑 */
private fun Modifier.shade(radius: Dp, color: Color) = drawWithCache {
    val shape = Path().apply { addRoundRect(RoundRect(size.toRect(), CornerRadius(minOf(radius.toPx(), size.minDimension / 2)))) }
    val paint = Paint().apply { this.color = color; asFrameworkPaint().maskFilter = BlurMaskFilter(18.dp.toPx(), BlurMaskFilter.Blur.NORMAL) }
    onDrawBehind { clipPath(shape, ClipOp.Difference) { translate(top = 6.dp.toPx()) { drawIntoCanvas { it.drawPath(shape, paint) } } } }
}

/** 按下时缩一点，松开弹回 */
@Composable
fun Modifier.squish(source: InteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.95f else 1f, spring(0.45f, 700f), label = "squish")
    return graphicsLayer { scaleX = s; scaleY = s }
}

/** 胶囊和身后的液滴融成一个形状：靠近时鼓出细颈，拉远了就断开。只在 bar 范围内显示，光晕可以洒到外面 */
private const val GOO = """
uniform float2 bar;
uniform float4 body;
uniform float3 drop;
uniform float neck;
uniform float glow;
layout(color) uniform half4 left;
layout(color) uniform half4 mid;
layout(color) uniform half4 right;
float box(float2 p, float4 r) {
    float2 h = (r.zw - r.xy) * 0.5;
    float k = min(h.x, h.y);
    float2 q = abs(p - (r.xy + r.zw) * 0.5) - h + float2(k);
    return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - k;
}
half4 main(float2 xy) {
    float a = box(xy, body);
    float b = length(xy - drop.xy) - drop.z;
    float m = max(neck - abs(a - b), 0.0) / neck;
    float d = min(a, b) - m * m * neck * 0.25;
    float2 uv = clamp((xy - body.xy) / (body.zw - body.xy), 0.0, 1.0);
    float4 c = mix(float4(left), float4(mid), smoothstep(0.0, 0.55, uv.x));
    c = mix(c, float4(right), smoothstep(0.6, 1.0, uv.x));
    float3 rgb = mix(c.rgb, float3(1.0), 0.42 * (1.0 - smoothstep(0.0, 0.32, uv.y)));
    rgb = rgb * (1.0 - 0.1 * smoothstep(0.72, 1.0, uv.y));
    float fill = c.a * clamp(0.5 - d, 0.0, 1.0) * clamp(0.5 - box(xy, float4(0.0, 0.0, bar)), 0.0, 1.0);
    float halo = 0.0;
    if (glow > 0.0) { halo = 0.3 * exp(-max(d, 0.0) / (glow * 0.32)) * (1.0 - smoothstep(glow * 0.4, glow, d)); }
    float shine = halo * (1.0 - fill);
    return half4(half3(rgb * fill + float3(mid.rgb) * shine), half(fill + shine));
}
"""

/** 液体滑块的状态：前沿先冲过去再弹回，后沿慢一点，身后甩出一颗越来越小的液滴，追上后融进去 */
class Blob {
    val start = Animatable(0f)
    val end = Animatable(0f)
    private val chase = Animatable(1f)
    private var from by mutableFloatStateOf(0f)
    private var to by mutableFloatStateOf(0f)
    var ready by mutableStateOf(false)
        private set
    val chased get() = chase.value
    val drop get() = from + (to - from) * chase.value
    /** 出发时和胶囊端头一样大，所以看不出是突然冒出来的 */
    fun dropRadius(half: Float) = half * (1f - 0.92f * chase.value)

    suspend fun flowTo(a: Float, b: Float, half: Float) {
        if (!ready) { start.snapTo(a); end.snapTo(b); to = (a + b) / 2; ready = true; return }
        val ahead = b > end.value
        from = if (ahead) start.value + half else end.value - half
        to = (a + b) / 2
        chase.snapTo(0f)
        val lead = spring<Float>(0.6f, 324f)
        val lag = spring<Float>(0.75f, 324f)
        coroutineScope {
            launch { start.animateTo(a, if (ahead) lag else lead) }
            launch { end.animateTo(b, if (ahead) lead else lag) }
            launch { chase.animateTo(1f, tween(720, easing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f))) }
        }
    }

    /** x 处被液体盖住多少，0 到 1 */
    fun cover(x: Float, half: Float, soft: Float) =
        (0.5f + maxOf(minOf(x - start.value, end.value - x), dropRadius(half) - abs(x - drop)) / soft).coerceIn(0f, 1f)
}

/** 液体的颜色，从左到右；glow 是洒到外面的光晕宽度 */
class Liquid(val left: Color, val mid: Color, val right: Color, val glow: Dp = 0.dp)

val OnNeon = Color(0xFF0B0F04)

/** 在 spot 处画液体滑块，spot 换了就流过去。Android 13 以下没有融合的细颈，只有拉长和液滴 */
@Composable
fun Modifier.goo(blob: Blob, spot: Rect?, liquid: Liquid, vertical: Boolean = false): Modifier {
    LaunchedEffect(spot) {
        if (spot != null) { if (vertical) blob.flowTo(spot.top, spot.bottom, spot.minDimension / 2) else blob.flowTo(spot.left, spot.right, spot.minDimension / 2) }
    }
    val shader = remember { if (Build.VERSION.SDK_INT >= 33) RuntimeShader(GOO) else null }
    return drawBehind {
        if (spot == null || !blob.ready) return@drawBehind
        val a = blob.start.value
        val b = blob.end.value
        val long = if (vertical) spot.height else spot.width
        // 拉长时变细一点，像液体一样体积不变
        val thin = ((b - a) / long - 1f).coerceIn(0f, 0.2f) * 0.2f * spot.minDimension
        val body = if (vertical) Rect(spot.left + thin, a, spot.right - thin, b) else Rect(a, spot.top + thin, b, spot.bottom - thin)
        val r = blob.dropRadius(body.minDimension / 2)
        val at = if (vertical) Offset(body.center.x, blob.drop) else Offset(blob.drop, body.center.y)
        if (shader == null || Build.VERSION.SDK_INT < 33) {
            drawRoundRect(liquid.mid, body.topLeft, body.size, CornerRadius(body.minDimension / 2))
            if (blob.chased < 1f) drawCircle(liquid.mid, r, at)
            return@drawBehind
        }
        val glow = liquid.glow.toPx()
        shader.setFloatUniform("bar", size.width, size.height)
        shader.setFloatUniform("body", body.left, body.top, body.right, body.bottom)
        shader.setFloatUniform("drop", at.x, at.y, r)
        shader.setFloatUniform("neck", 16.dp.toPx() * (blob.chased * 5f).coerceIn(0.01f, 1f))
        shader.setFloatUniform("glow", glow)
        shader.setColorUniform("left", liquid.left.toArgb())
        shader.setColorUniform("mid", liquid.mid.toArgb())
        shader.setColorUniform("right", liquid.right.toArgb())
        drawRect(ShaderBrush(shader), Offset(-glow, -glow), Size(size.width + glow * 2, size.height + glow * 2))
    }
}

/** 像布料一样层层叠起的褶皱，缓慢翻卷：每道褶上沿有亮边，压在下一道上投出阴影 */
const val CLOTH = """
uniform float2 size;
uniform float time;
layout(color) uniform half4 shadow;
layout(color) uniform half4 cloth;
layout(color) uniform half4 rim;
float fold(float2 p) {
    float2 q = p;
    q += 0.34 * float2(sin(q.y * 1.7 + time * 0.31), cos(q.x * 1.3 - time * 0.23));
    q += 0.17 * float2(sin(q.y * 2.9 - time * 0.19 + 1.7), cos(q.x * 2.3 + time * 0.27 + 0.6));
    return 2.3 * q.y + 1.15 * sin(q.x * 1.9 + 0.4 + time * 0.11) * (0.55 + 0.5 * q.y) - 1.0 * q.x;
}
float2 slant(float2 p, float f) {
    float e = 0.004;
    return float2(fold(p + float2(e, 0.0)) - f, fold(p + float2(0.0, e)) - f) / e;
}
float3 shade(float2 p, float f, float2 g, float soft) {
    float slope = max(length(g), 0.4);
    float u = fract(f);
    float edge = u / slope;
    float gap = (1.0 - u) / slope;
    float light = dot(g / slope, float2(-0.35, -0.94)) * 0.5 + 0.5;
    float body = 0.62 - 0.30 * smoothstep(0.0, 1.0, u) + 0.16 * light;
    float dark = exp(-gap / 0.07) * (0.45 + 0.55 * smoothstep(-0.6, 0.8, sin(p.x * 2.1 + p.y * 1.3 + time * 0.13)));
    float lit = exp(-edge * edge / 0.0005);
    float v = clamp(body - 0.55 * dark, 0.0, 1.0);
    v = mix(v, 1.0, 0.75 * lit);
    v = mix(clamp(0.45 - 0.55 * dark, 0.0, 1.0), v, smoothstep(0.0, soft, edge));
    return v < 0.5 ? mix(shadow.rgb, cloth.rgb, v * 2.0) : mix(cloth.rgb, rim.rgb, v * 2.0 - 1.0);
}
"""
const val FOLDS = """$CLOTH
half4 main(float2 xy) {
    float s = 1.0 / min(size.x, size.y);
    float2 p = xy * s;
    float f = fold(p);
    return half4(half3(shade(p, f, slant(p, f), 1.5 * s)), 1.0);
}
"""

/** 卡片边缘的折射：不用截取背景，直接按弯折后的位置把褶皱再算一遍。中间不弯，留空透出后面的背景 */
private const val PRISM = """$CLOTH
uniform float2 at;
uniform float2 card;
uniform float radius;
uniform float depth;
uniform float bend;
half4 main(float2 xy) {
    float2 c = card * 0.5;
    float2 o = xy - c;
    float2 q = abs(o) - c + float2(radius);
    float d = min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - radius;
    float t = clamp(1.0 + d / depth, 0.0, 1.0);
    if (t <= 0.0) { return half4(0.0); }
    float2 n = (q.x > 0.0 && q.y > 0.0) ? normalize(q) : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    float s = 1.0 / min(size.x, size.y);
    float2 shift = -n * sign(o) * (1.0 - sqrt(1.0 - 0.97 * t * t)) * bend * s;
    float2 p = (at + xy) * s + shift;
    float f = fold(p);
    float2 g = slant(p, f);
    float split = dot(g, shift) * 0.14;
    float soft = (1.5 + 5.0 * t * t) * s;
    float3 rgb = float3(shade(p, f + split, g, soft).r, shade(p, f, g, soft).g, shade(p, f - split, g, soft).b);
    return half4(half3(rgb), 1.0);
}
"""

/** 褶皱的暗处、本色和亮边 */
class Hues(val shadow: Color, val base: Color, val crest: Color) {
    fun toward(o: Hues, t: Float) = if (t == 0f) this else Hues(lerp(shadow, o.shadow, t), lerp(base, o.base, t), lerp(crest, o.crest, t))
}
// 验证码对上、没对上时背景染的颜色。字直接压在上面，浅色配深字，深色配白字
private val Good = Hues(Color(0xFF7DB82E), Color(0xFFA9E04B), Color(0xFFEBFAC4)) to Hues(Color(0xFF0B2A05), Color(0xFF2C6B0B), Color(0xFF6FB81F))
private val Bad = Hues(Color(0xFFE0604A), Color(0xFFFF8F72), Color(0xFFFFE2D3)) to Hues(Color(0xFF2C0505), Color(0xFF8E1D12), Color(0xFFDB5633))

/** 整个窗口共用的流动背景。只在根布局画一次，各处取自己那一块，拼起来没有接缝 */
class Folds(val layer: GraphicsLayer) {
    var seconds by mutableFloatStateOf(0f)
    var window by mutableStateOf(Size(1f, 1f))
    /** true 染绿，false 染红，null 是原色 */
    var mood by mutableStateOf<Boolean?>(null)
    val good = Animatable(0f)
    val bad = Animatable(0f)
    fun hues(extra: Extra) = extra.cloth.toward(if (extra.dark) Good.second else Good.first, good.value).toward(if (extra.dark) Bad.second else Bad.first, bad.value)
    /** 上次滚动的时刻 */
    var scrolled = 0L
        private set
    /** 切页面时背景也停约半秒，把每一帧让给过渡动画 */
    fun rest() { scrolled = System.nanoTime() + 350_000_000 }
    val onScroll = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset { scrolled = System.nanoTime(); return Offset.Zero }
    }
}

@RequiresApi(33)
fun RuntimeShader.cloth(size: Size, seconds: Float, hues: Hues) {
    setFloatUniform("size", size.width, size.height)
    setFloatUniform("time", seconds)
    setColorUniform("shadow", hues.shadow.toArgb())
    setColorUniform("cloth", hues.base.toArgb())
    setColorUniform("rim", hues.crest.toArgb())
}

val LocalFolds = staticCompositionLocalOf<Folds> { error("没有背景") }

/** 背景按一半分辨率画，动得慢，看不出差别，省一大半显卡开销 */
private const val COARSE = 2f

@Composable
fun rememberFolds(): Folds {
    val layer = rememberGraphicsLayer()
    val folds = remember(layer) { layer.compositingStrategy = LayerCompositing.Offscreen; Folds(layer) }
    LaunchedEffect(folds.mood) {
        launch { folds.good.animateTo(if (folds.mood == true) 1f else 0f, tween(600)) }
        launch { folds.bad.animateTo(if (folds.mood == false) 1f else 0f, tween(600)) }
    }
    LaunchedEffect(folds) {
        var last = 0L
        var pace = 1f
        while (true) {
            delay(25)   // 每秒约 30 帧
            withFrameNanos { now ->
                val step = minOf((now - last) / 1e9f, 0.1f)
                // 滚动时背景先停住，把每一帧都让给列表；停手后再慢慢流起来
                pace = if (now - folds.scrolled < 150_000_000) 0f else minOf(1f, pace + step * 1.5f)
                // 系统里关掉动画时背景静止
                if (coroutineContext[MotionDurationScale]?.scaleFactor != 0f) folds.seconds += step * pace
                last = now
            }
        }
    }
    return folds
}

/** 只用在根布局：把背景画进共用的图层。Android 13 以下没有褶皱，是几团慢慢飘的柔光 */
@Composable
fun Modifier.paintFolds(folds: Folds): Modifier {
    val extra = LocalExtra.current
    val shader = remember { if (Build.VERSION.SDK_INT >= 33) RuntimeShader(FOLDS) else null }
    return nestedScroll(folds.onScroll).onSizeChanged { folds.window = it.toSize() }.drawBehind {
        val t = folds.seconds
        val area = Size(ceil(size.width / COARSE), ceil(size.height / COARSE))
        folds.layer.record(size = IntSize(area.width.toInt(), area.height.toInt())) {
            if (shader != null && Build.VERSION.SDK_INT >= 33) {
                shader.cloth(area, t, folds.hues(extra))
                drawRect(ShaderBrush(shader), size = area)
            } else {
                val hues = folds.hues(extra)
                drawRect(hues.base, size = area)
                listOf(hues.crest, hues.shadow, hues.crest).forEachIndexed { i, c ->
                    val center = Offset(area.width * (0.5f + 0.45f * sin(t * 0.2f + i * 2.1f)), area.height * (0.2f + 0.3f * i + 0.1f * cos(t * 0.15f + i)))
                    drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.7f), c.copy(alpha = 0f)), center, area.maxDimension * 0.4f), area.maxDimension * 0.4f, center)
                }
            }
        }
    }
}

/** 铺上流动背景 */
@Composable
fun Modifier.ambient(): Modifier {
    val folds = LocalFolds.current
    var at by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { at = it.positionInRoot() }.drawBehind {
        clipRect { translate(-at.x, -at.y) { scale(COARSE, COARSE, Offset.Zero) { drawLayer(folds.layer) } } }
    }
}

/** 顶上淡出，免得滚上来的内容和时间、电量叠在一起 */
@Composable
fun TopFade() {
    val mask = Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.95f), 0.6f to Color.Black.copy(alpha = 0.8f), 1f to Color.Transparent)
    Spacer(
        Modifier.fillMaxWidth().height(statusBar() + 20.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent { drawContent(); drawRect(mask, blendMode = BlendMode.DstIn) }.ambient()
    )
}

@Composable
fun statusBar(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

/** 可滚动内容的上下边缘柔化，不留一条硬切线 */
fun Modifier.fadeEdges(top: Dp = 8.dp, bottom: Dp = 0.dp) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    if (top > 0.dp) drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, top.toPx()), size = Size(size.width, top.toPx()), blendMode = BlendMode.DstIn)
    if (bottom > 0.dp) drawRect(
        Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - bottom.toPx(), size.height), Offset(0f, size.height - bottom.toPx()), Size(size.width, bottom.toPx()), blendMode = BlendMode.DstIn
    )
}
