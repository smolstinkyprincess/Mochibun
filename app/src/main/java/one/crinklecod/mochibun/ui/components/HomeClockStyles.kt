package one.crinklecod.mochibun.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import one.crinklecod.mochibun.data.prefs.HomeClockStyle
import one.crinklecod.mochibun.ui.dialogs.PixelRibbonBow
import one.crinklecod.mochibun.ui.screens.SparkleAccent
import one.crinklecod.mochibun.ui.theme.ActiveTheme
import one.crinklecod.mochibun.ui.theme.LocalLauncherTheme
import one.crinklecod.mochibun.ui.theme.palette
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Formatted snapshot of the current minute for all 6 Home clock faces.
 */
@Immutable
data class HomeClockSnapshot(
    val hourText: String,
    val paddedHourText: String,
    val minuteText: String,
    val amPmText: String,
    val dateText: String,
    val shortDateText: String,
    val hour24: Int,
    val minute: Int,
    val is24Hour: Boolean
)

/**
 * Pure-Kotlin formatter for [HomeClockSnapshot], supporting both 12-hour and 24-hour system modes.
 */
fun formatHomeClockSnapshot(
    timeMs: Long,
    is24Hour: Boolean,
    locale: Locale = Locale.getDefault(),
    timeZone: TimeZone = TimeZone.getDefault()
): HomeClockSnapshot {
    val date = Date(timeMs)
    val cal = Calendar.getInstance(timeZone, locale).apply { timeInMillis = timeMs }
    val hour24 = cal.get(Calendar.HOUR_OF_DAY)
    val minute = cal.get(Calendar.MINUTE)

    val hourFormat = SimpleDateFormat(if (is24Hour) "HH" else "h", locale).apply {
        this.timeZone = timeZone
    }
    val paddedHourFormat = SimpleDateFormat(if (is24Hour) "HH" else "hh", locale).apply {
        this.timeZone = timeZone
    }
    val minuteFormat = SimpleDateFormat("mm", locale).apply {
        this.timeZone = timeZone
    }
    val amPmFormat = SimpleDateFormat("a", locale).apply {
        this.timeZone = timeZone
    }
    val dateFormat = SimpleDateFormat("EEEE, MMMM d", locale).apply {
        this.timeZone = timeZone
    }
    val shortDateFormat = SimpleDateFormat("EEE, MMM d", locale).apply {
        this.timeZone = timeZone
    }

    return HomeClockSnapshot(
        hourText = hourFormat.format(date),
        paddedHourText = paddedHourFormat.format(date),
        minuteText = minuteFormat.format(date),
        amPmText = if (is24Hour) "" else amPmFormat.format(date),
        dateText = dateFormat.format(date),
        shortDateText = shortDateFormat.format(date),
        hour24 = hour24,
        minute = minute,
        is24Hour = is24Hour
    )
}

/**
 * Observes minute-aligned time changes via [Intent.ACTION_TIME_TICK], [Intent.ACTION_TIME_CHANGED],
 * and [Intent.ACTION_TIMEZONE_CHANGED] only while the lifecycle is [Lifecycle.State.RESUMED].
 * Zero per-second wakeups or background polling loops.
 */
@Composable
fun rememberHomeClockSnapshot(): HomeClockSnapshot {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var tickTrigger by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var is24Hour by remember { mutableStateOf(DateFormat.is24HourFormat(context)) }

    DisposableEffect(context, lifecycleOwner) {
        fun refresh() {
            tickTrigger = System.currentTimeMillis()
            is24Hour = DateFormat.is24HourFormat(context)
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                refresh()
            }
        }
        var registered = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (!registered) {
                    context.registerReceiver(receiver, filter)
                    registered = true
                    refresh()
                }
                Lifecycle.Event.ON_PAUSE -> if (registered) {
                    context.unregisterReceiver(receiver)
                    registered = false
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (registered) context.unregisterReceiver(receiver)
        }
    }

    return remember(tickTrigger, is24Hour) {
        formatHomeClockSnapshot(timeMs = tickTrigger, is24Hour = is24Hour)
    }
}

