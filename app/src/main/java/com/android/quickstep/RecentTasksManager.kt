/*
 * Copyright (C) 2025 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.quickstep

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import one.crinklecod.mochibun.core.system.RootShell
import one.crinklecod.mochibun.core.util.compactIfOpaque
import one.crinklecod.mochibun.data.prefs.PreferencesManager
import java.io.File
import java.lang.reflect.Method

/**
 * Holds information about a recent app task to display in Mochibun's Recents overview.
 */
@Immutable
data class RecentTaskInfo(
    val taskId: Int,
    val title: String,
    val packageName: String,
    val icon: Drawable?,
    val iconBitmap: ImageBitmap? = null,
    val thumbnail: ImageBitmap?,
    val baseIntent: Intent?,
    val tintIndex: Int = 0
)

private data class CachedAppTaskMeta(
    val label: String,
    val iconBitmap: ImageBitmap
)

/**
 * Manages querying, launching, and dismissing recent tasks via system services on Android 12 (API 31).
 * Optimized for MediaTek MT6761 memory constraints (~1.8 GB RAM).
 */
class RecentTasksManager(context: Context) {

    private val appContext = context.applicationContext
    private val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val packageManager = appContext.packageManager
    val ioScope: CoroutineScope
        get() = sharedIoScope

    /**
     * Fetches up to maxNum recent tasks using ActivityManager, with root fallback for Android 12
     * third-party application process isolation.
     */
    fun getRecentTasks(maxNum: Int = 15): List<RecentTaskInfo> {
        val result = mutableListOf<RecentTaskInfo>()
        val currentPackage = appContext.packageName

        // 1. Try standard framework ActivityManager first
        try {
            val recentTasks = activityManager.getRecentTasks(maxNum, ActivityManager.RECENT_IGNORE_UNAVAILABLE)
            Log.d(TAG, "getRecentTasks queried: received ${recentTasks?.size ?: 0} raw tasks from system (currentPackage=$currentPackage)")

            if (recentTasks != null) {
                for (rawInfo in recentTasks) {
                    val taskId = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        rawInfo.taskId
                    } else {
                        rawInfo.persistentId
                    }
                    if (taskId < 0) continue

                    val baseIntent = rawInfo.baseIntent ?: continue
                    val component = baseIntent.component ?: rawInfo.origActivity
                    val pkgName = component?.packageName ?: baseIntent.`package` ?: continue
                    val isHomeCategory = baseIntent.hasCategory(Intent.CATEGORY_HOME)
                    val className = component?.className ?: ""

                    // Exclude Mochibun's own launcher and recents activities from the switcher
                    val isLauncherActivity = (pkgName == currentPackage && (
                        isHomeCategory ||
                        className == RecentsActivity::class.java.name ||
                        className == "com.android.quickstep.RecentsActivity" ||
                        className.endsWith("MainActivity") ||
                        className.endsWith("RecentsActivity")
                    ))

                    if (isLauncherActivity) {
                        Log.d(TAG, "Filtered out launcher task: id=$taskId, pkg=$pkgName, component=$component, isHome=$isHomeCategory")
                        continue
                    }

                    var title = rawInfo.description?.toString() ?: ""
                    var iconBitmap: ImageBitmap? = null

                    val cachedMeta = getOrLoadAppMeta(pkgName)
                    if (cachedMeta != null) {
                        if (title.isEmpty()) title = cachedMeta.label
                        iconBitmap = cachedMeta.iconBitmap
                    } else if (title.isEmpty()) {
                        title = pkgName
                    }

                    // Downscaled snapshot thumbnail to protect 1.8GB RAM budget
                    val thumbnailBitmap = getTaskThumbnail(taskId)

                    // Assign coordinated pastel tint index based on package hash (non-negative even for Int.MIN_VALUE)
                    val tintIndex = computeTaskTintIndex(pkgName)

                    Log.d(TAG, "Added task to recents: id=$taskId, title=$title, pkg=$pkgName, component=$component")

                    result.add(
                        RecentTaskInfo(
                            taskId = taskId,
                            title = title,
                            packageName = pkgName,
                            icon = null,
                            iconBitmap = iconBitmap,
                            thumbnail = thumbnailBitmap,
                            baseIntent = baseIntent,
                            tintIndex = tintIndex
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Standard getRecentTasks failed, checking root fallback: ${e.message}")
        }

        // 2. If standard API returned 0 tasks (due to Android 12 third-party caller isolation)
        // and root is present, query recent tasks via dumpsys activity recents!
        if (result.isEmpty() && RootShell.isSuBinaryPresent()) {
            val rootTasks = getRecentTasksFromRoot(maxNum)
            if (rootTasks.isNotEmpty()) {
                Log.d(TAG, "Retrieved ${rootTasks.size} tasks via root dumpsys activity recents")
                return rootTasks
            }
        }

        Log.d(TAG, "getRecentTasks completed: ${result.size} tasks survived filtering")
        return result
    }

    /**
     * Queries the task stack for the most recent non-launcher, non-SystemUI package that still has
     * live activities (for [one.crinklecod.mochibun.data.prefs.LidOpenAction.RESUME_LAST_APP]).
     * Skips icon/thumbnail decoding so lid-open wake stays lightweight.
     */
    fun getMostRecentActivePackage(): String? = getMostRecentActivePackage(
        canLaunch = { pkg -> packageManager.getLaunchIntentForPackage(pkg) != null },
        dumpsysProvider = null
    )

    internal fun getMostRecentActivePackage(
        canLaunch: (String) -> Boolean,
        dumpsysProvider: (() -> List<String>?)?
    ): String? {
        val currentPackage = appContext.packageName
        val defaultHomePackage = resolveDefaultHomePackage()

        // 1. Standard ActivityManager path (returns third-party tasks only if caller has privileges)
        try {
            @Suppress("DEPRECATION")
            val recentTasks = activityManager.getRecentTasks(
                MAX_ACTIVE_TASK_QUERY,
                ActivityManager.RECENT_IGNORE_UNAVAILABLE
            )
            if (recentTasks != null) {
                for (rawInfo in recentTasks) {
                    val taskId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        rawInfo.taskId
                    } else {
                        @Suppress("DEPRECATION")
                        rawInfo.persistentId
                    }
                    if (taskId < 0) continue
                    val isAlive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        rawInfo.isRunning
                    } else {
                        rawInfo.numActivities > 0
                    }
                    if (!isAlive) continue

                    val baseIntent = rawInfo.baseIntent ?: continue
                    if (baseIntent.hasCategory(Intent.CATEGORY_HOME)) continue

                    val component = baseIntent.component ?: rawInfo.origActivity ?: rawInfo.topActivity
                    val pkgName = component?.packageName ?: baseIntent.`package` ?: continue
                    if (isExcludedFromResume(pkgName, currentPackage, defaultHomePackage)) continue
                    if (canLaunch(pkgName)) return pkgName
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Standard getRecentTasks failed in getMostRecentActivePackage: ${e.message}")
        }

        // 2. Root fallback via dumpsys activity recents (Android 12 third-party caller isolation)
        val lines = if (dumpsysProvider != null) {
            dumpsysProvider()
        } else if (RootShell.isSuBinaryPresent() && RootShell.isGranted() != false) {
            val shellResult = RootShell.executeBlocking("dumpsys activity recents")
            if (shellResult.isSuccess) shellResult.stdout else null
        } else {
            null
        }

        if (!lines.isNullOrEmpty()) {
            return parseMostRecentActivePackageFromDumpsys(
                lines = lines,
                currentPackage = currentPackage,
                defaultHomePackage = defaultHomePackage,
                canLaunch = canLaunch
            )
        }
        return null
    }

    internal fun parseMostRecentActivePackageFromDumpsys(
        lines: List<String>,
        currentPackage: String,
        defaultHomePackage: String?,
        canLaunch: (String) -> Boolean
    ): String? {
        var inRecentTaskBlock = false
        var currentTaskId = -1
        var currentPkg = ""
        var isExcludedTaskType = false
        var hasZeroActivities = false
        var sawAffinityFallbackPkg = ""

        fun evaluateCurrentTask(): String? {
            val resolvedPkg = currentPkg.ifEmpty { sawAffinityFallbackPkg }
            if (
                currentTaskId > 0 &&
                resolvedPkg.isNotEmpty() &&
                !isExcludedTaskType &&
                !hasZeroActivities &&
                !isExcludedFromResume(resolvedPkg, currentPackage, defaultHomePackage) &&
                canLaunch(resolvedPkg)
            ) {
                return resolvedPkg
            }
            return null
        }

        fun resetCurrent() {
            inRecentTaskBlock = true
            currentTaskId = -1
            currentPkg = ""
            isExcludedTaskType = false
            hasZeroActivities = false
            sawAffinityFallbackPkg = ""
        }

        for (line in lines) {
            val trimmed = line.trim()
            if (
                trimmed.startsWith("Visible recent tasks:") ||
                trimmed.startsWith("Hidden tasks:") ||
                trimmed.startsWith("Raw recent tasks:") ||
                (!trimmed.startsWith("* Recent #") && trimmed.startsWith("* Task{"))
            ) {
                evaluateCurrentTask()?.let { return it }
                break
            }

            if (trimmed.startsWith("* Recent #")) {
                evaluateCurrentTask()?.let { return it }
                resetCurrent()

                if (trimmed.contains("Task{")) {
                    val afterTask = trimmed.substringAfter("Task{")
                    if (afterTask.contains("#")) {
                        val idStr = afterTask.substringAfter("#").substringBefore(" ").substringBefore("}")
                        currentTaskId = idStr.toIntOrNull() ?: -1
                    }
                }
                val typeMatch = TYPE_REGEX.find(trimmed)
                if (typeMatch != null) {
                    val type = typeMatch.groupValues[1]
                    if (type == "home" || type == "recents" || type == "assistant") {
                        isExcludedTaskType = true
                    }
                }
                val szMatch = SZ_REGEX.find(trimmed)
                if (szMatch != null && (szMatch.groupValues[1].toIntOrNull() ?: 1) <= 0) {
                    hasZeroActivities = true
                }
                val affHeaderMatch = HEADER_AFFINITY_REGEX.find(trimmed)
                if (affHeaderMatch != null) {
                    val pkg = extractPackageFromAffinity(affHeaderMatch.groupValues[1])
                    if (pkg.isNotEmpty()) {
                        sawAffinityFallbackPkg = pkg
                    }
                }
            } else if (inRecentTaskBlock) {
                if (trimmed.startsWith("taskId=")) {
                    val tid = trimmed.substringAfter("taskId=").substringBefore(" ").toIntOrNull()
                    if (tid != null && tid > 0) {
                        currentTaskId = tid
                    }
                } else if (trimmed.startsWith("mActivityComponent=")) {
                    val comp = trimmed.substringAfter("mActivityComponent=").trim()
                    if (comp.contains("/")) {
                        currentPkg = comp.substringBefore("/")
                    }
                } else if (trimmed.startsWith("intent=")) {
                    if (trimmed.contains("android.intent.category.HOME")) {
                        isExcludedTaskType = true
                    }
                    if (currentPkg.isEmpty()) {
                        val cmpMatch = CMP_REGEX.find(trimmed)
                        if (cmpMatch != null) {
                            currentPkg = cmpMatch.groupValues[1]
                        } else {
                            val pkgMatch = PKG_REGEX.find(trimmed)
                            if (pkgMatch != null) {
                                currentPkg = pkgMatch.groupValues[1]
                            }
                        }
                    }
                } else if (trimmed.startsWith("affinity=") && currentPkg.isEmpty()) {
                    val aff = trimmed.substringAfter("affinity=").trim()
                    val pkg = extractPackageFromAffinity(aff)
                    if (pkg.isNotEmpty() && !pkg.contains(" ")) {
                        currentPkg = pkg
                    }
                } else if (trimmed.startsWith("numActivities=")) {
                    val count = trimmed.substringAfter("numActivities=").substringBefore(" ").toIntOrNull()
                    if (count != null && count <= 0) {
                        hasZeroActivities = true
                    }
                } else if (trimmed == "mActivities=[]") {
                    hasZeroActivities = true
                }
            }
        }

        return evaluateCurrentTask()
    }

    private fun extractPackageFromAffinity(raw: String): String {
        val firstPart = raw.substringBefore(":")
        return if (firstPart.isNotEmpty() && firstPart.all { it.isDigit() }) {
            raw.substringAfter(":").substringBefore(":")
        } else {
            firstPart
        }
    }

    private fun resolveDefaultHomePackage(): String? {
        return try {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
        } catch (_: Exception) {
            null
        }
    }

    private fun isExcludedFromResume(
        pkgName: String,
        currentPackage: String,
        defaultHomePackage: String?
    ): Boolean {
        if (pkgName.isBlank()) return true
        if (pkgName == currentPackage) return true
        if (pkgName == SYSTEM_UI_PACKAGE) return true
        if (pkgName == "android") return true
        if (defaultHomePackage != null && pkgName == defaultHomePackage) return true
        return false
    }

    /**
     * Fallback parser for Android 12 when standard getRecentTasks() is restricted to caller tasks.
     * Parses dumpsys activity recents using libsu's persistent daemon.
     */
    private fun getRecentTasksFromRoot(maxNum: Int): List<RecentTaskInfo> {
        val result = mutableListOf<RecentTaskInfo>()
        try {
            // Ensure snapshot files are readable by Mochibun without blocking
            if (RootShell.isSuBinaryPresent()) {
                RootShell.submit("chmod 755 /data/system_ce/0/snapshots 2>/dev/null; chmod 644 /data/system_ce/0/snapshots/* 2>/dev/null")
            }

            val shellResult = RootShell.executeBlocking("dumpsys activity recents")
            if (!shellResult.isSuccess || shellResult.stdout.isEmpty()) {
                return emptyList()
            }

            val lines = shellResult.stdout
            var currentTaskId = -1
            var currentType: String
            var currentPkg = ""
            var currentCmp = ""
            var isCurrentHome = false
            val currentPackage = appContext.packageName

            fun commitCurrentTask() {
                if (currentTaskId > 0 && currentPkg.isNotEmpty() && !isCurrentHome) {
                    val isLauncher = currentPkg == currentPackage ||
                            currentCmp.contains("RecentsActivity") ||
                            currentCmp.contains("MainActivity")
                    if (!isLauncher && result.none { it.taskId == currentTaskId }) {
                        val cachedMeta = getOrLoadAppMeta(currentPkg)
                        val title = cachedMeta?.label ?: currentPkg
                        val iconBitmap = cachedMeta?.iconBitmap
                        val thumbnailBitmap = getTaskThumbnail(currentTaskId)
                        val tintIndex = computeTaskTintIndex(currentPkg)

                        val baseIntent = if (currentCmp.isNotEmpty() && currentCmp.contains("/")) {
                            val parts = currentCmp.split("/")
                            val cls = if (parts[1].startsWith(".")) parts[0] + parts[1] else parts[1]
                            Intent(Intent.ACTION_MAIN).apply {
                                setClassName(parts[0], cls)
                                addCategory(Intent.CATEGORY_LAUNCHER)
                            }
                        } else {
                            packageManager.getLaunchIntentForPackage(currentPkg)
                        }

                        result.add(
                            RecentTaskInfo(
                                taskId = currentTaskId,
                                title = title,
                                packageName = currentPkg,
                                icon = null,
                                iconBitmap = iconBitmap,
                                thumbnail = thumbnailBitmap,
                                baseIntent = baseIntent,
                                tintIndex = tintIndex
                            )
                        )
                    }
                }
                currentTaskId = -1
                currentType = ""
                currentPkg = ""
                currentCmp = ""
                isCurrentHome = false
            }

            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.startsWith("* Recent #")) {
                    commitCurrentTask()
                    if (result.size >= maxNum) break

                    // e.g. * Recent #1: Task{b3b3168 #3466 type=standard A=10151:com.sevenshifts.android ...}
                    if (trimmed.contains("Task{")) {
                        val afterTask = trimmed.substringAfter("Task{")
                        if (afterTask.contains("#")) {
                            val idStr = afterTask.substringAfter("#").substringBefore(" ").substringBefore("}")
                            currentTaskId = idStr.toIntOrNull() ?: -1
                        }
                    }
                    val typeMatch = TYPE_REGEX.find(trimmed)
                    if (typeMatch != null) {
                        currentType = typeMatch.groupValues[1]
                        if (currentType == "home") {
                            isCurrentHome = true
                        }
                    }
                } else {
                    if (trimmed.startsWith("taskId=")) {
                        val tid = trimmed.substringAfter("taskId=").substringBefore(" ").toIntOrNull()
                        if (tid != null && tid > 0) {
                            currentTaskId = tid
                        }
                    } else if (trimmed.startsWith("mActivityComponent=")) {
                        val comp = trimmed.substringAfter("mActivityComponent=").trim()
                        if (comp.contains("/")) {
                            currentCmp = comp
                            currentPkg = comp.substringBefore("/")
                        }
                    } else if (trimmed.startsWith("intent=")) {
                        if (trimmed.contains("cat=[android.intent.category.HOME]")) {
                            isCurrentHome = true
                        }
                        if (currentPkg.isEmpty()) {
                            val cmpMatch = CMP_REGEX.find(trimmed)
                            if (cmpMatch != null) {
                                currentPkg = cmpMatch.groupValues[1]
                                currentCmp = "${cmpMatch.groupValues[1]}/${cmpMatch.groupValues[2]}"
                            } else {
                                val pkgMatch = PKG_REGEX.find(trimmed)
                                if (pkgMatch != null) {
                                    currentPkg = pkgMatch.groupValues[1]
                                }
                            }
                        }
                    } else if (trimmed.startsWith("affinity=") && currentPkg.isEmpty()) {
                        val aff = trimmed.substringAfter("affinity=").trim()
                        val pkg = if (aff.contains(":")) aff.substringAfter(":") else aff
                        if (pkg.isNotEmpty() && !pkg.contains(" ")) {
                            currentPkg = pkg
                        }
                    }
                }
            }
            commitCurrentTask()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get recent tasks from root", e)
        }
        return result
    }

    private fun getOrLoadAppMeta(pkgName: String): CachedAppTaskMeta? {
        synchronized(appMetaCache) {
            appMetaCache.get(pkgName)?.let { return it }
        }
        return try {
            val appInfo = packageManager.getApplicationInfo(pkgName, 0)
            val label = packageManager.getApplicationLabel(appInfo).toString()
            val drawable = packageManager.getApplicationIcon(appInfo)
            val bmp = drawable.toBitmap(84, 84, Bitmap.Config.ARGB_8888).compactIfOpaque()
            bmp.prepareToDraw()
            val meta = CachedAppTaskMeta(
                label = label,
                iconBitmap = bmp.asImageBitmap()
            )
            synchronized(appMetaCache) {
                appMetaCache.put(pkgName, meta)
            }
            meta
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Extracts hardware buffer task snapshot bitmap via reflection or cached snapshot files.
     */
    private fun getTaskThumbnail(taskId: Int): ImageBitmap? {
        // 1. Try reflection via ActivityTaskManager
        val reflectionThumb = getTaskThumbnailViaReflection(taskId)
        if (reflectionThumb != null) return reflectionThumb

        // 2. Try reading cached snapshot file from system storage. /data/system_ce/0 is
        // 0770 system:system, so without root the app can't traverse it; with root we
        // copy the jpg into our cache dir and decode it from there.
        val snapshotPaths = listOf(
            "/data/system_ce/0/snapshots/${taskId}_reduced.jpg",
            "/data/system_ce/0/snapshots/${taskId}.jpg",
            "/data/system/users/0/snapshots/${taskId}_reduced.jpg",
            "/data/system/users/0/snapshots/${taskId}.jpg"
        )
        for (path in snapshotPaths) {
            val file = File(path)
            if (file.exists() && file.canRead()) {
                decodeSnapshotFile(file)?.let { return it }
            }
        }

        if (RootShell.isSuBinaryPresent()) {
            val dst = File(appContext.cacheDir, "snap_$taskId.jpg")
            try {
                for (path in snapshotPaths) {
                    val res = RootShell.executeBlocking(
                        "[ -f '$path' ] && cat '$path' > '${dst.absolutePath}' && chmod 644 '${dst.absolutePath}'"
                    )
                    if (res.isSuccess && dst.length() > 0) {
                        val bmp = decodeSnapshotFile(dst)
                        if (bmp != null) return bmp
                        Log.w(TAG, "Snapshot decode failed for task $taskId from $path")
                    }
                }
                Log.w(TAG, "No snapshot file found via root for task $taskId")
            } catch (e: Exception) {
                Log.w(TAG, "Root snapshot copy failed for task $taskId: ${e.message}")
            } finally {
                dst.delete()
            }
        } else {
            Log.w(TAG, "No readable snapshot for task $taskId (no root, reflection unavailable)")
        }

        return null
    }

    /** Decodes a snapshot jpg subsampled toward ~240px wide to keep RAM low on the MT6761. */
    private fun decodeSnapshotFile(file: File): ImageBitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 240) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            val finalBmp = downscaleCrisp(raw)
            finalBmp.prepareToDraw()
            finalBmp.asImageBitmap()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode snapshot ${file.path}: ${e.message}")
            null
        }
    }

