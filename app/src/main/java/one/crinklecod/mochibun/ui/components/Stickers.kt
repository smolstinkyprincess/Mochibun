/**
 * Procedural pixel-art stickers for Mochibun (used on PhotoFrameCard).
 * Uses run-length encoded canvas drawing routines instead of bitmaps, maintaining 1:1 pixel
 * sharpness at 480x800 and bypassing the MediaTek MT6761's GPU shader overhead.
 */
package one.crinklecod.mochibun.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// a horizontal run of same-colored pixels for fast, seam-free Canvas rendering
private class StickerPixelRun(val x: Int, val y: Int, val length: Int, val color: Color)

// color extension helpers for authentic retro pixel-art shading & highlights
private fun Color.outlineTone(): Color {
    // deep plum/berry tint (0xFF482650) to give pixel outlines rich retro depth without muddiness
    val plum = Color(0xFF482650)
    return Color(
        red = (this.red * 0.30f + plum.red * 0.70f).coerceIn(0f, 1f),
        green = (this.green * 0.30f + plum.green * 0.70f).coerceIn(0f, 1f),
        blue = (this.blue * 0.30f + plum.blue * 0.70f).coerceIn(0f, 1f),
        alpha = this.alpha
    )
}

private fun Color.darker(factor: Float): Color = Color(
    red = (this.red * factor).coerceIn(0f, 1f),
    green = (this.green * factor).coerceIn(0f, 1f),
    blue = (this.blue * factor).coerceIn(0f, 1f),
    alpha = this.alpha
)

private fun Color.lighter(factor: Float): Color = Color(
    red = (this.red + (1f - this.red) * factor).coerceIn(0f, 1f),
    green = (this.green + (1f - this.green) * factor).coerceIn(0f, 1f),
    blue = (this.blue + (1f - this.blue) * factor).coerceIn(0f, 1f),
    alpha = this.alpha
)

// converts ASCII sprite rows into merged horizontal pixel runs
private fun runsFromRows(rows: List<String>, palette: (Char) -> Color?): List<StickerPixelRun> {
    val runs = ArrayList<StickerPixelRun>(rows.size * 4)
    rows.forEachIndexed { rowIndex, row ->
        var x = 0
        while (x < row.length) {
            val ch = row[x]
            val color = palette(ch)
            if (color == null) {
                x++
            } else {
                val start = x
                while (x < row.length && row[x] == ch) x++
                runs.add(StickerPixelRun(start, rowIndex, x - start, color))
            }
        }
    }
    return runs
}

// draws pixel runs with integer-snapped edges so pixels remain razor-sharp with zero gaps
private fun DrawScope.drawPixelSprite(
    runs: List<StickerPixelRun>,
    gridW: Int,
    gridH: Int
) {
    val cell = minOf(this.size.width / gridW, this.size.height / gridH).coerceAtLeast(1f)
    val left = ((this.size.width - cell * gridW) / 2f).toInt().toFloat()
    val top = ((this.size.height - cell * gridH) / 2f).toInt().toFloat()

    runs.forEach { run ->
        val rx = (left + run.x * cell).toInt().toFloat()
        val ry = (top + run.y * cell).toInt().toFloat()
        val rw = ((run.x + run.length) * cell).toInt().toFloat() - (run.x * cell).toInt().toFloat()
        val rh = ((run.y + 1) * cell).toInt().toFloat() - (run.y * cell).toInt().toFloat()

        drawRect(
            color = run.color,
            topLeft = Offset(rx, ry),
            size = Size(rw, rh)
        )
    }
}

// 1. Heart: 16 x 16 grid
private val HEART_ROWS = listOf(
    "..BBBB....BBBB..",
    ".BOOOOB..BOOOOB.",
    "BOLHPOB..BOPSSOB",
    "BOLHHPPOOPPPSSOB",
    "BOLHHPPOPPPPPSOB",
    "BOLHPOPPPPPPPSOB",
    ".BOLHPPPPPPPSOB.",
    ".BOPPPPPPPPPSOB.",
    "..BOPPPPPPPSOB..",
    "..BOPPPPPPSSOB..",
    "...BOPPPPSSOB...",
    "....BOPPSSOB....",
    ".....BOPSOB.....",
    "......BOOB......",
    ".......BB.......",
    "................"
)

