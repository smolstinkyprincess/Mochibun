/**
 * Main Home Screen surface for Mochibun.
 * Orchestrates the greeting banner, digital clock, favorite apps/folders card,
 * and bottom app drawer handle within the Chinoe AT-M120's 480x800 display envelope.
 */
package one.crinklecod.mochibun.ui.screens

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import one.crinklecod.mochibun.core.sound.SoundEffect
import one.crinklecod.mochibun.core.sound.SoundEffectManager
import one.crinklecod.mochibun.data.prefs.CornerDecoStamp
import one.crinklecod.mochibun.data.prefs.HomeClockStyle
import one.crinklecod.mochibun.data.prefs.HomeMascotSize
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.data.repository.J2meGameRepository
import one.crinklecod.mochibun.data.repository.NotificationTracker
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import one.crinklecod.mochibun.data.model.FavoriteFolder
import one.crinklecod.mochibun.data.model.FavoriteSlotItem
import one.crinklecod.mochibun.data.model.LauncherApp
import one.crinklecod.mochibun.data.repository.IconPackManager
import one.crinklecod.mochibun.data.repository.currentCardBorderState
import one.crinklecod.mochibun.ui.components.kawaiiCardMotifs
import one.crinklecod.mochibun.ui.dialogs.PixelRibbonBow
import one.crinklecod.mochibun.ui.theme.*
import one.crinklecod.mochibun.ui.components.*
import one.crinklecod.mochibun.pet.PetManager
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// dynamic pastel theme colors provided via LocalLauncherTheme and MochibunThemePalette
private val FavoriteSquircleShape = RoundedCornerShape(16.dp)
private val DrawerHandleShape = CircleShape
private val FavoritesCardCorner = 22.dp
private val FavoriteSlotScaleSpec = tween<Float>(120)
private val FavoriteSlotOuterPaddingModifier = Modifier.padding(horizontal = 2.dp)
private val FavoriteSlotBoxSizeModifier = Modifier.size(60.dp)
private val FavoriteSlotInnerPaddingModifier = Modifier.padding(3.dp)
private val FavoriteSlotIconModifier = Modifier.size(34.dp)
private val FavoriteSlotFolderFallbackModifier = Modifier.size(32.dp)
private val FavoriteSlotLabelSpacerModifier = Modifier.height(4.dp)
private val FavoriteSlotLabelModifier = Modifier.widthIn(max = 80.dp)
/** Favorite slots shown per page on the Home card (also used by MainLauncher for page jumps). */
const val FAVORITES_PAGE_SIZE = 3

/** Number of Favorites pages; always at least 1 so an empty card still has a page. */
internal fun favoritePageCount(itemCount: Int): Int =
    ((itemCount + FAVORITES_PAGE_SIZE - 1) / FAVORITES_PAGE_SIZE).coerceAtLeast(1)

/** The page that shows [selectedIndex], clamped to the pages that exist. */
internal fun favoritePageForIndex(selectedIndex: Int, itemCount: Int): Int =
    (selectedIndex / FAVORITES_PAGE_SIZE).coerceIn(0, favoritePageCount(itemCount) - 1)

/** Index to select when jumping to [page] (swipe / page dot): its first slot, clamped to the list. */
internal fun firstFavoriteIndexOfPage(page: Int, itemCount: Int): Int =
    (page * FAVORITES_PAGE_SIZE).coerceIn(0, (itemCount - 1).coerceAtLeast(0))

// Resting motifs tucked near the bottom corners only: the top corners hold the bow and Mochibunny.
private val FavoritesCardMotifs = listOf(
    CardMotifSpec(
        type = KawaiiMotifType.MINI_HEART_OUTLINE, // accentDeep
        anchor = CardMotifAnchor.BOTTOM_LEFT,
        sizeDp = 9.dp,
        offsetXDp = 2.dp,
        offsetYDp = 3.dp,
        alpha = 0.55f
    ),
    CardMotifSpec(
        type = KawaiiMotifType.SPARKLE_FOUR_POINT_FILLED, // primary
        anchor = CardMotifAnchor.BOTTOM_RIGHT,
        sizeDp = 9.dp,
        offsetXDp = (-2).dp,
        offsetYDp = 3.dp,
        alpha = 0.65f
    ),
    CardMotifSpec(
        type = KawaiiMotifType.DIAMOND_GLINT, // primary
        anchor = CardMotifAnchor.BOTTOM_RIGHT,
        sizeDp = 5.dp,
        offsetXDp = (-14).dp,
        offsetYDp = 6.dp,
        alpha = 0.45f
    )
)

// Blush, lilac, mint, peach: cycled across favorite slots for a candy-box look.
private val FavoriteSlotPastels = arrayOf(
    Color(0xFFF8BBD0),
    Color(0xFFE1BEE7),
    Color(0xFFC8E6C9),
    Color(0xFFFFE0B2)
)
private val FavoriteSlotHighlight = Color.White.copy(alpha = 0.7f)

private fun favoriteSlotTint(index: Int): Color = FavoriteSlotPastels[index % FavoriteSlotPastels.size]

private data class ChargingSparkleParticle(
    val dirX: Float,
    val dirY: Float,
    val distanceDp: Float,
    val isHeart: Boolean,
    val colorSlot: Int
)

private val ChargingSparkleParticles: List<ChargingSparkleParticle> = List(8) { index ->
    val angle = (index * (2.0 * PI / 8.0)) - (PI / 8.0)
    ChargingSparkleParticle(
        dirX = cos(angle).toFloat(),
        dirY = sin(angle).toFloat(),
        distanceDp = if (index % 2 == 0) 38f else 28f,
        isHeart = index % 2 == 1,
        colorSlot = index % 3
    )
}

/**
 * Main Home Screen composable recreating the kawaii Mochibun layout.
 * Accurately fits 480x800 displays with tight recomposition scopes.
 */
