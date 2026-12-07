package one.crinklecod.mochibun.ui.screens

import one.crinklecod.mochibun.ui.components.HomePillDirection
import one.crinklecod.mochibun.ui.components.KawaiiReturnHomePill
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import one.crinklecod.mochibun.data.model.CardBorderStyle
import one.crinklecod.mochibun.data.model.MochibunNotificationItem
import one.crinklecod.mochibun.data.repository.CustomCardBorderManager
import one.crinklecod.mochibun.data.repository.NotificationTracker
import one.crinklecod.mochibun.ui.components.BottomLavenderClouds
import one.crinklecod.mochibun.ui.components.MochibunMascot
import one.crinklecod.mochibun.ui.components.TopLavenderClouds
import one.crinklecod.mochibun.ui.components.currentMoodSlot
import one.crinklecod.mochibun.ui.components.mochibunCardBorder
import one.crinklecod.mochibun.ui.components.softGlowFocus
import one.crinklecod.mochibun.ui.dialogs.awaitFocusSafely
import one.crinklecod.mochibun.ui.dialogs.isBackDismissKey
import one.crinklecod.mochibun.ui.dialogs.isCenterActivateKey
import one.crinklecod.mochibun.ui.performBoundaryHaptic
import one.crinklecod.mochibun.ui.components.KeitaiLaceContainer
import one.crinklecod.mochibun.ui.theme.ActiveTheme
import one.crinklecod.mochibun.ui.theme.LocalLauncherTheme
import one.crinklecod.mochibun.ui.theme.palette

private const val TAG = "NotificationsScreen"

enum class NotifFocusTarget {
    TOP_ACTION,
    NOTIFICATION_CARD,
    HOME_PILL
}

/**
 * Dedicated Notifications Screen (Page Index 2) adhering faithfully to Mochibun's
 * kawaii pastel aesthetic, physical D-pad navigation contracts, and low-RAM hardware constraints.
 */
