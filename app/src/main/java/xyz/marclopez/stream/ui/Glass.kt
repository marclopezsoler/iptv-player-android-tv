package xyz.marclopez.stream.ui

import android.graphics.*
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlin.coroutines.resume
import kotlinx.coroutines.*

private const val WIDTH = 240
private const val HEIGHT = 135

/**
 * What lies behind the glass on one screen: a small, blurred copy of the artwork or of the video.
 * It is blurred once per picture, so drawing a pane costs only a few texture reads.
 */
class Behind {
    internal var before: Shader? = null
    internal var now by mutableStateOf<Shader?>(null)
    internal val fade = Animatable(1f)
    internal var latest: ImageBitmap? = null

    /** [picture] must be [WIDTH] by [HEIGHT]. */
    internal suspend fun show(picture: Bitmap, millis: Int) {
        val soft = withContext(Dispatchers.Default) { blur(picture) }
        val s = BitmapShader(soft, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR)
        if (Build.VERSION.SDK_INT >= 33) s.filterMode = BitmapShader.FILTER_MODE_LINEAR
        before = now ?: s
        latest = soft.asImageBitmap()
        fade.snapTo(0f)
        now = s
        fade.animateTo(1f, tween(millis, easing = LinearEasing))
    }

    /** Keeps up with a playing video for as long as it is called. */
    suspend fun follow(view: SurfaceView) {
        while (true) {
            val shot = capture(view, WIDTH, HEIGHT)
            if (shot != null && !blank(shot)) show(shot, 500) else delay(700)
        }
    }
}

val LocalBehind = staticCompositionLocalOf { Behind() }

/** Puts artwork behind the glass. */
@Composable
fun Behind.Art(data: Any?) {
    val context = LocalContext.current
    LaunchedEffect(this, data) {
        if (data == null || data == "") return@LaunchedEffect
        val r = ImageRequest.Builder(context).data(data).size(WIDTH * 2, HEIGHT * 2).allowHardware(false).build()
        val b = (SingletonImageLoader.get(context).execute(r) as? SuccessResult)?.image?.toBitmap() ?: return@LaunchedEffect
        show(withContext(Dispatchers.Default) { fill(b) }, 300)
    }
}

/** The last artwork, blurred, for the moment between two screens, so that none of them starts from black. */
@Composable
fun Veil(on: Any?) {
    val behind = LocalBehind.current
    val last = remember(on) { behind.latest } ?: return
    val left = remember(on) { Animatable(1f) }
    LaunchedEffect(on) { left.animateTo(0f, tween(420)) }
    Canvas(Modifier.fillMaxSize()) {
        if (left.value > 0) { drawImage(last, dstSize = IntSize(size.width.toInt(), size.height.toInt()), alpha = left.value, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(androidx.compose.ui.graphics.Color(0x73000000), androidx.compose.ui.graphics.BlendMode.SrcAtop)) }
    }
}

/** A poster as a soft, dim backdrop, ready to be stretched over the screen. */
suspend fun softCopy(context: android.content.Context, url: String): ImageBitmap? {
    val r = ImageRequest.Builder(context).data(url).size(WIDTH, HEIGHT).allowHardware(false).build()
    val b = (SingletonImageLoader.get(context).execute(r) as? SuccessResult)?.image?.toBitmap() ?: return null
    val ground = Ink.ground.toArgb()
    return withContext(Dispatchers.Default) {
        // Shrunk first, so that nothing of the poster itself can be made out.
        val tiny = Bitmap.createScaledBitmap(fill(b), 16, 9, true)
        val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawColor(ground); drawBitmap(tiny, null, RectF(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 178 }) }
        blur(blur(out)).asImageBitmap()
    }
}

/** Cropped the way the artwork itself is: full width, from the top. */
private fun fill(b: Bitmap): Bitmap {
    val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
    val k = maxOf(WIDTH.toFloat() / b.width, HEIGHT.toFloat() / b.height)
    val left = (WIDTH - b.width * k) / 2
    val top = if (b.width > b.height) 0f else (HEIGHT - b.height * k) / 2
    Canvas(out).apply { drawColor(0xFF10161D.toInt()); drawBitmap(b, null, RectF(left, top, left + b.width * k, top + b.height * k), Paint(Paint.FILTER_BITMAP_FLAG)) }
    return out
}

