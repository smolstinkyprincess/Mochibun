package one.crinklecod.mochibun.ui.dialogs

import android.net.Uri
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.crinklecod.mochibun.core.widget.StickerKind
import one.crinklecod.mochibun.data.repository.CustomSticker
import one.crinklecod.mochibun.data.repository.CustomStickerRepository
import one.crinklecod.mochibun.data.repository.StickerImportBatchResult
import one.crinklecod.mochibun.ui.components.CustomDieCutSticker
import one.crinklecod.mochibun.ui.components.KeitaiLaceContainer
import one.crinklecod.mochibun.ui.components.MochibunSectionHeader
import one.crinklecod.mochibun.ui.components.ScrapbookSticker
import one.crinklecod.mochibun.ui.components.curtainUnfurl
import one.crinklecod.mochibun.ui.components.limitTextLength
import one.crinklecod.mochibun.ui.components.softGlowFocus
import one.crinklecod.mochibun.ui.theme.ActiveTheme
import one.crinklecod.mochibun.ui.theme.LocalLauncherFontFamily
import one.crinklecod.mochibun.ui.theme.LocalLauncherTheme
import one.crinklecod.mochibun.ui.theme.selectedContainerColor
import one.crinklecod.mochibun.ui.theme.unfocusedCardBgColor

/**
 * Compact editor for the Widgets-page Sticky Note. Typing (multi-tap / T9) goes to the IME while
 * the field has focus; DOWN or Enter moves to the buttons. The draft is saved on every exit path
 * (Done, Back, a tap outside, or the page closing it), like Quick Memo, so a note is never lost;
 * only Cancel throws the draft away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StickyNoteEditDialog(
    initialText: String,
    /** Shown under the title, e.g. which Quick Memo slot the note mirrors. */
    sourceLabel: String,
    maxChars: Int,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val theme = LocalLauncherTheme.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var value by remember { mutableStateOf(TextFieldValue(initialText, TextRange(initialText.length))) }
    var focusZone by remember { mutableIntStateOf(0) } // 0 = text, 1 = buttons
    var buttonCol by remember { mutableIntStateOf(1) } // 0 = Cancel, 1 = Done
    var sawCenterDown by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    val dialogFocusRequester = remember { FocusRequester() }
    val fieldFocusRequester = remember { FocusRequester() }

    // Save on every way out, reading the latest draft at dispose time
    val latestValue by rememberUpdatedState(value)
    val latestDiscard by rememberUpdatedState(discard)
    val latestOnSave by rememberUpdatedState(onSave)
    DisposableEffect(Unit) {
        onDispose {
            if (!latestDiscard) latestOnSave(latestValue.text)
        }
    }

    val done: () -> Unit = {
        keyboardController?.hide()
        onDismiss()
    }
    val cancel: () -> Unit = {
        discard = true
        keyboardController?.hide()
        onDismiss()
    }

    LaunchedEffect(focusZone) {
        if (focusZone == 0) {
            fieldFocusRequester.awaitFocusSafely(attempts = 6)
        } else {
            keyboardController?.hide()
            dialogFocusRequester.awaitFocusSafely(attempts = 6)
        }
    }

    BasicAlertDialog(
        onDismissRequest = done,
        properties = DialogProperties(
            dismissOnBackPress = false, // handled below so Back saves and never leaves Page 0
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false
        ),
        modifier = Modifier
            .focusRequester(dialogFocusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (isBackDismissKey(native.keyCode)) {
                    if (event.type == KeyEventType.KeyUp) done()
                    return@onPreviewKeyEvent true
                }
                if (focusZone == 0) {
                    if (event.type == KeyEventType.KeyDown) {
                        when (native.keyCode) {
                            KeyEvent.KEYCODE_DPAD_DOWN,
                            KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                focusZone = 1
                                buttonCol = 1
                                return@onPreviewKeyEvent true
                            }
                        }
                    }
                    return@onPreviewKeyEvent false
                }
                if (isCenterActivateKey(native.keyCode)) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                        sawCenterDown = true
                    } else if (event.type == KeyEventType.KeyUp && sawCenterDown) {
                        sawCenterDown = false
                        if (buttonCol == 0) cancel() else done()
                    }
                    return@onPreviewKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (native.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        focusZone = 0
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        buttonCol = 0
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        buttonCol = 1
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> true
                    else -> false
                }
            }
    ) {
        ResizeWithKeyboard()
        KeitaiLaceContainer(
            cardCornerRadius = 22.dp,
            contentPadding = 14.dp,
            modifier = Modifier
                .width(dialogWidth)
                .curtainUnfurl(visible = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                MochibunSectionHeader(
                    title = "Sticky Note ✎",
                    color = ActiveTheme.accentDeep,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 2.dp)
                )
                Text(
                    text = sourceLabel,
                    color = theme.cardTextColor.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                val fontFamily = LocalLauncherFontFamily.current
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it.limitTextLength(maxChars) },
                    placeholder = { Text("jot something cute ♡") },
                    minLines = 3,
                    maxLines = 5,
                    shape = RoundedCornerShape(14.dp),
                    textStyle = TextStyle(fontFamily = fontFamily, fontSize = 14.sp, lineHeight = 20.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = theme.appActionColor,
                        unfocusedBorderColor = theme.greetingOutlineColor,
                        focusedTextColor = theme.fgTextColor,
                        unfocusedTextColor = theme.fgTextColor,
                        focusedPlaceholderColor = theme.cardTextColor.copy(alpha = 0.55f),
                        unfocusedPlaceholderColor = theme.cardTextColor.copy(alpha = 0.55f),
                        focusedContainerColor = theme.unfocusedCardBgColor,
                        unfocusedContainerColor = theme.unfocusedCardBgColor.copy(alpha = 0.7f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(fieldFocusRequester)
                )
                Text(
                    text = "${value.text.length}/$maxChars · ▼ buttons · ↩ save",
                    color = theme.fgTextColor.copy(alpha = 0.6f),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 2.dp, start = 4.dp)
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    KawaiiDialogPillButton(
                        text = "Cancel",
                        isFocused = focusZone == 1 && buttonCol == 0,
                        modifier = Modifier.weight(1f),
                        onClick = cancel
                    )
                    KawaiiDialogPillButton(
                        text = "Done ♡",
                        isFocused = focusZone == 1 && buttonCol == 1,
                        isPrimary = true,
                        modifier = Modifier.weight(1f),
                        onClick = done
                    )
                }
            }
        }
    }
}

