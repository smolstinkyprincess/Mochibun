package one.crinklecod.mochibun.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import one.crinklecod.mochibun.ui.theme.LocalLauncherTheme
import one.crinklecod.mochibun.ui.theme.accentDeep
import kotlin.math.ceil
import kotlin.random.Random

/**
 * 4-frame stepped keitai mascot bob (0px -> 1px -> 2px -> 1px), driven by a shared stepped clock
 * such as [rememberKeitaiStep] (4 Hz) instead of its own timer, so the bob and the sprite frames
 * tick together. [step] is read in the layout phase only: no recomposition per tick.
 */
fun Modifier.keitaiMascotBob(step: () -> Int): Modifier =
    this.offset { IntOffset(x = 0, y = MASCOT_BOB_OFFSETS[Math.floorMod(step(), MASCOT_BOB_OFFSETS.size)]) }

private val MASCOT_BOB_OFFSETS = intArrayOf(0, 1, 2, 1)

/**
 * Shared 250ms 8-step keitai rhythm (2000ms full period).
 * Automatically pauses on [Lifecycle.State.RESUMED] boundary to avoid CPU cycles when backgrounded.
 * Resets to step 0 when [active] is false.
 */
@Composable
fun rememberKeitaiStep(
    active: Boolean = true,
    totalSteps: Int = 8,
    stepDurationMs: Long = 250L
): IntState {
    val lifecycleOwner = LocalLifecycleOwner.current
    val step = remember { mutableIntStateOf(0) }
    LaunchedEffect(active, lifecycleOwner) {
        if (!active) {
            step.intValue = 0
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(stepDurationMs)
                step.intValue = (step.intValue + 1) % totalSteps
            }
        }
    }
    return step
}

/**
 * Keitai "Curtain / Blinds" Modal Unfurl:
 * Replaces modern alpha-fading with a snappy vertical unroll from the top edge downward.
 * Uses GPU scissor clipping to keep render passes cheap on low-spec hardware.
 *
 * Starts rolled up and unrolls on entry in [CURTAIN_STEPS] discrete blinds steps. Each step is
 * held for at least [CURTAIN_STEP_MS] and gets its own drawn frame, so a heavy dialog's slow first
 * frame on the MT6761 can't swallow the whole unroll (a 140 ms tween finished before its second
 * frame). Stepping with delay() also means the system animator duration scale (0 on this device)
 * doesn't skip it. The progress is read only in the graphics layer, so each step redraws the layer
 * without recomposing the dialog.
 */
fun Modifier.curtainUnfurl(visible: Boolean): Modifier = this
    .clip(RectangleShape)
    .then(CurtainUnfurlElement(visible))

private data class CurtainUnfurlElement(val visible: Boolean) : ModifierNodeElement<CurtainUnfurlNode>() {
    override fun create() = CurtainUnfurlNode(visible)
    override fun update(node: CurtainUnfurlNode) = node.update(visible)
}

/**
 * [Modifier.Node] form of the curtain (no `composed` subcomposition per modal): the blinds steps run
 * in the node's coroutine scope and the progress is read only inside the layer block.
 */
private class CurtainUnfurlNode(private var visible: Boolean) : Modifier.Node(), LayoutModifierNode {

    private val progress = mutableFloatStateOf(0f)
    private var unfurlJob: Job? = null

    private val layerBlock: GraphicsLayerScope.() -> Unit = {
        scaleY = progress.floatValue
        transformOrigin = CURTAIN_ORIGIN
    }

    // Visibility changes animate via the layer state; nothing to re-measure.
    override val shouldAutoInvalidate: Boolean get() = false

    override fun onAttach() {
        // Equivalent to the first LaunchedEffect(visible) run: starts rolled up and unrolls.
        if (progress.floatValue != targetProgress()) launchUnfurl()
    }

    override fun onDetach() {
        unfurlJob = null
    }

    override fun onReset() {
        // Recycled nodes start rolled up again, like a freshly remembered state would.
        progress.floatValue = 0f
    }

    fun update(visible: Boolean) {
        if (this.visible == visible) return
        this.visible = visible
        if (isAttached) launchUnfurl()
    }

    private fun targetProgress(): Float = if (visible) 1f else 0f

    private fun launchUnfurl() {
        unfurlJob?.cancel()
        unfurlJob = coroutineScope.launch {
            val from = progress.floatValue
            val target = targetProgress()
            for (step in 1..CURTAIN_STEPS) {
                delay(CURTAIN_STEP_MS)
                withFrameNanos { progress.floatValue = from + (target - from) * step / CURTAIN_STEPS }
            }
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0, layerBlock = layerBlock)
        }
    }
}

private val CURTAIN_ORIGIN = TransformOrigin(0.5f, 0f)
private const val CURTAIN_STEPS = 5
private const val CURTAIN_STEP_MS = 28L

/**
 * Stepped Keitai Marquee String Generator:
 * Takes a string and returns a cyclic slice that steps by character offsets at a discrete 3 Hz (320ms).
 * Avoids 60 FPS sub-pixel text measurement while providing authentic flip-phone ticker vibes.
 */