/**
 * Renders the user-selected Home clock style inside the caller's shared focus/click wrapper.
 */
@Composable
fun HomeClockContent(
    style: HomeClockStyle,
    snapshot: HomeClockSnapshot,
    isHomeActive: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        when (style) {
            HomeClockStyle.PIXEL -> PixelHomeClock(snapshot = snapshot, isHomeActive = isHomeActive)
            HomeClockStyle.FLIP_CLOCK -> FlipHomeClock(snapshot = snapshot)
            HomeClockStyle.RETRO_LCD -> RetroLcdHomeClock(snapshot = snapshot)
            HomeClockStyle.DECO_BOW -> DecoBowHomeClock(snapshot = snapshot)
            HomeClockStyle.ANALOG -> AnalogHomeClock(snapshot = snapshot)
            HomeClockStyle.MINIMAL -> MinimalHomeClock(snapshot = snapshot)
        }
    }
}

// ── 1. Classic Pixel (default) ────────────────────────────────────────────────────────────────

@Composable
private fun PixelHomeClock(
    snapshot: HomeClockSnapshot,
    isHomeActive: Boolean
) {
    val theme = LocalLauncherTheme.current
    val palette = theme.palette
    val lifecycleOwner = LocalLifecycleOwner.current

    // 1 Hz colon blink gated strictly to RESUMED and isHomeActive == true.
    var colonVisible by remember { mutableStateOf(true) }
    LaunchedEffect(lifecycleOwner, isHomeActive) {
        if (!isHomeActive) {
            colonVisible = true
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            colonVisible = true
            while (true) {
                delay(500L)
                colonVisible = !colonVisible
            }
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(vertical = 4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            // Left floating accents: heart and sparkle
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(end = 14.dp)
            ) {
                Text(
                    text = "♥",
                    fontSize = 16.sp,
                    color = palette.primary
                )
                Spacer(modifier = Modifier.height(2.dp))
                SparkleAccent(size = 14.dp, color = palette.outline)
            }

            // Big digital time with fixed-width blinking colon and trailing AM/PM
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier.padding(horizontal = 2.dp)
            ) {
                Text(
                    text = snapshot.hourText,
                    fontSize = 54.sp,
                    fontWeight = FontWeight.Bold,
                    color = theme.greetingColor,
                    letterSpacing = (-1).sp
                )
                Text(
                    text = ":",
                    fontSize = 54.sp,
                    fontWeight = FontWeight.Bold,
                    color = theme.greetingColor,
                    modifier = Modifier.graphicsLayer {
                        alpha = if (colonVisible) 1f else 0.15f
                    }
                )
                Text(
                    text = snapshot.minuteText,
                    fontSize = 54.sp,
                    fontWeight = FontWeight.Bold,
                    color = theme.greetingColor,
                    letterSpacing = (-1).sp
                )
                if (snapshot.amPmText.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = snapshot.amPmText,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = theme.greetingColor,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 7.dp)
                    )
                }
            }

            // Right floating accents: sparkle and heart
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(start = 14.dp)
            ) {
                SparkleAccent(size = 14.dp, color = palette.outline)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "♥",
                    fontSize = 16.sp,
                    color = palette.primary
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = snapshot.dateText,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = theme.greetingColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ── 2. Split-Flap Flip ────────────────────────────────────────────────────────────────────────

private val FlipTileShape = RoundedCornerShape(12.dp)
private val FlipBadgeShape = RoundedCornerShape(8.dp)

@Composable
private fun FlipHomeClock(snapshot: HomeClockSnapshot) {
    val theme = LocalLauncherTheme.current
    val surfaceColor = ActiveTheme.surface
    val borderColor = ActiveTheme.cardBorder
    val digitColor = ActiveTheme.accentDeep

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(vertical = 3.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            FlipClockTile(
                value = snapshot.paddedHourText,
                surfaceColor = surfaceColor,
                borderColor = borderColor,
                digitColor = digitColor
            )
            Text(
                text = ":",
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                color = theme.greetingColor,
                modifier = Modifier.padding(horizontal = 5.dp)
            )
            FlipClockTile(
                value = snapshot.minuteText,
                surfaceColor = surfaceColor,
                borderColor = borderColor,
                digitColor = digitColor
            )
            if (snapshot.amPmText.isNotEmpty()) {
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .background(ActiveTheme.container, FlipBadgeShape)
                        .border(1.2.dp, borderColor, FlipBadgeShape)
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = snapshot.amPmText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = digitColor
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(5.dp))

        Text(
            text = snapshot.dateText,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = theme.greetingColor,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun FlipClockTile(
    value: String,
    surfaceColor: Color,
    borderColor: Color,
    digitColor: Color
) {
    val density = LocalDensity.current.density
    var lastValue by remember { mutableStateOf(value) }
    val flipAngle = remember { Animatable(0f) }

    LaunchedEffect(value) {
        if (lastValue != value) {
            lastValue = value
            flipAngle.snapTo(-82f)
            flipAngle.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
            )
        }
    }

    val isFlipping by remember { derivedStateOf { flipAngle.value != 0f } }

    Box(
        modifier = Modifier
            .size(width = 64.dp, height = 56.dp)
            .clip(FlipTileShape)
            .background(surfaceColor)
            .border(1.5.dp, borderColor, FlipTileShape),
        contentAlignment = Alignment.Center
    ) {
        // Bottom/base digits
        Text(
            text = value,
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            color = digitColor,
            textAlign = TextAlign.Center
        )

        // Top-half split-flap overlay that flips down only when the digit changes
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    rotationX = flipAngle.value
                    cameraDistance = 10f * density
                }
                .drawWithCache {
                    val halfH = size.height / 2f
                    onDrawWithContent {
                        if (flipAngle.value != 0f) {
                            drawRect(
                                color = surfaceColor,
                                topLeft = Offset.Zero,
                                size = size.copy(height = halfH)
                            )
                        }
                        drawContent()
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // Only draw the flipping top half while animating so static frames do zero extra work
            if (isFlipping) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(28.dp)
                        .clip(RectangleShape),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Text(
                        text = value,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        color = digitColor,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.offset(y = 7.dp)
                    )
                }
            }
        }

        // Crisp 1dp horizontal center hinge line
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(1.dp)
                .background(borderColor.copy(alpha = 0.65f))
        )
    }
}