    /** Nearest-neighbor downscale to 240px width (no filtering, per project invariant). */
    private fun downscaleCrisp(src: Bitmap): Bitmap {
        if (src.width <= 260) return src
        val targetWidth = 240
        val targetHeight = ((src.height.toFloat() / src.width.toFloat()) * targetWidth).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(src, targetWidth, targetHeight, false)
        if (scaled !== src) src.recycle()
        return scaled
    }

    @SuppressLint("BlockedPrivateApi")
    private fun getTaskThumbnailViaReflection(taskId: Int): ImageBitmap? {
        // Bitmap.wrapHardwareBuffer is Android 10+; older phones use the screenshot fallback
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val service = getAtmService() ?: return null
            val getTaskSnapshotMethod = getTaskSnapshotMethod ?: return null

            // Request low-resolution reduced snapshot first if supported
            val snapshot = getTaskSnapshotMethod.invoke(
                service,
                taskId,
                true
            ) ?: getTaskSnapshotMethod.invoke(
                service,
                taskId,
                false
            ) ?: return null

            val getHardwareBufferMethod = getHardwareBufferMethod
                ?: snapshot.javaClass.getMethod("getHardwareBuffer").also { getHardwareBufferMethod = it }

            val hardwareBuffer = getHardwareBufferMethod.invoke(snapshot)
                    as? android.hardware.HardwareBuffer ?: return null

            try {
                val getColorSpaceMethod = getColorSpaceMethod
                    ?: snapshot.javaClass.getMethod("getColorSpace").also { getColorSpaceMethod = it }
                val colorSpace = getColorSpaceMethod.invoke(snapshot)
                        as? android.graphics.ColorSpace
                    ?: android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)

                val wrappedBitmap = Bitmap.wrapHardwareBuffer(
                    hardwareBuffer,
                    colorSpace
                ) ?: return null

                try {
                    val rawCopy = wrappedBitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
                    // Downscale snapshot directly to 240px width for 480x800 display
                    val finalBitmap = downscaleCrisp(rawCopy)
                    finalBitmap.prepareToDraw()
                    finalBitmap.asImageBitmap()
                } finally {
                    wrappedBitmap.recycle()
                }
            } finally {
                hardwareBuffer.close()
            }
        } catch (e: Exception) {
            // Usually SecurityException: getTaskSnapshot needs READ_FRAME_BUFFER (system-only)
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            Log.w(TAG, "getTaskSnapshot reflection failed for task $taskId: ${cause.javaClass.simpleName}: ${cause.message}")
            null
        }
    }

    /**
     * Switches to selected recent task or opens app intent with fallbacks.
     */
    fun launchTask(task: RecentTaskInfo): Boolean {
        // 1. Try restoring the existing task stack via reflection
        val method = startActivityFromRecentsMethod
        if (method != null) {
            try {
                val opts = ActivityOptions.makeCustomAnimation(appContext, 0, 0)
                method.invoke(activityManager, task.taskId, opts.toBundle())
                PreferencesManager.setLastLaunchedPackage(appContext, task.packageName)
                return true
            } catch (e: Exception) {
                Log.w(TAG, "startActivityFromRecents reflection failed for task ${task.taskId}", e)
            }
        }

        // 2. Try moveTaskToFront via ActivityManager (needs REORDER_TASKS)
        try {
            activityManager.moveTaskToFront(task.taskId, ActivityManager.MOVE_TASK_WITH_HOME)
            PreferencesManager.setLastLaunchedPackage(appContext, task.packageName)
            return true
        } catch (e: Exception) {
            Log.w(TAG, "moveTaskToFront failed for task ${task.taskId}", e)
        }

        // 3. Root shell: start the task's own root activity, which brings its existing task forward.
        // `am start` exits 0 even when it fails, so check its output too. A false success here
        // would close Recents onto whichever app was already on top.
        val component = task.baseIntent?.component
        if (component != null && RootShell.isSuBinaryPresent()) {
            try {
                val action = task.baseIntent.action?.let { " -a $it" }.orEmpty()
                val categories = task.baseIntent.categories?.joinToString("") { " -c $it" }.orEmpty()
                // 0x10200000 = FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                val result = RootShell.executeBlocking(
                    "am start$action$categories -n ${component.flattenToShortString()} -f 0x10200000"
                )
                val failed = !result.isSuccess ||
                        result.stdout.any { it.startsWith("Error") } ||
                        result.stderr.any { it.startsWith("Error") }
                if (!failed) {
                    PreferencesManager.setLastLaunchedPackage(appContext, task.packageName)
                    return true
                }
                Log.w(TAG, "Root am start failed for $component: ${result.stdout + result.stderr}")
            } catch (e: Exception) {
                Log.w(TAG, "Root am start failed for $component", e)
            }
        }

        // 4. Fallback: launch app via standard launch intent or task baseIntent
        try {
            val intent = task.baseIntent?.cloneFilter()
                ?: packageManager.getLaunchIntentForPackage(task.packageName)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                appContext.startActivity(intent)
                PreferencesManager.setLastLaunchedPackage(appContext, task.packageName)
                return true
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to launch intent fallback for ${task.packageName}", e)
        }

        return false
    }

    /**
     * Removes a single task from the recents stack and terminates its process.
     */
    @SuppressLint("BlockedPrivateApi")
    fun removeTask(taskId: Int, packageName: String? = null): Boolean {
        var removed = false

        // 1. Try ActivityTaskManager reflection (framework removeTask)
        try {
            val service = getAtmService()
            if (service != null) {
                val method = removeTaskMethod
                    ?: service.javaClass.methods.firstOrNull {
                        it.name == "removeTask" &&
                                it.parameterTypes.size == 1 &&
                                it.parameterTypes[0] == Int::class.javaPrimitiveType
                    }?.also {
                        it.isAccessible = true
                        removeTaskMethod = it
                    }

                if (method != null) {
                    val result = method.invoke(service, taskId)
                    Log.i(TAG, "removeTask($taskId) returned: $result")
                    removed = (result as? Boolean) ?: true
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Reflection removeTask failed for $taskId", e)
        }

        // 2. Shell fallback for Android 11/12 (am stack remove <taskId>)
        if (RootShell.isSuBinaryPresent()) {
            try {
                val result = RootShell.executeBlocking("am stack remove $taskId")
                Log.d(TAG, "Root am stack remove $taskId result: isSuccess=${result.isSuccess}, code=${result.exitCode}")
                removed = result.isSuccess || removed
            } catch (e: Exception) {
                Log.e(TAG, "Root am stack remove failed for $taskId", e)
            }
        } else if (!removed) {
            try {
                val process = Runtime.getRuntime().exec(arrayOf("am", "stack", "remove", taskId.toString()))
                process.waitFor()
                removed = process.exitValue() == 0
            } catch (e: Exception) {
                Log.e(TAG, "Shell fallback removeTask failed for $taskId", e)
            }
        }

        // 3. Kill the associated application process so memory is truly freed
        if (!packageName.isNullOrEmpty() && packageName != appContext.packageName) {
            PreferencesManager.clearLastLaunchedPackageIfMatches(appContext, packageName)
            try {
                activityManager.killBackgroundProcesses(packageName)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to killBackgroundProcesses for $packageName", e)
            }

            // If root is available, issue am force-stop to guarantee complete termination
            if (RootShell.isSuBinaryPresent()) {
                try {
                    RootShell.submit("am force-stop $packageName")
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to force-stop $packageName", e)
                }
            }
        }

        return removed
    }

    /**
     * Sequentially kills and removes all background tasks from the stack.
     */
    fun clearAllTasks(tasks: List<RecentTaskInfo>): Boolean {
        var allSuccess = true
        for (task in tasks) {
            val ok = removeTask(task.taskId, task.packageName)
            if (!ok) {
                allSuccess = false
            }
        }
        return allSuccess
    }

    companion object {
        private const val TAG = "RecentTasksManager"
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private const val MAX_ACTIVE_TASK_QUERY = 10
        private val TYPE_REGEX = Regex("type=(\\w+)")
        private val SZ_REGEX = Regex("\\bsz=(\\d+)")
        private val HEADER_AFFINITY_REGEX = Regex("\\bA=([^\\s}]+)")
        private val CMP_REGEX = Regex("cmp=([a-zA-Z0-9._]+)/([a-zA-Z0-9._$]+)")
        private val PKG_REGEX = Regex("pkg=([a-zA-Z0-9._]+)")

        private val appMetaCache = LruCache<String, CachedAppTaskMeta>(32)

        /** Shared process-level IO scope so short-lived instances never leak uncancelled SupervisorJobs. */
        private val sharedIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        internal fun computeTaskTintIndex(packageName: String, tintCount: Int = 4): Int =
            (packageName.hashCode() and 0x7FFFFFFF) % tintCount.coerceAtLeast(1)

        fun clearCache() {
            synchronized(appMetaCache) {
                appMetaCache.evictAll()
            }
        }

        @Volatile
        private var atmService: Any? = null
        @Volatile
        private var atmServiceInitialized = false
        @Volatile
        private var getTaskSnapshotMethod: Method? = null
        @Volatile
        private var getHardwareBufferMethod: Method? = null
        @Volatile
        private var getColorSpaceMethod: Method? = null
        @Volatile
        private var removeTaskMethod: Method? = null

        private val startActivityFromRecentsMethod: Method? by lazy {
            try {
                ActivityManager::class.java.getMethod(
                    "startActivityFromRecents",
                    Int::class.javaPrimitiveType,
                    android.os.Bundle::class.java
                )
            } catch (e: Exception) {
                null
            }
        }

        @Synchronized
        private fun getAtmService(): Any? {
            if (atmServiceInitialized) return atmService
            atmServiceInitialized = true
            return try {
                val taskManagerClass = Class.forName("android.app.ActivityTaskManager")
                val getServiceMethod = taskManagerClass.getDeclaredMethod("getService")
                getServiceMethod.isAccessible = true
                val service = getServiceMethod.invoke(null)
                if (service != null) {
                    getTaskSnapshotMethod = service.javaClass.getMethod(
                        "getTaskSnapshot",
                        Int::class.javaPrimitiveType,
                        Boolean::class.javaPrimitiveType
                    )
                }
                atmService = service
                service
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize ActivityTaskManager service reflection", e)
                null
            }
        }
    }
}
