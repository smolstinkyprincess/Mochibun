package one.crinklecod.mochibun.ui.components

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.util.Log
import androidx.collection.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.FileInputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import one.crinklecod.mochibun.R
import one.crinklecod.mochibun.data.model.BundleMascotDialogue
import one.crinklecod.mochibun.data.model.MascotAtlasValidator
import one.crinklecod.mochibun.isOneGbClassDevice
import one.crinklecod.mochibun.pet.PetMood
import java.io.File

/** Where one animation slot lives in an atlas: its row and how many frames (columns) it has. */
@Immutable
data class MascotSlotLayout(val row: Int, val frames: Int)

/**
 * The frame grid of a mascot atlas: one row per [MascotAnimSlot], frames left to right.
 * Sizes are in the pixels of the image they describe.
 */
@Immutable
data class MascotAtlasLayout(
    val frameWidth: Int,
    val frameHeight: Int,
    val slots: Map<MascotAnimSlot, MascotSlotLayout>
) {
    /** The same grid for an image decoded with `inSampleSize = [sampleSize]`. */
    fun downsampled(sampleSize: Int): MascotAtlasLayout =
        copy(frameWidth = frameWidth / sampleSize, frameHeight = frameHeight / sampleSize)

    /** Whether every slot's frames fit inside an image of [width] x [height]. */
    fun fitsIn(width: Int, height: Int): Boolean =
        frameWidth > 0 && frameHeight > 0 && slots.values.all { s ->
            s.row >= 0 && s.frames >= 1 &&
                (s.row + 1) * frameHeight <= height &&
                s.frames * frameWidth <= width
        }

    companion object {
        /** Every slot on its [MascotAnimSlot.defaultRow] with [frames] frames. */
        fun uniform(frameWidth: Int, frameHeight: Int, frames: Int) = MascotAtlasLayout(
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            slots = MascotAnimSlot.entries.associateWith { MascotSlotLayout(it.defaultRow, frames) }
        )

        /** `R.drawable.mochibunny_atlas`: 1024 x 2048, 8 rows x 4 frames of 256 x 256. */
        val BUILT_IN = uniform(frameWidth = 256, frameHeight = 256, frames = 4)
    }
}

/** Where the mascot's art comes from. Built-in and custom atlases render the same way. */
sealed interface MascotSpriteSource {
    /** The bundled Mochibunny atlas. */
    data object BuiltIn : MascotSpriteSource

    /**
     * A validated user atlas PNG in the app's files dir. Falls back to [BuiltIn] if unreadable.
     * [version] changes on every install, so re-picking into the same file still reloads.
     */
    data class Custom(
        val file: File,
        val layout: MascotAtlasLayout,
        val version: Long = 0L,
        val dialogue: BundleMascotDialogue? = null
    ) : MascotSpriteSource
}

/** A decoded atlas ready to draw. [layout] is in the decoded image's pixels. */
class MascotAtlas(val image: ImageBitmap, val layout: MascotAtlasLayout)

/** A single decoded animation row (all frames for one [MascotAnimSlot], laid out left to right). */
class MascotRowStrip(
    val image: ImageBitmap,
    val frameWidth: Int,
    val frameHeight: Int,
    val frames: Int
)

/** One frame to draw: where it is in the atlas or row strip. */
@Immutable
data class MascotFrame(val srcOffset: IntOffset, val srcSize: IntSize)

/** Frame-picking rules. Pure (no Android), so they are JVM-tested. */
object MascotAtlasMath {
    /**
     * The shared stepped clock wraps here. It is a multiple of every frame count from 1 to 16,
     * so looping animations never jump when the clock wraps.
     */
    const val TICK_WRAP = 720_720

    /** A reaction plays its row this many times before she returns to her mood row (4 frames: 2 s). */
    const val REACTION_LOOPS = 2

    /** How long a reaction lasts on the 4 Hz clock for a 4-frame row: 2 loops = 8 ticks = 2 s. */
    const val REACTION_MS = 4L * REACTION_LOOPS * 250L