@Composable
fun rememberSteppedTickerText(
    text: String,
    visibleCharCount: Int = 16,
    enabled: Boolean = true
): String {
    if (!enabled || text.length <= visibleCharCount) return text

    val lifecycleOwner = LocalLifecycleOwner.current
    val padded = remember(text) { "$text   ★   " }
    var offset by remember(text) { mutableIntStateOf(0) }

    LaunchedEffect(padded, enabled, lifecycleOwner) {
        if (!enabled) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(320L) // 3 Hz tick
                offset = (offset + 1) % padded.length
            }
        }
    }

    return remember(offset, padded) {
        val end = offset + visibleCharCount
        if (end <= padded.length) {
            padded.substring(offset, end)
        } else {
            padded.substring(offset) + padded.substring(0, end - padded.length)
        }
    }
}

internal const val WIGGLY_SELECTION_FRAMES = 3
internal const val WIGGLY_SELECTION_STEP_MS = 100L

internal fun shouldRunWigglyTicker(enabled: Boolean, isOneGbClassDevice: Boolean): Boolean =
    enabled && !isOneGbClassDevice

internal fun nextWigglyFrame(currentFrame: Int, frameCount: Int = WIGGLY_SELECTION_FRAMES): Int {
    val safeCount = frameCount.coerceAtLeast(1)
    return Math.floorMod(currentFrame + 1, safeCount)
}

internal fun wigglyFrameSeed(baseSeed: Int, frameIndex: Int): Int = baseSeed * 31 + frameIndex

internal fun wobblePath(source: Path, random: Random, step: Float, jitter: Float): Path {
    val out = Path()
    val measure = PathMeasure(source, false)
    val pos = FloatArray(2)
    val safeStep = step.coerceAtLeast(1f)
    fun nudge() = (random.nextFloat() * 2f - 1f) * jitter
    do {
        var distance = 0f
        var first = true
        while (distance < measure.length) {
            measure.getPosTan(distance, pos, null)
            val x = pos[0] + nudge()
            val y = pos[1] + nudge()
            if (first) out.moveTo(x, y) else out.lineTo(x, y)
            first = false
            distance += safeStep
        }
        if (measure.isClosed() && !first) {
            out.close()
        } else if (!first) {
            measure.getPosTan(measure.length, pos, null)
            out.lineTo(pos[0] + nudge(), pos[1] + nudge())
        }
    } while (measure.nextContour())
    return out
}

/**
 * 3-frame WigglyPaint-style active D-pad focus outline.
 * - Pre-bakes 3 anti-alias-off ALPHA_8 bitmaps once per component size.
 * - Swaps frames at 10 Hz (100 ms) ONLY while `isSelected == true`, lifecycle is STARTED,
 *   and the device is not ~1 GB RAM class (locks to static frame 0 on ~1 GB devices).
 * - Keeps `ColorFilter.tint(color)` outside `drawWithCache` so theme/color updates never rebuild bitmaps.
 */
fun Modifier.wigglySelectionOutline(
    isSelected: Boolean,
    color: Color? = null,
    cornerRadius: Dp = 22.dp,
    strokeDp: Dp = 2.5.dp,
    insetDp: Dp = 1.5.dp,
    seed: Int = 0,
): Modifier = if (!isSelected) this else composed {
    val context = LocalContext.current
    val isOneGbClassDevice = remember(context) { MascotSpriteStore.isStaticFramesOnly(context) }
    val frameState = remember { mutableIntStateOf(0) }
    val effectiveColor = color ?: LocalLauncherTheme.current.accentDeep
    val tint = remember(effectiveColor) { ColorFilter.tint(effectiveColor) }
    val tintState = rememberUpdatedState(tint)
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(isOneGbClassDevice, lifecycleOwner) {
        if (!shouldRunWigglyTicker(enabled = true, isOneGbClassDevice = isOneGbClassDevice)) {
            frameState.intValue = 0
            return@LaunchedEffect
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(WIGGLY_SELECTION_STEP_MS)
                withFrameNanos { }
                frameState.intValue = nextWigglyFrame(frameState.intValue, WIGGLY_SELECTION_FRAMES)
            }
        }
    }

    this
        .graphicsLayer { clip = false }
        .drawWithCache {
            if (size.width <= 0f || size.height <= 0f) {
                return@drawWithCache onDrawWithContent { drawContent() }
            }

            val strokePx = strokeDp.toPx()
            val insetPx = insetDp.toPx() + strokePx * 0.5f
            val radiusPx = (cornerRadius.toPx() - insetPx).coerceAtLeast(0f)

            val paint = Paint().apply {
                isAntiAlias = false
                style = Paint.Style.STROKE
                strokeWidth = strokePx
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }

            val basePath = Path().apply {
                addRoundRect(
                    RectF(
                        insetPx,
                        insetPx,
                        (size.width - insetPx).coerceAtLeast(insetPx + 1f),
                        (size.height - insetPx).coerceAtLeast(insetPx + 1f),
                    ),
                    radiusPx,
                    radiusPx,
                    Path.Direction.CW,
                )
            }

            val frames = List(WIGGLY_SELECTION_FRAMES) { i ->
                val bmp = Bitmap.createBitmap(
                    ceil(size.width).toInt().coerceAtLeast(1),
                    ceil(size.height).toInt().coerceAtLeast(1),
                    Bitmap.Config.ALPHA_8,
                )
                val wobbled = wobblePath(
                    source = basePath,
                    random = Random(wigglyFrameSeed(seed, i)),
                    step = 6f,
                    jitter = 1.2f,
                )
                Canvas(bmp).drawPath(wobbled, paint)
                bmp.asImageBitmap()
            }

            onDrawWithContent {
                drawContent()
                drawImage(frames[frameState.intValue], colorFilter = tintState.value)
            }
        }
}