@Composable
fun NotificationsScreen(
    context: Context,
    cardRoundness: Dp,
    modifier: Modifier = Modifier,
    isActivePage: Boolean = true,
    onNavigateHome: () -> Unit = {}
) {
    val theme = LocalLauncherTheme.current
    val palette = theme.palette
    val activeBorderStyle by CustomCardBorderManager.activeBorderStyle.collectAsState()

    val notifications by NotificationTracker.notifications.collectAsState()
    val isServiceConnected by NotificationTracker.isServiceConnected.collectAsState()
    val hasAccess = remember(isServiceConnected, isActivePage) {
        NotificationTracker.hasNotificationAccess(context)
    }

    val pageFocusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    // Kept in MutableState containers (never read via `by` in this root body) so D-pad Up/Down/
    // Left/Right steps only recompose the affected banner/card/pill instead of the whole screen.
    val focusTargetState = remember { mutableStateOf(NotifFocusTarget.NOTIFICATION_CARD) }
    val focusedCardIndexState = remember { mutableIntStateOf(0) }
    val focusedCardActionState = remember { mutableIntStateOf(0) } // 0 = Card Body, 1 = Dismiss Button
    var sawCenterDown by remember { mutableStateOf(false) }

    val focusTargetProvider = remember(focusTargetState) { { focusTargetState.value } }
    val focusedCardIndexProvider = remember(focusedCardIndexState) { { focusedCardIndexState.intValue } }
    val focusedCardActionProvider = remember(focusedCardActionState) { { focusedCardActionState.intValue } }

    // Synchronize focus targets when notification counts or access permissions change
    LaunchedEffect(notifications.size, hasAccess) {
        if (!hasAccess) {
            focusTargetState.value = NotifFocusTarget.TOP_ACTION
            focusedCardActionState.intValue = 0
        } else if (notifications.isEmpty()) {
            focusTargetState.value = NotifFocusTarget.HOME_PILL
            focusedCardActionState.intValue = 0
            focusedCardIndexState.intValue = 0
        } else {
            if (focusTargetState.value == NotifFocusTarget.NOTIFICATION_CARD) {
                focusedCardIndexState.intValue = focusedCardIndexState.intValue.coerceIn(0, notifications.size - 1)
            }
        }
    }

    // Scroll LazyColumn to keep focused element visible
    LaunchedEffect(isActivePage, listState) {
        if (!isActivePage) return@LaunchedEffect
        snapshotFlow { focusTargetState.value to focusedCardIndexState.intValue }.collectLatest { (target, cardIndex) ->
            when (target) {
                NotifFocusTarget.TOP_ACTION -> {
                    listState.animateScrollToItem(0)
                }
                NotifFocusTarget.NOTIFICATION_CARD -> {
                    if (notifications.isNotEmpty()) {
                        val targetIdx = 1 + cardIndex // 0 is header item
                        val isVisible = listState.layoutInfo.visibleItemsInfo.any { it.index == targetIdx }
                        if (!isVisible) {
                            listState.animateScrollToItem(targetIdx)
                        }
                    }
                }
                NotifFocusTarget.HOME_PILL -> {
                    // The home pill floats over the list and is always visible: nothing to scroll.
                }
            }
        }
    }

    // Acquire focus when page becomes active
    LaunchedEffect(isActivePage) {
        if (isActivePage) {
            if (!NotificationTracker.hasNotificationAccess(context)) {
                focusTargetState.value = NotifFocusTarget.TOP_ACTION
            } else if (notifications.isNotEmpty()) {
                focusTargetState.value = NotifFocusTarget.NOTIFICATION_CARD
                focusedCardIndexState.intValue = 0
                focusedCardActionState.intValue = 0
            } else {
                focusTargetState.value = NotifFocusTarget.HOME_PILL
            }

            pageFocusRequester.awaitFocusSafely(attempts = 6)
        } else {
            sawCenterDown = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent) // Let wallpaper + sticker overlay show through
            .focusRequester(pageFocusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (!isActivePage) return@onPreviewKeyEvent false

                // BACK or KEYCODE_F4 safely returns to Page 1 (Home)
                if (isBackDismissKey(native.keyCode) || native.keyCode == KeyEvent.KEYCODE_F4) {
                    if (event.type == KeyEventType.KeyUp) {
                        onNavigateHome()
                    }
                    return@onPreviewKeyEvent true
                }

                // DPAD_CENTER / ENTER activation
                if (isCenterActivateKey(native.keyCode)) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                        sawCenterDown = true
                    } else if (event.type == KeyEventType.KeyUp && sawCenterDown) {
                        sawCenterDown = false
                        when (focusTargetState.value) {
                            NotifFocusTarget.TOP_ACTION -> {
                                if (!hasAccess) {
                                    launchNotificationListenerSettings(context)
                                } else if (notifications.isNotEmpty()) {
                                    NotificationTracker.cancelAllNotifications()
                                }
                            }
                            NotifFocusTarget.NOTIFICATION_CARD -> {
                                val item = notifications.getOrNull(focusedCardIndexState.intValue)
                                if (item != null) {
                                    if (focusedCardActionState.intValue == 1) {
                                        // Dismiss button
                                        NotificationTracker.cancelNotification(item.key)
                                    } else {
                                        // Card body triggers notification target intent
                                        launchNotification(context, item)
                                    }
                                }
                            }
                            NotifFocusTarget.HOME_PILL -> {
                                onNavigateHome()
                            }
                        }
                    }
                    return@onPreviewKeyEvent true
                }

                if (event.type != KeyEventType.KeyDown) {
                    return@onPreviewKeyEvent false
                }

                // Secondary quick dismiss action (MENU, STAR, DEL) cancels focused notification
                if (native.keyCode == KeyEvent.KEYCODE_MENU ||
                    native.keyCode == KeyEvent.KEYCODE_STAR ||
                    native.keyCode == KeyEvent.KEYCODE_DEL
                ) {
                    if (native.repeatCount == 0 && focusTargetState.value == NotifFocusTarget.NOTIFICATION_CARD) {
                        notifications.getOrNull(focusedCardIndexState.intValue)?.let { item ->
                            NotificationTracker.cancelNotification(item.key)
                        }
                    }
                    return@onPreviewKeyEvent true
                }

                when (native.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        when (focusTargetState.value) {
                            NotifFocusTarget.HOME_PILL -> {
                                if (notifications.isNotEmpty()) {
                                    focusTargetState.value = NotifFocusTarget.NOTIFICATION_CARD
                                    focusedCardIndexState.intValue = notifications.size - 1
                                    focusedCardActionState.intValue = 0
                                } else if (!hasAccess) {
                                    focusTargetState.value = NotifFocusTarget.TOP_ACTION
                                } else {
                                    performBoundaryHaptic(context)
                                }
                            }
                            NotifFocusTarget.NOTIFICATION_CARD -> {
                                if (focusedCardIndexState.intValue > 0) {
                                    focusedCardIndexState.intValue--
                                    focusedCardActionState.intValue = 0
                                } else {
                                    // Move up to Top Action (Clear All or Permission)
                                    focusTargetState.value = NotifFocusTarget.TOP_ACTION
                                    focusedCardActionState.intValue = 0
                                }
                            }
                            NotifFocusTarget.TOP_ACTION -> {
                                performBoundaryHaptic(context)
                            }
                        }
                        true
                    }

                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        when (focusTargetState.value) {
                            NotifFocusTarget.TOP_ACTION -> {
                                if (notifications.isNotEmpty()) {
                                    focusTargetState.value = NotifFocusTarget.NOTIFICATION_CARD
                                    focusedCardIndexState.intValue = 0
                                    focusedCardActionState.intValue = 0
                                } else {
                                    focusTargetState.value = NotifFocusTarget.HOME_PILL
                                }
                            }
                            NotifFocusTarget.NOTIFICATION_CARD -> {
                                if (focusedCardIndexState.intValue < notifications.size - 1) {
                                    focusedCardIndexState.intValue++
                                    focusedCardActionState.intValue = 0
                                } else {
                                    focusTargetState.value = NotifFocusTarget.HOME_PILL
                                    focusedCardActionState.intValue = 0
                                }
                            }
                            NotifFocusTarget.HOME_PILL -> {
                                performBoundaryHaptic(context)
                            }
                        }
                        true
                    }

                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (focusTargetState.value == NotifFocusTarget.NOTIFICATION_CARD && focusedCardActionState.intValue == 1) {
                            // Step back from dismiss button to card body
                            focusedCardActionState.intValue = 0
                        } else {
                            // DPAD_LEFT on the edge returns focus/navigates back to Home (page = 1)
                            onNavigateHome()
                        }
                        true
                    }

                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (focusTargetState.value == NotifFocusTarget.NOTIFICATION_CARD && focusedCardActionState.intValue == 0) {
                            // Step focus into the card's dismiss action button
                            focusedCardActionState.intValue = 1
                        } else {
                            performBoundaryHaptic(context)
                        }
                        true
                    }

                    else -> false
                }
            }
    ) {
        // 1. Top Scalloped Lavender Clouds motif matching Mochibun design system
        TopLavenderClouds(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
        )

        // 2. Main Scrollable Content
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            contentPadding = PaddingValues(top = 44.dp, bottom = 90.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Header: Frosted pastel pill card
            item(key = "header", contentType = "header") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 6.dp)
                ) {
                    // Frosted pastel pill inside the same dainty lace + pearl rim as the Home cards.
                    // The 6dp frill sits inside the original 56dp height.
                    KeitaiLaceContainer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        cardCornerRadius = 32.dp,
                        scallopDepth = 3.dp,
                        beadDiameter = 4.dp,
                        contentPadding = 6.dp,
                        containerColor = palette.container,
                        borderColor = palette.outline,
                        beadBorderColor = ActiveTheme.accentDeep.copy(alpha = 0.45f),
                        showCornerBows = false
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "— ♡ Notifications ♡ —",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = ActiveTheme.accentDeep
                            )
                        }
                    }

                    // Overlapping Sub-Badge
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .offset(y = 10.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.cloudFront)
                            .border(1.dp, palette.outline, RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (!hasAccess) {
                                "✦ permission required ✦"
                            } else if (notifications.isNotEmpty()) {
                                "✦ ${notifications.size} active ✦"
                            } else {
                                "✦ all caught up! ✨ ✦"
                            },
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.deepAccent
                        )
                    }
                }
            }

            // Top Action Item: Permission Request or Clear All Button
            if (!hasAccess) {
                item(key = "permission_banner", contentType = "permission_banner") {
                    NotifPermissionBanner(
                        palette = palette,
                        cardRoundness = cardRoundness,
                        focusTargetProvider = focusTargetProvider,
                        onGrantAccess = { launchNotificationListenerSettings(context) }
                    )
                }
            } else if (notifications.isNotEmpty()) {
                item(key = "clear_all_bar", contentType = "clear_all_bar") {
                    NotifClearAllBar(
                        palette = palette,
                        focusTargetProvider = focusTargetProvider,
                        onClearAll = { NotificationTracker.cancelAllNotifications() }
                    )
                }
            }

            // Notification Cards
            if (hasAccess && notifications.isNotEmpty()) {
                itemsIndexed(
                    items = notifications,
                    key = { _, item -> item.key },
                    contentType = { _, _ -> "notification_card" }
                ) { index, item ->
                    NotificationCard(
                        item = item,
                        index = index,
                        palette = palette,
                        cardRoundness = cardRoundness,
                        borderStyle = activeBorderStyle,
                        focusTargetProvider = focusTargetProvider,
                        focusedCardIndexProvider = focusedCardIndexProvider,
                        focusedCardActionProvider = focusedCardActionProvider,
                        onCardClick = { launchNotification(context, item) },
                        onDismissClick = { NotificationTracker.cancelNotification(item.key) }
                    )
                }
            } else if (hasAccess && notifications.isEmpty()) {
                // Empty state card
                item(key = "empty_state", contentType = "empty_state") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                            .mochibunCardBorder(
                                cornerRadius = cardRoundness,
                                borderColor = palette.unfocusedCardBorder,
                                borderWidth = 1.dp,
                                allowCustomNineSlice = false
                            )
                            .clip(RoundedCornerShape(cardRoundness))
                            .background(palette.unfocusedCardBg)
                            .padding(vertical = 24.dp, horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            MochibunMascot(
                                slot = currentMoodSlot(),
                                size = 72.dp
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "All Caught Up! ૮₍ ˶•⤙•˶ ₎ა",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = palette.deepAccent
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "No active notifications right now ~",
                                fontSize = 11.sp,
                                color = palette.textColor.copy(alpha = 0.7f)
                            )
                        }
                    }
                }
            }
        }
        // Bottom Clouds
        BottomLavenderClouds(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
        )

        // "Back to Home" pill floating bottom-centre over the clouds, matching the Widgets page.
        // The list's 90dp bottom content padding keeps the last card clear of it.
        NotifReturnHomePill(
            focusTargetProvider = focusTargetProvider,
            isActivePage = isActivePage,
            onNavigateHome = onNavigateHome,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
        )

    }
}