/** Null when the device will not hand the picture over. */
suspend fun capture(view: SurfaceView, width: Int, height: Int): Bitmap? {
    if (!view.holder.surface.isValid) return null
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val done = withTimeoutOrNull(3000) {
        suspendCancellableCoroutine { c ->
            try { PixelCopy.request(view, out, { if (c.isActive) c.resume(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper())) } catch (_: IllegalArgumentException) { c.resume(false) }
        }
    }
    return out.takeIf { done == true }
}

/** One flat colour, or next to no light: nothing worth showing. */
fun blank(b: Bitmap): Boolean {
    var least = 255; var most = 0; var sum = 0; var n = 0
    for (x in 0 until b.width step b.width / 20) for (y in 0 until b.height step b.height / 15) {
        val c = b.getPixel(x, y)
        val v = maxOf(c shr 16 and 255, c shr 8 and 255, c and 255)
        least = minOf(least, v); most = maxOf(most, v); sum += v; n++
    }
    return sum / n < 14 || most - least < 24
}

/** Three box blurs are as good as a Gaussian one. Each pass also turns the picture on its side. */
private fun blur(b: Bitmap): Bitmap {
    val w = b.width; val h = b.height
    val a = IntArray(w * h); val t = IntArray(w * h)
    b.getPixels(a, 0, w, 0, 0, w, h)
    repeat(3) { pass(a, t, w, h); pass(t, a, h, w) }
    return Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888)
}

private fun pass(from: IntArray, to: IntArray, w: Int, h: Int) {
    val reach = 3
    val n = 2 * reach + 1
    for (y in 0 until h) {
        val row = y * w
        var r = 0; var g = 0; var b = 0
        for (x in -reach..reach) { val c = from[row + x.coerceIn(0, w - 1)]; r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255 }
        for (x in 0 until w) {
            to[x * h + y] = 0xFF shl 24 or ((r + n / 2) / n shl 16) or ((g + n / 2) / n shl 8) or (b + n / 2) / n
            val add = from[row + minOf(w - 1, x + reach + 1)]; val sub = from[row + maxOf(0, x - reach)]
            r += (add shr 16 and 255) - (sub shr 16 and 255); g += (add shr 8 and 255) - (sub shr 8 and 255); b += (add and 255) - (sub and 255)
        }
    }
}

/** The same glass as on the TV's home screen: it bends what is behind it towards the edges and catches light on the rim. */
private const val CODE = """
uniform shader before; uniform shader now; uniform float fade;
uniform float2 size; uniform float2 at; uniform float radius; uniform float dp; uniform float tone; uniform float2 zoom;
half4 main(float2 xy) {
  float2 h = size * 0.5; float2 p = xy - h; float2 q = abs(p) - h + radius;
  float2 m = max(q, float2(0.0)); float l = length(m);
  float d = min(max(q.x, q.y), 0.0) + l - radius;
  float cover = clamp(0.5 - d, 0.0, 1.0);
  if (cover <= 0.0) return half4(0.0);
  float2 n = l > 0.0 ? m / l : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
  n *= sign(p);
  float bevel = clamp(1.0 + d / (13.0 * dp), 0.0, 1.0);
  float2 s = (xy + at - n * bevel * bevel * bevel * 34.0 * dp) * zoom;
  half3 c = mix(before.eval(s).rgb, now.eval(s).rgb, half(fade));
  c = mix(half3(dot(c, half3(0.3, 0.59, 0.11))), c, 1.35);
  c = clamp(c, 0.0, 1.0) * half(tone) + half3(0.035, 0.05, 0.065);
  float rim = 1.0 - smoothstep(0.4 * dp, 1.7 * dp, -d);
  float lit = dot(n, float2(-0.55, -0.83)); lit = lit * lit;
  c += half3(rim * (0.10 + 0.55 * lit) + bevel * bevel * 0.07);
  return half4(clamp(c, 0.0, 1.0) * cover, cover);
}"""