    /** The resting slot for her mood. */
    fun moodSlot(mood: PetMood): MascotAnimSlot = when (mood) {
        PetMood.HAPPY -> MascotAnimSlot.HAPPY
        PetMood.CONTENT -> MascotAnimSlot.IDLE
        PetMood.HUNGRY -> MascotAnimSlot.HUNGRY
        PetMood.SULKY -> MascotAnimSlot.SULKY
        PetMood.SLEEPY -> MascotAnimSlot.SLEEPY
    }

    /** Ticks since [startTick], allowing for the clock wrapping at [TICK_WRAP]. */
    fun ticksSince(tick: Int, startTick: Int): Int = Math.floorMod(tick - startTick, TICK_WRAP)

    /**
     * Which slot and frame to show at [tick]:
     * - A [reaction] plays its frames [REACTION_LOOPS] times from [reactionStartTick], then she
     *   returns to [base].
     * - [base] loops with the clock.
     * - [staticFrames] (low-RAM phones) always shows the first frame of whichever slot is current.
     * A slot the layout lacks falls back to IDLE (and then to row 0, one frame).
     */
    fun frameFor(
        layout: MascotAtlasLayout,
        base: MascotAnimSlot,
        reaction: MascotAnimSlot?,
        reactionStartTick: Int,
        tick: Int,
        staticFrames: Boolean = false
    ): MascotFrame {
        if (reaction != null) {
            val reactionLayout = slotLayout(layout, reaction)
            val elapsed = ticksSince(tick, reactionStartTick)
            if (elapsed < reactionLayout.frames * REACTION_LOOPS) {
                return frameRect(layout, reactionLayout, if (staticFrames) 0 else elapsed % reactionLayout.frames)
            }
        }
        val baseLayout = slotLayout(layout, base)
        return frameRect(layout, baseLayout, if (staticFrames) 0 else Math.floorMod(tick, baseLayout.frames))
    }

    fun slotLayout(layout: MascotAtlasLayout, slot: MascotAnimSlot): MascotSlotLayout =
        layout.slots[slot] ?: layout.slots[MascotAnimSlot.IDLE] ?: MascotSlotLayout(row = 0, frames = 1)

    /** The source rectangle of frame [frameIndex] (wrapped into range) of [slot]. */
    fun frameRect(layout: MascotAtlasLayout, slot: MascotSlotLayout, frameIndex: Int): MascotFrame {
        val col = Math.floorMod(frameIndex, slot.frames.coerceAtLeast(1))
        return MascotFrame(
            srcOffset = IntOffset(col * layout.frameWidth, slot.row * layout.frameHeight),
            srcSize = IntSize(layout.frameWidth, layout.frameHeight)
        )
    }

    /**
     * Frame index inside a reaction row strip while the reaction is still playing
     * ([REACTION_LOOPS] loops from [reactionStartTick]), or `null` once it has finished.
     */
    fun reactionFrameIndex(
        reactionFrames: Int,
        reactionStartTick: Int,
        tick: Int,
        staticFrames: Boolean = false
    ): Int? {
        val count = reactionFrames.coerceAtLeast(1)
        val elapsed = ticksSince(tick, reactionStartTick)
        if (elapsed >= count * REACTION_LOOPS) return null
        return if (staticFrames) 0 else elapsed % count
    }

    /** Source rectangle of frame [frameIndex] inside a single-row [MascotRowStrip] (`y = 0`). */
    fun rowFrameRect(frameWidth: Int, frameHeight: Int, frames: Int, frameIndex: Int): MascotFrame {
        val col = Math.floorMod(frameIndex, frames.coerceAtLeast(1))
        return MascotFrame(
            srcOffset = IntOffset(col * frameWidth, 0),
            srcSize = IntSize(frameWidth, frameHeight)
        )
    }
}

/**
 * Holds decoded mascot sprite rows for the whole app (Home, widgets, dialogs all share it).
 * Decodes only the active mood row + reaction row on demand via [BitmapRegionDecoder] into a
 * 2-row LRU cache (~512 KB–1.0 MB CPU+GPU vs ~4.0 MB for the full 8-row sheet), and caps
 * custom atlas frames at <= [MAX_DECODED_FRAME_PX] via `inSampleSize`.
 */
object MascotSpriteStore {
    private const val TAG = "MascotSpriteStore"