@Composable
fun HomeScreen(
    context: Context,
    favoriteItems: List<FavoriteSlotItem> = emptyList(),
    modifier: Modifier = Modifier,
    userName: String = "",
    selectedFavoriteIndexProvider: () -> Int = { 0 },
    folderIconRefreshKey: Int = 0,
    homeFocusAreaProvider: () -> Int = { 0 }, // 0 = favorites, 1 = header banner, 2 = drawer handle, 3 = clock, 4 = mascot
    isHomeScreenActive: Boolean = true,
    // Home is on screen, even with the pet pill open over it: keeps the mascot glow / bob and the
    // ticker running. isHomeScreenActive is false while the pill (a modal) has the keys.
    isHomeVisible: Boolean = isHomeScreenActive,
    isChargingBurstActive: Boolean = isHomeVisible,
    isPetPillOpenProvider: () -> Boolean = { false },
    petPillSelectionProvider: () -> Int = { 0 },
    showPetStatsProvider: () -> Boolean = { false },
    mascotReaction: MascotReaction = MascotReaction(),
    chargingCelebrationSeq: Int = 0,
    onMascotClick: () -> Unit = {},
    onPetPillOptionClick: (Int) -> Unit = {},
    onDismissPetPill: () -> Unit = {},
    onHeaderClick: () -> Unit = {},
    onHeaderLongClick: () -> Unit = {},
    onAppClick: (LauncherApp) -> Unit = {},
    onAppLongClick: (LauncherApp) -> Unit = {},
    onFolderClick: (FavoriteFolder) -> Unit = {},
    onFolderLongClick: (FavoriteFolder) -> Unit = {},
    onOpenDrawer: () -> Unit = {},
    onNavigateToStats: () -> Unit = {},
    onNavigateToNotifications: () -> Unit = {},
    onFavoritePageChange: (page: Int) -> Unit = {}
) {
    // Only the count is shown on Home. Collecting the whole list recomposed this body on every
    // notification repost (new list instance each time, even when the size is unchanged).
    val notificationsState = NotificationTracker.notifications.collectAsState()
    val unreadNotifCount by remember { derivedStateOf { notificationsState.value.size } }
    val isTickerEnabled by PreferencesManager.isSubDisplayTickerEnabled.collectAsState()
    val isTickerDark by PreferencesManager.isSubDisplayTickerDark.collectAsState()
    val homeMascotSize by PreferencesManager.homeMascotSize.collectAsState()
    val petPillBounds = remember { PetPillBounds() }
    val currentOnDismissPetPill = rememberUpdatedState(onDismissPetPill)
    val onClockClick = remember(context) { { launchClockApp(context) } }
    // One shared 4 Hz Keitai step clock for both Mochibunny and the bottom menu handle.
    val homeKeitaiStep = rememberKeitaiStep(active = isHomeVisible, totalSteps = MascotAtlasMath.TICK_WRAP)
    if (!isTickerEnabled) {
        StepCounterResumeSync()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .dismissPetPillOnOutsideTap(
                enabledProvider = isPetPillOpenProvider,
                consumeOutsideTapProvider = { isHomeScreenActive && homeFocusAreaProvider() == 4 },
                bounds = petPillBounds,
                onDismissState = currentOnDismissPetPill
            )
            .background(Color.Transparent)
    ) {
        HomePetPillRootBounds(
            isPetPillOpenProvider = isPetPillOpenProvider,
            petPillBounds = petPillBounds
        )

        // Main content column anchored to top within the 800px vertical envelope
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(6.dp))

            // 1. Top "Welcome Home" Banner with customizable user name
            HomeBannerSlot(
                userName = userName,
                isHomeScreenActive = isHomeScreenActive,
                homeFocusAreaProvider = homeFocusAreaProvider,
                isTickerEnabled = isTickerEnabled,
                isTickerDark = isTickerDark,
                unreadCount = unreadNotifCount,
                isTickerRunning = isHomeVisible,
                chargingCelebrationSeq = chargingCelebrationSeq,
                onClick = onHeaderClick,
                onLongClick = onHeaderLongClick
            )

            Spacer(modifier = Modifier.height(10.dp))

            // 2. Digital Clock & Date Section
            HomeClockSlot(
                isHomeScreenActive = isHomeScreenActive,
                isHomeVisible = isHomeVisible,
                homeFocusAreaProvider = homeFocusAreaProvider,
                onClick = onClockClick
            )

            Spacer(modifier = Modifier.height(4.dp))

            // 3. Favorites Card
            FavoritesCard(
                context = context,
                favoriteItems = favoriteItems,
                selectedFavoriteIndexProvider = selectedFavoriteIndexProvider,
                homeFocusAreaProvider = homeFocusAreaProvider,
                isHomeScreenActive = isHomeScreenActive,
                isHomeVisible = isHomeVisible,
                isPetPillOpenProvider = isPetPillOpenProvider,
                petPillSelectionProvider = petPillSelectionProvider,
                showPetStatsProvider = showPetStatsProvider,
                petPillBounds = petPillBounds,
                mascotSize = homeMascotSize,
                mascotReaction = mascotReaction,
                chargingCelebrationSeq = chargingCelebrationSeq,
                isChargingBurstActive = isChargingBurstActive,
                sharedStep = homeKeitaiStep,
                onMascotClick = onMascotClick,
                onPetPillOptionClick = onPetPillOptionClick,
                folderIconRefreshKey = folderIconRefreshKey,
                onAppClick = onAppClick,
                onAppLongClick = onAppLongClick,
                onFolderClick = onFolderClick,
                onFolderLongClick = onFolderLongClick,
                onPageChange = onFavoritePageChange
            )
        }

        // Scalloped lavender clouds matching the App Drawer
        BottomLavenderClouds(
            modifier = Modifier.align(Alignment.BottomCenter)
        )

        // 4. Bottom Keitai Soft-Key Bar: [ stats ]  ♥⇣♡ ♡⇣♥  [ notifs ]
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SoftKeyPromptPill(
                label = "stats",
                icon = "📊",
                onClick = onNavigateToStats
            )

            HomeDrawerHandleSlot(
                isHomeScreenActive = isHomeScreenActive,
                homeFocusAreaProvider = homeFocusAreaProvider,
                sharedStep = homeKeitaiStep,
                onClick = onOpenDrawer
            )

            SoftKeyPromptPill(
                label = "notifs",
                icon = "🔔",
                badgeCount = unreadNotifCount,
                onClick = onNavigateToNotifications
            )
        }
    }
}

@Composable
private fun HomeBannerSlot(
    userName: String,
    isHomeScreenActive: Boolean,
    homeFocusAreaProvider: () -> Int,
    isTickerEnabled: Boolean,
    isTickerDark: Boolean,
    unreadCount: Int,
    isTickerRunning: Boolean,
    chargingCelebrationSeq: Int,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val isFocused by remember(isHomeScreenActive, homeFocusAreaProvider) {
        derivedStateOf { isHomeScreenActive && homeFocusAreaProvider() == 1 }
    }
    WelcomeHomeBanner(
        userName = userName,
        isFocused = isFocused,
        isTickerEnabled = isTickerEnabled,
        isTickerDark = isTickerDark,
        unreadCount = unreadCount,
        isTickerRunning = isTickerRunning,
        chargingCelebrationSeq = chargingCelebrationSeq,
        onClick = onClick,
        onLongClick = onLongClick
    )
}

@Composable
private fun HomeClockSlot(
    isHomeScreenActive: Boolean,
    isHomeVisible: Boolean,
    homeFocusAreaProvider: () -> Int,
    onClick: () -> Unit
) {
    val isFocused by remember(isHomeScreenActive, homeFocusAreaProvider) {
        derivedStateOf { isHomeScreenActive && homeFocusAreaProvider() == 3 }
    }
    val clockStyle by PreferencesManager.homeClockStyle.collectAsState()
    ClockWidget(
        isFocused = isFocused,
        isHomeActive = isHomeVisible,
        style = clockStyle,
        onClick = onClick
    )
}

@Composable
private fun HomeDrawerHandleSlot(
    isHomeScreenActive: Boolean,
    homeFocusAreaProvider: () -> Int,
    sharedStep: IntState,
    onClick: () -> Unit
) {
    val isFocused by remember(isHomeScreenActive, homeFocusAreaProvider) {
        derivedStateOf { isHomeScreenActive && homeFocusAreaProvider() == 2 }
    }
    BottomDrawerHandle(
        isFocused = isFocused,
        isAnimating = isHomeScreenActive,
        sharedStep = sharedStep,
        onClick = onClick
    )
}

/**
 * Greeting + sub-display feed as one 3 Hz stepped marquee. Measures the feed once and shifts
 * a pre-measured text node in [Modifier.graphicsLayer] so 3 Hz ticks never recompose or
 * re-measure Text; the minimum height matches the measured 20sp greeting line so the banner keeps its size.
 */
