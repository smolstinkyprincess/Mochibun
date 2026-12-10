/**
 * Mochibun Application Drawer Screen.
 * Manages the scrollable A-Z application list, interactive vertical alphabet rail,
 * and decorative scalloped cloud frames tailored for the Chinoe AT-M120's 480x800 display.
 */
package one.crinklecod.mochibun.ui.screens

import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import one.crinklecod.mochibun.data.model.CardBorderStyle
import one.crinklecod.mochibun.data.model.LauncherApp
import one.crinklecod.mochibun.data.model.AppDrawerSortMode
import one.crinklecod.mochibun.data.repository.CustomCardBorderManager
import one.crinklecod.mochibun.ui.theme.*
import one.crinklecod.mochibun.ui.components.*

private data class SquircleTint(val container: Color, val border: Color)

// Alternating pastel squircle colors matching Mochibun's reference styling
private val SQUIRCLE_TINTS = listOf(
    SquircleTint(container = Color(0xFFD4F1E8), border = Color(0xFFA5E2CD)), // Mint
    SquircleTint(container = Color(0xFFFCE2E6), border = Color(0xFFF6ACB9)), // Soft Peach/Pink
    SquircleTint(container = Color(0xFFE2D9F7), border = Color(0xFFC7B6EE))  // Soft Lilac
)

private val DrawerCardShape = RoundedCornerShape(22.dp)
private val DrawerSquircleShape = RoundedCornerShape(16.dp)

internal val DRAWER_ALPHABET = ('A'..'Z').toList()
internal val DRAWER_ALPHABET_STRINGS = ('A'..'Z').map { it.toString() }

// Helper for A-Z section grouping and fast scrolling
fun firstLetterOf(label: String): Char {
    val c = label.trim().firstOrNull()?.uppercaseChar() ?: return '#'
    return if (c in 'A'..'Z') c else '#'
}

/**
 * Soft pill-curved app card in the drawer.
 * Renders an unclipped soft glow on D-pad selection and uses FilterQuality.None on icon images
 * to preserve crisp 1:1 pixel rendering on the 480x800 screen.
 */
