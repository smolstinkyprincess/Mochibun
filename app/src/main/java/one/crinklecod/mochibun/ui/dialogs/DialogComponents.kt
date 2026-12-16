package one.crinklecod.mochibun.ui.dialogs

import android.graphics.BitmapFactory
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import one.crinklecod.mochibun.R
import one.crinklecod.mochibun.data.prefs.CornerDecoStamp
import one.crinklecod.mochibun.ui.components.CornerDecoStampBadge
import one.crinklecod.mochibun.ui.components.DocomoPictogram
import one.crinklecod.mochibun.ui.components.JumpNumberBadge
import one.crinklecod.mochibun.ui.components.KawaiiClosePill
import one.crinklecod.mochibun.ui.components.KeitaiLaceContainer
import one.crinklecod.mochibun.ui.components.clearCornerDecoStampCache
import one.crinklecod.mochibun.ui.components.clearDocomoAtlasCache
import one.crinklecod.mochibun.ui.components.mochibunCardBorder
import one.crinklecod.mochibun.ui.components.rememberCornerDecoStamp
import one.crinklecod.mochibun.ui.components.softGlowFocus
import one.crinklecod.mochibun.ui.theme.ActiveTheme
import one.crinklecod.mochibun.ui.theme.ColorContrast
import one.crinklecod.mochibun.ui.theme.LocalLauncherTheme
import one.crinklecod.mochibun.ui.theme.accentDeep
import one.crinklecod.mochibun.ui.theme.destructiveBgColor
import one.crinklecod.mochibun.ui.theme.destructiveColor
import one.crinklecod.mochibun.ui.theme.focusedContainerColor
import one.crinklecod.mochibun.ui.theme.selectedContainerColor
import one.crinklecod.mochibun.ui.theme.surface
import one.crinklecod.mochibun.ui.theme.unfocusedCardBgColor
import kotlinx.coroutines.delay

val dialogWidth = 268.dp

fun isCenterActivateKey(keyCode: Int): Boolean =
    keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
        keyCode == KeyEvent.KEYCODE_ENTER ||
        keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
        keyCode == KeyEvent.KEYCODE_BUTTON_A

fun isBackDismissKey(keyCode: Int): Boolean =
    keyCode == KeyEvent.KEYCODE_BACK ||
        keyCode == KeyEvent.KEYCODE_ESCAPE

fun isDpadOrActionKey(keyCode: Int): Boolean =
    keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
        keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
        keyCode == KeyEvent.KEYCODE_DPAD_UP ||
        keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
        keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
        keyCode == KeyEvent.KEYCODE_ENTER ||
        keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
        keyCode == KeyEvent.KEYCODE_BUTTON_A

/**
 * Retries requesting focus on a [FocusRequester] across composition frames
 * until the target node is attached.
 */
suspend fun FocusRequester.awaitFocusSafely(attempts: Int = 8, delayMs: Long = 35L) {
    repeat(attempts) {
        // requestFocus() returns false (no longer throws) while the dialog window isn't attached yet
        val focused = try {
            requestFocus()
        } catch (_: Exception) {
            false
        }
        if (focused) return
        delay(delayMs)
    }
}

@Composable
fun requestFocusSafely(focusRequester: FocusRequester, key: Any? = Unit) {
    LaunchedEffect(key) {
        focusRequester.awaitFocusSafely()
    }
}

/**
 * Shared modal dialog container surface that applies the active [mochibunCardBorder]
 * (custom 9-slice `card_border.png` or procedural `CardBorderStyle`) while keeping
 * `clip = false` so button focus halos are never clipped.
 */
@Composable
fun KawaiiDialogSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    containerColor: Color = ActiveTheme.surface,
    borderColor: Color = ActiveTheme.cardBorder,
    borderWidth: Dp = 2.dp,
    contentPadding: Dp = 16.dp,
    showCornerDecoStamp: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val cornerStamp = if (showCornerDecoStamp) rememberCornerDecoStamp() else CornerDecoStamp.NONE
    Box(
        modifier = modifier
            .graphicsLayer { clip = false }
            .background(containerColor, shape)
            .mochibunCardBorder(
                cornerRadius = cornerRadius,
                borderColor = borderColor,
                borderWidth = borderWidth
            )
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer { clip = false }
                .padding(contentPadding),
            content = content
        )
        if (cornerStamp != CornerDecoStamp.NONE) {
            CornerDecoStampBadge(
                stamp = cornerStamp,
                corner = Alignment.TopEnd,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.dp, y = (-6).dp)
            )
        }
    }
}