@Composable
private fun GreetingMarquee(
    greeting: String,
    unreadCount: Int,
    color: Color,
    running: Boolean,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val feed = rememberSubDisplayFeed(unreadCount = unreadCount, greeting = greeting)
    val fontFamily = LocalLauncherFontFamily.current
    val style = remember(fontFamily) {
        TextStyle(
            fontFamily = fontFamily,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // Same height as the static 20sp greeting line, so the banner keeps its full, padded size
    // Measured with the inherited LocalTextStyle (the static Text's style, incl. its line height)
    val inheritedStyle = LocalTextStyle.current
    val greetingLineHeight = remember(inheritedStyle, density) {
        with(density) {
            measurer.measure(
                "♡ Welcome home ♡",
                inheritedStyle.merge(TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Medium))
            ).size.height.toDp()
        }
    }
    val feedWidthPx = remember(feed, style) {
        measurer.measure(feed, style).size.width
    }
    val charStepPx = remember(style) {
        (measurer.measure("MMMMMMMMMM", style).size.width / 10f).coerceAtLeast(4f)
    }

    // Width tracked via onSizeChanged instead of BoxWithConstraints, so mounting Home avoids a
    // SubcomposeLayout. fillMaxWidth makes this equal to the old constraints.maxWidth. Until the
    // first layout reports it, the static line shows; it is clipped/centered so it renders the same
    // pixels as marquee step 0, and the marquee takes over on the next frame if the feed overflows.
    val availableWidthPx = remember { mutableIntStateOf(Int.MAX_VALUE) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = greetingLineHeight)
            .onSizeChanged { availableWidthPx.intValue = it.width }
            .clipToBounds(),
        contentAlignment = Alignment.Center
    ) {
        if (feedWidthPx <= availableWidthPx.intValue || !running) {
            Text(
                text = feed,
                style = style,
                color = color,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip
            )
        } else {
            val loopUnit = remember(feed) { "$feed   ★   " }
            val loopText = remember(loopUnit, feed) { "$loopUnit$feed" }
            val loopUnitWidthPx = remember(loopUnit, style) {
                measurer.measure(loopUnit, style).size.width
            }
            val stepCount = remember(loopUnitWidthPx, charStepPx) {
                (loopUnitWidthPx / charStepPx).roundToInt().coerceAtLeast(1)
            }
            val pxPerStep = remember(loopUnitWidthPx, stepCount) {
                loopUnitWidthPx.toFloat() / stepCount
            }
            val tick = remember(loopUnit) { mutableIntStateOf(0) }

            LaunchedEffect(loopUnit, stepCount, lifecycleOwner) {
                lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    while (true) {
                        delay(320L) // 3 Hz tick
                        tick.intValue = (tick.intValue + 1) % stepCount
                    }
                }
            }

            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = loopText,
                    style = style,
                    color = color,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Visible,
                    modifier = Modifier
                        .wrapContentWidth(unbounded = true, align = Alignment.Start)
                        .graphicsLayer {
                            translationX = -(tick.intValue * pxPerStep)
                        }
                )
            }
        }
    }
}

/**
 * Top "Welcome Home" Banner.
 * Outlined pill container with rounded corners, bow badge anchored at top-center,
 * flanking sparkle/heart accents, and dynamically scaled/truncated user name.
 */
@Composable
fun WelcomeHomeBanner(
    modifier: Modifier = Modifier,
    userName: String = "",
    isFocused: Boolean = false,
    isTickerEnabled: Boolean = false,
    isTickerDark: Boolean = false,
    unreadCount: Int = 0,
    isTickerRunning: Boolean = true,
    chargingCelebrationSeq: Int = 0,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {}
) {
    val theme = LocalLauncherTheme.current
    val palette = theme.palette
    val hasCustomBorder = currentCardBorderState().hasCustomBorder
    val effectiveCornerRadius = if (hasCustomBorder) 16.dp else 32.dp
    val pillShape = remember(effectiveCornerRadius) { RoundedCornerShape(effectiveCornerRadius) }

    val pulseScale = remember { Animatable(1f) }
    var handledChargingSeq by remember { mutableIntStateOf(chargingCelebrationSeq) }
    LaunchedEffect(chargingCelebrationSeq) {
        if (chargingCelebrationSeq > handledChargingSeq) {
            handledChargingSeq = chargingCelebrationSeq
            pulseScale.snapTo(1f)
            pulseScale.animateTo(
                targetValue = 1.16f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
            pulseScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessLow
                )
            )
        }
    }

    val greetingText = if (userName.isBlank()) {
        "♡ Welcome home ♡"
    } else {
        "♡ Welcome home, ${userName.trim()} ♡"
    }

    val dynamicFontSize = when {
        greetingText.length > 25 -> 14.sp
        greetingText.length > 20 -> 16.sp
        greetingText.length > 16 -> 18.sp
        else -> 20.sp
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 18.dp)
    ) {
        // Flanking sparkle accents on the far left and right
        SparkleAccent(
            size = 14.dp,
            color = palette.outline,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = 6.dp, y = (-8).dp)
        )
        SparkleAccent(
            size = 12.dp,
            color = palette.primary.copy(alpha = 0.8f),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = 4.dp, y = 14.dp)
        )
        SparkleAccent(
            size = 14.dp,
            color = palette.outline,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .offset(x = (-6).dp, y = (-8).dp)
        )
        SparkleAccent(
            size = 12.dp,
            color = palette.primary.copy(alpha = 0.8f),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .offset(x = (-4).dp, y = 14.dp)
        )

        // Pill wrapped in the same dainty lace + pearl rim as the Favorites card. The frill takes
        // the outer 6dp (= contentPadding), and the inner padding is trimmed to match, so the
        // banner keeps its exact size and the bow / clock below don't move.
        KeitaiLaceContainer(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (isTickerEnabled) 8.dp else 14.dp)
                .softGlowFocus(isSelected = isFocused, cornerRadius = effectiveCornerRadius),
            cardCornerRadius = effectiveCornerRadius,
            scallopDepth = 3.dp,
            beadDiameter = 4.dp,
            contentPadding = 6.dp,
            containerColor = if (isTickerEnabled && isTickerDark) SubOledBackdrop else theme.greetingBgColor,
            borderColor = theme.greetingOutlineColor,
            beadBorderColor = ActiveTheme.accentDeep.copy(alpha = 0.45f),
            showCornerBows = false, // the top-centre bow badge is drawn below
            showCornerDecoStamp = false
        ) {
            // Inner pill: same shape as the lace card, so tap ripples stay rounded.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(pillShape)
                    .focusable()
                    .combinedClickable(
                        onClick = onClick,
                        onLongClick = onLongClick
                    )
                    // Ticker marquee: a little roomier (wider pill above, taller padding here)
                    .padding(horizontal = 12.dp, vertical = if (isTickerEnabled) 12.dp else 9.dp),
                contentAlignment = Alignment.Center
            ) {
                // Inner corner sparkles
                SparkleAccent(
                    size = 11.dp,
                    color = palette.primary,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = 4.dp, y = (-6).dp)
                )
                SparkleAccent(
                    size = 10.dp,
                    color = palette.outline,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = 2.dp, y = 8.dp)
                )
                SparkleAccent(
                    size = 11.dp,
                    color = palette.primary,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .offset(x = (-4).dp, y = (-6).dp)
                )
                SparkleAccent(
                    size = 10.dp,
                    color = palette.outline,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .offset(x = (-2).dp, y = 8.dp)
                )

                if (isTickerEnabled) {
                    GreetingMarquee(
                        greeting = greetingText,
                        unreadCount = unreadCount,
                        color = if (isTickerDark) SubOledInk else theme.greetingColor,
                        running = isTickerRunning,
                        modifier = Modifier
                            .padding(horizontal = 14.dp)
                            .graphicsLayer {
                                val s = pulseScale.value
                                scaleX = s
                                scaleY = s
                                clip = false
                            }
                    )
                } else Text(
                    text = greetingText,
                    fontSize = dynamicFontSize,
                    fontWeight = FontWeight.Medium,
                    color = theme.greetingColor,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 14.dp)
                )
            }
        }

        // Tiny hearts flanking the bow badge
        Text(
            text = "♡",
            fontSize = 13.sp,
            color = palette.primary,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(x = (-36).dp, y = (-12).dp)
                .graphicsLayer {
                    val s = pulseScale.value
                    scaleX = s
                    scaleY = s
                    clip = false
                }
        )
        Text(
            text = "♡",
            fontSize = 13.sp,
            color = palette.primary,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(x = 36.dp, y = (-12).dp)
                .graphicsLayer {
                    val s = pulseScale.value
                    scaleX = s
                    scaleY = s
                    clip = false
                }
        )

        // Decorative ribbon bow badge anchored at top-center overlapping the border
        PixelRibbonBow(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = (-22).dp)
        )

        val cornerStamp = rememberCornerDecoStamp()
        CornerDecoStampBadge(
            stamp = cornerStamp,
            corner = Alignment.TopEnd,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = if (isTickerEnabled) (-4).dp else (-10).dp, y = (-5).dp)
        )
    }
}

