package one.crinklecod.mochibun.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import one.crinklecod.mochibun.ui.theme.ActiveTheme
import one.crinklecod.mochibun.ui.theme.focusedContainerColor

// Integer dp bob: 0,1,2,1 repeating each second, on the shared 250 ms rememberKeitaiStep ticker
private fun bobDpFor(step: Int): Int = when (step % 4) { 1, 3 -> 1; 2 -> 2; else -> 0 }

/**
 * Shared pill body: "{heart} {chevron} {label} {chevron} {heart}". The hearts flip ♡/♥ each
 * second (a composition read, but derivedStateOf limits it to one recomposition per flip);
 * the chevron bob is read only inside Modifier.offset's layout lambda.
 */
@Composable
private fun KeitaiNavPill(
    label: String,
    chevron: String,
    bobOffset: (bobPx: Int) -> IntOffset,
    isFocused: Boolean,
    animate: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    docomoIndex: Int? = null
) {
    val step = rememberKeitaiStep(animate)
    val heart by remember { derivedStateOf { if (step.intValue >= 4) "♥" else "♡" } }
    val bobModifier = Modifier.offset {
        val bobPx = bobDpFor(step.intValue).dp.roundToPx()
        bobOffset(bobPx)
    }
    val textColor = if (isFocused) ActiveTheme.accentDeep else ActiveTheme.textPrimary
    val pillRadius = 18.dp
    val shape = CircleShape

    @Composable
    fun Glyph(text: String, glyphModifier: Modifier = Modifier) = Text(
        text = text,
        modifier = glyphModifier,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = textColor,
        maxLines = 1
    )

    Box(
        modifier = modifier
            .height(36.dp)
            .graphicsLayer { clip = false }
            .softGlowFocus(
                isSelected = isFocused,
                cornerRadius = pillRadius,
                glowColor = ActiveTheme.selectionGlow,
                borderColor = ActiveTheme.accentDeep,
                containerTint = Color.Transparent,
                showOuterGlow = false
            )
            .clip(shape)
            .background(if (isFocused) ActiveTheme.current.focusedContainerColor else ActiveTheme.unfocusedCardBg)
            .then(
                if (!isFocused) {
                    Modifier.border(
                        width = 1.dp,
                        color = ActiveTheme.cardBorder,
                        shape = shape
                    )
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            // Fixed-width heart slots so the ♡/♥ flip never shifts the label
            Box(Modifier.width(12.dp), contentAlignment = Alignment.Center) { Glyph(heart) }
            Glyph(chevron, bobModifier)
            if (docomoIndex != null) {
                DocomoPictogram(
                    index = docomoIndex,
                    size = 12.dp
                )
            }
            Glyph(label)
            Glyph(chevron, bobModifier)
            Box(Modifier.width(12.dp), contentAlignment = Alignment.Center) { Glyph(heart) }
        }
    }
}

/**
 * Dialog / modal dismiss pill: "♡ ◄ Close ◄ ♡". Chevrons nudge left while focused
 * (or always, with [animateAlways]).
 */
@Composable
fun KawaiiClosePill(
    isFocused: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "close",
    animateAlways: Boolean = false,
    docomoIndex: Int? = 5
) {
    KeitaiNavPill(
        label = label,
        chevron = "◄",
        bobOffset = { IntOffset(-it, 0) },
        isFocused = isFocused,
        animate = isFocused || animateAlways,
        onClick = onClick,
        modifier = modifier,
        docomoIndex = docomoIndex
    )
}

/** Which way Home lies from the screen hosting a [KawaiiReturnHomePill]. */
enum class HomePillDirection {
    UP,    // App Drawer: ▲, bobs up
    LEFT,  // Notifications (page 2 -> 1): ◀, bobs left
    RIGHT  // Widgets/Stats (page 0 -> 1): ▶, bobs right
}

/**
 * Screen return pill: "♡ ▲ Home ▲ ♡". Chevrons point and bob toward Home while focused.
 */
@Composable
fun KawaiiReturnHomePill(
    isFocused: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "home",
    direction: HomePillDirection = HomePillDirection.UP,
    animateAlways: Boolean = false,
    docomoIndex: Int? = 72
) {
    val chevron = when (direction) {
        HomePillDirection.UP -> "▲"
        HomePillDirection.LEFT -> "◀"
        HomePillDirection.RIGHT -> "▶"
    }
    val bobOffset: (Int) -> IntOffset = when (direction) {
        HomePillDirection.UP -> { bobPx -> IntOffset(0, -bobPx) }
        HomePillDirection.LEFT -> { bobPx -> IntOffset(-bobPx, 0) }
        HomePillDirection.RIGHT -> { bobPx -> IntOffset(bobPx, 0) }
    }
    KeitaiNavPill(
        label = label,
        chevron = chevron,
        bobOffset = bobOffset,
        isFocused = isFocused,
        animate = isFocused || animateAlways,
        onClick = onClick,
        modifier = modifier,
        docomoIndex = docomoIndex
    )
}
