/**
 * Third-party and custom icon pack resolver for Mochibun.
 * Parses icon pack themes (appfilter.xml, drawable.xml), caches resolved bitmaps
 * in a bounded LRU cache for the MT6761's ~1.8 GB RAM envelope, and handles asynchronous queries.
 */
package one.crinklecod.mochibun.data.repository

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.XmlResourceParser
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Log
import androidx.collection.LruCache
import android.util.Xml
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import one.crinklecod.mochibun.data.model.LauncherApp
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.core.util.compactIfOpaque
import one.crinklecod.mochibun.core.util.drawableToBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

data class IconPackInfo(
    val packageName: String,
    val label: String,
    val icon: Drawable,
    val isDefault: Boolean = false
)

data class ParsedIconPack(
    val packageName: String,
    val iconPackContext: Context,
    val componentMap: Map<String, String>,
    val packageMap: Map<String, String>,
    val allIconNames: List<String>
)

object IconPackManager {
    private const val TAG = "IconPackManager"
    private const val PREF_SELECTED_ICON_PACK = "selected_icon_pack"
    private const val KAWAII_ICON_PACK = "kawaii.icon.pack"

    private val ICON_PACK_INTENT_ACTIONS = listOf(
        "org.adw.launcher.THEMES",
        "com.novalauncher.THEME",
        "com.gau.go.launcherex.theme",
        "com.teslacoilsw.launcher.THEME",
        "com.fede.launcher.THEME_ICONPACK"
    )

    private val lock = Any()

    @Volatile
    private var activeParsedPack: ParsedIconPack? = null

    @Volatile
    private var lastLoadedPackageName: String? = null

    // kawaii.icon.pack lookups (install check + package Context) are Binder calls into
    // PackageManager; the picker hit them once per icon. Cached until a package change or
    // memory release clears them.
    @Volatile
    private var kawaiiInstalled: Boolean? = null

    // A package Context made from the application context, not an Activity: nothing to leak
    @android.annotation.SuppressLint("StaticFieldLeak")
    @Volatile
    private var kawaiiContext: Context? = null

    /** Target decoded icon dimension (px). 72 px exceeds the largest on-screen slot (~66 px at 240 DPI). */
    const val APP_ICON_SIZE_PX = 72

    // Byte-weighted caches. The Chinoe AT-M120 operates in a strict ~1.8 GB total RAM envelope;
    // weighing entries by pixel bytes (rather than counting them) keeps the bound honest when icon
    // sizes differ. At 72 px (~20 KB ARGB_8888, ~10 KB RGB_565), 4 MB comfortably covers ~200+ icons
    // while bounding drawer memory tightly.
    private const val APP_ICON_CACHE_BYTES = 4 * 1024 * 1024
    private const val PICKER_ICON_CACHE_BYTES = 2 * 1024 * 1024

    private val _iconCacheVersion = MutableStateFlow(0)
    val iconCacheVersion: StateFlow<Int> = _iconCacheVersion.asStateFlow()