/**
 * Resilient helper that resolves and opens the user's installed clock or alarm application
 * across common device configurations with robust fallback mechanisms.
 *
 * Fallback cascade:
 * 1. Standard Alarm intent (AlarmClock.ACTION_SHOW_ALARMS)
 * 2. Category fallback (Intent.ACTION_MAIN with CATEGORY_APP_CALENDAR)
 * 3. Common DeskClock vendor package fallbacks (Google, AOSP, Samsung, CSK)
 * 4. Safety fallback with gentle Mochibun feedback toast ("No clock app found ♡")
 */
fun launchClockApp(context: Context) {
    val pm = context.packageManager

    // 1. Standard Alarm Intent
    try {
        val alarmIntent = Intent(AlarmClock.ACTION_SHOW_ALARMS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val resolved = alarmIntent.resolveActivity(pm)
        if (resolved != null) {
            context.startActivity(alarmIntent)
            PreferencesManager.setLastLaunchedPackage(context, resolved.packageName)
            return
        }
    } catch (_: Exception) {
        // Fall through to next option
    }

    // 2. Category Fallback
    try {
        val categoryIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_APP_CALENDAR)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val resolved = categoryIntent.resolveActivity(pm)
        if (resolved != null) {
            context.startActivity(categoryIntent)
            PreferencesManager.setLastLaunchedPackage(context, resolved.packageName)
            return
        }
    } catch (_: Exception) {
        // Fall through to next option
    }

    // 3. Common DeskClock Package Fallbacks
    val vendorClockPackages = listOf(
        "com.google.android.deskclock",
        "com.android.deskclock",
        "com.sec.android.app.clockpackage",
        "com.csk.deskclock"
    )
    for (pkg in vendorClockPackages) {
        try {
            val launchIntent = pm.getLaunchIntentForPackage(pkg)?.apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            if (launchIntent != null) {
                context.startActivity(launchIntent)
                PreferencesManager.setLastLaunchedPackage(context, pkg)
                return
            }
        } catch (_: Exception) {
            // Try next package
        }
    }

    // 4. Graceful Safety Fallback
    try {
        Toast.makeText(context, "No clock app found ♡", Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {}
}

/**
 * Clock & Date Section.
 * Recomposition scope is strictly isolated so minute-ticks only recompose this composable.
 * Supports D-pad navigation and touch activation to launch the device clock/alarm app.
 *
 * Selection Halo Aesthetic:
 * When focused, renders only Mochibun's unclipped, theme-aware soft pastel focus halo
 * with containerTint = Color.Transparent (no opaque background card, tinted box, or solid fill).
 * When unfocused, remains 100% transparent.
 */
@Composable
fun ClockWidget(
    modifier: Modifier = Modifier,
    isFocused: Boolean = false,
    isHomeActive: Boolean = true,
    style: HomeClockStyle = HomeClockStyle.PIXEL,
    onClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val snapshot = rememberHomeClockSnapshot()

    var hasComposeFocus by remember { mutableStateOf(false) }
    val effectiveFocused = isFocused || hasComposeFocus

    val handleActivate = {
        SoundEffectManager.play(context, SoundEffect.SELECT)
        if (onClick != null) {
            onClick()
        } else {
            launchClockApp(context)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 2.dp)
            .graphicsLayer { clip = false }
            .softGlowFocus(
                isSelected = effectiveFocused,
                cornerRadius = 18.dp,
                containerTint = Color.Transparent // Strictly transparent: no card fill
            )
            .onFocusChanged { focusState ->
                hasComposeFocus = focusState.isFocused
            }
            .focusable()
            .onKeyEvent { keyEvent ->
                if (keyEvent.type == KeyEventType.KeyDown &&
                    (keyEvent.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                     keyEvent.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER)) {
                    handleActivate()
                    true
                } else {
                    false
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                handleActivate()
            },
        contentAlignment = Alignment.Center
    ) {
        HomeClockContent(
            style = style,
            snapshot = snapshot,
            isHomeActive = isHomeActive
        )
    }
}

/**
 * Favorites Card.
 * Displays pinned apps and folders in a horizontal row/carousel.
 *
 * Physical Focus Contract:
 * Outer and inner containers specify 'graphicsLayer { clip = false }' so the ~3.5 dp soft focus
 * halo around the active slot isn't clipped by container edges or viewport bounds.
 * Favorites are shown 3 per page; the visible page is derived from [selectedIndex], so D-pad
 * Left/Right steps flip pages at the boundaries. Swipes and the page dots call [onPageChange].
 */
@Composable
fun FavoritesCard(
    context: Context,
    favoriteItems: List<FavoriteSlotItem>,
    modifier: Modifier = Modifier,
    selectedFavoriteIndexProvider: () -> Int = { 0 },
    homeFocusAreaProvider: () -> Int = { 0 },
    isHomeScreenActive: Boolean = true,
    isHomeVisible: Boolean = isHomeScreenActive,
    isPetPillOpenProvider: () -> Boolean = { false },
    petPillSelectionProvider: () -> Int = { 0 },
    showPetStatsProvider: () -> Boolean = { false },
    petPillBounds: PetPillBounds? = null,
    mascotSize: HomeMascotSize = HomeMascotSize.SMALL,
    mascotReaction: MascotReaction = MascotReaction(),
    chargingCelebrationSeq: Int = 0,
    isChargingBurstActive: Boolean = isHomeVisible,
    sharedStep: IntState? = null,
    onMascotClick: () -> Unit = {},
    onPetPillOptionClick: (Int) -> Unit = {},
    folderIconRefreshKey: Int = 0,
    onAppClick: (LauncherApp) -> Unit = {},
    onAppLongClick: (LauncherApp) -> Unit = {},
    onFolderClick: (FavoriteFolder) -> Unit = {},
    onFolderLongClick: (FavoriteFolder) -> Unit = {},
    onPageChange: (page: Int) -> Unit = {}
) {
    val theme = LocalLauncherTheme.current
    val itemCount = favoriteItems.size
    // Paginated 3-slot carousel: the visible page always follows the D-pad selection, so
    // Left/Right across a page boundary (and reorders across one) flip the card automatically.
    // Reading selectedFavoriteIndexProvider via derivedStateOf keeps same-page D-pad ticks
    // from recomposing FavoritesCard or its sibling slots.
    val totalPages = favoritePageCount(itemCount)
    val currentPage by remember(itemCount, selectedFavoriteIndexProvider) {
        derivedStateOf { favoritePageForIndex(selectedFavoriteIndexProvider(), itemCount) }
    }
    val pageStart = currentPage * FAVORITES_PAGE_SIZE
    val pageItems = remember(favoriteItems, pageStart, itemCount) {
        favoriteItems.subList(pageStart, minOf(pageStart + FAVORITES_PAGE_SIZE, itemCount))
    }

    // Batch-load custom folder icons once at card level (seeded synchronously from LRU memory
    // cache so already-decoded icons render on frame 0 without per-slot produceState work).
    val folderIds = remember(favoriteItems) {
        favoriteItems.mapNotNull { (it as? FavoriteSlotItem.Folder)?.folder?.id }
    }
    val folderIcons by produceState<Map<String, ImageBitmap?>>(
        initialValue = remember(context, folderIds, folderIconRefreshKey) {
            if (folderIds.isEmpty()) {
                emptyMap()
            } else {
                val prefs = PreferencesManager.getPrefs(context)
                buildMap(folderIds.size) {
                    for (id in folderIds) {
                        val iconName = prefs.getString("custom_folder_icon_$id", null)
                        val cached = IconPackManager.peekCachedImageBitmap(context, iconName, IconPackManager.APP_ICON_SIZE_PX)
                        if (cached != null) put(id, cached)
                    }
                }
            }
        },
        folderIds,
        folderIconRefreshKey
    ) {
        if (folderIds.isEmpty()) {
            value = emptyMap()
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val prefs = PreferencesManager.getPrefs(context)
            buildMap(folderIds.size) {
                for (id in folderIds) {
                    val iconName = prefs.getString("custom_folder_icon_$id", null)
                    put(id, IconPackManager.getCachedImageBitmap(context, iconName, IconPackManager.APP_ICON_SIZE_PX))
                }
            }
        }
    }

    // Horizontal swipe flips favorite pages. Only installed when there is more than one page, and
    // it consumes the drag so the Home pager doesn't also slide to Widgets/Notifications.
    val swipeModifier = if (totalPages > 1) {
        Modifier.pointerInput(totalPages, currentPage, onPageChange) {
            var dragTotal = 0f
            val threshold = 32.dp.toPx()
            detectHorizontalDragGestures(
                onDragStart = { dragTotal = 0f },
                onDragEnd = {
                    when {
                        dragTotal <= -threshold && currentPage < totalPages - 1 -> onPageChange(currentPage + 1)
                        dragTotal >= threshold && currentPage > 0 -> onPageChange(currentPage - 1)
                    }
                },
                onHorizontalDrag = { change, amount ->
                    change.consume()
                    dragTotal += amount
                }
            )
        }
    } else {
        Modifier
    }

    val mascotSizeDp = mascotSize.sizeDp.dp
    val mascotTopPadding = when (mascotSize) {
        HomeMascotSize.SMALL -> 26.dp
        HomeMascotSize.MEDIUM -> 37.dp
        HomeMascotSize.LARGE -> 45.dp
    }
    // Shift her slightly right as she grows so she stays over the top-right corner and leaves
    // room on the left for PetActionPill on 320dp-wide screens.
    val mascotOffsetX = when (mascotSize) {
        HomeMascotSize.SMALL -> (-14).dp
        HomeMascotSize.MEDIUM -> (-8).dp
        HomeMascotSize.LARGE -> (-2).dp
    }
    val mascotOffsetY = -mascotTopPadding
    val pillGap = when (mascotSize) {
        HomeMascotSize.SMALL -> 6.dp
        HomeMascotSize.MEDIUM -> 4.dp
        HomeMascotSize.LARGE -> 2.dp
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = mascotTopPadding)
    ) {
        FavoritesLaceWrapper(
            isHomeScreenActive = isHomeScreenActive,
            homeFocusAreaProvider = homeFocusAreaProvider,
            swipeModifier = swipeModifier,
            containerColor = theme.cardBgColor,
            borderColor = theme.greetingOutlineColor
        ) {
            FavoritesSlotRow(
                context = context,
                pageItems = pageItems,
                pageStart = pageStart,
                totalPages = totalPages,
                currentPage = currentPage,
                folderIcons = folderIcons,
                isHomeScreenActive = isHomeScreenActive,
                homeFocusAreaProvider = homeFocusAreaProvider,
                selectedFavoriteIndexProvider = selectedFavoriteIndexProvider,
                onAppClick = onAppClick,
                onAppLongClick = onAppLongClick,
                onFolderClick = onFolderClick,
                onFolderLongClick = onFolderLongClick,
                onPageChange = onPageChange
            )
        }

        // Mini pixel bow or purikura corner deco stamp pinned on the top-left corner, balancing Mochibunny on the top-right.
        // Bow is suppressed when a custom 9-slice card_border.png is active so it doesn't collide with custom corner ornaments.
        val hasCustomBorder = currentCardBorderState().hasCustomBorder
        val cornerStamp = rememberCornerDecoStamp()
        if (cornerStamp != CornerDecoStamp.NONE) {
            CornerDecoStampBadge(
                stamp = cornerStamp,
                corner = Alignment.TopStart,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-2).dp, y = (-4).dp)
            )
        } else if (!hasCustomBorder) {
            PixelRibbonBow(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-3).dp, y = (-7).dp)
                    .graphicsLayer { rotationZ = -30f },
                width = 24.dp,
                height = 20.dp
            )
        }

        // Companion mascot loaf sitting on the top-right corner of the favorites card with dynamic speech bubble.
        // Declared last in this Box so she always draws above the lace rim and the bow.
        val mascotStep = sharedStep ?: rememberKeitaiStep(active = isHomeVisible, totalSteps = MascotAtlasMath.TICK_WRAP)
        val mascotTick = remember(mascotStep) { { mascotStep.intValue } }

        HomeMascotCorner(
            mascotStep = mascotStep,
            mascotTick = mascotTick,
            mascotSizeDp = mascotSizeDp,
            themeTintColor = theme.mascotTintColor,
            isHomeVisible = isHomeVisible,
            homeFocusAreaProvider = homeFocusAreaProvider,
            mascotReaction = mascotReaction,
            chargingCelebrationSeq = chargingCelebrationSeq,
            isChargingBurstActive = isChargingBurstActive,
            onTap = onMascotClick,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = mascotOffsetX, y = mascotOffsetY)
                .keitaiMascotBob(mascotTick)
        )

        HomePetPillSlot(
            isPetPillOpenProvider = isPetPillOpenProvider,
            isHomeVisible = isHomeVisible,
            homeFocusAreaProvider = homeFocusAreaProvider,
            petPillSelectionProvider = petPillSelectionProvider,
            showPetStatsProvider = showPetStatsProvider,
            onOptionClick = onPetPillOptionClick,
            petPillBounds = petPillBounds,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(
                    x = mascotOffsetX - mascotSizeDp - pillGap,
                    y = mascotOffsetY + (mascotSizeDp / 2) - 17.dp
                )
        )
    }
}