    /** Built-in atlas decode: 1024 x 2048 -> 128 px frames (512 x 128 per row strip). */
    const val BUILT_IN_SAMPLE_SIZE = 2

    /** Maximum decoded frame width/height (px) for both built-in and custom atlases. */
    const val MAX_DECODED_FRAME_PX = 128

    /** Keep at most active mood row + active reaction row in memory at once. */
    private const val MAX_CACHED_ROWS = 2

    private val _source = MutableStateFlow<MascotSpriteSource>(MascotSpriteSource.BuiltIn)
    val source: StateFlow<MascotSpriteSource> = _source.asStateFlow()

    private val _dialogue = MutableStateFlow<BundleMascotDialogue?>(null)
    val dialogue: StateFlow<BundleMascotDialogue?> = _dialogue.asStateFlow()

    private val _trimVersion = MutableStateFlow(0)
    internal val trimVersion: StateFlow<Int> = _trimVersion.asStateFlow()

    private val loadLock = Mutex()

    @Volatile
    private var cached: Pair<MascotSpriteSource, MascotAtlas>? = null

    @Volatile
    private var cachedRowSource: MascotSpriteSource? = null

    private val rowCache = LruCache<Int, MascotRowStrip>(MAX_CACHED_ROWS)

    @Volatile
    private var validatedCustomSource: Pair<MascotSpriteSource.Custom, Boolean>? = null

    @Volatile
    private var staticFramesOnly: Boolean? = null

    /** Power-of-two `inSampleSize` so neither frame dimension exceeds [maxFramePx]. */
    internal fun computeSampleSize(
        frameWidth: Int,
        frameHeight: Int,
        maxFramePx: Int = MAX_DECODED_FRAME_PX
    ): Int {
        var sample = 1
        while (frameWidth / sample > maxFramePx || frameHeight / sample > maxFramePx) {
            sample *= 2
        }
        return sample
    }

    /** Selects the active art. Old cached rows are evicted immediately when the source changes. */
    fun setSource(source: MascotSpriteSource) {
        val changed = _source.value != source
        _source.value = source
        _dialogue.value = (source as? MascotSpriteSource.Custom)?.dialogue
        if (changed) {
            synchronized(rowCache) {
                rowCache.evictAll()
                cachedRowSource = null
            }
            validatedCustomSource = null
        }
    }

    /** The already-decoded atlas for [source], if any (no disk access). */
    fun cachedAtlas(source: MascotSpriteSource): MascotAtlas? =
        cached?.takeIf { it.first == source }?.second

    /** The already-decoded row strip for [source] and [slot], if any (no disk access). */
    fun cachedRow(source: MascotSpriteSource, slot: MascotAnimSlot): MascotRowStrip? {
        val row = rowIndexFor(source, slot)
        synchronized(rowCache) {
            if (cachedRowSource != source) return null
            return rowCache.get(row)
        }
    }

    /** Drops cached mascot bitmaps under background memory pressure; reloads on return to STARTED. */
    fun clearCache() {
        cached = null
        synchronized(rowCache) {
            rowCache.evictAll()
            cachedRowSource = null
        }
        validatedCustomSource = null
        _trimVersion.update { it + 1 }
    }

    private fun rowIndexFor(source: MascotSpriteSource, slot: MascotAnimSlot): Int {
        val layout = when (source) {
            MascotSpriteSource.BuiltIn -> MascotAtlasLayout.BUILT_IN
            is MascotSpriteSource.Custom -> source.layout
        }
        return MascotAtlasMath.slotLayout(layout, slot).row
    }

    /**
     * ~1 GB phones show the first frame only, matching how they skip animated GIFs elsewhere.
     */
    fun isStaticFramesOnly(context: Context): Boolean {
        staticFramesOnly?.let { return it }
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        return isOneGbClassDevice(info.totalMem).also { staticFramesOnly = it }
    }