    // Icon picker / icon search thumbnails
    private val imageBitmapCache = object : LruCache<String, ImageBitmap>(PICKER_ICON_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            value.asAndroidBitmap().allocationByteCount
    }
    private val drawableResIdCache = ConcurrentHashMap<String, Int>()
    private val activeAppCacheKeys = ConcurrentHashMap<String, String>()
    private val appIconCache = object : LruCache<String, ImageBitmap>(APP_ICON_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            value.asAndroidBitmap().allocationByteCount

        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: ImageBitmap,
            newValue: ImageBitmap?
        ) {
            if (evicted) activeAppCacheKeys.remove(key.substringBefore('#'), key)
        }
    }

    fun getSelectedIconPack(context: Context): String {
        val prefs = PreferencesManager.getPrefs(context)
        if (prefs.contains(PREF_SELECTED_ICON_PACK)) {
            return prefs.getString(PREF_SELECTED_ICON_PACK, "") ?: ""
        }

        // Backwards compatibility for existing Mochibun installations:
        // If kawaii.icon.pack is installed, default to it; otherwise use system default
        return if (isKawaiiPackInstalled(context)) {
            KAWAII_ICON_PACK
        } else {
            ""
        }
    }

    fun setSelectedIconPack(context: Context, packageName: String) {
        val prefs = PreferencesManager.getPrefs(context)
        prefs.edit().putString(PREF_SELECTED_ICON_PACK, packageName).apply()
        clearCache()
    }

    fun clearCache() {
        synchronized(lock) {
            activeParsedPack = null
            lastLoadedPackageName = null
            kawaiiInstalled = null
            kawaiiContext = null
            synchronized(imageBitmapCache) {
                imageBitmapCache.evictAll()
            }
            drawableResIdCache.clear()
            activeAppCacheKeys.clear()
            synchronized(appIconCache) {
                appIconCache.evictAll()
            }
        }
        _iconCacheVersion.update { it + 1 }
    }

    fun invalidateAppIcon(packageName: String) {
        val prefix = "$packageName/"
        val it = activeAppCacheKeys.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.key.startsWith(prefix)) {
                synchronized(appIconCache) {
                    appIconCache.remove(entry.value)
                }
                it.remove()
            }
        }
        _iconCacheVersion.update { it + 1 }
    }

    /**
     * Releases the parsed icon pack XML tables and package Context after icon resolution finishes
     * or when the UI is hidden. Reloads lazily when the icon picker or an uncached drawer cell needs it.
     */
    fun releaseParsedPack() {
        synchronized(lock) {
            activeParsedPack = null
            lastLoadedPackageName = null
            drawableResIdCache.clear()
            kawaiiContext = null
        }
    }

    /** Drops the icon picker's thumbnails and parsed XML pack; both reload lazily on demand. */
    fun trimPickerCache() {
        synchronized(imageBitmapCache) {
            imageBitmapCache.evictAll()
        }
        releaseParsedPack()
    }

    /**
     * Memory-critical release: keeps only the icon bitmaps for [componentKeys] (the home
     * favorites) and drops drawer icons, picker thumbnails, and the parsed icon pack.
     */
    fun retainOnly(componentKeys: Set<String>) {
        synchronized(lock) {
            val it = activeAppCacheKeys.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (entry.key !in componentKeys) {
                    synchronized(appIconCache) {
                        appIconCache.remove(entry.value)
                    }
                    it.remove()
                }
            }
            synchronized(imageBitmapCache) {
                imageBitmapCache.evictAll()
            }
            drawableResIdCache.clear()
            activeParsedPack = null
            lastLoadedPackageName = null
            kawaiiContext = null
        }
    }

    private fun isKawaiiPackInstalled(context: Context): Boolean =
        kawaiiInstalled ?: isPackageInstalled(context, KAWAII_ICON_PACK).also { kawaiiInstalled = it }

    /** Package Context for the kawaii fallback pack, or null when it isn't installed. */
    private fun kawaiiPackContext(context: Context): Context? {
        kawaiiContext?.let { return it }
        if (!isKawaiiPackInstalled(context)) return null
        return try {
            context.applicationContext
                .createPackageContext(KAWAII_ICON_PACK, Context.CONTEXT_IGNORE_SECURITY)
                .also { kawaiiContext = it }
        } catch (_: PackageManager.NameNotFoundException) {
            kawaiiInstalled = false
            null
        }
    }

    private fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    // Offloaded to Dispatchers.IO: Querying package manager activities and reading intent filters
    // takes 40-100ms on the MT6761 SoC; doing this on the main thread would cause dropped frames.
    suspend fun queryInstalledIconPacks(context: Context): List<IconPackInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val packs = LinkedHashMap<String, IconPackInfo>()

        // Default system icon entry
        val defaultAppIcon = context.applicationInfo.loadIcon(pm)
        packs[""] = IconPackInfo(
            packageName = "",
            label = "System Default",
            icon = defaultAppIcon,
            isDefault = true
        )

        for (action in ICON_PACK_INTENT_ACTIONS) {
            val intent = Intent(action)
            val resolveInfos = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(intent, 0)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "Failed querying icon pack intent: $action", e)
                emptyList()
            }

            for (ri in resolveInfos) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (!packs.containsKey(pkg)) {
                    try {
                        val label = ri.loadLabel(pm).toString()
                        val icon = ri.loadIcon(pm)
                        packs[pkg] = IconPackInfo(
                            packageName = pkg,
                            label = label,
                            icon = icon,
                            isDefault = false
                        )
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        Log.w(TAG, "Failed loading icon pack info for $pkg", e)
                    }
                }
            }
        }

        // Also check explicitly for kawaii.icon.pack in case its manifest only had custom filters
        if (!packs.containsKey(KAWAII_ICON_PACK) && isPackageInstalled(context, KAWAII_ICON_PACK)) {
            try {
                val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(KAWAII_ICON_PACK, PackageManager.ApplicationInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(KAWAII_ICON_PACK, 0)
                }
                val label = pm.getApplicationLabel(appInfo).toString()
                val icon = pm.getApplicationIcon(appInfo)
                packs[KAWAII_ICON_PACK] = IconPackInfo(
                    packageName = KAWAII_ICON_PACK,
                    label = label,
                    icon = icon,
                    isDefault = false
                )
            } catch (_: Exception) {}
        }

        packs.values.toList()
    }

    suspend fun getActiveParsedPack(context: Context): ParsedIconPack? = withContext(Dispatchers.IO) {
        val selectedPkg = getSelectedIconPack(context)
        if (selectedPkg.isEmpty()) return@withContext null

        if (activeParsedPack != null && lastLoadedPackageName == selectedPkg) {
            return@withContext activeParsedPack
        }

        synchronized(lock) {
            if (activeParsedPack != null && lastLoadedPackageName == selectedPkg) {
                return@synchronized activeParsedPack
            }
            val parsed = loadAndParseIconPack(context, selectedPkg)
            activeParsedPack = parsed
            lastLoadedPackageName = selectedPkg
            return@synchronized parsed
        }
    }

    fun getActiveParsedPackSync(context: Context): ParsedIconPack? {
        val selectedPkg = getSelectedIconPack(context)
        if (selectedPkg.isEmpty()) return null

        if (activeParsedPack != null && lastLoadedPackageName == selectedPkg) {
            return activeParsedPack
        }

        synchronized(lock) {
            if (activeParsedPack != null && lastLoadedPackageName == selectedPkg) {
                return activeParsedPack
            }
            val parsed = loadAndParseIconPack(context, selectedPkg)
            activeParsedPack = parsed
            lastLoadedPackageName = selectedPkg
            return parsed
        }
    }

    // XML parsing for appfilter.xml and drawable.xml can involve thousands of tag nodes.
    // Executed strictly off the main thread to prevent ANR dialogs during icon pack switching.
    private fun loadAndParseIconPack(context: Context, iconPackPackage: String): ParsedIconPack? {
        val appContext = context.applicationContext ?: context
        val iconPackContext = try {
            appContext.createPackageContext(iconPackPackage, Context.CONTEXT_IGNORE_SECURITY)
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "Icon pack package not found: $iconPackPackage")
            return null
        }

        val componentMap = HashMap<String, String>(512)
        val packageMap = HashMap<String, String>(256)
        val iconNames = LinkedHashSet<String>(512)

        // 1. Try parsing appfilter.xml from res/xml or assets
        parseAppFilter(iconPackPackage, iconPackContext, componentMap, packageMap, iconNames)

        // 2. Try parsing drawable.xml from res/xml or assets to discover all icons for picker
        parseDrawableXml(iconPackPackage, iconPackContext, iconNames)

        val sortedIconNames = iconNames.filter { it.isNotEmpty() }.sorted()

        return ParsedIconPack(
            packageName = iconPackPackage,
            iconPackContext = iconPackContext,
            componentMap = componentMap,
            packageMap = packageMap,
            allIconNames = sortedIconNames
        )
    }

    private fun parseAppFilter(
        iconPackPackage: String,
        iconPackContext: Context,
        componentMap: MutableMap<String, String>,
        packageMap: MutableMap<String, String>,
        iconNames: MutableSet<String>
    ) {
        var parser: XmlPullParser? = null
        var inputStream: InputStream? = null

        val appFilterId = iconPackContext.resources.getIdentifier(
            "appfilter",
            "xml",
            iconPackPackage
        )

        try {
            if (appFilterId != 0) {
                parser = iconPackContext.resources.getXml(appFilterId)
            } else {
                try {
                    inputStream = iconPackContext.assets.open("appfilter.xml")
                    val pullParser = Xml.newPullParser()
                    pullParser.setInput(inputStream, "UTF-8")
                    parser = pullParser
                } catch (_: java.io.IOException) { }
            }

            if (parser == null) return

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG && parser.name == "item") {
                    val component = parser.getAttributeValue(null, "component")
                    val drawable = parser.getAttributeValue(null, "drawable")

                    if (!component.isNullOrEmpty() && !drawable.isNullOrEmpty()) {
                        componentMap[component] = drawable
                        iconNames.add(drawable)

                        // Normalize "ComponentInfo{pkg/cls}" into "pkg/cls"
                        val clean = component
                            .removePrefix("ComponentInfo{")
                            .removeSuffix("}")
                        if (clean.isNotEmpty()) {
                            componentMap[clean] = drawable

                            val slashIdx = clean.indexOf('/')
                            if (slashIdx > 0) {
                                val pkg = clean.substring(0, slashIdx)
                                if (!packageMap.containsKey(pkg)) {
                                    packageMap[pkg] = drawable
                                }
                            }
                        }
                    }
                }
                eventType = parser.next()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing appfilter.xml from $iconPackPackage: ${e.message}")
        } finally {
            try {
                (parser as? XmlResourceParser)?.close()
            } catch (_: Exception) {}
            try {
                inputStream?.close()
            } catch (_: java.io.IOException) {}
        }
    }

    private fun parseDrawableXml(
        iconPackPackage: String,
        iconPackContext: Context,
        iconNames: MutableSet<String>
    ) {
        var parser: XmlPullParser? = null
        var inputStream: InputStream? = null

        val drawableId = iconPackContext.resources.getIdentifier(
            "drawable",
            "xml",
            iconPackPackage
        )

        try {
            if (drawableId != 0) {
                parser = iconPackContext.resources.getXml(drawableId)
            } else {
                try {
                    inputStream = iconPackContext.assets.open("drawable.xml")
                    val pullParser = Xml.newPullParser()
                    pullParser.setInput(inputStream, "UTF-8")
                    parser = pullParser
                } catch (_: java.io.IOException) {}
            }

            if (parser == null) return

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG && parser.name == "item") {
                    val drawable = parser.getAttributeValue(null, "drawable")
                    if (!drawable.isNullOrEmpty()) {
                        iconNames.add(drawable)
                    }
                }
                eventType = parser.next()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing drawable.xml from $iconPackPackage: ${e.message}")
        } finally {
            try {
                (parser as? XmlResourceParser)?.close()
            } catch (_: Exception) {}
            try {
                inputStream?.close()
            } catch (_: java.io.IOException) {}
        }
    }

    private fun getDrawableResId(iconPackContext: Context, packageName: String, drawableName: String): Int {
        if (drawableName.isEmpty()) return 0
        val key = "$packageName:$drawableName"
        drawableResIdCache[key]?.let { return it }

        val resId = iconPackContext.resources.getIdentifier(
            drawableName,
            "drawable",
            packageName
        )
        drawableResIdCache[key] = resId
        return resId
    }

    fun getAppIconDrawable(
        context: Context,
        resolveInfo: ResolveInfo,
        customIconName: String? = null
    ): Drawable {
        val pm = context.packageManager
        val pkgName = resolveInfo.activityInfo.packageName
        val activityName = resolveInfo.activityInfo.name
        val parsedPack = getActiveParsedPackSync(context)

        // 1. If user set a custom icon override for this app:
        if (!customIconName.isNullOrEmpty()) {
            val customDrawable = loadIconByName(context, customIconName, parsedPack)
            if (customDrawable != null) return customDrawable
        }

        // 2. If an active icon pack is enabled, resolve using the pack's mapping
        if (parsedPack != null) {
            val drawableName = parsedPack.componentMap["ComponentInfo{$pkgName/$activityName}"]
                ?: parsedPack.componentMap["$pkgName/$activityName"]
                ?: parsedPack.packageMap[pkgName]

            if (!drawableName.isNullOrEmpty()) {
                val resId = getDrawableResId(parsedPack.iconPackContext, parsedPack.packageName, drawableName)
                if (resId != 0) {
                    try {
                        val d = parsedPack.iconPackContext.resources.getDrawable(resId, null)
                        if (d != null) return d
                    } catch (_: Exception) {}
                }
            }
        }

        // 3. Fallback to system default application icon
        return try {
            resolveInfo.loadIcon(pm)
        } catch (_: Exception) {
            context.applicationInfo.loadIcon(pm)
        }
    }

    private fun readInstallTime(pm: PackageManager, pkgName: String): Long = try {
        pm.getPackageInfo(pkgName, 0).firstInstallTime
    } catch (_: Exception) {
        0L
    }

    /**
     * Lightweight app metadata loader for the drawer: resolves label (and optional installTime)
     * without decoding or GPU-uploading the app icon. Drawer cells decode icons lazily via
     * [peekCachedAppIcon] and [loadAppIcon].
     */
    fun loadLauncherAppMetadata(
        context: Context,
        resolveInfo: ResolveInfo,
        includeInstallTime: Boolean = false
    ): LauncherApp {
        val pm = context.packageManager
        val pkgName = resolveInfo.activityInfo.packageName
        val installTime = if (includeInstallTime) readInstallTime(pm, pkgName) else 0L
        return LauncherApp(
            resolveInfo = resolveInfo,
            name = resolveInfo.loadLabel(pm).toString(),
            iconBitmap = null,
            installTime = installTime
        )
    }

    /**
     * Memory-cache-only lookup for an app's icon: never decodes or hits SharedPreferences, so it
     * is safe on the UI thread (lets favorites and recycled drawer rows render on frame 1).
     */
    fun peekCachedAppIcon(app: LauncherApp): ImageBitmap? {
        app.imageBitmap?.let { return it }
        val activeKey = activeAppCacheKeys[app.componentKey] ?: return null
        synchronized(appIconCache) {
            return appIconCache.get(activeKey)
        }
    }

    /**
     * Decodes (or returns cached) icon bitmap for [app] at [APP_ICON_SIZE_PX]. Call off the main
     * thread (`Dispatchers.IO`). [prepareToDraw] should only be enabled for visible home favorites.
     */
    fun loadAppIcon(
        context: Context,
        app: LauncherApp,
        prepareToDraw: Boolean = false
    ): ImageBitmap? {
        app.imageBitmap?.let { return it }
        val resolveInfo = app.resolveInfo ?: return null
        val prefs = PreferencesManager.getPrefs(context)
        return getOrDecodeAppIcon(
            context = context,
            preferences = prefs,
            resolveInfo = resolveInfo,
            prepareToDraw = prepareToDraw
        )
    }

    private fun getOrDecodeAppIcon(
        context: Context,
        preferences: SharedPreferences,
        resolveInfo: ResolveInfo,
        prepareToDraw: Boolean
    ): ImageBitmap {
        val pkgName = resolveInfo.activityInfo.packageName
        val activityName = resolveInfo.activityInfo.name
        val componentKey = "$pkgName/$activityName"
        val customIconName = preferences.getString("custom_icon_$pkgName", null)
        val selectedPack = getSelectedIconPack(context)
        val cacheKey = "$componentKey#${customIconName.orEmpty()}#$selectedPack"

        synchronized(appIconCache) {
            appIconCache.get(cacheKey)?.let { cached ->
                activeAppCacheKeys[componentKey] = cacheKey
                return cached
            }
        }

        // Remove any stale entry for the same component with an older custom icon or pack in O(1)
        val previousKey = activeAppCacheKeys.put(componentKey, cacheKey)
        if (previousKey != null && previousKey != cacheKey) {
            synchronized(appIconCache) {
                appIconCache.remove(previousKey)
            }
        }

        val drawable = getAppIconDrawable(context, resolveInfo, customIconName)
        val imageBitmap = drawableToBitmap(
            drawable = drawable,
            targetSizePx = APP_ICON_SIZE_PX,
            prepareToDraw = prepareToDraw
        ).compactIfOpaque().asImageBitmap()
        synchronized(appIconCache) {
            appIconCache.put(cacheKey, imageBitmap)
        }
        return imageBitmap
    }

    fun getOrLoadLauncherApp(
        context: Context,
        preferences: SharedPreferences,
        resolveInfo: ResolveInfo,
        includeInstallTime: Boolean = false,
        prepareToDraw: Boolean = false
    ): LauncherApp {
        getOrDecodeAppIcon(
            context = context,
            preferences = preferences,
            resolveInfo = resolveInfo,
            prepareToDraw = prepareToDraw
        )
        return loadLauncherAppMetadata(
            context = context,
            resolveInfo = resolveInfo,
            includeInstallTime = includeInstallTime
        )
    }

    /**
     * Backfills [LauncherApp.installTime] when switching to
     * [one.crinklecod.mochibun.data.model.AppDrawerSortMode.NEWEST] after
     * an initial load that skipped per-app `getPackageInfo` Binder calls.
     */
    fun populateInstallTimes(
        context: Context,
        @Suppress("UNUSED_PARAMETER") preferences: SharedPreferences,
        apps: List<LauncherApp>
    ): List<LauncherApp> {
        val pm = context.packageManager
        return apps.map { app ->
            if (app.installTime > 0L || app.isJ2meGame) {
                app
            } else {
                val installTime = readInstallTime(pm, app.packageName)
                if (installTime <= 0L) app else app.copy(installTime = installTime)
            }
        }
    }

    private fun loadIconByName(
        context: Context,
        drawableName: String,
        parsedPack: ParsedIconPack?
    ): Drawable? {
        if (drawableName.isEmpty()) return null

        // Try currently active pack
        if (parsedPack != null) {
            val resId = getDrawableResId(parsedPack.iconPackContext, parsedPack.packageName, drawableName)
            if (resId != 0) {
                try {
                    val d = parsedPack.iconPackContext.resources.getDrawable(resId, null)
                    if (d != null) return d
                } catch (_: Exception) {}
            }
        }

        // Backwards compatibility fallback: check kawaii.icon.pack if active pack didn't have it
        if (parsedPack?.packageName != KAWAII_ICON_PACK) {
            val kawaiiContext = kawaiiPackContext(context) ?: return null
            try {
                val resId = getDrawableResId(kawaiiContext, KAWAII_ICON_PACK, drawableName)
                if (resId != 0) {
                    val d = kawaiiContext.resources.getDrawable(resId, null)
                    if (d != null) return d
                }
            } catch (_: Exception) {}
        }

        return null
    }

    /**
     * Memory-cache-only lookup for [getCachedImageBitmap]: never decodes, so it is safe on the UI
     * thread (lets a recycled picker cell show a cached icon on its first frame).
     */
    fun peekCachedImageBitmap(
        context: Context,
        drawableName: String?,
        targetSizePx: Int = APP_ICON_SIZE_PX
    ): ImageBitmap? {
        if (drawableName.isNullOrEmpty()) return null
        val cacheKey = "${getSelectedIconPack(context)}#$drawableName@$targetSizePx"
        synchronized(imageBitmapCache) {
            return imageBitmapCache.get(cacheKey)
        }
    }

    fun getCachedImageBitmap(
        context: Context,
        drawableName: String?,
        targetSizePx: Int = APP_ICON_SIZE_PX
    ): ImageBitmap? {
        if (drawableName.isNullOrEmpty()) return null
        val selectedPack = getSelectedIconPack(context)
        val cacheKey = "$selectedPack#$drawableName@$targetSizePx"

        synchronized(imageBitmapCache) {
            imageBitmapCache.get(cacheKey)?.let { return it }
        }

        val parsedPack = getActiveParsedPackSync(context)
        val drawable = loadIconByName(context, drawableName, parsedPack) ?: return null

        return try {
            val imageBitmap = drawableToBitmap(drawable, targetSizePx).compactIfOpaque().asImageBitmap()
            synchronized(imageBitmapCache) {
                imageBitmapCache.put(cacheKey, imageBitmap)
            }
            imageBitmap
        } catch (_: Exception) {
            null
        }
    }

    suspend fun loadAllIconNames(context: Context): List<String> = withContext(Dispatchers.IO) {
        val parsed = getActiveParsedPack(context)
        if (parsed != null && parsed.allIconNames.isNotEmpty()) {
            return@withContext parsed.allIconNames
        }

        // Fallback to kawaii.icon.pack if installed
        if (isKawaiiPackInstalled(context)) {
            val kawaiiParsed = loadAndParseIconPack(context, KAWAII_ICON_PACK)
            if (kawaiiParsed != null && kawaiiParsed.allIconNames.isNotEmpty()) {
                return@withContext kawaiiParsed.allIconNames
            }
        }

        emptyList()
    }
}