/**
 * Lace dialog whose only bottom button is a dismiss pill floating over the bottom-centre rim,
 * the same way the folder dialog shows its close pill. Use it for dialogs with a single
 * close / cancel action; dialogs with two buttons keep their normal button row.
 *
 * The pill sits outside the lace frame (so scrolling content never moves it) and overlaps the
 * rim by 2dp. The frame's content gets extra bottom padding, outside any scroll container the
 * caller adds, so the last item can always scroll clear of the pill.
 *
 * [showClose] hides the pill for in-dialog sub-views that bring their own buttons (for example a
 * delete confirmation).
 */
@Composable
fun KeitaiLaceDialogWithClose(
    isCloseFocused: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    closeLabel: String = "close",
    showClose: Boolean = true,
    cardCornerRadius: Dp = 22.dp,
    contentPadding: Dp = 20.dp, // KeitaiLaceContainer's default for its default lace sizing
    containerColor: Color = ActiveTheme.surface,
    borderColor: Color = ActiveTheme.cardBorder,
    content: @Composable BoxScope.() -> Unit
) {
    Box(modifier = Modifier.graphicsLayer { clip = false }) {
        KeitaiLaceContainer(
            cardCornerRadius = cardCornerRadius,
            contentPadding = contentPadding,
            containerColor = containerColor,
            borderColor = borderColor,
            modifier = modifier
        ) {
            Box(
                modifier = Modifier
                    .graphicsLayer { clip = false }
                    .padding(
                        bottom = if (showClose) {
                            (FLOATING_PILL_CLEARANCE - contentPadding).coerceAtLeast(0.dp)
                        } else {
                            0.dp
                        }
                    ),
                content = content
            )
        }

        if (showClose) {
            KawaiiClosePill(
                label = closeLabel,
                isFocused = isCloseFocused,
                onClick = onClose,
                docomoIndex = if (closeLabel.equals("back", ignoreCase = true)) 40 else 5,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = 2.dp)
                    .width(154.dp)
            )
        }
    }
}

/**
 * Space kept between the frame's bottom edge and the end of its content when a floating pill is
 * shown. The 36dp pill covers the bottom 34dp; dialog content adds its own ~14dp inner padding
 * on top of this, leaving a clear gap above the pill.
 */
private val FLOATING_PILL_CLEARANCE = 30.dp