@Composable
private fun FavoritesLaceWrapper(
    isHomeScreenActive: Boolean,
    homeFocusAreaProvider: () -> Int,
    swipeModifier: Modifier,
    containerColor: Color,
    borderColor: Color,
    content: @Composable () -> Unit
) {
    val isCardFocused by remember(isHomeScreenActive, homeFocusAreaProvider) {
        derivedStateOf { isHomeScreenActive && homeFocusAreaProvider() == 0 }
    }
    // Dainty keitai lace + pearl rim. Fill/rim use the LauncherTheme card colors (identical
    // to ActiveTheme.surface / cardBorder on built-in palettes, but also honoring custom presets).
    KeitaiLaceContainer(
        modifier = Modifier
            .fillMaxWidth()
            .kawaiiCardMotifs(
                isFocused = isCardFocused,
                cornerRadius = FavoritesCardCorner,
                motifs = FavoritesCardMotifs
            )
            .then(swipeModifier),
        cardCornerRadius = FavoritesCardCorner,
        scallopDepth = 3.dp,
        beadDiameter = 4.dp,
        contentPadding = 11.dp,
        containerColor = containerColor,
        borderColor = borderColor,
        beadBorderColor = ActiveTheme.accentDeep.copy(alpha = 0.45f),
        // Corner bows off: the top-right corner belongs to Mochibunny.
        showCornerBows = false,
        showCornerDecoStamp = false
    ) {
        content()
    }
}

