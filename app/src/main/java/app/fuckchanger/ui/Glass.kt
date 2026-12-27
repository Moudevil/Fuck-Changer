package app.fuckchanger.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/**
 * Refracting glass, drawn on the GPU.
 *
 * The optics follow github.com/zakisheriff/liquid-glass (MIT, see licenses/):
 * the flat middle stays readable, a domed rim bends what is behind it, colours
 * split slightly at the edge, and one light puts a bright side and a softer
 * return on the rim. That library is for the web, so this is a fresh AGSL
 * version of the same idea.
 */
private const val GLASS = """
uniform shader page;
uniform float2 size;
uniform float2 centre;
uniform float radius;
uniform float bezel;
uniform float depth;
uniform float zoom;
uniform float split;
uniform float rim;
uniform float px;
uniform float4 tint;
uniform float4 under;

float4 look(float2 p, float2 n, float bend) {
    return float4(page.eval(centre + p / zoom + n * bend));
}

half4 main(float2 xy) {
    float2 p = xy - centre;
    float2 q = abs(p) - (size * 0.5 - radius);
    float2 o = max(q, float2(0.0));
    float len = length(o);
    float d = radius - len - min(max(q.x, q.y), 0.0);
    if (d < -1.0) return half4(0.0);

    float2 n = len > 0.001 ? o / len : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    n *= float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);

    float w = 1.0 - clamp(d / bezel, 0.0, 1.0);
    float bend = depth * (1.0 - sqrt(max(1.0 - w * w, 0.0)));
    float4 s = look(p, n, bend);
    if (split > 0.0 && w > 0.0) {
        s.r = look(p, n, bend * (1.0 + split)).r;
        s.b = look(p, n, bend * (1.0 - split)).b;
    }

    float3 c = s.rgb + under.rgb * under.a * (1.0 - s.a);
    float a = s.a + under.a * (1.0 - s.a);
    c = mix(c, tint.rgb, tint.a);
    a = mix(a, 1.0, tint.a);

    float facing = -(n.x + n.y) * 0.7071;
    float light = 0.22 + 0.78 * pow(abs(facing), 2.2) * (facing > 0.0 ? 1.0 : 0.62);
    float hair = 1.1 * px;
    float line = exp(-pow((d - hair) / hair, 2.0));
    float inner = exp(-pow(d / (bezel * 0.55), 2.0)) * 0.14;
    float shine = clamp((line + inner) * light * rim, 0.0, 1.0);
    c = c * (1.0 - 0.45 * line * (1.0 - light) * rim) + (1.0 - c) * shine;
    a = max(a, shine);

    float cover = clamp(d + 0.5, 0.0, 1.0);
    return half4(half3(c * cover), half(a * cover));
}
"""

/** What a piece of glass sees behind it. */
class Backdrop(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

/** Keeps a copy of this content for glass on top of it. [show] also draws it as usual. */
fun Modifier.behindGlass(b: Backdrop, show: Boolean = true) = this
    .onGloballyPositioned { b.origin = it.positionInRoot() }
    .drawWithContent {
        b.layer.record { this@drawWithContent.drawContent() }
        if (show) drawLayer(b.layer)
    }

/**
 * @property depth how far the rim bends; negative looks inward, like a thick
 *   plate, positive looks outward, like a magnifier.
 * @property under fills what the backdrop leaves transparent.
 */
class Glass(
    val radius: Dp,
    val bezel: Dp,
    val depth: Dp,
    val zoom: Float = 1f,
    val split: Float = 0f,
    val rim: Float = 1f,
    val blur: Dp = 0.dp,
    val tint: Color = Color.Transparent,
    val under: Color = Color.Transparent,
)

/** Draws glass shapes; one per place, because the GPU layer is reused. */
class GlassPainter(private val layer: GraphicsLayer) {
    private val shader = RuntimeShader(GLASS)
    internal var origin by mutableStateOf(Offset.Zero)

    /** Draws [g] at [topLeft] with [size], both relative to the element that owns this painter. */
    fun DrawScope.draw(b: Backdrop, g: Glass, topLeft: Offset, size: Size) {
        val pad = maxOf(g.depth.toPx(), g.blur.toPx() * 2, 0f) + 2f
        val full = IntSize(ceil(size.width + 2 * pad).toInt(), ceil(size.height + 2 * pad).toInt())
        val shift = b.origin - origin - topLeft
        layer.record(size = full) {
            translate(shift.x + pad, shift.y + pad) { drawLayer(b.layer) }
        }
        with(shader) {
            setFloatUniform("size", size.width, size.height)
            setFloatUniform("centre", pad + size.width / 2, pad + size.height / 2)
            setFloatUniform("radius", g.radius.toPx().coerceAtMost(size.minDimension / 2))
            setFloatUniform("bezel", g.bezel.toPx())
            setFloatUniform("depth", g.depth.toPx())
            setFloatUniform("zoom", g.zoom)
            setFloatUniform("split", g.split)
            setFloatUniform("rim", g.rim)
            setFloatUniform("px", density)
            setFloatUniform("tint", g.tint.red, g.tint.green, g.tint.blue, g.tint.alpha)
            setFloatUniform("under", g.under.red, g.under.green, g.under.blue, g.under.alpha)
        }
        val lens = RenderEffect.createRuntimeShaderEffect(shader, "page")
        val r = g.blur.toPx()
        layer.renderEffect = when {
            r > 0f -> RenderEffect.createChainEffect(
                lens, RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP),
            )
            else -> lens
        }.asComposeRenderEffect()
        translate(topLeft.x - pad, topLeft.y - pad) { drawLayer(layer) }
    }
}

@Composable
fun rememberGlass(): GlassPainter {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassPainter(layer) }
}

fun Modifier.holdsGlass(p: GlassPainter) = onGloballyPositioned { p.origin = it.positionInRoot() }
