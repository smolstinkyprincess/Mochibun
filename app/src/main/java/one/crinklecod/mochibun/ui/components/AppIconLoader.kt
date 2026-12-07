package one.crinklecod.mochibun.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import one.crinklecod.mochibun.data.model.LauncherApp
import one.crinklecod.mochibun.data.repository.IconPackManager

/**
 * Resolves [app]'s icon lazily on [Dispatchers.IO], hitting [IconPackManager]'s in-memory LRU
 * cache synchronously on the first frame whenever possible so favorites and recycled list rows
 * render with zero flicker and zero coroutine overhead.
 */
@Composable
fun rememberAppIcon(app: LauncherApp): ImageBitmap? {
    app.imageBitmap?.let { return it }
    val appContext = LocalContext.current.applicationContext
    val cacheVersion by IconPackManager.iconCacheVersion.collectAsState()
    val cached = remember(app.componentKey, cacheVersion) {
        IconPackManager.peekCachedAppIcon(app)
    }
    if (cached != null) return cached
    val loaded by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = app.componentKey,
        key2 = cacheVersion
    ) {
        value = withContext(Dispatchers.IO) {
            IconPackManager.loadAppIcon(appContext, app)
        }
    }
    return loaded
}