    /** Decodes (or reuses) a single row strip for [source] and [slot]. Falls back to built-in on error. */
    suspend fun loadRow(
        context: Context,
        source: MascotSpriteSource,
        slot: MascotAnimSlot
    ): MascotRowStrip? = withContext(Dispatchers.IO) {
        loadLock.withLock {
            cachedRow(source, slot)?.let { return@withLock it }
            val strip = decodeRow(context, source, slot)
                ?: if (source != MascotSpriteSource.BuiltIn) {
                    Log.w(TAG, "Custom mascot row unreadable, falling back to built-in Mochibunny")
                    decodeRow(context, MascotSpriteSource.BuiltIn, slot)
                } else {
                    null
                }
            if (strip != null) {
                val row = rowIndexFor(source, slot)
                synchronized(rowCache) {
                    if (cachedRowSource != source) {
                        rowCache.evictAll()
                        cachedRowSource = source
                    }
                    rowCache.put(row, strip)
                }
            }
            strip
        }
    }

    /** Decodes (or reuses) the full atlas for [source]. Prefer [loadRow] for rendering. */
    suspend fun load(context: Context, source: MascotSpriteSource): MascotAtlas? = withContext(Dispatchers.IO) {
        loadLock.withLock {
            cachedAtlas(source)?.let { return@withLock it }
            val atlas = decode(context, source)
                ?: if (source != MascotSpriteSource.BuiltIn) {
                    Log.w(TAG, "Custom mascot atlas unreadable, using built-in Mochibunny")
                    cachedAtlas(MascotSpriteSource.BuiltIn) ?: decode(context, MascotSpriteSource.BuiltIn)
                } else {
                    null
                }
            // Only one atlas is ever held: replacing the pair drops the previous bitmap
            if (atlas != null) cached = source to atlas
            atlas
        }
    }

    private fun isValidCustomSource(source: MascotSpriteSource.Custom): Boolean {
        validatedCustomSource?.takeIf { it.first == source }?.let { return it.second }
        val valid = if (!source.file.isFile) {
            false
        } else {
            val (w, h) = decodeImageBounds(source.file) ?: (0 to 0)
            val max = MascotAtlasValidator.MAX_ATLAS_PX
            val ok = w > 0 && h > 0 && w <= max && h <= max && source.layout.fitsIn(w, h)
            if (!ok) {
                Log.w(TAG, "Custom atlas ${w}x$h rejected before decoding")
            }
            ok
        }
        validatedCustomSource = source to valid
        return valid
    }

    private fun decodeRow(
        context: Context,
        source: MascotSpriteSource,
        slot: MascotAnimSlot
    ): MascotRowStrip? = try {
        when (source) {
            MascotSpriteSource.BuiltIn -> {
                val layout = MascotAtlasLayout.BUILT_IN
                val slotLayout = MascotAtlasMath.slotLayout(layout, slot)
                val rect = Rect(
                    0,
                    slotLayout.row * layout.frameHeight,
                    slotLayout.frames * layout.frameWidth,
                    (slotLayout.row + 1) * layout.frameHeight
                )
                @android.annotation.SuppressLint("ResourceType")
                val bmp = context.resources.openRawResource(R.drawable.mochibunny_atlas).use { stream ->
                    decodeRegionFromStream(stream, rect, BUILT_IN_SAMPLE_SIZE)
                }
                bmp?.let { toRowStrip(it, slotLayout.frames) }
            }
            is MascotSpriteSource.Custom -> {
                if (!isValidCustomSource(source)) {
                    null
                } else {
                    val layout = source.layout
                    val slotLayout = MascotAtlasMath.slotLayout(layout, slot)
                    val sample = computeSampleSize(layout.frameWidth, layout.frameHeight)
                    val rect = Rect(
                        0,
                        slotLayout.row * layout.frameHeight,
                        slotLayout.frames * layout.frameWidth,
                        (slotLayout.row + 1) * layout.frameHeight
                    )
                    val bmp = FileInputStream(source.file).use { stream ->
                        decodeRegionFromStream(stream, rect, sample)
                    }
                    bmp?.let { toRowStrip(it, slotLayout.frames) }
                }
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "Failed to decode mascot row $slot from $source", e)
        null
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "Out of memory decoding mascot row $slot from $source", e)
        null
    }