// ── 3. Retro LCD ──────────────────────────────────────────────────────────────────────────────

private val RetroLcdShape = RoundedCornerShape(14.dp)

// Standard 7-segment bitmasks: bit 0=A(top), 1=B(topRight), 2=C(botRight), 3=D(bot),
// 4=E(botLeft), 5=F(topLeft), 6=G(mid)
private val SEVEN_SEG_MASKS = intArrayOf(
    0b0111111, // 0
    0b0000110, // 1
    0b1011011, // 2
    0b1001111, // 3
    0b1100110, // 4
    0b1101101, // 5
    0b1111101, // 6
    0b0000111, // 7
    0b1111111, // 8
    0b1101111  // 9
)

private fun segmentMaskForChar(c: Char): Int =
    if (c in '0'..'9') SEVEN_SEG_MASKS[c - '0'] else 0

internal fun retroLcdDigits(snapshot: HomeClockSnapshot): CharArray {
    val d0 = if (!snapshot.is24Hour && snapshot.hourText.length == 1) ' ' else snapshot.paddedHourText[0]
    val d1 = if (!snapshot.is24Hour && snapshot.hourText.length == 1) snapshot.hourText[0] else snapshot.paddedHourText[1]
    return charArrayOf(d0, d1, snapshot.minuteText[0], snapshot.minuteText[1])
}