@Composable
private fun NotifPermissionBanner(
    palette: one.crinklecod.mochibun.ui.theme.MochibunThemePalette,
    cardRoundness: Dp,
    focusTargetProvider: () -> NotifFocusTarget,
    onGrantAccess: () -> Unit
) {
    val isFocused by remember(focusTargetProvider) {
        derivedStateOf { focusTargetProvider() == NotifFocusTarget.TOP_ACTION }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .softGlowFocus(isSelected = isFocused, cornerRadius = cardRoundness)
            .mochibunCardBorder(
                cornerRadius = cardRoundness,
                borderColor = if (isFocused) palette.focusedCardBorder else palette.unfocusedCardBorder,
                borderWidth = 1.5.dp,
                allowCustomNineSlice = false
            )
            .clip(RoundedCornerShape(cardRoundness))
            .background(
                if (isFocused) {
                    Brush.horizontalGradient(
                        listOf(palette.focusedCardContainer, palette.focusedCardContainerEnd)
                    )
                } else {
                    SolidColor(palette.unfocusedCardBg)
                }
            )
            .clickable(onClick = onGrantAccess)
            .padding(14.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "♡ Notification Access Needed ♡",
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.deepAccent
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Enable Mochibun's listener service to view and manage notifications here.",
                fontSize = 11.sp,
                color = palette.textColor.copy(alpha = 0.8f),
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (isFocused) palette.deepAccent else palette.container)
                    .border(1.dp, palette.outline, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "Grant Access (✿◠‿◠)",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isFocused) Color.White else palette.textColor
                )
            }
        }
    }
}

