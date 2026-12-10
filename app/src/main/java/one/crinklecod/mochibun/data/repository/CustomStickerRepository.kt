package one.crinklecod.mochibun.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import one.crinklecod.mochibun.core.widget.WidgetCanvasLayout
import one.crinklecod.mochibun.ui.components.DieCutStickerProcessor
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * One user-imported custom sticker stored under `filesDir/custom_stickers/`.
 */
@Immutable
@Serializable
data class CustomSticker(
    val id: String,
    val fileName: String,
    val label: String,
    val width: Int,
    val height: Int,
    val importedAtMs: Long = 0L
)

data class StickerImportBatchResult(
    val importedCount: Int,
    val skippedCount: Int,
    val limitReached: Boolean,
    val firstImported: CustomSticker? = null,
    val lastError: String? = null
)

/**
 * Manages user-imported custom stickers in app-private `filesDir/custom_stickers/`:
 * - Imports single/multiple documents (`OpenDocument` / `OpenMultipleDocuments`) or a folder
 *   (`OpenDocumentTree`) via Android SAF without retaining persistent folder permissions.
 * - Enforces MT6761 memory bounds on import: reads up to [MAX_IMPORT_BYTES], probes bounds with
 *   `inJustDecodeBounds`, decodes with power-of-two `inSampleSize` in `ARGB_8888` (preserving
 *   transparency for die-cut borders), applies EXIF orientation, and caps max dimension to
 *   [MAX_STICKER_DIM_PX] while keeping small pixel art (`<= 128 px`) native 1:1.
 * - Caches baked die-cut `ImageBitmap`s in a bounded [LruCache] cleared on memory trim.
 */
object CustomStickerRepository {
    private const val TAG = "CustomStickerRepo"
    const val CUSTOM_STICKERS_DIR_NAME = "custom_stickers"
    const val MAX_CUSTOM_STICKERS = 24
    const val MAX_STICKER_DIM_PX = 128
    const val MAX_IMPORT_BYTES = 10L * 1024L * 1024L // 10 MB stream guard

    private const val MAX_TREE_DEPTH = 2
    private const val MAX_TREE_ENTRIES = 120
    private const val PREFS_NAME = "mochibun_custom_stickers"
    private const val KEY_STICKERS_JSON = "stickers_json"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val IMAGE_EXTENSIONS = setOf("png", "webp", "jpg", "jpeg", "gif", "bmp")

    private val lock = Any()
    private val dieCutCache = object : LruCache<String, ImageBitmap>(MAX_CUSTOM_STICKERS) {}

    private val _stickers = MutableStateFlow<List<CustomSticker>>(emptyList())
    val stickers: StateFlow<List<CustomSticker>> = _stickers.asStateFlow()

    @Volatile
    private var loaded = false

    fun stickersDir(context: Context): File =
        File(context.applicationContext.filesDir, CUSTOM_STICKERS_DIR_NAME)

    fun stickerFile(context: Context, sticker: CustomSticker): File? {
        if (!WidgetCanvasLayout.isValidCustomStickerId(sticker.id)) return null
        val dir = stickersDir(context)
        val candidate = File(dir, sticker.fileName)
        return runCatching {
            val dirCanonical = dir.canonicalPath
            val fileCanonical = candidate.canonicalPath
            if (fileCanonical.startsWith("$dirCanonical${File.separator}")) candidate else null
        }.getOrNull()
    }

    /** Loads metadata from prefs and reconciles against `filesDir/custom_stickers/`. */
    fun init(context: Context) {
        val appContext = context.applicationContext
        val dir = stickersDir(appContext)
        if (!dir.exists()) dir.mkdirs()

        synchronized(lock) {
            val saved = readSavedList(appContext)
            val reconciled = reconcileWithDirectory(dir, saved)
            if (reconciled != saved) {
                writeSavedList(appContext, reconciled)
            }
            _stickers.value = reconciled
            loaded = true
            WidgetRepository.pruneMissingCustomStickers(
                appContext,
                reconciled.mapTo(HashSet()) { it.id }
            )
        }
    }

    /** Ensures [init] has run off the main thread when Page 0 or sticker UIs mount. */
    suspend fun ensureInitialized(context: Context) {
        if (loaded) return
        val appContext = context.applicationContext
        withContext(Dispatchers.IO) {
            if (!loaded) init(appContext)
        }
    }