@Composable
fun AppDrawerCard(
    app: LauncherApp,
    index: Int,
    isSelected: Boolean,
    borderStyle: CardBorderStyle = CardBorderStyle.SOLID,
    onAppClick: (LauncherApp) -> Unit,
    onAppLongClick: (LauncherApp) -> Unit,
    entranceProgress: () -> Float = { 1f },
    modifier: Modifier = Modifier
) {
    val theme = LocalLauncherTheme.current
    val squircleTint = SQUIRCLE_TINTS[index % SQUIRCLE_TINTS.size]

    val cardBrush = remember(isSelected, theme) {
        if (isSelected) {
            Brush.horizontalGradient(
                colors = listOf(
                    theme.focusedContainerColor,
                    theme.focusedContainerEndColor
                )
            )
        } else {
            SolidColor(theme.unfocusedCardBgColor)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
            .graphicsLayer {
                clip = false
                if (index in 0..5) {
                    val progress = entranceProgress()
                    if (progress < 1f) {
                        val delay = index * 0.08f
                        val raw = ((progress - delay) / (1f - delay)).coerceIn(0f, 1f)
                        val rowProgress = FastOutSlowInEasing.transform(raw)
                        translationY = (1f - rowProgress) * 14.dp.toPx()
                        alpha = 0.25f + 0.75f * rowProgress
                    } else {
                        translationY = 0f
                        alpha = 1f
                    }
                }
            }
            .then(
                if (isSelected) {
                    Modifier.softGlowFocus(
                        isSelected = true,
                        cornerRadius = 22.dp,
                        bringIntoView = false,
                        animateScale = false
                    )
                } else {
                    Modifier
                }
            )
            .then(
                if (borderStyle != CardBorderStyle.SOLID) {
                    Modifier.mochibunCardBorder(
                        cornerRadius = 22.dp,
                        borderColor = theme.unfocusedCardBorderColor,
                        borderWidth = 1.5.dp,
                        allowCustomNineSlice = false,
                        styleOverride = borderStyle
                    )
                } else {
                    Modifier
                }
            )
            .clip(DrawerCardShape)
            .background(cardBrush, DrawerCardShape)
            .then(
                if (borderStyle == CardBorderStyle.SOLID) {
                    Modifier.border(1.5.dp, theme.unfocusedCardBorderColor, DrawerCardShape)
                } else {
                    Modifier
                }
            )
            .combinedClickable(
                onClick = { onAppClick(app) },
                onLongClick = { onAppLongClick(app) }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Squircle badge with alternating pastel tint (icon is 8dp inset, so no corner clip needed)
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(squircleTint.container, DrawerSquircleShape)
                    .border(1.dp, squircleTint.border, DrawerSquircleShape),
                contentAlignment = Alignment.Center
            ) {
                val icon = rememberAppIcon(app)
                if (icon != null) {
                    // FilterQuality.None avoids bilinear blurring on low-resolution / pixel icons at 480x800
                    Image(
                        bitmap = icon,
                        contentDescription = app.name,
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            // App Title in deep mauve/violet typography
            Text(
                text = app.name,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = theme.palette.textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun AlphabetRailItem(
    letterStr: String,
    isActive: Boolean,
    isDpadHovered: Boolean,
    isAvailable: Boolean,
    theme: LauncherTheme,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .padding(horizontal = 2.dp, vertical = 0.5.dp)
            .then(
                if (isDpadHovered) {
                    Modifier
                        .softGlowFocus(
                            isSelected = true,
                            cornerRadius = 8.dp,
                            bringIntoView = false,
                            animateScale = false
                        )
                        .clip(RoundedCornerShape(8.dp))
                        .background(theme.focusedContainerColor.copy(alpha = 0.85f))
                        .border(1.dp, theme.selectionGlowColor.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                } else {
                    Modifier
                }
            )
    ) {
        Text(
            text = letterStr,
            fontSize = 12.sp,
            lineHeight = 12.sp,
            style = LocalTextStyle.current.copy(
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            ),
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            color = when {
                isDpadHovered -> theme.palette.textColor
                isActive -> theme.palette.textColor
                isAvailable -> theme.palette.textColor.copy(alpha = 0.70f)
                else -> theme.palette.outline.copy(alpha = 0.45f)
            },
            modifier = if (isActive) {
                Modifier.graphicsLayer {
                    scaleX = 1.16f
                    scaleY = 1.16f
                }
            } else {
                Modifier
            }
        )
    }
}

/**
 * Vertical alphabetical rail (A–Z Index) along the far-right edge.
 * Supports direct tap, continuous drag-scrubbing, and physical D-pad hover selection.
 */
@Composable
fun DrawerAlphabetRail(
    availableLetters: Set<Char>,
    activeLetter: Char? = null,
    isRailFocused: Boolean = false,
    hoveredLetter: Char? = null,
    onLetterTap: (Char) -> Unit,
    modifier: Modifier = Modifier
) {
    val theme = LocalLauncherTheme.current
    val currentOnLetterTap by rememberUpdatedState(onLetterTap)

    Column(
        modifier = modifier
            .width(28.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val height = size.height
                    if (height > 0) {
                        val idx = ((offset.y / height) * DRAWER_ALPHABET.size)
                            .toInt()
                            .coerceIn(0, DRAWER_ALPHABET.lastIndex)
                        currentOnLetterTap(DRAWER_ALPHABET[idx])
                    }
                }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, _ ->
                    val height = size.height
                    if (height > 0) {
                        val idx = ((change.position.y / height) * DRAWER_ALPHABET.size)
                            .toInt()
                            .coerceIn(0, DRAWER_ALPHABET.lastIndex)
                        currentOnLetterTap(DRAWER_ALPHABET[idx])
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        DRAWER_ALPHABET.forEachIndexed { index, letter ->
            val isDpadHovered = isRailFocused && letter == hoveredLetter
            val isActive = isDpadHovered || (!isRailFocused && letter == activeLetter)
            val isAvailable = letter in availableLetters
            AlphabetRailItem(
                letterStr = DRAWER_ALPHABET_STRINGS[index],
                isActive = isActive,
                isDpadHovered = isDpadHovered,
                isAvailable = isAvailable,
                theme = theme,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .wrapContentHeight(Alignment.CenterVertically)
            )
        }
    }
}

@Composable
fun AppDrawerScreen(
    visibleApps: List<LauncherApp>,
    // Provider, not a value: the focused index changes on every D-pad step / T9 jump, and reading
    // it only inside derived states and item scopes keeps those steps from recomposing MainLauncher
    // and every visible card (only the two cards whose selection flips recompose).
    selectedDrawerIndex: () -> Int,
    letterStarts: Map<Char, Int>,
    isRailFocused: Boolean = false,
    hoveredRailLetter: Char? = null,
    sortMode: AppDrawerSortMode = AppDrawerSortMode.ALPHABETICAL,
    listState: LazyListState = rememberLazyListState(),
    onAppClick: (LauncherApp) -> Unit,
    onAppLongClick: (LauncherApp) -> Unit,
    onOptionsClick: (() -> Unit)? = null,
    onCycleSortClick: (() -> Unit)? = null,
    onBackToHome: () -> Unit,
    onLetterTap: (Char) -> Unit,
    isModalOpen: Boolean = false,
    modifier: Modifier = Modifier
) {
    val theme = LocalLauncherTheme.current
    val activeBorderStyle by CustomCardBorderManager.activeBorderStyle.collectAsState()

    // Each of these flips far less often than the index itself (letter boundary, -1 header pill,
    // valid focus), so this body only recomposes on those transitions.
    val currentDrawerLetter by remember(visibleApps, selectedDrawerIndex) {
        derivedStateOf {
            val index = selectedDrawerIndex()
            if (index in visibleApps.indices) firstLetterOf(visibleApps[index].name) else null
        }
    }
    val isHeaderPillFocused by remember(selectedDrawerIndex) {
        derivedStateOf { selectedDrawerIndex() == -1 }
    }
    val hasValidSelection by remember(visibleApps, selectedDrawerIndex) {
        derivedStateOf { selectedDrawerIndex() in visibleApps.indices }
    }

    // GPU-only staggered entrance cascade for the first screen of cards (rows 0..5)
    val entranceProgress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entranceProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 220, easing = LinearEasing)
        )
    }
    val entranceProgressProvider = remember(entranceProgress) { { entranceProgress.value } }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(theme.bgColor)
            // Focus isolation / event shield: Consume tap events so touches never leak to Home items underneath
            .pointerInput(Unit) {
                detectTapGestures { }
            }
            // Intercept hardware keys at the root level before children can consume them
            .onPreviewKeyEvent { event ->
                if (!isModalOpen) {
                    val native = event.nativeKeyEvent
                    val isLsk = native.keyCode == KeyEvent.KEYCODE_APP_SWITCH ||
                        native.keyCode == KeyEvent.KEYCODE_MENU ||
                        native.keyCode == KeyEvent.KEYCODE_F1 ||
                        native.scanCode == 580 ||
                        native.scanCode == 59
                    if (isLsk) {
                        if (native.action == KeyEvent.ACTION_DOWN && native.repeatCount == 0) {
                            onOptionsClick?.invoke()
                        }
                        return@onPreviewKeyEvent true
                    }
                    val isRsk = native.keyCode == KeyEvent.KEYCODE_BACK ||
                        native.keyCode == KeyEvent.KEYCODE_ESCAPE ||
                        native.keyCode == KeyEvent.KEYCODE_F4 ||
                        native.keyCode == KeyEvent.KEYCODE_CAMERA ||
                        native.scanCode == 212 ||
                        native.scanCode == 62 ||
                        native.scanCode == 158
                    if (isRsk) {
                        if (native.action == KeyEvent.ACTION_DOWN && native.repeatCount == 0) {
                            onCycleSortClick?.invoke()
                        }
                        return@onPreviewKeyEvent true
                    }
                    false
                } else {
                    false
                }
            }
    ) {
        // Scrollable App Cards List
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 14.dp, end = 32.dp)
                .graphicsLayer { clip = false },
            contentPadding = PaddingValues(top = 74.dp, bottom = 86.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(
                visibleApps,
                key = { _, app -> app.componentKey },
                contentType = { _, _ -> "app_card" }
            ) { index, app ->
                val isFocusedItem by remember(index, selectedDrawerIndex) {
                    derivedStateOf { selectedDrawerIndex() == index }
                }
                AppDrawerCard(
                    app = app,
                    index = index,
                    isSelected = isFocusedItem && !isRailFocused,
                    borderStyle = activeBorderStyle,
                    onAppClick = onAppClick,
                    onAppLongClick = onAppLongClick,
                    entranceProgress = entranceProgressProvider
                )
            }
        }

        TopLavenderClouds(
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // Decorative Top Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(top = 48.dp),
            contentAlignment = Alignment.Center
        ) {
            // UP past the first card parks focus at -1: show the return pill in the header slot
            if (isHeaderPillFocused && !isRailFocused) {
                KawaiiReturnHomePill(isFocused = true, onClick = onBackToHome)
            } else {
                MochibunSectionHeader("Applications")
            }
        }

        DrawerAlphabetRail(
            availableLetters = letterStarts.keys,
            activeLetter = if (isRailFocused) hoveredRailLetter ?: currentDrawerLetter else currentDrawerLetter,
            isRailFocused = isRailFocused,
            hoveredLetter = hoveredRailLetter,
            onLetterTap = onLetterTap,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(top = 60.dp, bottom = 68.dp, end = 4.dp)
                .fillMaxHeight()
        )

        BottomLavenderClouds(
            modifier = Modifier.align(Alignment.BottomCenter)
        )

        // Bottom Keitai Softkey Bar: [ ♡ Options ]  ......  [ 🔤 Sort ]
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val hasFocusedApp = hasValidSelection && !isRailFocused
            SoftKeyPromptPill(
                label = "Options",
                icon = "♡",
                enabled = hasFocusedApp,
                onClick = { onOptionsClick?.invoke() }
            )

            SoftKeyPromptPill(
                label = sortMode.label,
                icon = sortMode.icon,
                enabled = true,
                onClick = { onCycleSortClick?.invoke() }
            )
        }
    }
}