@Composable
fun KawaiiDialogItem(
    text: String,
    isFocused: Boolean,
    modifier: Modifier = Modifier,
    docomoIndex: Int? = null,
    docomoSize: Dp = 16.dp,
    icon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    isDestructive: Boolean = false,
    textAlign: TextAlign = TextAlign.Start,
    fontSize: TextUnit = 14.sp,
    horizontalPadding: Dp = 10.dp,
    jumpNumber: Int? = null,
    marqueeWhenFocused: Boolean = false,
    trailingContent: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    val theme = LocalLauncherTheme.current
    val cornerRadius = 12.dp
    val shape = RoundedCornerShape(cornerRadius)
    val selected = isFocused && enabled
    val bg = when {
        !enabled -> Color.Transparent
        isFocused && isDestructive -> destructiveBgColor
        isFocused -> theme.focusedContainerColor
        else -> Color.Transparent
    }
    val outlineColor = if (isDestructive) destructiveColor else theme.accentDeep
    val textColor = when {
        !enabled -> theme.fgTextColor.copy(alpha = 0.38f)
        isDestructive -> destructiveColor
        isFocused -> theme.fgTextColor
        else -> theme.appActionColor
    }

    Row(
        modifier = modifier
            .graphicsLayer { clip = false }
            .softGlowFocus(
                isSelected = selected,
                cornerRadius = cornerRadius,
                borderColor = outlineColor,
                containerTint = Color.Transparent,
                showOuterGlow = false
            )
            .clip(shape)
            .background(bg, shape)
            .then(
                if (enabled) {
                    Modifier.clickable { onClick() }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = horizontalPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            icon()
            Spacer(modifier = Modifier.width(8.dp))
        } else if (docomoIndex != null) {
            val iconTint = when {
                !enabled -> theme.fgTextColor.copy(alpha = 0.38f)
                isDestructive -> destructiveColor.copy(alpha = 0.85f)
                else -> null
            }
            DocomoPictogram(
                index = docomoIndex,
                tint = iconTint,
                size = docomoSize
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            color = textColor,
            fontSize = fontSize,
            fontWeight = if (isFocused) FontWeight.Bold else FontWeight.Medium,
            textAlign = textAlign,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .then(
                    if (marqueeWhenFocused) {
                        Modifier.basicMarquee(
                            iterations = if (isFocused && enabled) Int.MAX_VALUE else 0,
                            initialDelayMillis = 800,
                            velocity = 24.dp
                        )
                    } else {
                        Modifier
                    }
                )
        )
        if (jumpNumber != null) {
            JumpNumberBadge(
                digit = jumpNumber,
                isFocused = isFocused,
                modifier = Modifier.padding(start = 6.dp)
            )
        }
        if (trailingContent != null) {
            trailingContent()
        }
    }
}

@Composable
fun KawaiiDialogPillButton(
    text: String,
    isFocused: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isPrimary: Boolean = false,
    isDestructive: Boolean = false,
    onClick: () -> Unit
) {
    val theme = LocalLauncherTheme.current
    val shape = CircleShape
    val bg = when {
        !enabled -> theme.unfocusedCardBgColor.copy(alpha = 0.45f)
        isDestructive && isFocused -> destructiveColor
        isDestructive -> destructiveBgColor
        isPrimary && isFocused -> theme.appActionColor
        isPrimary -> theme.appActionColor.copy(alpha = 0.85f)
        isFocused -> theme.selectedContainerColor
        else -> Color.Transparent
    }
    val borderColor = when {
        !enabled -> theme.greetingOutlineColor.copy(alpha = 0.3f)
        isDestructive -> destructiveColor
        isFocused -> theme.fgTextColor
        isPrimary -> theme.appActionColor
        else -> theme.greetingOutlineColor.copy(alpha = 0.6f)
    }
    val primaryInk = remember(theme.appActionColor, theme.surface) {
        Color(
            ColorContrast.legibleInk(
                background = theme.appActionColor.toArgb(),
                preferred = Color.White.toArgb(),
                alternate = theme.surface.toArgb()
            )
        )
    }
    val contentColor = when {
        !enabled -> theme.fgTextColor.copy(alpha = 0.38f)
        isDestructive && isFocused -> Color.White
        isDestructive -> destructiveColor
        isPrimary -> primaryInk
        isFocused -> theme.fgTextColor
        else -> theme.appActionColor
    }

    Box(
        modifier = modifier
            .graphicsLayer { clip = false }
            .softGlowFocus(isSelected = isFocused && enabled, cornerRadius = 20.dp)
            .clip(shape)
            .background(bg, shape)
            .border(
                width = if (isFocused) 1.5.dp else 1.dp,
                color = borderColor,
                shape = shape
            )
            .then(
                if (enabled) {
                    Modifier.clickable { onClick() }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

/**
 * Crisp pixel-art ribbon bow badge for dialog headers and decorative accents.
 * Uses the pixel-art ribbon bow asset ([one.crinklecod.mochibun.R.drawable.bow]).
 *
 * FilterQuality.None is strictly required here: on the AT-M120's 480x800 display, default bilinear
 * filtering causes muddy interpolation artifacts along 1-bit pixel art edges.
 */
private val bowCacheLock = Any()

@Volatile
private var cachedBowBitmap: ImageBitmap? = null

@Composable
fun rememberBowBitmap(): ImageBitmap {
    val appContext = LocalContext.current.applicationContext
    return remember(appContext) {
        cachedBowBitmap ?: synchronized(bowCacheLock) {
            cachedBowBitmap ?: run {
                val boundsOpts = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                    inScaled = false
                }
                BitmapFactory.decodeResource(appContext.resources, R.drawable.bow, boundsOpts)
                var sample = 1
                if (boundsOpts.outWidth > 50 || boundsOpts.outHeight > 50) {
                    while (boundsOpts.outWidth / (sample * 2) >= 50 &&
                        boundsOpts.outHeight / (sample * 2) >= 50
                    ) {
                        sample *= 2
                    }
                }
                val sampleOpts = BitmapFactory.Options().apply {
                    inScaled = false
                    inSampleSize = sample
                }
                BitmapFactory.decodeResource(appContext.resources, R.drawable.bow, sampleOpts)
                    .asImageBitmap()
                    .also { cachedBowBitmap = it }
            }
        }
    }
}

/** Drops cached dialog icon, corner stamp, and bow bitmaps on critical memory trim; re-decodes on demand. */
fun clearDialogBitmapCaches() {
    synchronized(bowCacheLock) {
        cachedBowBitmap = null
    }
    clearDocomoAtlasCache()
    clearCornerDecoStampCache()
}

@Composable
fun PixelRibbonBow(
    modifier: Modifier = Modifier,
    width: Dp = 56.dp,
    height: Dp = 46.dp
) {
    val bowBitmap = rememberBowBitmap()
    Image(
        bitmap = bowBitmap,
        contentDescription = "Ribbon Bow",
        filterQuality = FilterQuality.None,
        modifier = modifier.size(width = width, height = height)
    )
}
