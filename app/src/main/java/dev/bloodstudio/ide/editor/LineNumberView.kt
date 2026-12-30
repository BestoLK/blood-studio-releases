package dev.bloodstudio.ide.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import android.widget.EditText
import kotlin.math.roundToInt

/**
 * Gutter that draws logical line numbers aligned with an [EditText]'s text layout, including
 * wrapped visual lines (a number is only drawn where a logical line starts).
 */
class LineNumberView(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }

    private var editor: EditText? = null
    private var scrollOffset = 0
    private var backgroundFill = 0
    private var numberColor = 0

    fun attach(edit: EditText, palette: BloodPalette) {
        editor = edit
        paint.textSize = edit.textSize
        paint.typeface = edit.typeface
        applyPalette(palette)
        sync()
    }

    fun applyPalette(palette: BloodPalette) {
        backgroundFill = palette.gutterBackground
        numberColor = palette.gutterForeground
        paint.color = numberColor
        invalidate()
    }

    /** Re-reads scroll position, text metrics and line count from the attached editor. */
    fun sync() {
        val edit = editor ?: return
        scrollOffset = edit.scrollY
        paint.textSize = edit.textSize
        val layout = edit.layout
        if (layout != null) {
            val digits = layout.lineCount.coerceAtLeast(1).toString().length
            val desired = (paint.measureText("9".repeat(digits)) + dp(16f)).roundToInt()
            if (layoutParams != null && layoutParams.width != desired) {
                layoutParams = layoutParams.apply { width = desired }
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(backgroundFill)
        val edit = editor ?: return
        val layout = edit.layout ?: return
        val text = layout.text ?: return
        val padTop = edit.paddingTop
        val padRight = dp(8f)
        val lineHeight = edit.lineHeight
        var number = 1
        for (i in 0 until layout.lineCount) {
            val start = layout.getLineStart(i)
            val logicalStart = i == 0 || (start > 0 && start - 1 < text.length && text[start - 1] == '\n')
            if (!logicalStart) continue
            val baseline = padTop + layout.getLineBaseline(i) - scrollOffset
            if (baseline >= -lineHeight && baseline <= height + lineHeight) {
                canvas.drawText(number.toString(), width - padRight, baseline.toFloat(), paint)
            }
            number++
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