@Composable
private fun NotifClearAllBar(
    palette: one.crinklecod.mochibun.ui.theme.MochibunThemePalette,
    focusTargetProvider: () -> NotifFocusTarget,
    onClearAll: () -> Unit
) {
    val isFocused by remember(focusTargetProvider) {
        derivedStateOf { focusTargetProvider() == NotifFocusTarget.TOP_ACTION }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.End
    ) {
        Box(
            modifier = Modifier
                .softGlowFocus(isSelected = isFocused, cornerRadius = 16.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(
                    if (isFocused) palette.focusedCardContainer else palette.container
                )
                .border(
                    width = 1.5.dp,
                    color = if (isFocused) palette.focusedCardBorder else palette.outline,
                    shape = RoundedCornerShape(16.dp)
                )
                .clickable(onClick = onClearAll)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "✕ Clear All",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isFocused) palette.deepAccent else palette.textColor
            )
        }
    }
}

@Composable
private fun NotifReturnHomePill(
    focusTargetProvider: () -> NotifFocusTarget,
    isActivePage: Boolean,
    onNavigateHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isFocused by remember(focusTargetProvider) {
        derivedStateOf { focusTargetProvider() == NotifFocusTarget.HOME_PILL }
    }
    KawaiiReturnHomePill(
        isFocused = isFocused,
        onClick = onNavigateHome,
        direction = HomePillDirection.LEFT,
        animateAlways = isActivePage,
        modifier = modifier
    )
}