@Composable
private fun FavoritesSlotRow(
    context: Context,
    pageItems: List<FavoriteSlotItem>,
    pageStart: Int,
    totalPages: Int,
    currentPage: Int,
    folderIcons: Map<String, ImageBitmap?>,
    isHomeScreenActive: Boolean,
    homeFocusAreaProvider: () -> Int,
    selectedFavoriteIndexProvider: () -> Int,
    onAppClick: (LauncherApp) -> Unit,
    onAppLongClick: (LauncherApp) -> Unit,
    onFolderClick: (FavoriteFolder) -> Unit,
    onFolderLongClick: (FavoriteFolder) -> Unit,
    onPageChange: (Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Header with decorative side divider lines: — ♡ Favorites ♡ —
        MochibunSectionHeader(
            title = "Favorites",
            color = ActiveTheme.accentDeep,
            modifier = Modifier.padding(horizontal = 12.dp)
        )

        Spacer(modifier = Modifier.height(2.dp))

        // Always 3 equal-weight columns so icons keep the same width on every page; a short
        // page splits its unused columns into spacers on both sides to stay centered.
        val sideGap = (FAVORITES_PAGE_SIZE - pageItems.size) / 2f
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (sideGap > 0f) Spacer(modifier = Modifier.weight(sideGap))
            pageItems.forEachIndexed { localIndex, item ->
                val index = pageStart + localIndex // global index keeps each item's pastel tint
                val isSelectedProvider = remember(
                    index,
                    isHomeScreenActive,
                    homeFocusAreaProvider,
                    selectedFavoriteIndexProvider
                ) {
                    {
                        isHomeScreenActive &&
                            homeFocusAreaProvider() == 0 &&
                            selectedFavoriteIndexProvider() == index
                    }
                }
                key(item.key) {
                    when (item) {
                        is FavoriteSlotItem.App -> {
                            val slotClick = remember<() -> Unit>(context, onAppClick, item.app) {
                                {
                                    onAppClick(item.app)
                                    J2meGameRepository.launchLauncherApp(context, item.app)
                                }
                            }
                            val slotLongClick = remember(onAppClick, onAppLongClick, item.app) {
                                {
                                    onAppClick(item.app)
                                    onAppLongClick(item.app)
                                }
                            }
                            FavoriteAppSlot(
                                app = item.app,
                                index = index,
                                isSelectedProvider = isSelectedProvider,
                                onClick = slotClick,
                                onLongClick = slotLongClick,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        is FavoriteSlotItem.Folder -> {
                            val slotClick = remember(onFolderClick, item.folder) {
                                { onFolderClick(item.folder) }
                            }
                            val slotLongClick = remember(onFolderLongClick, item.folder) {
                                { onFolderLongClick(item.folder) }
                            }
                            FavoriteFolderSlot(
                                folder = item.folder,
                                index = index,
                                isSelectedProvider = isSelectedProvider,
                                folderIconBitmap = folderIcons[item.folder.id],
                                onClick = slotClick,
                                onLongClick = slotLongClick,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            if (sideGap > 0f) Spacer(modifier = Modifier.weight(sideGap))
        }

        if (totalPages > 1) {
            FavoritesPageDots(
                totalPages = totalPages,
                currentPage = currentPage,
                onPageClick = onPageChange,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun HomeMascotCorner(
    mascotStep: IntState,
    mascotTick: () -> Int,
    mascotSizeDp: Dp,
    themeTintColor: Color?,
    isHomeVisible: Boolean,
    homeFocusAreaProvider: () -> Int,
    mascotReaction: MascotReaction,
    chargingCelebrationSeq: Int,
    isChargingBurstActive: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Her resting row follows her pet mood: re-checked when her state changes and about once a
    // minute (the clock's minute changes), so hunger and bedtime show up without extra timers.
    val petState by PetManager.state.collectAsState()
    val mascotMinute by remember(mascotStep) {
        derivedStateOf { mascotStep.intValue / MASCOT_TICKS_PER_MINUTE }
    }
    val moodSlot = remember(petState, mascotMinute) { currentMoodSlot() }
    val isMascotFocused by remember(isHomeVisible, homeFocusAreaProvider) {
        derivedStateOf { isHomeVisible && homeFocusAreaProvider() == 4 }
    }

    Box(
        modifier = modifier
            .size(mascotSizeDp)
            .graphicsLayer { clip = false }
    ) {
        MochibunnyWithSpeechBubble(
            baseSlot = moodSlot,
            frameTick = mascotTick,
            size = mascotSizeDp,
            themeTintColor = themeTintColor,
            isFocused = isMascotFocused,
            reaction = mascotReaction,
            onTap = onTap
        )

        ChargingSparkleBurst(
            triggerSeq = chargingCelebrationSeq,
            isEnabled = isChargingBurstActive,
            modifier = Modifier.matchParentSize()
        )
    }
}

@Composable
private fun ChargingSparkleBurst(
    triggerSeq: Int,
    isEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isLifecycleResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isLifecycleResumed = true
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY -> isLifecycleResumed = false
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val canRun = isEnabled && isLifecycleResumed
    var handledSeq by remember { mutableIntStateOf(triggerSeq) }
    var isActive by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(triggerSeq, canRun) {
        if (!canRun) {
            handledSeq = triggerSeq
            isActive = false
            progress.snapTo(0f)
            return@LaunchedEffect
        }
        if (triggerSeq > handledSeq) {
            handledSeq = triggerSeq
            isActive = true
            try {
                progress.snapTo(0f)
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing)
                )
            } finally {
                isActive = false
            }
        }
    }

    if (!isActive) return

    val theme = LocalLauncherTheme.current
    val primaryColor = theme.palette.primary
    val accentDeepColor = ActiveTheme.accentDeep
    val secondaryColor = theme.palette.outline

    Canvas(
        modifier = modifier.graphicsLayer { clip = false }
    ) {
        val p = progress.value
        val centerX = size.width * 0.5f
        val centerY = size.height * 0.45f
        val alpha = when {
            p < 0.2f -> (p / 0.2f).coerceIn(0f, 1f)
            else -> (1f - ((p - 0.2f) / 0.8f)).coerceIn(0f, 1f)
        }
        val px = 2.dp.toPx()

        for (i in ChargingSparkleParticles.indices) {
            val spec = ChargingSparkleParticles[i]
            val travelPx = spec.distanceDp.dp.toPx() * p
            val x = centerX + spec.dirX * travelPx
            val y = centerY + spec.dirY * travelPx - (8.dp.toPx() * p)
            val baseColor = when (spec.colorSlot) {
                0 -> primaryColor
                1 -> accentDeepColor
                else -> secondaryColor
            }
            val color = baseColor.copy(alpha = alpha)
            if (spec.isHeart) {
                drawRect(color, Offset(x - 1.5f * px, y - 1.5f * px), Size(px, px))
                drawRect(color, Offset(x + 0.5f * px, y - 1.5f * px), Size(px, px))
                drawRect(color, Offset(x - 2.5f * px, y - 0.5f * px), Size(5f * px, px))
                drawRect(color, Offset(x - 1.5f * px, y + 0.5f * px), Size(3f * px, px))
                drawRect(color, Offset(x - 0.5f * px, y + 1.5f * px), Size(px, px))
            } else {
                drawRect(color, Offset(x - 0.5f * px, y - 1.5f * px), Size(px, 3f * px))
                drawRect(color, Offset(x - 1.5f * px, y - 0.5f * px), Size(3f * px, px))
            }
        }
    }
}

@Composable
private fun HomePetPillRootBounds(
    isPetPillOpenProvider: () -> Boolean,
    petPillBounds: PetPillBounds
) {
    val isPetPillOpen by remember(isPetPillOpenProvider) {
        derivedStateOf { isPetPillOpenProvider() }
    }
    if (!isPetPillOpen) return
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { petPillBounds.root = it }
    )
}

@Composable
private fun HomePetPillSlot(
    isPetPillOpenProvider: () -> Boolean,
    isHomeVisible: Boolean,
    homeFocusAreaProvider: () -> Int,
    petPillSelectionProvider: () -> Int,
    showPetStatsProvider: () -> Boolean,
    onOptionClick: (Int) -> Unit,
    petPillBounds: PetPillBounds?,
    modifier: Modifier = Modifier
) {
    val isPetPillOpen by remember(isPetPillOpenProvider) {
        derivedStateOf { isPetPillOpenProvider() }
    }
    if (!isPetPillOpen) return

    val isPillFocused by remember(isHomeVisible, homeFocusAreaProvider) {
        derivedStateOf { isHomeVisible && homeFocusAreaProvider() == 4 }
    }
    val petPillSelection by remember(petPillSelectionProvider) {
        derivedStateOf { petPillSelectionProvider() }
    }
    val showPetStats by remember(showPetStatsProvider) {
        derivedStateOf { showPetStatsProvider() }
    }
    // Feed / Pet / Chat pill floating on her left (the side with room: she sits at the right
    // edge), vertically centred on her. Offsets don't take part in layout, so opening it never
    // moves the card or the clock.
    PetActionPill(
        selectedIndex = petPillSelection,
        onOptionClick = onOptionClick,
        showStats = showPetStats,
        isPillFocused = isPillFocused,
        modifier = modifier.onGloballyPositioned { petPillBounds?.pill = it }
    )
}

/**
 * Tiny page indicator under the favorites row: ♥ for the current page, • for the others.
 * Each dot is tappable to jump straight to that page.
 */
@Composable
private fun FavoritesPageDots(
    totalPages: Int,
    currentPage: Int,
    onPageClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = ActiveTheme.accentDeep
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (page in 0 until totalPages) {
            val isActive = page == currentPage
            Text(
                text = if (isActive) "♥" else "•",
                fontSize = if (isActive) 10.sp else 12.sp,
                lineHeight = 11.sp,
                color = if (isActive) accent else accent.copy(alpha = 0.45f),
                modifier = Modifier
                    .clickable { onPageClick(page) }
                    .padding(horizontal = 4.dp)
            )
        }
    }
}

/**
 * Individual favorite app slot with squircle background and unclipped focus ring.
 */
@Composable
private fun FavoriteAppSlot(
    app: LauncherApp,
    index: Int,
    isSelectedProvider: () -> Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val theme = LocalLauncherTheme.current
    val isSelected by remember(isSelectedProvider) {
        derivedStateOf { isSelectedProvider() }
    }

    val scaleState = animateFloatAsState(
        targetValue = if (isSelected) 1.08f else 1f,
        animationSpec = FavoriteSlotScaleSpec,
        label = "favAppScale"
    )

    val squircleBg = favoriteSlotTint(index)

    Column(
        modifier = modifier
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
                clip = false
            }
            .then(FavoriteSlotOuterPaddingModifier),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = FavoriteSlotBoxSizeModifier
                .then(
                    if (isSelected) {
                        Modifier.softGlowFocus(isSelected = true, cornerRadius = 20.dp)
                    } else {
                        Modifier
                    }
                )
                .then(FavoriteSlotInnerPaddingModifier)
                .background(squircleBg, FavoriteSquircleShape)
                // Crisp 1dp inner highlight (border draws inside the bounds)
                .border(1.dp, FavoriteSlotHighlight, FavoriteSquircleShape)
                .clip(FavoriteSquircleShape)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick
                ),
            contentAlignment = Alignment.Center
        ) {
            val icon = rememberAppIcon(app)
            if (icon != null) {
                // FilterQuality.None prevents bilinear blur on small/pixel-art icons at 480x800
                Image(
                    bitmap = icon,
                    contentDescription = app.name,
                    filterQuality = FilterQuality.None,
                    modifier = FavoriteSlotIconModifier
                )
            }
        }

        Spacer(modifier = FavoriteSlotLabelSpacerModifier)

        Text(
            text = app.name,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = theme.fgTextColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = FavoriteSlotLabelModifier
        )
    }
}

/**
 * Individual favorite folder slot with squircle background and unclipped focus ring.
 */
@Composable
private fun FavoriteFolderSlot(
    folder: FavoriteFolder,
    index: Int,
    isSelectedProvider: () -> Boolean,
    folderIconBitmap: ImageBitmap?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val theme = LocalLauncherTheme.current
    val isSelected by remember(isSelectedProvider) {
        derivedStateOf { isSelectedProvider() }
    }

    val scaleState = animateFloatAsState(
        targetValue = if (isSelected) 1.08f else 1f,
        animationSpec = FavoriteSlotScaleSpec,
        label = "favFolderScale"
    )

    val squircleBg = favoriteSlotTint(index)

    Column(
        modifier = modifier
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
                clip = false
            }
            .then(FavoriteSlotOuterPaddingModifier),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = FavoriteSlotBoxSizeModifier
                .then(
                    if (isSelected) {
                        Modifier.softGlowFocus(isSelected = true, cornerRadius = 20.dp)
                    } else {
                        Modifier
                    }
                )
                .then(FavoriteSlotInnerPaddingModifier)
                .background(squircleBg, FavoriteSquircleShape)
                // Crisp 1dp inner highlight (border draws inside the bounds)
                .border(1.dp, FavoriteSlotHighlight, FavoriteSquircleShape)
                .clip(FavoriteSquircleShape)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick
                ),
            contentAlignment = Alignment.Center
        ) {
            if (folderIconBitmap != null) {
                // FilterQuality.None preserves crisp 1:1 pixel rendering on 480x800
                Image(
                    bitmap = folderIconBitmap,
                    contentDescription = folder.name,
                    filterQuality = FilterQuality.None,
                    modifier = FavoriteSlotIconModifier
                )
            } else {
                FolderWithHeartIcon(
                    modifier = FavoriteSlotFolderFallbackModifier,
                    tint = Color.White
                )
            }
        }

        Spacer(modifier = FavoriteSlotLabelSpacerModifier)

        Text(
            text = folder.name,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = theme.fgTextColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = FavoriteSlotLabelModifier
        )
    }
}