private const val STICKER_GRID_COLS = 5

private sealed interface StickerCatalogEntry {
    data class BuiltIn(val kind: StickerKind) : StickerCatalogEntry
    data class Custom(val sticker: CustomSticker) : StickerCatalogEntry
}

private fun StickerImportBatchResult.toToastMessage(): String = when {
    importedCount > 0 && limitReached ->
        "♡ Imported $importedCount sticker(s) (max ${CustomStickerRepository.MAX_CUSTOM_STICKERS})"
    importedCount > 0 ->
        "♡ Imported $importedCount sticker(s)"
    limitReached ->
        "Custom sticker limit reached (${CustomStickerRepository.MAX_CUSTOM_STICKERS}) ♡"
    else -> lastError ?: "No images imported"
}

/**
 * `+ Sticker` catalog: a 5-wide grid of built-in scrapbook stickers plus any imported custom
 * die-cut stickers, with inline SAF import actions (`+ Image`, `Folder`, `Manage`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StickerPickerDialog(
    placedCount: Int,
    maxStickers: Int,
    onPick: (StickerKind) -> Unit,
    onPickCustom: (CustomSticker) -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val theme = LocalLauncherTheme.current
    val scope = rememberCoroutineScope()
    val customStickers by CustomStickerRepository.stickers.collectAsState()
    LaunchedEffect(Unit) {
        CustomStickerRepository.ensureInitialized(context)
    }
    val entries = remember(customStickers) {
        StickerKind.entries.map { StickerCatalogEntry.BuiltIn(it) } +
            customStickers.map { StickerCatalogEntry.Custom(it) }
    }

    val focusRequester = remember { FocusRequester() }
    val gridScroll = rememberScrollState()
    var focusZone by remember { mutableIntStateOf(1) } // 0 = import actions, 1 = sticker grid
    var actionCol by remember { mutableIntStateOf(0) }
    var selected by remember { mutableIntStateOf(0) }
    var sawCenterDown by remember { mutableStateOf(false) }
    var showManager by remember { mutableStateOf(false) }

    val actionCount = if (customStickers.isNotEmpty()) 3 else 2

    LaunchedEffect(entries.size) {
        if (entries.isNotEmpty()) {
            selected = selected.coerceIn(0, entries.lastIndex)
        }
    }
    LaunchedEffect(actionCount) {
        actionCol = actionCol.coerceIn(0, actionCount - 1)
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                CustomStickerRepository.importStickers(context, uris)
            }
            Toast.makeText(context, result.toToastMessage(), Toast.LENGTH_SHORT).show()
            result.firstImported?.let { first ->
                val idx = StickerKind.entries.size +
                    CustomStickerRepository.stickers.value.indexOfFirst { it.id == first.id }
                        .coerceAtLeast(0)
                selected = idx
                focusZone = 1
            }
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                CustomStickerRepository.importFolder(context, treeUri)
            }
            Toast.makeText(context, result.toToastMessage(), Toast.LENGTH_SHORT).show()
            result.firstImported?.let { first ->
                val idx = StickerKind.entries.size +
                    CustomStickerRepository.stickers.value.indexOfFirst { it.id == first.id }
                        .coerceAtLeast(0)
                selected = idx
                focusZone = 1
            }
        }
    }

    fun launchAction(col: Int) {
        when (col) {
            0 -> runCatching { imagePickerLauncher.launch(arrayOf("image/*")) }
                .onFailure { Toast.makeText(context, "Couldn't open image picker ♡", Toast.LENGTH_SHORT).show() }
            1 -> runCatching { folderPickerLauncher.launch(null) }
                .onFailure { Toast.makeText(context, "Couldn't open folder picker ♡", Toast.LENGTH_SHORT).show() }
            2 -> if (customStickers.isNotEmpty()) showManager = true
        }
    }

    fun pickEntry(entry: StickerCatalogEntry) {
        when (entry) {
            is StickerCatalogEntry.BuiltIn -> onPick(entry.kind)
            is StickerCatalogEntry.Custom -> onPickCustom(entry.sticker)
        }
    }

    // Keep the focused grid row scrolled into view when custom stickers expand the grid
    LaunchedEffect(selected, focusZone) {
        if (focusZone == 1 && gridScroll.maxValue > 0) {
            val row = selected / STICKER_GRID_COLS
            val totalRows = ((entries.size + STICKER_GRID_COLS - 1) / STICKER_GRID_COLS).coerceAtLeast(1)
            val approxTarget = ((row.toFloat() / (totalRows - 1).coerceAtLeast(1)) * gridScroll.maxValue).toInt()
            gridScroll.animateScrollTo(approxTarget.coerceIn(0, gridScroll.maxValue))
        }
    }

    if (showManager) {
        CustomStickersManagerDialog(
            onDismiss = { showManager = false },
            onSelectForCanvas = { sticker ->
                showManager = false
                onPickCustom(sticker)
            }
        )
        return
    }

    requestFocusSafely(focusRequester)
    BackHandler { onDismiss() }

    val focusedLabel = when {
        focusZone == 0 && actionCol == 0 -> "Import sticker image(s)"
        focusZone == 0 && actionCol == 1 -> "Import sticker folder"
        focusZone == 0 && actionCol == 2 -> "Manage custom stickers"
        else -> when (val entry = entries.getOrNull(selected)) {
            is StickerCatalogEntry.BuiltIn -> entry.kind.label
            is StickerCatalogEntry.Custom -> "${entry.sticker.label} (custom)"
            null -> ""
        }
    }

    BasicAlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false
        ),
        modifier = Modifier
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (isBackDismissKey(native.keyCode)) {
                    if (event.type == KeyEventType.KeyUp) onDismiss()
                    return@onPreviewKeyEvent true
                }
                if (isCenterActivateKey(native.keyCode)) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                        sawCenterDown = true
                    } else if (event.type == KeyEventType.KeyUp && sawCenterDown) {
                        sawCenterDown = false
                        if (focusZone == 0) {
                            launchAction(actionCol)
                        } else {
                            entries.getOrNull(selected)?.let(::pickEntry)
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (focusZone == 0) {
                    when (native.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> if (actionCol > 0) actionCol--
                        KeyEvent.KEYCODE_DPAD_RIGHT -> if (actionCol < actionCount - 1) actionCol++
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            focusZone = 1
                            selected = selected.coerceIn(0, entries.lastIndex.coerceAtLeast(0))
                        }
                        else -> return@onPreviewKeyEvent false
                    }
                    return@onPreviewKeyEvent true
                }
                when (native.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (selected - 1 in entries.indices) selected -= 1
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (selected + 1 in entries.indices) selected += 1
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        val next = selected - STICKER_GRID_COLS
                        if (next >= 0) {
                            selected = next
                        } else {
                            focusZone = 0
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        val next = selected + STICKER_GRID_COLS
                        if (next in entries.indices) {
                            selected = next
                        } else if (selected / STICKER_GRID_COLS < (entries.lastIndex / STICKER_GRID_COLS)) {
                            selected = entries.lastIndex
                        }
                    }
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
    ) {
        KeitaiLaceContainer(
            cardCornerRadius = 22.dp,
            contentPadding = 14.dp,
            containerColor = theme.cardBgColor,
            borderColor = theme.greetingOutlineColor,
            modifier = Modifier
                .width(dialogWidth)
                .curtainUnfurl(visible = true)
        ) {
            Column(
                modifier = Modifier
                    .padding(12.dp)
                    .graphicsLayer { clip = false }
            ) {
                Text(
                    text = "✿ Add a Sticker ✿",
                    color = theme.fgTextColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
                Text(
                    text = "$focusedLabel · $placedCount/$maxStickers placed",
                    color = theme.cardTextColor,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { clip = false }
                        .padding(bottom = 6.dp)
                ) {
                    StickerToolbarChip(
                        text = "+ Image",
                        isFocused = focusZone == 0 && actionCol == 0,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            focusZone = 0
                            actionCol = 0
                            launchAction(0)
                        }
                    )
                    StickerToolbarChip(
                        text = "📁 Folder",
                        isFocused = focusZone == 0 && actionCol == 1,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            focusZone = 0
                            actionCol = 1
                            launchAction(1)
                        }
                    )
                    if (customStickers.isNotEmpty()) {
                        StickerToolbarChip(
                            text = "Manage",
                            isFocused = focusZone == 0 && actionCol == 2,
                            modifier = Modifier.weight(0.9f),
                            onClick = {
                                focusZone = 0
                                actionCol = 2
                                launchAction(2)
                            }
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 184.dp)
                        .verticalScroll(gridScroll)
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                        .graphicsLayer { clip = false }
                ) {
                    entries.chunked(STICKER_GRID_COLS).forEachIndexed { row, rowEntries ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .graphicsLayer { clip = false }
                                .padding(bottom = 4.dp)
                        ) {
                            rowEntries.forEachIndexed { col, entry ->
                                val index = row * STICKER_GRID_COLS + col
                                val isFocused = focusZone == 1 && index == selected
                                val shape = RoundedCornerShape(10.dp)
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .graphicsLayer { clip = false }
                                        .softGlowFocus(isSelected = isFocused, cornerRadius = 10.dp)
                                        .background(
                                            if (isFocused) ActiveTheme.palette.focusedCardContainerEnd else Color.Transparent,
                                            shape
                                        )
                                        .border(
                                            if (isFocused) 1.5.dp else 0.dp,
                                            if (isFocused) ActiveTheme.palette.focusedCardBorder else Color.Transparent,
                                            shape
                                        )
                                        .clickable {
                                            focusZone = 1
                                            selected = index
                                            pickEntry(entry)
                                        }
                                ) {
                                    when (entry) {
                                        is StickerCatalogEntry.BuiltIn -> ScrapbookSticker(
                                            kind = entry.kind,
                                            modifier = Modifier.size(32.dp)
                                        )
                                        is StickerCatalogEntry.Custom -> CustomDieCutSticker(
                                            sticker = entry.sticker,
                                            modifier = Modifier.size(34.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StickerToolbarChip(
    text: String,
    isFocused: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val theme = LocalLauncherTheme.current
    val shape = RoundedCornerShape(50)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .graphicsLayer { clip = false }
            .softGlowFocus(isSelected = isFocused, cornerRadius = 50.dp)
            .clip(shape)
            .background(
                if (isFocused) ActiveTheme.palette.focusedCardContainerEnd else theme.unfocusedCardBgColor,
                shape
            )
            .border(
                1.2.dp,
                if (isFocused) ActiveTheme.palette.focusedCardBorder else theme.greetingOutlineColor,
                shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            color = theme.fgTextColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Manager dialog for imported custom stickers (`filesDir/custom_stickers/`).
 * Lets the user import images (`OpenMultipleDocuments`) or a folder (`OpenDocumentTree`),
 * preview the puffy white die-cut rendering, and cleanly delete imported stickers (with
 * two-press OK confirmation) — or tap/place one directly when [onSelectForCanvas] is provided.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomStickersManagerDialog(
    onDismiss: () -> Unit,
    onSelectForCanvas: ((CustomSticker) -> Unit)? = null
) {
    val context = LocalContext.current
    val theme = LocalLauncherTheme.current
    val scope = rememberCoroutineScope()
    val stickers by CustomStickerRepository.stickers.collectAsState()
    LaunchedEffect(Unit) {
        CustomStickerRepository.ensureInitialized(context)
    }
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    // Focus slots: 0 = "+ Image", 1 = "📁 Folder", 2..stickers.size+1 = sticker rows, last = Close
    var focusZone by remember { mutableIntStateOf(0) } // 0 = import row, 1 = list, 2 = close
    var importCol by remember { mutableIntStateOf(0) }
    var selectedRow by remember { mutableIntStateOf(0) }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }
    var sawCenterDown by remember { mutableStateOf(false) }

    LaunchedEffect(stickers.size) {
        if (stickers.isEmpty()) {
            selectedRow = 0
            if (focusZone == 1) focusZone = 0
        } else {
            selectedRow = selectedRow.coerceIn(0, stickers.lastIndex)
        }
    }

    LaunchedEffect(selectedRow, focusZone, stickers.size) {
        if (focusZone == 1 && stickers.isNotEmpty()) {
            val visible = listState.layoutInfo.visibleItemsInfo
            val fullyVisible = visible.any { it.index == selectedRow }
            if (!fullyVisible) {
                listState.animateScrollToItem(selectedRow.coerceAtLeast(0))
            }
        }
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                CustomStickerRepository.importStickers(context, uris)
            }
            Toast.makeText(context, result.toToastMessage(), Toast.LENGTH_SHORT).show()
            if (result.importedCount > 0) {
                confirmDeleteId = null
                focusZone = 1
                selectedRow = (CustomStickerRepository.stickers.value.size - 1).coerceAtLeast(0)
            }
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                CustomStickerRepository.importFolder(context, treeUri)
            }
            Toast.makeText(context, result.toToastMessage(), Toast.LENGTH_SHORT).show()
            if (result.importedCount > 0) {
                confirmDeleteId = null
                focusZone = 1
                selectedRow = (CustomStickerRepository.stickers.value.size - 1).coerceAtLeast(0)
            }
        }
    }

    fun launchImport(col: Int) {
        confirmDeleteId = null
        if (col == 0) {
            runCatching { imagePickerLauncher.launch(arrayOf("image/*")) }
                .onFailure { Toast.makeText(context, "Couldn't open image picker ♡", Toast.LENGTH_SHORT).show() }
        } else {
            runCatching { folderPickerLauncher.launch(null) }
                .onFailure { Toast.makeText(context, "Couldn't open folder picker ♡", Toast.LENGTH_SHORT).show() }
        }
    }

    fun deleteSticker(sticker: CustomSticker) {
        scope.launch {
            val removed = withContext(Dispatchers.IO) {
                CustomStickerRepository.deleteSticker(context, sticker.id)
            }
            confirmDeleteId = null
            if (removed) {
                Toast.makeText(context, "Removed ${sticker.label} ♡", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun activateRow(sticker: CustomSticker) {
        if (confirmDeleteId == sticker.id) {
            deleteSticker(sticker)
        } else {
            confirmDeleteId = sticker.id
        }
    }

    requestFocusSafely(focusRequester)
    BackHandler {
        if (confirmDeleteId != null) confirmDeleteId = null else onDismiss()
    }

    BasicAlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false
        ),
        modifier = Modifier
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (isBackDismissKey(native.keyCode)) {
                    if (event.type == KeyEventType.KeyUp) {
                        if (confirmDeleteId != null) confirmDeleteId = null else onDismiss()
                    }
                    return@onPreviewKeyEvent true
                }
                if (isCenterActivateKey(native.keyCode)) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                        sawCenterDown = true
                    } else if (event.type == KeyEventType.KeyUp && sawCenterDown) {
                        sawCenterDown = false
                        when (focusZone) {
                            0 -> launchImport(importCol)
                            1 -> stickers.getOrNull(selectedRow)?.let(::activateRow)
                            else -> onDismiss()
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (native.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (focusZone == 0) importCol = 0
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (focusZone == 0) importCol = 1
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        confirmDeleteId = null
                        when (focusZone) {
                            2 -> if (stickers.isNotEmpty()) {
                                focusZone = 1
                                selectedRow = stickers.lastIndex
                            } else {
                                focusZone = 0
                            }
                            1 -> if (selectedRow > 0) selectedRow-- else focusZone = 0
                            else -> focusZone = 2
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        confirmDeleteId = null
                        when (focusZone) {
                            0 -> if (stickers.isNotEmpty()) {
                                focusZone = 1
                                selectedRow = 0
                            } else {
                                focusZone = 2
                            }
                            1 -> if (selectedRow < stickers.lastIndex) selectedRow++ else focusZone = 2
                            else -> focusZone = 0
                        }
                        true
                    }
                    else -> false
                }
            }
    ) {
        KeitaiLaceDialogWithClose(
            isCloseFocused = focusZone == 2,
            onClose = onDismiss,
            contentPadding = 14.dp,
            containerColor = theme.cardBgColor,
            borderColor = theme.greetingOutlineColor,
            modifier = Modifier
                .width(dialogWidth)
                .heightIn(max = 460.dp)
                .curtainUnfurl(visible = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
                    .graphicsLayer { clip = false }
            ) {
                Text(
                    text = "✿ Custom Stickers ✿",
                    color = theme.fgTextColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
                Text(
                    text = "${stickers.size}/${CustomStickerRepository.MAX_CUSTOM_STICKERS} imported · puffy die-cut ♡",
                    color = theme.cardTextColor,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { clip = false }
                ) {
                    StickerToolbarChip(
                        text = "+ Import Image",
                        isFocused = focusZone == 0 && importCol == 0,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            focusZone = 0
                            importCol = 0
                            launchImport(0)
                        }
                    )
                    StickerToolbarChip(
                        text = "📁 Import Folder",
                        isFocused = focusZone == 0 && importCol == 1,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            focusZone = 0
                            importCol = 1
                            launchImport(1)
                        }
                    )
                }
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = theme.appActionColor.copy(alpha = 0.22f))
                Spacer(Modifier.height(6.dp))

                if (stickers.isEmpty()) {
                    Text(
                        text = "No custom stickers yet ♡\nImport PNG/WebP/images or pick a folder above.",
                        color = theme.cardTextColor.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(vertical = 16.dp, horizontal = 4.dp)
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .graphicsLayer { clip = false }
                    ) {
                        itemsIndexed(stickers, key = { _, s -> s.id }) { idx, sticker ->
                            val isFocused = focusZone == 1 && idx == selectedRow
                            val isConfirming = confirmDeleteId == sticker.id
                            val rowShape = RoundedCornerShape(12.dp)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer { clip = false }
                                    .softGlowFocus(isSelected = isFocused, cornerRadius = 12.dp)
                                    .clip(rowShape)
                                    .background(
                                        if (isFocused) theme.selectedContainerColor else Color.Transparent,
                                        rowShape
                                    )
                                    .border(
                                        if (isFocused) 1.5.dp else 0.dp,
                                        if (isFocused) theme.appActionColor else Color.Transparent,
                                        rowShape
                                    )
                                    .clickable {
                                        focusZone = 1
                                        selectedRow = idx
                                        if (onSelectForCanvas != null && !isConfirming) {
                                            onSelectForCanvas(sticker)
                                        } else {
                                            activateRow(sticker)
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                CustomDieCutSticker(
                                    sticker = sticker,
                                    modifier = Modifier.size(44.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = sticker.label,
                                        color = if (isFocused) theme.fgTextColor else theme.appActionColor,
                                        fontSize = 13.sp,
                                        fontWeight = if (isFocused) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (isConfirming) {
                                            "Press OK again to delete"
                                        } else {
                                            "${sticker.width}×${sticker.height}px · OK remove"
                                        },
                                        color = if (isConfirming) ActiveTheme.accentDeep else theme.cardTextColor.copy(alpha = 0.8f),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = if (isConfirming) "Delete?" else "✕",
                                    color = if (isConfirming) Color(0xFFC84B6B) else theme.cardTextColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .clickable {
                                            focusZone = 1
                                            selectedRow = idx
                                            activateRow(sticker)
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

