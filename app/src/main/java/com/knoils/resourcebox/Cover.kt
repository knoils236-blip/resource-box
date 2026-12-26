package com.knoils.resourcebox

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.delay
import kotlin.coroutines.coroutineContext
import kotlin.math.cos
import kotlin.math.sin

// 启动封面：几团玻璃泡泡托着艺术字，背景就是主页的流动褶皱，所以散开后直接露出主页，没有接缝。
// 艺术字是逐笔画出来的矢量图 cover_*.xml，不是字体。

/** 封面停留多久、散开多久 */
const val COVER_STAY = 2500L
const val COVER_OPEN = 650

/** 四团泡泡，每团最多四个球融在一起。球面折射背后的褶皱，边缘发亮，里面有弯曲的窗光 */
private const val BUBBLES = """$CLOTH
uniform float3 ball[16];
uniform float fade;
uniform float day;
float band(float x, float a, float b, float soft) { return smoothstep(a - soft, a + soft, x) * (1.0 - smoothstep(b - soft, b + soft, x)); }
half4 main(float2 xy) {
    float s = 1.0 / min(size.x, size.y);
    float2 shift = float2(0.0);
    float inside = 0.0;
    float glow = 0.0;
    float dim = 0.0;
    for (int g = 0; g < 4; g++) {
        float d = 100000.0;
        float2 n = float2(0.0);
        float big = 1.0;
        for (int i = 0; i < 4; i++) {
            float3 b = ball[g * 4 + i];
            if (b.z > 0.5) {
                float2 v = xy - b.xy;
                float len = length(v);
                float e = len - b.z;
                float k = b.z * 0.85;
                float h = clamp(0.5 + 0.5 * (d - e) / k, 0.0, 1.0);
                d = mix(d, e, h) - k * h * (1.0 - h);
                n = mix(n, v / max(len, 1.0), h);
                big = mix(big, b.z, h);
            }
        }
        float a = clamp(0.5 - d, 0.0, 1.0);
        if (a > 0.0) {
            float u = clamp(1.0 + d / big, 0.0, 1.0);
            float2 m = n * u;
            float z = sqrt(max(1.0 - dot(m, m), 0.0));
            float2 r = 2.0 * z * m;
            float turn = float(g) * 1.3;
            float up = dot(n, float2(-0.45, -0.89));
            float edge = band(u, 0.93, 0.995, 0.03) * (0.35 + 0.65 * abs(up));
            float inner = band(u, 0.80, 0.835, 0.02) * smoothstep(0.1, 0.9, -up) * 0.5;
            float window = band(r.x + 0.25 * r.y, -0.86, -0.42, 0.05) * band(r.y - 0.2 * r.x, -0.72, -0.16, 0.05) * smoothstep(0.62, 0.8, u);
            float strip = band(r.x - 0.3 * r.y, 0.52, 0.64, 0.03) * band(r.y, -0.7, 0.62, 0.12) * smoothstep(0.7, 0.85, u);
            float smear = smoothstep(0.35, 0.9, sin(m.x * 5.0 + 2.2 * sin(m.y * 4.0 + turn + time * 0.4) + turn)) * (1.0 - u * u) * 0.16;
            glow += a * (0.95 * edge + inner + 0.6 * window + 0.42 * strip + smear + 0.16 * u * u * u);
            dim += a * (0.10 + 0.5 * band(u, 0.80, 1.0, 0.09));
            shift -= a * m * u * u * 0.16;
            inside = max(inside, a);
        }
    }
    if (inside <= 0.0) { return half4(0.0); }
    float2 p = xy * s + shift;
    float f = fold(p);
    float3 c = shade(p, f, slant(p, f), 0.02);
    c = c * (1.0 - min(dim, 0.75) * mix(0.75, 0.42, day));
    c = mix(c, float3(1.0), clamp(glow, 0.0, 1.0) * mix(0.9, 1.0, day));
    return half4(half3(c * inside * fade), half(inside * fade));
}
"""

/** 一种构图，用自己的格子单位，整体等比放到屏幕中间。balls 是 x、y、半径；lines 是椭圆的中心、半轴和倾角 */
private class Stage(val size: Size, val name: Rect, val pick: Rect, val hide: Rect, val side: Offset, val spark: Offset, val balls: FloatArray, val lines: List<FloatArray>)