@RequiresApi(33)
private class Pane { val shader = RuntimeShader(CODE); val paint = Paint(Paint.ANTI_ALIAS_FLAG); var at by mutableStateOf(Offset.Zero) }

/** Gives glass something to stand on where no picture has been shown yet. */
@Composable
fun GlassGround() {
    val behind = LocalBehind.current
    LaunchedEffect(behind) { if (behind.now == null) behind.show(plain(), 1) }
}

/** The last artwork, soft and dim, under the screens that have none of their own, so that their glass has something to bend. */
@Composable
fun Backdrop() {
    val behind = LocalBehind.current
    LaunchedEffect(behind) { if (behind.now == null) behind.show(plain(), 1) }
    if (behind.now == null) return
    val picture = behind.latest ?: return
    val screen = LocalWindowInfo.current.containerSize
    var at by remember { mutableStateOf(Offset.Zero) }
    // It covers the whole screen, also behind a phone's status bar.
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { at = it.positionInRoot() }) {
        drawImage(picture, dstOffset = androidx.compose.ui.unit.IntOffset(-at.x.toInt(), -at.y.toInt()), dstSize = screen, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(androidx.compose.ui.graphics.Color(0xDB0B0B0E), androidx.compose.ui.graphics.BlendMode.SrcAtop))
    }
}

/** Soft grey light, for when nothing has been shown yet. */
private fun plain(): Bitmap {
    val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
    fun light(c: Canvas, x: Float, y: Float, r: Float, color: Int) = c.drawCircle(x, y, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(x, y, r, color, 0, Shader.TileMode.CLAMP) })
    Canvas(out).apply { drawColor(0xFF1B1B20.toInt()); light(this, 200f, 10f, 130f, 0xFF8A8A96.toInt()); light(this, 30f, 130f, 120f, 0xFF55555F.toInt()) }
    return out
}

/** True inside a glass panel, where buttons are plain: no glass on glass. */
val LocalOnGlass = staticCompositionLocalOf { false }

@Composable
fun OnGlass(content: @Composable BoxScope.() -> Unit) = CompositionLocalProvider(LocalOnGlass provides true) { Box(Modifier.fillMaxSize(), content = content) }

/** For what is part of the page and does not float above it. */
fun Modifier.quiet(radius: Dp, colour: Long = 0x12FFFFFF): Modifier = composed { if (Look.style != Style.GLASS) glass(radius) else clip(corner(radius)).background(androidx.compose.ui.graphics.Color(colour)) }

fun Modifier.buttonGlass(): Modifier = composed { if (LocalOnGlass.current && Look.style == Style.GLASS) this else glass() }

/** [tone] is how much of the light behind comes through. Before Android 13, or with nothing behind it, a plain dark panel. */
fun Modifier.glass(radius: Dp = 26.dp, tone: Float = .5f): Modifier = composed {
    val behind = LocalBehind.current
    val style = Look.style
    val shape = remember(radius) { corner(radius) }
    val screen = LocalWindowInfo.current.containerSize
    if (style != Style.GLASS) return@composed clip(shape).background(panel(style))
    if (Build.VERSION.SDK_INT < 33 || behind.now == null) return@composed clip(shape).background(Ink.glass).border(.75.dp, Ink.edge, shape)
    val pane = remember { Pane() }
    onGloballyPositioned { pane.at = it.positionInRoot() }.drawBehind {
        val now = behind.now ?: return@drawBehind
        val s = pane.shader
        s.setInputShader("before", behind.before ?: now)
        s.setInputShader("now", now)
        s.setFloatUniform("fade", behind.fade.value)
        s.setFloatUniform("size", size.width, size.height)
        s.setFloatUniform("at", pane.at.x, pane.at.y)
        s.setFloatUniform("radius", minOf(radius.toPx(), size.height / 2, size.width / 2))
        s.setFloatUniform("dp", density)
        s.setFloatUniform("tone", tone)
        s.setFloatUniform("zoom", WIDTH / maxOf(1f, screen.width.toFloat()), HEIGHT / maxOf(1f, screen.height.toFloat()))
        pane.paint.shader = s
        drawIntoCanvas { it.nativeCanvas.drawRect(0f, 0f, size.width, size.height, pane.paint) }
    }.clip(shape)
}
