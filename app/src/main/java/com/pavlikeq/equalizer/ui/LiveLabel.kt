package com.pavlikeq.equalizer.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.TextUnit

/**
 * Keep the measured Text (including its accessibility semantics) in place during
 * scrubbing. Reading the transient value in draw avoids a text layout and parent
 * remeasure on each pointer event. Null restores the normal Compose text.
 */
@Composable
internal fun Modifier.liveLabel(
    color: Color,
    fontSize: TextUnit,
    bold: Boolean = false,
    label: () -> String?
): Modifier {
    val paint = remember(color, bold) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color.toArgb()
            textAlign = Paint.Align.CENTER
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }
    return drawWithContent {
        val text = label()
        if (text == null) {
            drawContent()
        } else {
            paint.textSize = fontSize.toPx()
            paint.textScaleX = 1f
            val width = paint.measureText(text)
            if (width > size.width && size.width > 0f) paint.textScaleX = size.width / width
            val baseline = center.y - (paint.ascent() + paint.descent()) / 2f
            drawContext.canvas.nativeCanvas.drawText(text, center.x, baseline, paint)
        }
    }
}
