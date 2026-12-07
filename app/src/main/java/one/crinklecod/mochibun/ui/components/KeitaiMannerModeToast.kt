package one.crinklecod.mochibun.ui.components

import android.media.AudioManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import one.crinklecod.mochibun.ui.theme.ActiveTheme

internal const val MANNER_MODE_TOAST_DURATION_MS = 2_000L

internal data class MannerModeToastState(
    val ringerMode: Int,
    val sequence: Int
)

internal fun mannerModeToastText(ringerMode: Int): String = when (ringerMode) {
    AudioManager.RINGER_MODE_NORMAL -> "♡ Manner Mode: Ring ♪ ( ˘͈ ᵕ ˘͈ ) ♡"
    AudioManager.RINGER_MODE_VIBRATE -> "♡ Manner Mode: Vibrate ~ ( ˶ˆᗜˆ˵ ) ♡"
    else -> "♡ Manner Mode: Silent zzZ ( ᴗ͈ˬᴗ͈ ) ♡"
}

internal fun shouldDisplayMannerModeToast(
    toast: MannerModeToastState?,
    isHomeScreenActive: Boolean
): Boolean = toast != null && isHomeScreenActive

private val MannerModePillShape = RoundedCornerShape(18.dp)

/**
 * Non-focus-stealing keitai overlay pill shown on Home when `*` hold cycles ringer mode.
 * Uses flat solid surface + crisp 1.5dp border (zero runtime blur shaders for MT6761 60 FPS).
 */
@Composable
fun KeitaiMannerModeToastPill(
    ringerMode: Int,
    modifier: Modifier = Modifier
) {
    val container = ActiveTheme.container
    val border = ActiveTheme.cardBorder
    val ink = ActiveTheme.accentDeep

    Box(
        modifier = modifier
            .graphicsLayer { clip = false }
            .clip(MannerModePillShape)
            .background(container, MannerModePillShape)
            .border(width = 1.5.dp, color = border, shape = MannerModePillShape)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = mannerModeToastText(ringerMode),
            color = ink,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false
        )
    }
}