// 2. Sparkle: 15 x 15 grid
private val SPARKLE_ROWS = listOf(
    ".......B.......",
    "......BOB......",
    "......BOB......",
    ".....BOPOB.....",
    ".....BOPOB.....",
    "....BOLPLOB....",
    ".BOPLPOHOPLPOB.",
    "BOPPPLLHLLPPPOB",
    ".BOPLPOHOPLPOB.",
    "....BOLPLOB....",
    ".....BOPOB.....",
    ".....BOPOB.....",
    "......BOB......",
    "......BOB......",
    ".......B......."
)

// 3. Flower: 17 x 17 grid
private val FLOWER_ROWS = listOf(
    "......BBBBB......",
    ".....BOOOOOB.....",
    "....BOPLHPPOB....",
    "...BOOPPPPPOOB...",
    ".BBBOOPPPPPOOBBB.",
    ".BOOPPPPOPPPPOOB.",
    "BOOPLHPOOOPHLPOOB",
    "BOPPPPOOCYCOOPPPPOB",
    "BOPPPPOOKYKOOPPPPOB",
    "BOPPPPOOCYCOOPPPPOB",
    "BOPPOOOOOOOOOPOOB",
    "..BOOPPPPPPPPPOOB..",
    ".BBOPLHPPPLHPOBB.",
    "..BOOPPPPPPPPPOOB..",
    "...BBOOPPPPPOOBB...",
    ".....BBOOOOBB.....",
    "......BBBBB......"
)

// pixel-art heart sticker with die-cut white border and highlight reflection
@Composable
fun HeartSticker(
    size: Dp = 42.dp,
    color: Color = Color(0xFFFF8FCB),
    rotation: Float = 0f,
    modifier: Modifier = Modifier
) {
    val runs = remember(color) {
        val outline = color.outlineTone()
        val shadow = color.darker(0.80f)
        val highlight = color.lighter(0.35f)
        runsFromRows(HEART_ROWS) { ch ->
            when (ch) {
                'B' -> Color.White
                'O' -> outline
                'P' -> color
                'S' -> shadow
                'L' -> highlight
                'H' -> Color.White
                else -> null
            }
        }
    }

    Canvas(
        modifier = modifier
            .size(size)
            .rotate(rotation)
    ) {
        drawPixelSprite(runs, 16, 16)
    }
}

// pixel-art 4-pointed sparkle sticker
@Composable
fun SparkleSticker(
    size: Dp = 36.dp,
    color: Color = Color(0xFFE675FF),
    rotation: Float = 0f,
    modifier: Modifier = Modifier
) {
    val runs = remember(color) {
        val outline = color.outlineTone()
        val highlight = color.lighter(0.35f)
        runsFromRows(SPARKLE_ROWS) { ch ->
            when (ch) {
                'B' -> Color.White
                'O' -> outline
                'P' -> color
                'L' -> highlight
                'H' -> Color.White
                else -> null
            }
        }
    }

    Canvas(
        modifier = modifier
            .size(size)
            .rotate(rotation)
    ) {
        drawPixelSprite(runs, 15, 15)
    }
}

// pixel-art 5-petal flower sticker with contrasting center
@Composable
fun FlowerSticker(
    size: Dp = 42.dp,
    petalColor: Color = Color(0xFFFFB6DD),
    centerColor: Color = Color(0xFFE675FF),
    rotation: Float = 0f,
    modifier: Modifier = Modifier
) {
    val runs = remember(petalColor, centerColor) {
        val outline = petalColor.outlineTone()
        val shadow = petalColor.darker(0.80f)
        val highlight = petalColor.lighter(0.35f)
        val centerShadow = centerColor.darker(0.75f)
        val centerHighlight = centerColor.lighter(0.35f)
        runsFromRows(FLOWER_ROWS) { ch ->
            when (ch) {
                'B' -> Color.White
                'O' -> outline
                'P' -> petalColor
                'S' -> shadow
                'L' -> highlight
                'C' -> centerColor
                'K' -> centerShadow
                'Y' -> centerHighlight
                'H' -> Color.White
                else -> null
            }
        }
    }

    Canvas(
        modifier = modifier
            .size(size)
            .rotate(rotation)
    ) {
        drawPixelSprite(runs, 17, 17)
    }
}