@Composable
private fun NotificationCard(
    item: MochibunNotificationItem,
    index: Int,
    palette: one.crinklecod.mochibun.ui.theme.MochibunThemePalette,
    cardRoundness: Dp,
    borderStyle: CardBorderStyle = CardBorderStyle.SOLID,
    focusTargetProvider: () -> NotifFocusTarget,
    focusedCardIndexProvider: () -> Int,
    focusedCardActionProvider: () -> Int,
    onCardClick: () -> Unit,
    onDismissClick: () -> Unit
) {
    val isCardFocused by remember(index, focusTargetProvider, focusedCardIndexProvider) {
        derivedStateOf {
            focusTargetProvider() == NotifFocusTarget.NOTIFICATION_CARD && focusedCardIndexProvider() == index
        }
    }
    val isDismissFocused by remember(index, focusTargetProvider, focusedCardIndexProvider, focusedCardActionProvider) {
        derivedStateOf {
            focusTargetProvider() == NotifFocusTarget.NOTIFICATION_CARD &&
                focusedCardIndexProvider() == index &&
                focusedCardActionProvider() == 1
        }
    }
    val isBodyFocused = isCardFocused && !isDismissFocused

    // NotificationTracker pre-decodes icons off the main thread (appIconBitmap) and never ships a raw
    // Drawable, so there is no composition-time decode fallback here.
    val iconBitmap = item.appIconBitmap
    val cardShape = remember(cardRoundness) { RoundedCornerShape(cardRoundness) }
    val borderColor = if (isBodyFocused) {
        palette.focusedCardBorder
    } else if (isCardFocused) {
        palette.outline
    } else {
        palette.unfocusedCardBorder
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isBodyFocused) {
                    Modifier.softGlowFocus(isSelected = true, cornerRadius = cardRoundness)
                } else {
                    Modifier
                }
            )
            .then(
                if (borderStyle != CardBorderStyle.SOLID) {
                    Modifier.mochibunCardBorder(
                        cornerRadius = cardRoundness,
                        borderColor = borderColor,
                        borderWidth = 1.5.dp,
                        allowCustomNineSlice = false,
                        styleOverride = borderStyle
                    )
                } else {
                    Modifier
                }
            )
            .clip(cardShape)
            .background(
                if (isCardFocused) {
                    Brush.horizontalGradient(
                        colors = listOf(palette.focusedCardContainer, palette.focusedCardContainerEnd)
                    )
                } else {
                    SolidColor(palette.unfocusedCardBg)
                }
            )
            .then(
                if (borderStyle == CardBorderStyle.SOLID) {
                    Modifier.border(1.5.dp, borderColor, cardShape)
                } else {
                    Modifier
                }
            )
            .clickable { onCardClick() }
            .padding(12.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // App identification and dismiss header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (iconBitmap != null) {
                    Image(
                        bitmap = iconBitmap,
                        contentDescription = item.appName,
                        filterQuality = FilterQuality.None,
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(5.dp))
                    )
                    Spacer(Modifier.width(6.dp))
                }

                Text(
                    text = item.appName,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.deepAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )

                if (item.postTime > 0L) {
                    Text(
                        text = " • ${formatRelativeTime(item.postTime)}",
                        fontSize = 10.sp,
                        color = palette.textColor.copy(alpha = 0.65f),
                        maxLines = 1
                    )
                }

                Spacer(Modifier.weight(1f))

                // Dismiss button: focused indicator or tap target
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(
                            if (isDismissFocused) palette.deepAccent else palette.container
                        )
                        .border(
                            width = if (isDismissFocused) 2.dp else 1.dp,
                            color = if (isDismissFocused) palette.focusedCardBorder else palette.outline,
                            shape = CircleShape
                        )
                        .clickable { onDismissClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "✕",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDismissFocused) Color.White else palette.textColor
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // Notification Title
            if (item.title.isNotEmpty()) {
                Text(
                    text = item.title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = palette.textColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Notification Body Text
            if (item.text.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = item.text,
                    fontSize = 11.sp,
                    color = palette.textColor.copy(alpha = 0.85f),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun launchNotification(context: Context, item: MochibunNotificationItem) {
    if (item.contentIntent != null) {
        try {
            item.contentIntent.send()
            PreferencesManager.setLastLaunchedPackage(context, item.packageName)
            return
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch content intent for ${item.packageName}", e)
        }
    }
    try {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(item.packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            PreferencesManager.setLastLaunchedPackage(context, item.packageName)
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to launch package: ${item.packageName}", e)
    }
}

private fun launchNotificationListenerSettings(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to launch notification listener settings", e)
    }
}

private fun formatRelativeTime(postTime: Long): String {
    if (postTime <= 0L) return ""
    val diff = (System.currentTimeMillis() - postTime).coerceAtLeast(0L)
    val minutes = diff / 60_000L
    if (minutes < 1L) return "Just now"
    if (minutes < 60L) return "${minutes}m ago"
    val hours = minutes / 60L
    if (hours < 24L) return "${hours}h ago"
    val days = hours / 24L
    return "${days}d ago"
}