    private fun ensureLoaded(context: Context) {
        if (!loaded) init(context)
    }

    /** Returns the baked puffy white die-cut `ImageBitmap` for [sticker], caching it cleanly. */
    fun loadDieCutBitmap(context: Context, sticker: CustomSticker): ImageBitmap? {
        val cacheKey = "${sticker.id}:${sticker.importedAtMs}"
        synchronized(dieCutCache) {
            dieCutCache.get(cacheKey)?.let { return it }
        }
        val file = stickerFile(context, sticker) ?: return null
        if (!file.isFile) return null
        val decoded = try {
            decodeBoundedStickerBitmap(file)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode custom sticker ${sticker.id}", e)
            null
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "OOM decoding custom sticker ${sticker.id}", e)
            null
        } ?: return null

        val baked = try {
            DieCutStickerProcessor.bakeDieCutBitmap(decoded)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to bake die-cut border for ${sticker.id}", e)
            null
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "OOM baking die-cut border for ${sticker.id}", e)
            null
        } finally {
            decoded.recycle()
        } ?: return null

        val image = baked.asImageBitmap()
        synchronized(dieCutCache) {
            dieCutCache.put(cacheKey, image)
        }
        return image
    }

    fun clearCache() {
        synchronized(dieCutCache) {
            dieCutCache.evictAll()
        }
    }

    /** Imports a single document URI via ContentResolver into `filesDir/custom_stickers/`. */
    fun importSticker(
        context: Context,
        uri: Uri,
        displayNameHint: String? = null
    ): Result<CustomSticker> {
        val appContext = context.applicationContext
        ensureLoaded(appContext)
        if (_stickers.value.size >= MAX_CUSTOM_STICKERS) {
            return Result.failure(
                IllegalStateException("Custom sticker limit reached ($MAX_CUSTOM_STICKERS)")
            )
        }

        val name = displayNameHint ?: queryDisplayName(appContext, uri)
        val label = sanitizeLabel(name)
        val tempFile = File.createTempFile("sticker_import_", ".img", appContext.cacheDir)
        return try {
            val opened = try {
                appContext.contentResolver.openInputStream(uri)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to open sticker stream $uri", e)
                null
            } ?: return Result.failure(IllegalArgumentException("Couldn't open that image"))

            val withinLimit = opened.use { input ->
                FileOutputStream(tempFile).use { out ->
                    copyAtMost(input, out, MAX_IMPORT_BYTES)
                }
            }
            if (!withinLimit) {
                return Result.failure(IllegalArgumentException("Image must be 10 MB or smaller"))
            }

            importStagedFile(appContext, tempFile, label)
        } finally {
            tempFile.delete()
        }
    }

    /** Imports a list of SAF document URIs, respecting [MAX_CUSTOM_STICKERS]. */
    fun importStickers(context: Context, uris: List<Uri>): StickerImportBatchResult {
        val appContext = context.applicationContext
        ensureLoaded(appContext)
        var imported = 0
        var skipped = 0
        var limitReached = false
        var firstImported: CustomSticker? = null
        var lastError: String? = null

        for (uri in uris) {
            if (_stickers.value.size >= MAX_CUSTOM_STICKERS) {
                limitReached = true
                break
            }
            val result = importSticker(appContext, uri)
            result.fold(
                onSuccess = { sticker ->
                    imported++
                    if (firstImported == null) firstImported = sticker
                },
                onFailure = { err ->
                    skipped++
                    lastError = err.message
                }
            )
        }
        return StickerImportBatchResult(
            importedCount = imported,
            skippedCount = skipped,
            limitReached = limitReached || _stickers.value.size >= MAX_CUSTOM_STICKERS,
            firstImported = firstImported,
            lastError = lastError
        )
    }

    /**
     * Imports image files from an `OpenDocumentTree` folder URI (bounded BFS: max depth 2,
     * max 120 entries, stopping at [MAX_CUSTOM_STICKERS]).
     */
    fun importFolder(context: Context, treeUri: Uri): StickerImportBatchResult {
        val appContext = context.applicationContext
        ensureLoaded(appContext)

        val rootDocId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: Exception) {
            Log.w(TAG, "Invalid document tree URI $treeUri", e)
            return StickerImportBatchResult(0, 0, false, null, "Couldn't read that folder")
        }

        val imageCandidates = mutableListOf<Pair<Uri, String?>>()
        val queue = ArrayDeque<Pair<String, Int>>()
        queue.add(rootDocId to 0)
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_TREE_ENTRIES && imageCandidates.size < MAX_CUSTOM_STICKERS) {
            val (docId, depth) = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            try {
                appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    while (cursor.moveToNext() && visited < MAX_TREE_ENTRIES) {
                        visited++
                        val childId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                        if (childId.isNullOrBlank()) continue
                        val displayName = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (depth < MAX_TREE_DEPTH) queue.add(childId to depth + 1)
                        } else if (isSupportedImage(mime, displayName)) {
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                            imageCandidates.add(docUri to displayName)
                            if (imageCandidates.size >= MAX_CUSTOM_STICKERS) break
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed querying folder children for $docId", e)
            }
        }

        if (imageCandidates.isEmpty()) {
            return StickerImportBatchResult(0, 0, false, null, "No images found in that folder")
        }

        var imported = 0
        var skipped = 0
        var limitReached = false
        var firstImported: CustomSticker? = null
        var lastError: String? = null

        for ((docUri, name) in imageCandidates) {
            if (_stickers.value.size >= MAX_CUSTOM_STICKERS) {
                limitReached = true
                break
            }
            importSticker(appContext, docUri, displayNameHint = name).fold(
                onSuccess = { sticker ->
                    imported++
                    if (firstImported == null) firstImported = sticker
                },
                onFailure = { err ->
                    skipped++
                    lastError = err.message
                }
            )
        }

        return StickerImportBatchResult(
            importedCount = imported,
            skippedCount = skipped,
            limitReached = limitReached || _stickers.value.size >= MAX_CUSTOM_STICKERS,
            firstImported = firstImported,
            lastError = lastError
        )
    }

    /** Imports an already-staged local file (used by SAF flow and unit tests). */
    internal fun importStagedFile(
        context: Context,
        stagedFile: File,
        label: String
    ): Result<CustomSticker> {
        val appContext = context.applicationContext
        ensureLoaded(appContext)

        val decoded = decodeBoundedStickerBitmap(stagedFile)
            ?: return Result.failure(IllegalArgumentException("Couldn't decode that image"))

        return try {
            val outW = decoded.width
            val outH = decoded.height
            synchronized(lock) {
                val current = _stickers.value
                if (current.size >= MAX_CUSTOM_STICKERS) {
                    return Result.failure(
                        IllegalStateException("Custom sticker limit reached ($MAX_CUSTOM_STICKERS)")
                    )
                }
                val dir = stickersDir(appContext)
                if (!dir.exists()) dir.mkdirs()

                val now = System.currentTimeMillis()
                val existingIds = current.mapTo(HashSet()) { it.id }
                val id = generateUniqueId(now, existingIds)
                val fileName = "$id.png"
                val target = File(dir, fileName)
                val tmp = File(dir, "$fileName.tmp")

                FileOutputStream(tmp).use { out ->
                    if (!decoded.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        tmp.delete()
                        return Result.failure(IllegalStateException("Couldn't save PNG"))
                    }
                    out.flush()
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }

                val entry = CustomSticker(
                    id = id,
                    fileName = fileName,
                    label = sanitizeLabel(label),
                    width = outW,
                    height = outH,
                    importedAtMs = now
                )
                val updated = current + entry
                writeSavedList(appContext, updated)
                _stickers.value = updated
                Result.success(entry)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed saving custom sticker", e)
            Result.failure(IllegalStateException("Couldn't save sticker"))
        } finally {
            decoded.recycle()
        }
    }

    /** Deletes an imported custom sticker file, metadata, cache entry, and canvas placements. */
    fun deleteSticker(context: Context, id: String): Boolean {
        val appContext = context.applicationContext
        ensureLoaded(appContext)
        if (!WidgetCanvasLayout.isValidCustomStickerId(id)) return false

        val removed = synchronized(lock) {
            val current = _stickers.value
            val target = current.firstOrNull { it.id == id } ?: return false
            stickerFile(appContext, target)?.delete()
            val updated = current.filterNot { it.id == id }
            writeSavedList(appContext, updated)
            _stickers.value = updated
            synchronized(dieCutCache) {
                dieCutCache.remove("${target.id}:${target.importedAtMs}")
            }
            true
        }
        if (removed) {
            WidgetRepository.removeCustomStickerPlacements(appContext, id)
        }
        return removed
    }

    /**
     * Two-pass bounded decode preserving `ARGB_8888` alpha, applying EXIF orientation, and
     * capping the largest dimension to [MAX_STICKER_DIM_PX] without upscaling small pixel art.
     */
    internal fun decodeBoundedStickerBitmap(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (
            bounds.outWidth / (sampleSize * 2) >= MAX_STICKER_DIM_PX &&
            bounds.outHeight / (sampleSize * 2) >= MAX_STICKER_DIM_PX
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val sampled = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
        val oriented = applyExifOrientation(sampled, file)
        val maxDim = max(oriented.width, oriented.height)
        if (maxDim <= MAX_STICKER_DIM_PX) return oriented

        val scale = MAX_STICKER_DIM_PX.toFloat() / maxDim.toFloat()
        val dstW = (oriented.width * scale).roundToInt().coerceAtLeast(1)
        val dstH = (oriented.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(oriented, dstW, dstH, true)
        if (scaled !== oriented) oriented.recycle()
        return scaled
    }

    private fun applyExifOrientation(bitmap: Bitmap, file: File): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return try {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, false)
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        } catch (_: Exception) {
            bitmap
        }
    }

    private fun reconcileWithDirectory(
        dir: File,
        saved: List<CustomSticker>
    ): List<CustomSticker> {
        val out = mutableListOf<CustomSticker>()
        val knownFiles = HashSet<String>()
        for (entry in saved) {
            if (!WidgetCanvasLayout.isValidCustomStickerId(entry.id)) continue
            val file = File(dir, entry.fileName)
            if (file.isFile && knownFiles.add(entry.fileName)) {
                out.add(entry)
            }
        }
        // Auto-register any stray PNGs left in custom_stickers/ (e.g., interrupted write/restore)
        val files = dir.listFiles()?.sortedBy { it.name } ?: emptyList()
        for (file in files) {
            if (!file.isFile || file.name in knownFiles) continue
            if (!file.name.lowercase(Locale.US).endsWith(".png")) continue
            if (out.size >= MAX_CUSTOM_STICKERS) break
            val stem = file.nameWithoutExtension
            if (!WidgetCanvasLayout.isValidCustomStickerId(stem)) continue
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue
            knownFiles.add(file.name)
            out.add(
                CustomSticker(
                    id = stem,
                    fileName = file.name,
                    label = sanitizeLabel(stem),
                    width = bounds.outWidth,
                    height = bounds.outHeight,
                    importedAtMs = file.lastModified()
                )
            )
        }
        return out
    }

    internal fun sanitizeLabel(raw: String?): String {
        val stem = raw.orEmpty()
            .substringAfterLast('/')
            .substringBeforeLast('.')
            .replace('_', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (stem.isBlank()) "Custom Sticker" else stem.take(24)
    }

    private fun generateUniqueId(nowMs: Long, existingIds: Set<String>): String {
        var suffix = 0
        while (true) {
            val candidate = if (suffix == 0) "cs_$nowMs" else "cs_${nowMs}_$suffix"
            if (candidate !in existingIds) return candidate
            suffix++
        }
    }

    private fun isSupportedImage(mime: String?, displayName: String?): Boolean {
        if (!mime.isNullOrBlank() && mime.startsWith("image/", ignoreCase = true)) return true
        val ext = displayName.orEmpty().substringAfterLast('.', "").lowercase(Locale.US)
        return ext in IMAGE_EXTENSIONS
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        } catch (_: Exception) {
            null
        } ?: uri.lastPathSegment
    }

    private fun copyAtMost(input: InputStream, output: FileOutputStream, maxBytes: Long): Boolean {
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read < 0) return true
            total += read
            if (total > maxBytes) return false
            output.write(buf, 0, read)
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun readSavedList(context: Context): List<CustomSticker> {
        val raw = prefs(context).getString(KEY_STICKERS_JSON, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<CustomSticker>>(raw) }
            .getOrElse { emptyList() }
    }

    private fun writeSavedList(context: Context, list: List<CustomSticker>) {
        prefs(context).edit()
            .putString(KEY_STICKERS_JSON, json.encodeToString(list))
            .apply()
    }
}
