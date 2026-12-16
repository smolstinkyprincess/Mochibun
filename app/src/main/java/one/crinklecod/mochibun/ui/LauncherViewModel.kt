package one.crinklecod.mochibun.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import one.crinklecod.mochibun.core.util.loadWallpaperBitmap
import one.crinklecod.mochibun.data.model.FavoriteFolder
import one.crinklecod.mochibun.data.model.FavoriteSlotItem
import one.crinklecod.mochibun.data.model.LauncherApp
import one.crinklecod.mochibun.data.model.AppDrawerSortMode
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import one.crinklecod.mochibun.data.repository.IconPackManager
import one.crinklecod.mochibun.data.repository.J2meGameRepository
import one.crinklecod.mochibun.ui.components.MascotEventCoordinator
import one.crinklecod.mochibun.ui.screens.firstLetterOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private const val TAG = "LauncherViewModel"
private const val PREF_PREFIX_APP_LAUNCH_COUNT = "app_launch_count_"

/**
 * ViewModel managing launcher state, data loading, preferences synchronization,
 * and mutations for apps, folders, favorites, and wallpapers.
 */
class LauncherViewModel(application: Application) : AndroidViewModel(application) {

    private val context: Context get() = getApplication()
    private val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
    }

    // ── Saved Navigation Position & Event Watermarks ──────────────────────────
    // Survive stopped ComposeView disposal under critical background memory pressure so
    // returning Home restores the exact page / focus spot without replaying stale intents.
    var savedPagerPage: Int = 1
    var savedSelectedFavoriteIndex: Int = 0
    var savedFavoriteIndexOnHome: Int = 0
    var savedHomeFocusArea: Int = 0

    var handledAppListRefreshCount: Int = -1
    var handledSettingsRequestCount: Int = 0
    var handledQuickMemoRequestCount: Int = 0
    var handledHomePressCount: Int = 0
    var handledLidClosedCount: Int = 0
    var handledScreenOffResetCount: Int = 0
    var handledUnlockCount: Int = 0
    var handledLidOpenCount: Int = 0
    var handledCloseSeq: Int = 0
    var initialCloseSeqCaptured: Int? = null
    var handledWakeSeq: Int? = null
    var handledOpenActionSeq: Int = 0
    val mascotEventCoordinator = MascotEventCoordinator()

    // ── Installed & Visible Apps ──────────────────────────────────────────────
    var apps by mutableStateOf<List<LauncherApp>>(emptyList())
        private set

    var earlyFavoriteApps by mutableStateOf<List<LauncherApp>>(emptyList())
        private set

    var hiddenPackages by mutableStateOf<Set<String>>(emptySet())
        private set

    var appDrawerSortMode by mutableStateOf(PreferencesManager.getAppDrawerSortMode())
        private set

    private var launchCounts by mutableStateOf<Map<String, Int>>(emptyMap())

    val visibleApps by derivedStateOf {
        val currentApps = apps
        val hidden = hiddenPackages
        val filtered = if (hidden.isEmpty()) {
            currentApps
        } else {
            currentApps.filter { it.packageName !in hidden }
        }
        when (appDrawerSortMode) {
            // apps is already sorted by lowercaseName in loadApps() and preserved by populateInstallTimes()
            AppDrawerSortMode.ALPHABETICAL -> filtered
            AppDrawerSortMode.NEWEST -> filtered.sortedWith(
                compareByDescending<LauncherApp> { it.installTime }.thenBy { it.lowercaseName }
            )
            AppDrawerSortMode.MOST_USED -> {
                val counts = launchCounts
                filtered.sortedWith(
                    compareByDescending<LauncherApp> { counts[it.packageName] ?: 0 }.thenBy { it.lowercaseName }
                )
            }
        }
    }

    val hiddenApps by derivedStateOf {
        if (hiddenPackages.isEmpty()) {
            emptyList()
        } else {
            apps.filter { it.packageName in hiddenPackages }
                .distinctBy { it.packageName }
        }
    }

    val appsByPackage by derivedStateOf {
        buildMap(apps.size) {
            for (app in apps) {
                putIfAbsent(app.packageName, app)
            }
        }
    }

    val letterStarts by derivedStateOf {
        val map = linkedMapOf<Char, Int>()
        visibleApps.forEachIndexed { index, app ->
            map.getOrPut(firstLetterOf(app.name)) { index }
        }
        map
    }

    // ── Favorites & Folders ───────────────────────────────────────────────────
    var favoriteItemKeys by mutableStateOf<List<String>>(emptyList())
        private set

    var favoritePackages by mutableStateOf<List<String>>(emptyList())
        private set

    var favoriteFolders by mutableStateOf<List<FavoriteFolder>>(emptyList())
        private set

    val favoriteApps by derivedStateOf {
        if (apps.isEmpty()) {
            earlyFavoriteApps.filter { it.packageName !in hiddenPackages }
        } else {
            val earlyByPkg = earlyFavoriteApps.associateBy { it.packageName }
            favoritePackages
                .filter { it !in hiddenPackages }
                .mapNotNull { pkgName ->
                    appsByPackage[pkgName] ?: earlyByPkg[pkgName]
                }
        }
    }

    val favoriteItems by derivedStateOf {
        val appsMap = favoriteApps.associateBy { it.packageName }
        val foldersMap = favoriteFolders.associateBy { it.id }

        val items = mutableListOf<FavoriteSlotItem>()
        val seen = mutableSetOf<String>()

        for (key in favoriteItemKeys) {
            if (key.startsWith("folder:")) {
                val folderId = key.removePrefix("folder:")
                val folder = foldersMap[folderId]
                if (folder != null && seen.add(key)) {
                    items.add(FavoriteSlotItem.Folder(folder))
                }
            } else {
                val pkg = key.removePrefix("app:")
                val app = appsMap[pkg]
                if (app != null && pkg !in hiddenPackages && seen.add("app:$pkg")) {
                    items.add(FavoriteSlotItem.App(app))
                }
            }
        }

        // Safety fallback: ensure any folder not in keys is still accessible
        for (folder in favoriteFolders) {
            val fKey = "folder:${folder.id}"
            if (seen.add(fKey)) {
                items.add(FavoriteSlotItem.Folder(folder))
            }
        }

        // Safety fallback: ensure any favorite apps not in keys are still accessible
        for (app in favoriteApps) {
            val aKey = "app:${app.packageName}"
            if (app.packageName !in hiddenPackages && seen.add(aKey)) {
                items.add(FavoriteSlotItem.App(app))
            }
        }

        items
    }

    // ── Wallpaper State ───────────────────────────────────────────────────────
    var wallpaperUri by mutableStateOf<Uri?>(null)
        private set

    var wallpaperBitmap by mutableStateOf<Bitmap?>(null)
        private set

    // ── Icon Pack & Refresh Keys ──────────────────────────────────────────────
    var iconRefreshKey by mutableIntStateOf(0)
        private set

    var folderIconRefreshKey by mutableIntStateOf(0)
        private set

    var kawaiiIconNames by mutableStateOf<List<String>>(emptyList())
        private set

    var lastLaunchedPackage: String? by mutableStateOf(PreferencesManager.getLastLaunchedPackage(context))
        private set

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == PreferencesManager.KEY_LAST_LAUNCHED_PACKAGE) {
            lastLaunchedPackage = PreferencesManager.getLastLaunchedPackage(context)
        }
    }

    init {
        // Initialize preferences and cached states
        PreferencesManager.getPrefs(context).registerOnSharedPreferenceChangeListener(prefsListener)
        hiddenPackages = PreferencesManager.getHiddenPackages(context)
        favoriteFolders = PreferencesManager.loadFavoriteFolders(context)
        val loadedKeys = PreferencesManager.getFavoriteItemKeys(context)
        favoriteItemKeys = loadedKeys
        favoritePackages = loadedKeys.filterNot { it.startsWith("folder:") }.map { it.removePrefix("app:") }

        PreferencesManager.getWallpaperUri(context)?.let {
            val parsedUri = Uri.parse(it)
            wallpaperUri = parsedUri
            loadWallpaper(parsedUri)
        }

        viewModelScope.launch {
            PreferencesManager.j2meFolderUri.drop(1).collect {
                loadApps()
            }
        }
        viewModelScope.launch {
            PreferencesManager.lastLaunchedPackage.drop(1).collect { pkg ->
                lastLaunchedPackage = pkg
            }
        }
    }

    override fun onCleared() {
        PreferencesManager.getPrefs(context).unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onCleared()
    }

    private var installTimesLoaded = false

    // ── App Discovery & Two-Phase Loading ─────────────────────────────────────
    fun cycleAppDrawerSortMode(): AppDrawerSortMode {
        val nextMode = appDrawerSortMode.next()
        appDrawerSortMode = nextMode
        PreferencesManager.setAppDrawerSortMode(context, nextMode)
        if (nextMode == AppDrawerSortMode.NEWEST && !installTimesLoaded && apps.isNotEmpty()) {
            val snapshot = apps
            viewModelScope.launch {
                val prefs = PreferencesManager.getPrefs(context)
                val updated = withContext(Dispatchers.IO) {
                    IconPackManager.populateInstallTimes(context, prefs, snapshot)
                }
                if (apps === snapshot) {
                    apps = updated
                } else if (apps.isNotEmpty()) {
                    apps = withContext(Dispatchers.IO) {
                        IconPackManager.populateInstallTimes(context, prefs, apps)
                    }
                }
                installTimesLoaded = true
            }
        }
        return nextMode
    }

    fun refreshLastLaunchedPackage(): String? {
        val fresh = PreferencesManager.getLastLaunchedPackage(context)
        if (lastLaunchedPackage != fresh) {
            lastLaunchedPackage = fresh
        }
        return fresh
    }

    fun recordAppLaunch(packageName: String) {
        if (packageName.isNotBlank() &&
            packageName != context.packageName &&
            !packageName.startsWith("j2me://")
        ) {
            lastLaunchedPackage = packageName
            PreferencesManager.setLastLaunchedPackage(context, packageName)
        }
        val currentCount = launchCounts[packageName] ?: 0
        val newMap = launchCounts.toMutableMap()
        newMap[packageName] = currentCount + 1
        launchCounts = newMap
        val prefs = PreferencesManager.getPrefs(context)
        prefs.edit().putInt("$PREF_PREFIX_APP_LAUNCH_COUNT$packageName", currentCount + 1).apply()
    }

    private fun loadLaunchCounts(): Map<String, Int> {
        val prefs = PreferencesManager.getPrefs(context)
        val map = mutableMapOf<String, Int>()
        for ((key, value) in prefs.all) {
            if (key.startsWith(PREF_PREFIX_APP_LAUNCH_COUNT) && value is Int) {
                val pkg = key.removePrefix(PREF_PREFIX_APP_LAUNCH_COUNT)
                // Skip the empty-package key left behind by the old prefix-only write.
                if (pkg.isNotEmpty()) map[pkg] = value
            }
        }
        return map
    }

    fun loadApps() {
        val sortMode = PreferencesManager.getAppDrawerSortMode(context)
        appDrawerSortMode = sortMode
        val needInstallTime = sortMode == AppDrawerSortMode.NEWEST
        viewModelScope.launch {
            val prefs = PreferencesManager.getPrefs(context)
            val favSet = favoritePackages.filter { it !in hiddenPackages }.toSet()

            // Fast favorites loader: pre-warms only home favorite icons (with prepareToDraw) for
            // instant first-frame Home render without decoding or uploading the rest of the drawer.
            if (apps.isEmpty() && favSet.isNotEmpty()) {
                val fastFavs = withContext(Dispatchers.IO) {
                    IconPackManager.getActiveParsedPack(context)
                    favoritePackages
                        .filter { it !in hiddenPackages }
                        .mapNotNull { pkgName ->
                            val launchIntent = context.packageManager.getLaunchIntentForPackage(pkgName)
                                ?: return@mapNotNull null
                            val resolveInfo = context.packageManager.resolveActivity(launchIntent, 0)
                                ?: return@mapNotNull null

                            IconPackManager.getOrLoadLauncherApp(
                                context = context,
                                preferences = prefs,
                                resolveInfo = resolveInfo,
                                includeInstallTime = false,
                                prepareToDraw = true
                            )
                        }
                }
                earlyFavoriteApps = fastFavs
            }

            // Full app drawer metadata query + optional SAF J2ME games (+ launch counts for MOST_USED).
            // Non-favorite drawer icons decode lazily on Dispatchers.IO as list cells appear.
            val j2meFolderUri = PreferencesManager.getJ2meFolderUri(context)
            val (loadedCounts, loadedApps) = withContext(Dispatchers.IO) {
                val counts = loadLaunchCounts()
                val androidApps = context.packageManager
                    .queryIntentActivities(launcherIntent, 0)
                    .map { resolveInfo ->
                        val pkgName = resolveInfo.activityInfo.packageName
                        if (pkgName in favSet) {
                            IconPackManager.getOrLoadLauncherApp(
                                context = context,
                                preferences = prefs,
                                resolveInfo = resolveInfo,
                                includeInstallTime = needInstallTime,
                                prepareToDraw = true
                            )
                        } else {
                            IconPackManager.loadLauncherAppMetadata(
                                context = context,
                                resolveInfo = resolveInfo,
                                includeInstallTime = needInstallTime
                            )
                        }
                    }
                val j2meGames = J2meGameRepository.scanFolder(context, prefs, j2meFolderUri)
                // Drop parsed icon pack XML tables after resolving favorites; lazy drawer/picker
                // loads will re-parse on demand if an icon pack is active.
                IconPackManager.releaseParsedPack()
                val list = (androidApps + j2meGames).sortedBy { it.lowercaseName }
                counts to list
            }
            launchCounts = loadedCounts
            installTimesLoaded = needInstallTime
            apps = loadedApps
            Log.d(TAG, "Drawer metadata loaded: ${loadedApps.size} apps (${favSet.size} favorites pre-warmed)")
        }
    }

    fun loadKawaiiIconNames() {
        viewModelScope.launch {
            kawaiiIconNames = withContext(Dispatchers.IO) {
                IconPackManager.loadAllIconNames(context)
            }
        }
    }

    fun clearKawaiiIconNames() {
        kawaiiIconNames = emptyList()
    }

    fun onIconPackChanged() {
        apps = emptyList()
        earlyFavoriteApps = emptyList()
        iconRefreshKey++
        loadApps()
    }

    private var drawerReleasedForMemory = false
    private var wallpaperReleasedForMemory = false

    /**
     * Releases background-only launcher memory when hidden or under pressure:
     * - Keeps home favorites (served from [earlyFavoriteApps], the same path a cold start uses)
     *   and drops the rest of the drawer + non-favorite icon bitmaps.
     * - Releases the decoded custom [wallpaperBitmap] while keeping [wallpaperUri] so
     *   [restoreAfterMemoryRelease] reloads both lazily on [MainActivity.onStart].
     */
    fun releaseDrawerForMemory() {
        if (apps.isNotEmpty()) {
            val keep = favoriteApps
            earlyFavoriteApps = keep
            apps = emptyList()
            IconPackManager.retainOnly(keep.mapTo(HashSet()) { it.componentKey })
            drawerReleasedForMemory = true
        }
        wallpaperLoadJob?.cancel()
        wallpaperLoadJob = null
        if (wallpaperBitmap != null) {
            wallpaperBitmap = null
            wallpaperReleasedForMemory = true
        }
    }

    fun restoreAfterMemoryRelease() {
        if (drawerReleasedForMemory) {
            drawerReleasedForMemory = false
            loadApps()
        }
        if (wallpaperReleasedForMemory) {
            wallpaperReleasedForMemory = false
            val uri = wallpaperUri
            if (wallpaperBitmap == null && uri != null) {
                loadWallpaper(uri)
            }
        }
    }

    // ── Reordering Favorites ──────────────────────────────────────────────────
    fun moveFavoriteSlotItem(itemKey: String, direction: Int): Int? {
        val currentKeys = favoriteItems.map { it.key }
        val currentIndex = currentKeys.indexOf(itemKey)
        if (currentIndex != -1) {
            val targetIndex = currentIndex + direction
            if (targetIndex in currentKeys.indices) {
                val newKeys = currentKeys.toMutableList()
                val moved = newKeys.removeAt(currentIndex)
                newKeys.add(targetIndex, moved)

                favoriteItemKeys = newKeys
                val appPkgs = newKeys.filterNot { it.startsWith("folder:") }.map { it.removePrefix("app:") }
                favoritePackages = appPkgs
                PreferencesManager.saveFavoriteItemKeys(context, newKeys)
                return targetIndex
            }
        }
        return null
    }

    fun toggleFavoriteApp(packageName: String) {
        val isFav = packageName in favoritePackages
        val newKeys = if (isFav) {
            favoriteItemKeys.filterNot { it == "app:$packageName" || it == packageName }
        } else {
            favoriteItemKeys + "app:$packageName"
        }
        favoriteItemKeys = newKeys
        favoritePackages = newKeys.filterNot { it.startsWith("folder:") }.map { it.removePrefix("app:") }
        PreferencesManager.saveFavoriteItemKeys(context, newKeys)
    }

    // ── App & Folder Customization ────────────────────────────────────────────
    fun hideApp(packageName: String) {
        PreferencesManager.addHiddenPackage(context, packageName)
        hiddenPackages = PreferencesManager.getHiddenPackages(context)
    }

    fun unhideApp(packageName: String) {
        PreferencesManager.removeHiddenPackage(context, packageName)
        hiddenPackages = PreferencesManager.getHiddenPackages(context)
    }

    fun setCustomAppIcon(packageName: String, iconName: String) {
        PreferencesManager.setCustomAppIcon(context, packageName, iconName)
        IconPackManager.invalidateAppIcon(packageName)
        iconRefreshKey++
        loadApps()
    }

    fun resetCustomAppIcon(packageName: String) {
        PreferencesManager.setCustomAppIcon(context, packageName, null)
        IconPackManager.invalidateAppIcon(packageName)
        iconRefreshKey++
        loadApps()
    }

    fun setCustomFolderIcon(folderId: String, iconName: String) {
        PreferencesManager.setCustomFolderIcon(context, folderId, iconName)
        folderIconRefreshKey++
    }

    fun resetCustomFolderIcon(folderId: String) {
        PreferencesManager.setCustomFolderIcon(context, folderId, null)
        folderIconRefreshKey++
    }

    // ── Folder CRUD ───────────────────────────────────────────────────────────
    fun createFolder(folderName: String, packages: List<String>): String {
        val folder = FavoriteFolder(
            id = UUID.randomUUID().toString(),
            name = folderName,
            appPackages = packages.distinct()
        )
        val newFolders = favoriteFolders + folder
        favoriteFolders = newFolders
        PreferencesManager.saveFavoriteFolders(context, newFolders)

        val remainingKeys = favoriteItemKeys.filterNot { key ->
            !key.startsWith("folder:") && key.removePrefix("app:") in folder.appPackages
        } + "folder:${folder.id}"

        favoriteItemKeys = remainingKeys
        favoritePackages = remainingKeys.filterNot { it.startsWith("folder:") }.map { it.removePrefix("app:") }
        PreferencesManager.saveFavoriteItemKeys(context, remainingKeys)
        return folder.id
    }

    fun renameFolder(folderId: String, newName: String) {
        val duplicateName = favoriteFolders.any {
            it.id != folderId && it.name.equals(newName, ignoreCase = true)
        }
        if (!duplicateName && newName.isNotBlank()) {
            val updated = favoriteFolders.map { folder ->
                if (folder.id == folderId) folder.copy(name = newName) else folder
            }
            favoriteFolders = updated
            PreferencesManager.saveFavoriteFolders(context, updated)
        }
    }

    fun removeAppFromFolder(folderId: String, packageName: String) {
        val updated = favoriteFolders.map { folder ->
            if (folder.id == folderId) {
                folder.copy(appPackages = folder.appPackages.filterNot { it == packageName })
            } else {
                folder
            }
        }
        favoriteFolders = updated
        PreferencesManager.saveFavoriteFolders(context, updated)
    }

    fun updateFolderApps(folderId: String, updatedPackages: List<String>) {
        val distinctPackages = updatedPackages.distinct()
        val updated = favoriteFolders.map { folder ->
            if (folder.id == folderId) {
                folder.copy(appPackages = distinctPackages)
            } else {
                folder
            }
        }
        favoriteFolders = updated
        PreferencesManager.saveFavoriteFolders(context, updated)

        val updatedKeys = favoriteItemKeys.filterNot { key ->
            !key.startsWith("folder:") && key.removePrefix("app:") in distinctPackages
        }
        if (updatedKeys != favoriteItemKeys) {
            favoriteItemKeys = updatedKeys
            favoritePackages = updatedKeys.filterNot { it.startsWith("folder:") }.map { it.removePrefix("app:") }
            PreferencesManager.saveFavoriteItemKeys(context, updatedKeys)
        }
    }

    fun deleteFolder(folderId: String) {
        val newFolders = favoriteFolders.filterNot { it.id == folderId }
        favoriteFolders = newFolders
        PreferencesManager.setCustomFolderIcon(context, folderId, null)
        PreferencesManager.saveFavoriteFolders(context, newFolders)

        val newKeys = favoriteItemKeys.filterNot { it == "folder:$folderId" }
        favoriteItemKeys = newKeys
        favoritePackages = newKeys.filterNot { it.startsWith("folder:") }.map { it.removePrefix("app:") }
        PreferencesManager.saveFavoriteItemKeys(context, newKeys)
    }

    // ── Wallpaper Management ──────────────────────────────────────────────────
    private var wallpaperLoadJob: Job? = null

    fun setWallpaper(uri: Uri?) {
        wallpaperReleasedForMemory = false
        wallpaperUri = uri
        PreferencesManager.setWallpaperUri(context, uri?.toString())
        loadWallpaper(uri)
    }

    fun resetWallpaper() {
        wallpaperReleasedForMemory = false
        wallpaperLoadJob?.cancel()
        wallpaperLoadJob = null
        wallpaperUri = null
        wallpaperBitmap = null
        PreferencesManager.setWallpaperUri(context, null)
    }

    fun reloadAllFromPreferences() {
        hiddenPackages = PreferencesManager.getHiddenPackages(context)
        lastLaunchedPackage = PreferencesManager.getLastLaunchedPackage(context)
        favoriteFolders = PreferencesManager.loadFavoriteFolders(context)
        val loadedKeys = PreferencesManager.getFavoriteItemKeys(context)
        favoriteItemKeys = loadedKeys
        favoritePackages = loadedKeys.filterNot { it.startsWith("folder:") }.map { it.removePrefix("app:") }

        wallpaperReleasedForMemory = false
        val uri = PreferencesManager.getWallpaperUri(context)?.let(Uri::parse)
        wallpaperUri = uri
        if (uri != null) {
            loadWallpaper(uri)
        } else {
            wallpaperLoadJob?.cancel()
            wallpaperLoadJob = null
            wallpaperBitmap = null
        }
        iconRefreshKey++
        folderIconRefreshKey++
        apps = emptyList()
        earlyFavoriteApps = emptyList()
        loadApps()
    }

    private fun loadWallpaper(uri: Uri?) {
        wallpaperLoadJob?.cancel()
        wallpaperLoadJob = null
        if (uri == null) {
            wallpaperBitmap = null
            return
        }
        wallpaperLoadJob = viewModelScope.launch {
            val decoded = withContext(Dispatchers.IO) {
                loadWallpaperBitmap(context, uri)
            }
            if (wallpaperUri == uri) {
                wallpaperBitmap = decoded
            }
        }
    }
}