@Composable
private fun RetroLcdHomeClock(snapshot: HomeClockSnapshot) {
    val theme = LocalLauncherTheme.current
    val containerColor = ActiveTheme.container
    val borderColor = ActiveTheme.cardBorder
    val segmentColor = ActiveTheme.accentDeep
    val ghostColor = segmentColor.copy(alpha = 0.12f)

    // In 12h mode with single-digit hour, slot 0 stays ghosted (mask = 0).
    val digits = retroLcdDigits(snapshot)
    val d0 = digits[0]
    val d1 = digits[1]
    val d2 = digits[2]
    val d3 = digits[3]

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(vertical = 3.dp)
    ) {
        Row(
            modifier = Modifier
                .clip(RetroLcdShape)
                .background(containerColor)
                .border(1.5.dp, borderColor, RetroLcdShape)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(width = 144.dp, height = 42.dp)
                    .drawWithCache {
                        val digitW = size.width * 0.205f
                        val digitH = size.height
                        val gap = size.width * 0.032f
                        val colonW = size.width * 0.084f
                        val t = (digitW * 0.19f).coerceAtLeast(2.dp.toPx())
                        val halfH = digitH / 2f
                        val pad = t * 0.25f

                        fun buildDigitSegments(ox: Float): Array<Path> {
                            val x0 = ox
                            val x1 = ox + digitW
                            val midY = halfH
                            // Hexagonal chamfered 7-segment paths built once per layout size
                            val segA = Path().apply {
                                moveTo(x0 + pad, 0f)
                                lineTo(x1 - pad, 0f)
                                lineTo(x1 - t - pad, t)
                                lineTo(x0 + t + pad, t)
                                close()
                            }
                            val segD = Path().apply {
                                moveTo(x0 + t + pad, digitH - t)
                                lineTo(x1 - t - pad, digitH - t)
                                lineTo(x1 - pad, digitH)
                                lineTo(x0 + pad, digitH)
                                close()
                            }
                            val segG = Path().apply {
                                val ht = t * 0.5f
                                moveTo(x0 + pad, midY)
                                lineTo(x0 + t + pad, midY - ht)
                                lineTo(x1 - t - pad, midY - ht)
                                lineTo(x1 - pad, midY)
                                lineTo(x1 - t - pad, midY + ht)
                                lineTo(x0 + t + pad, midY + ht)
                                close()
                            }
                            val segF = Path().apply {
                                moveTo(x0, pad)
                                lineTo(x0 + t, t + pad)
                                lineTo(x0 + t, midY - t * 0.5f - pad)
                                lineTo(x0, midY - pad)
                                close()
                            }
                            val segE = Path().apply {
                                moveTo(x0, midY + pad)
                                lineTo(x0 + t, midY + t * 0.5f + pad)
                                lineTo(x0 + t, digitH - t - pad)
                                lineTo(x0, digitH - pad)
                                close()
                            }
                            val segB = Path().apply {
                                moveTo(x1, pad)
                                lineTo(x1, midY - pad)
                                lineTo(x1 - t, midY - t * 0.5f - pad)
                                lineTo(x1 - t, t + pad)
                                close()
                            }
                            val segC = Path().apply {
                                moveTo(x1, midY + pad)
                                lineTo(x1, digitH - pad)
                                lineTo(x1 - t, digitH - t - pad)
                                lineTo(x1 - t, midY + t * 0.5f + pad)
                                close()
                            }
                            return arrayOf(segA, segB, segC, segD, segE, segF, segG)
                        }

                        val d0x = 0f
                        val d1x = digitW + gap
                        val colonX = d1x + digitW + colonW * 0.5f
                        val d2x = d1x + digitW + colonW
                        val d3x = d2x + digitW + gap
                        val allSegments = arrayOf(
                            buildDigitSegments(d0x),
                            buildDigitSegments(d1x),
                            buildDigitSegments(d2x),
                            buildDigitSegments(d3x)
                        )
                        val dotRadius = (t * 0.62f).coerceAtLeast(1.8.dp.toPx())
                        val topDot = Offset(colonX, digitH * 0.32f)
                        val botDot = Offset(colonX, digitH * 0.68f)

                        onDrawBehind {
                            for (digitIdx in 0..3) {
                                val segs = allSegments[digitIdx]
                                val mask = when (digitIdx) {
                                    0 -> segmentMaskForChar(d0)
                                    1 -> segmentMaskForChar(d1)
                                    2 -> segmentMaskForChar(d2)
                                    else -> segmentMaskForChar(d3)
                                }
                                for (segIdx in 0..6) {
                                    val active = (mask and (1 shl segIdx)) != 0
                                    drawPath(
                                        path = segs[segIdx],
                                        color = if (active) segmentColor else ghostColor
                                    )
                                }
                            }
                            drawCircle(color = segmentColor, radius = dotRadius, center = topDot)
                            drawCircle(color = segmentColor, radius = dotRadius, center = botDot)
                        }
                    }
            )

            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .background(segmentColor.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                    .border(1.dp, borderColor, RoundedCornerShape(6.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(
                    text = if (snapshot.amPmText.isNotEmpty()) snapshot.amPmText else "24H",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = segmentColor
                )
            }
        }

        Spacer(modifier = Modifier.height(5.dp))

        Text(
            text = snapshot.dateText,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = theme.greetingColor,
            textAlign = TextAlign.Center
        )
    }
}