/**
 * Bottom Drawer Handle.
 * Displays upward chevron and "♥ Swipe up for apps ♥".
 * Supports tap, swipe up gesture, and physical D-pad focus.
 */
@Composable
fun BottomDrawerHandle(
    modifier: Modifier = Modifier,
    isFocused: Boolean = false,
    isAnimating: Boolean = false,
    sharedStep: IntState? = null,
    onClick: () -> Unit = {}
) {
    val theme = LocalLauncherTheme.current

    Row(
        modifier = modifier
            .graphicsLayer { clip = false }
            .then(
                if (isFocused) {
                    Modifier.softGlowFocus(
                        isSelected = true,
                        cornerRadius = 18.dp,
                        glowColor = theme.selectionGlowColor,
                        borderColor = theme.accentDeep,
                        containerTint = Color.Transparent,
                        showOuterGlow = false
                    )
                } else {
                    Modifier
                }
            )
            .clip(DrawerHandleShape)
            .background(
                if (isFocused) theme.focusedContainerColor else theme.unfocusedCardBgColor,
                DrawerHandleShape
            )
            .then(
                if (!isFocused) {
                    Modifier.border(1.dp, theme.cardBorder, DrawerHandleShape)
                } else {
                    Modifier
                }
            )
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AnimatedMenuIndicator(isAnimating = isAnimating, color = theme.appActionColor, sharedStep = sharedStep)
    }
}