private val TALL = Stage(
    Size(100f, 190f), Rect(9f, 22f, 95f, 61f), Rect(5f, 70f, 63f, 122f), Rect(35f, 124f, 97f, 176f), Offset(5f, 186f), Offset(88f, 171f),
    floatArrayOf(
        29f, 30f, 18f, 51f, 47f, 9f, 64f, 40f, 14f, 82f, 36f, 16f,
        24f, 83f, 18f, 21f, 105f, 18f, 47f, 95f, 17f, 37f, 113f, 12f,
        72f, 127f, 11f, 56f, 149f, 18f, 81f, 155f, 18f, 68f, 139f, 14f,
        17f, 180f, 6f, 23f, 183.5f, 4.5f, 0f, 0f, 0f, 0f, 0f, 0f
    ),
    listOf(floatArrayOf(58f, 62f, 76f, 26f, 24f), floatArrayOf(44f, 108f, 66f, 30f, -28f), floatArrayOf(60f, 128f, 54f, 70f, 12f))
)
private val WIDE = Stage(
    Size(150f, 108f), Rect(70f, 10f, 137f, 41f), Rect(20f, 38f, 71f, 83f), Rect(74f, 48f, 126f, 91f), Offset(8f, 100f), Offset(128f, 78f),
    floatArrayOf(
        73f, 24f, 13f, 88f, 37f, 6.5f, 100f, 29f, 11.5f, 117f, 26f, 13.5f,
        37f, 48f, 15f, 33f, 66f, 15f, 56f, 59f, 14.5f, 47f, 73f, 10f,
        104f, 52f, 9f, 88f, 69f, 15f, 111f, 74f, 15.5f, 99f, 61f, 11f,
        41f, 97f, 5f, 46.5f, 99.5f, 4f, 0f, 0f, 0f, 0f, 0f, 0f
    ),
    listOf(floatArrayOf(104f, 22f, 58f, 30f, 18f), floatArrayOf(84f, 44f, 78f, 17f, 6f), floatArrayOf(96f, 70f, 74f, 38f, -10f))
)

private fun ramp(t: Float, from: Float, to: Float): Float { val x = ((t - from) / (to - from)).coerceIn(0f, 1f); return x * x * (3f - 2f * x) }

/** 冒出来时略微鼓过头再回来 */
private fun pop(t: Float): Float { val x = t.coerceIn(0f, 1f) - 1f; return 1f + 2.4f * x * x * x + 1.4f * x * x }

/** 还没登录时停在封面上等人点。样子和导航条里选中的那颗霓虹液滴一致 */
@Composable
fun GetStarted(leave: () -> Float, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val blob = remember { Blob() }
    var spot by remember { mutableStateOf<Rect?>(null) }
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(1400); shown.animateTo(1f, spring(0.6f, 260f)) }   // 等字都写完
    Box(
        // 外面留出一圈，淡入淡出时光晕才不会被切掉
        modifier.graphicsLayer { alpha = shown.value.coerceIn(0f, 1f) * (1f - leave()); scaleX = 0.8f + 0.2f * shown.value; scaleY = scaleX }.padding(30.dp)
            .squish(source).onSizeChanged { spot = it.toSize().toRect() }.goo(blob, spot, LocalExtra.current.neon)
            .clickable(source, null, role = Role.Button, onClick = onClick).height(56.dp).padding(horizontal = 40.dp),
        Alignment.Center
    ) { Text("Get Started", style = MaterialTheme.typography.titleMedium, color = OnNeon, maxLines = 1) }
}