// ── 4. Deco Lace & Bow ────────────────────────────────────────────────────────────────────────

@Composable
private fun DecoBowHomeClock(snapshot: HomeClockSnapshot) {
    val borderColor = ActiveTheme.cardBorder
    val containerColor = ActiveTheme.container
    val inkColor = ActiveTheme.textPrimary
    val accentColor = ActiveTheme.accentDeep

    Box(
        modifier = Modifier
            .padding(top = 14.dp, bottom = 2.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        KeitaiLaceContainer(
            cardCornerRadius = 22.dp,
            scallopDepth = 3.dp,
            beadDiameter = 4.dp,
            contentPadding = 7.dp,
            containerColor = containerColor,
            borderColor = borderColor,
            beadBorderColor = accentColor.copy(alpha = 0.45f),
            showCornerBows = false,
            showCornerDecoStamp = false,
            allowCustomNineSlice = false
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
            ) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "${snapshot.hourText}:${snapshot.minuteText}",
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        color = inkColor,
                        letterSpacing = (-0.5).sp
                    )
                    if (snapshot.amPmText.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = snapshot.amPmText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = accentColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 5.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = snapshot.dateText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = accentColor,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Native 50x50 pixel bow asset rendered with FilterQuality.None
        PixelRibbonBow(
            width = 36.dp,
            height = 30.dp,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = (-14).dp)
        )
    }
}

// ── 5. Pocket Analog ──────────────────────────────────────────────────────────────────────────

private val AnalogDatePillShape = RoundedCornerShape(14.dp)