    private fun decodeRegionFromStream(stream: InputStream, rect: Rect, sampleSize: Int): Bitmap? {
        val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BitmapRegionDecoder.newInstance(stream)
        } else {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(stream, false)
        } ?: return null
        return try {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            decoder.decodeRegion(rect, opts)
        } finally {
            decoder.recycle()
        }
    }

    private fun toRowStrip(bitmap: Bitmap, frames: Int): MascotRowStrip? {
        val count = frames.coerceAtLeast(1)
        val fw = bitmap.width / count
        val fh = bitmap.height
        if (fw <= 0 || fh <= 0) {
            bitmap.recycle()
            return null
        }
        return MascotRowStrip(
            image = bitmap.asImageBitmap(),
            frameWidth = fw,
            frameHeight = fh,
            frames = count
        )
    }

    private fun decode(context: Context, source: MascotSpriteSource): MascotAtlas? = try {
        when (source) {
            MascotSpriteSource.BuiltIn -> {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = BUILT_IN_SAMPLE_SIZE
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeResource(context.resources, R.drawable.mochibunny_atlas, opts)
                    ?.let { toAtlas(it, MascotAtlasLayout.BUILT_IN.downsampled(BUILT_IN_SAMPLE_SIZE)) }
            }
            is MascotSpriteSource.Custom -> {
                if (!isValidCustomSource(source)) {
                    null
                } else {
                    val sample = computeSampleSize(source.layout.frameWidth, source.layout.frameHeight)
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    BitmapFactory.decodeFile(source.file.path, opts)
                        ?.let { toAtlas(it, source.layout.downsampled(sample)) }
                }
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "Failed to decode mascot atlas $source", e)
        null
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "Out of memory decoding mascot atlas $source", e)
        null
    }

    /** Rejects (and recycles) a bitmap whose frames don't fit the layout. */
    private fun toAtlas(bitmap: Bitmap, layout: MascotAtlasLayout): MascotAtlas? {
        if (!layout.fitsIn(bitmap.width, bitmap.height)) {
            Log.w(TAG, "Atlas ${bitmap.width}x${bitmap.height} doesn't fit its layout $layout")
            bitmap.recycle()
            return null
        }
        return MascotAtlas(bitmap.asImageBitmap(), layout)
    }
}

/** Image size via `inJustDecodeBounds` (no pixels decoded), or null if Android can't read it. */
internal fun decodeImageBounds(file: File): Pair<Int, Int>? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, opts)
    return if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
}

@Composable
private fun rememberIsLifecycleStarted(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isStarted by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> isStarted = true
                Lifecycle.Event.ON_STOP -> isStarted = false
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return isStarted
}

/** Decodes only the requested [slot]'s row strip (2-row LRU shared app-wide). */
@Composable
fun rememberMascotRow(slot: MascotAnimSlot): MascotRowStrip? {
    val appContext = LocalContext.current.applicationContext
    val source by MascotSpriteStore.source.collectAsState()
    val trimVersion by MascotSpriteStore.trimVersion.collectAsState()
    val isStarted = rememberIsLifecycleStarted()
    var strip by remember(source, slot) {
        mutableStateOf(MascotSpriteStore.cachedRow(source, slot))
    }
    LaunchedEffect(source, slot, trimVersion, isStarted) {
        val cached = MascotSpriteStore.cachedRow(source, slot)
        if (cached != null) {
            strip = cached
        } else if (!isStarted) {
            // Drop composition reference while stopped so trimmed sprite bitmaps can be reclaimed.
            strip = null
        } else {
            strip = MascotSpriteStore.loadRow(appContext, source, slot)
        }
    }
    return strip
}

/** The active mascot atlas, shared app-wide. Null only until the first decode finishes. */
@Composable
fun rememberMascotAtlas(): MascotAtlas? {
    val appContext = LocalContext.current.applicationContext
    val source by MascotSpriteStore.source.collectAsState()
    val trimVersion by MascotSpriteStore.trimVersion.collectAsState()
    val isStarted = rememberIsLifecycleStarted()
    var atlas by remember(source) {
        mutableStateOf(MascotSpriteStore.cachedAtlas(source))
    }
    LaunchedEffect(source, trimVersion, isStarted) {
        val cached = MascotSpriteStore.cachedAtlas(source)
        if (cached != null) {
            atlas = cached
        } else if (!isStarted) {
            atlas = null
        } else {
            atlas = MascotSpriteStore.load(appContext, source)
        }
    }
    return atlas
}