/**
 * "♡ ▼ menu ▼ ♡" prompt. Hearts flip ♡/♥ each second, chevrons bob 0→2dp→0.
 * Driven by a 250ms step ticker (not Compose animations) so it behaves the same
 * regardless of the system animator duration scale. Runs only while [isAnimating]
 * and the activity is RESUMED; the bob offset is read in the layout phase.
 */
@Composable
private fun AnimatedMenuIndicator(
    isAnimating: Boolean,
    color: Color,
    sharedStep: IntState? = null
) {
    val step = sharedStep ?: rememberKeitaiStep(isAnimating)
    val heart by remember(step, isAnimating) {
        derivedStateOf { if (isAnimating && (step.intValue % 8) >= 4) "♥" else "♡" }
    }

    // Integer dp bob: 0,1,2,1 repeating each second
    val bobModifier = Modifier.offset {
        val bobDp = if (!isAnimating) 0 else when (step.intValue % 4) { 1, 3 -> 1; 2 -> 2; else -> 0 }
        IntOffset(0, bobDp.dp.roundToPx())
    }

    @Composable
    fun Glyph(text: String, modifier: Modifier = Modifier) = Text(
        text = text,
        modifier = modifier,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = color
    )

    Row(verticalAlignment = Alignment.CenterVertically) {
        Glyph(heart)
        Spacer(Modifier.width(4.dp))
        Glyph("▼", bobModifier)
        Spacer(Modifier.width(4.dp))
        Glyph("menu")
        Spacer(Modifier.width(4.dp))
        Glyph("▼", bobModifier)
        Spacer(Modifier.width(4.dp))
        Glyph(heart)
    }
}

/**
 * Lightweight 4-pointed sparkle star drawn using vector geometry.
 */
@Composable
fun SparkleAccent(
    modifier: Modifier = Modifier,
    size: Dp = 14.dp,
    color: Color = Color(0xFFDEC3EC)
) {
    val path = remember { Path() }
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        path.reset()
        path.apply {
            moveTo(w * 0.5f, 0f)
            quadraticTo(w * 0.5f, h * 0.5f, w, h * 0.5f)
            quadraticTo(w * 0.5f, h * 0.5f, w * 0.5f, h)
            quadraticTo(w * 0.5f, h * 0.5f, 0f, h * 0.5f)
            quadraticTo(w * 0.5f, h * 0.5f, w * 0.5f, 0f)
            close()
        }
        drawPath(path, color)
    }
}

/**
 * Cute vector folder icon with a heart centered inside.
 */
@Composable
fun FolderWithHeartIcon(
    modifier: Modifier = Modifier,
    tint: Color = Color.White
) {
    val theme = LocalLauncherTheme.current
    val palette = theme.palette
    val folderPath = remember { Path() }
    val heartPath = remember { Path() }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        // Folder back tab & body
        folderPath.reset()
        folderPath.apply {
            moveTo(w * 0.12f, h * 0.28f)
            lineTo(w * 0.42f, h * 0.28f)
            lineTo(w * 0.52f, h * 0.38f)
            lineTo(w * 0.88f, h * 0.38f)
            quadraticTo(w * 0.94f, h * 0.38f, w * 0.94f, h * 0.44f)
            lineTo(w * 0.94f, h * 0.80f)
            quadraticTo(w * 0.94f, h * 0.86f, w * 0.88f, h * 0.86f)
            lineTo(w * 0.12f, h * 0.86f)
            quadraticTo(w * 0.06f, h * 0.86f, w * 0.06f, h * 0.80f)
            lineTo(w * 0.06f, h * 0.34f)
            quadraticTo(w * 0.06f, h * 0.28f, w * 0.12f, h * 0.28f)
            close()
        }
        drawPath(folderPath, tint)

        // Pink heart in center of folder
        val hw = w * 0.24f
        val hh = h * 0.22f
        val cx = w * 0.50f
        val cy = h * 0.62f
        heartPath.reset()
        heartPath.apply {
            moveTo(cx, cy + hh * 0.35f)
            cubicTo(cx - hw * 0.5f, cy - hh * 0.15f, cx - hw * 0.5f, cy - hh * 0.5f, cx, cy - hh * 0.15f)
            cubicTo(cx + hw * 0.5f, cy - hh * 0.5f, cx + hw * 0.5f, cy - hh * 0.15f, cx, cy + hh * 0.35f)
            close()
        }
        drawPath(heartPath, palette.primary)
    }
}

/** 4 Hz clock: 240 ticks a minute. */
private const val MASCOT_TICKS_PER_MINUTE = 240

/**
 * While the pet pill is open, a tap anywhere on Home outside the pill closes it. When focus is
 * still on Mochibunny ([consumeOutsideTap] is true), the tap is consumed so it doesn't also
 * launch the favorite / widget underneath; if focus already moved off her, the tap passes through.
 */
private fun Modifier.dismissPetPillOnOutsideTap(
    enabledProvider: () -> Boolean,
    consumeOutsideTapProvider: () -> Boolean,
    bounds: PetPillBounds,
    onDismissState: State<() -> Unit>
): Modifier = pointerInput(bounds, enabledProvider, consumeOutsideTapProvider, onDismissState) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (!enabledProvider()) continue
            val down = event.changes.firstOrNull { it.changedToDownIgnoreConsumed() } ?: continue
            if (!bounds.contains(down.position)) {
                if (consumeOutsideTapProvider()) {
                    event.changes.forEach { it.consume() }
                }
                onDismissState.value()
            }
        }
    }
}