@Composable
private fun AnalogHomeClock(snapshot: HomeClockSnapshot) {
    val surfaceColor = ActiveTheme.surface
    val containerColor = ActiveTheme.container
    val borderColor = ActiveTheme.cardBorder
    val handColor = ActiveTheme.accentDeep
    val pinColor = ActiveTheme.primary
    val subtleRingColor = borderColor.copy(alpha = 0.35f)

    val hourAngleDeg = ((snapshot.hour24 % 12) + snapshot.minute / 60f) * 30f - 90f
    val minuteAngleDeg = snapshot.minute * 6f - 90f

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier.padding(vertical = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(104.dp)
                .drawWithCache {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val radius = (size.minDimension / 2f) - 1.5.dp.toPx()
                    val borderStroke = Stroke(width = 1.5.dp.toPx())
                    val innerRingStroke = Stroke(width = 0.9.dp.toPx())
                    val hourStroke = Stroke(width = 3.4.dp.toPx(), cap = StrokeCap.Round)
                    val minuteStroke = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)

                    val markerRadius = radius * 0.82f
                    val markerOffsets = Array(12) { idx ->
                        val rad = ((idx * 30.0) - 90.0) * (PI / 180.0)
                        Offset(
                            x = cx + (cos(rad) * markerRadius).toFloat(),
                            y = cy + (sin(rad) * markerRadius).toFloat()
                        )
                    }
                    val majorDotPx = 2.4.dp.toPx()
                    val minorDotPx = 1.4.dp.toPx()
                    val hourLen = radius * 0.50f
                    val minuteLen = radius * 0.72f
                    val pinRadiusPx = 3.2.dp.toPx()

                    onDrawBehind {
                        drawCircle(color = surfaceColor, radius = radius, center = Offset(cx, cy))
                        drawCircle(
                            color = borderColor,
                            radius = radius,
                            center = Offset(cx, cy),
                            style = borderStroke
                        )
                        drawCircle(
                            color = subtleRingColor,
                            radius = radius * 0.92f,
                            center = Offset(cx, cy),
                            style = innerRingStroke
                        )

                        for (i in 0 until 12) {
                            val isQuarter = i % 3 == 0
                            drawCircle(
                                color = if (isQuarter) handColor else borderColor,
                                radius = if (isQuarter) majorDotPx else minorDotPx,
                                center = markerOffsets[i]
                            )
                        }

                        val hRad = hourAngleDeg * (PI / 180.0)
                        val mRad = minuteAngleDeg * (PI / 180.0)
                        drawLine(
                            color = handColor,
                            start = Offset(cx, cy),
                            end = Offset(
                                cx + (cos(hRad) * hourLen).toFloat(),
                                cy + (sin(hRad) * hourLen).toFloat()
                            ),
                            strokeWidth = hourStroke.width,
                            cap = hourStroke.cap
                        )
                        drawLine(
                            color = handColor,
                            start = Offset(cx, cy),
                            end = Offset(
                                cx + (cos(mRad) * minuteLen).toFloat(),
                                cy + (sin(mRad) * minuteLen).toFloat()
                            ),
                            strokeWidth = minuteStroke.width,
                            cap = minuteStroke.cap
                        )

                        drawCircle(color = pinColor, radius = pinRadiusPx, center = Offset(cx, cy))
                        drawCircle(
                            color = handColor,
                            radius = pinRadiusPx,
                            center = Offset(cx, cy),
                            style = innerRingStroke
                        )
                    }
                }
        )

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier
                .background(containerColor, AnalogDatePillShape)
                .border(1.3.dp, borderColor, AnalogDatePillShape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = snapshot.shortDateText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = handColor,
                textAlign = TextAlign.Center
            )
            if (snapshot.amPmText.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "♡ ${snapshot.amPmText} ♡",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = handColor.copy(alpha = 0.85f)
                )
            }
        }
    }
}

// ── 6. Floating Minimal ───────────────────────────────────────────────────────────────────────

@Composable
private fun MinimalHomeClock(snapshot: HomeClockSnapshot) {
    val theme = LocalLauncherTheme.current
    val textColor = theme.greetingColor
    val outlineShadowColor = ActiveTheme.background.copy(alpha = 0.90f)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(vertical = 4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.Center
        ) {
            OutlinedShadowText(
                text = "${snapshot.hourText}:${snapshot.minuteText}",
                fontSize = 50.sp,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
                shadowColor = outlineShadowColor,
                letterSpacing = (-0.5).sp
            )
            if (snapshot.amPmText.isNotEmpty()) {
                Spacer(modifier = Modifier.width(4.dp))
                OutlinedShadowText(
                    text = snapshot.amPmText,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = textColor,
                    shadowColor = outlineShadowColor,
                    modifier = Modifier.padding(bottom = 7.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(3.dp))

        OutlinedShadowText(
            text = snapshot.dateText,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = textColor,
            shadowColor = outlineShadowColor
        )
    }
}

@Composable
private fun OutlinedShadowText(
    text: String,
    fontSize: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight,
    color: Color,
    shadowColor: Color,
    modifier: Modifier = Modifier,
    letterSpacing: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified
) {
    Box(modifier = modifier) {
        Text(
            text = text,
            fontSize = fontSize,
            fontWeight = fontWeight,
            color = shadowColor,
            letterSpacing = letterSpacing,
            modifier = Modifier.offset(x = 1.dp, y = 1.dp)
        )
        Text(
            text = text,
            fontSize = fontSize,
            fontWeight = fontWeight,
            color = color,
            letterSpacing = letterSpacing
        )
    }
}