/** leave 从 0 到 1：泡泡涨开、飘散，露出下面的主页 */
@Composable
fun Cover(leave: () -> Float) {
    val extra = LocalExtra.current
    val folds = LocalFolds.current
    val ink = ColorFilter.tint(if (extra.dark) extra.neon.mid else COVER_INK)
    val name = painterResource(R.drawable.cover_name)
    val pick = painterResource(R.drawable.cover_pick)
    val hide = painterResource(R.drawable.cover_hide)
    val side = painterResource(R.drawable.cover_side)
    val spark = painterResource(R.drawable.cover_spark)
    val shader = remember { if (Build.VERSION.SDK_INT >= 33) RuntimeShader(BUBBLES) else null }
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        // 系统里关掉动画时直接是摆好的样子
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) { t = 3f; return@LaunchedEffect }
        val start = withFrameNanos { it }
        while (true) withFrameNanos { t = (it - start) / 1e9f }
    }
    Spacer(
        Modifier.fillMaxSize().semantics { contentDescription = "PickBox，拾起散落的美好，藏进方寸之间" }.pointerInput(Unit) {}.drawBehind {
            val out = leave()
            val stage = if (size.width > size.height) WIDE else TALL
            val unit = minOf(size.width / stage.size.width, size.height / stage.size.height)
            val zero = Offset(size.width - stage.size.width * unit, size.height - stage.size.height * unit) / 2f
            // 每个球各漂各的，整团就会缓缓变形；幅度约为屏宽的百分之一点几，字跟着自己那团走
            val sway = { i: Int -> Offset(sin(t * 1.5f + i * 1.7f), cos(t * 1.2f + i * 2.3f)) * (1.4f * unit) }
            val still = 1f - out

            stage.lines.forEachIndexed { i, (x, y, rx, ry, tilt) ->
                val at = zero + Offset(x, y) * unit
                rotate(tilt + t * 1.5f, at) {
                    drawArc(
                        (if (extra.dark) extra.neon.mid else COVER_LINE).copy(alpha = 0.6f * still), 150f + 80f * i, 360f * ramp(t, 0.1f + 0.15f * i, 1.5f + 0.15f * i), false,
                        at - Offset(rx, ry) * unit, Size(rx, ry) * (2f * unit), style = Stroke(0.8.dp.toPx())
                    )
                }
            }

            val balls = FloatArray(48)
            for (i in 0 until 16) {
                val r = stage.balls[i * 3 + 2]
                if (r == 0f) continue
                val home = zero + Offset(stage.balls[i * 3], stage.balls[i * 3 + 1]) * unit + sway(i)
                val at = home + (home - center) * (0.5f * out)
                balls[i * 3] = at.x
                balls[i * 3 + 1] = at.y
                balls[i * 3 + 2] = r * unit * (1f + 0.03f * sin(t * 1.8f + i * 2.1f)) * pop((t - 0.1f * (i / 4) - 0.07f * (i % 4)) / 0.9f) * (1f + 0.35f * out)
            }
            if (shader != null && Build.VERSION.SDK_INT >= 33) {
                shader.cloth(folds.window, folds.seconds, folds.hues(extra))
                shader.setFloatUniform("ball", balls)
                shader.setFloatUniform("fade", still)
                shader.setFloatUniform("day", if (extra.dark) 0f else 1f)
                drawRect(ShaderBrush(shader))
            } else for (i in 0 until 16) {
                val r = balls[i * 3 + 2]
                if (r < 1f) continue
                val at = Offset(balls[i * 3], balls[i * 3 + 1])
                drawCircle(Brush.radialGradient(0.6f to Color.White.copy(alpha = 0.04f), 0.94f to Color.White.copy(alpha = 0.22f), 1f to Color.White.copy(alpha = 0.6f), center = at, radius = r), r, at, still)
            }

            val put = { art: Painter, box: Rect, group: Int, from: Float ->
                val seen = ramp(t, from, from + 0.7f)
                val move = sway(group * 4 + 1) + Offset(0f, (1f - seen) * 4f - out * 8f) * unit
                draw(art, Rect(zero + box.topLeft * unit + move, box.size * unit), seen * still, ink)
            }
            put(name, stage.name, 0, 0.45f)
            put(pick, stage.pick, 1, 0.7f)
            put(hide, stage.hide, 2, 0.95f)
            val note = ramp(t, 0.9f, 1.6f) * still
            val foot = zero + stage.side * unit
            rotate(-90f, foot) { draw(side, Rect(foot, Size(62f, 3.72f) * unit), note * 0.85f, ink) }
            draw(spark, Rect(zero + stage.spark * unit, Size(9f, 18.4f) * unit), note, ink)
        }
    )
}

private val COVER_INK = Color(0xFF1B1C1E)
private val COVER_LINE = Color(0xFF5E8F0C)

private fun DrawScope.draw(art: Painter, box: Rect, alpha: Float, ink: ColorFilter) =
    translate(box.left, box.top) { with(art) { draw(box.size, alpha, ink) } }
