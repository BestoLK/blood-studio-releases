package dev.bloodstudio.ide.update

import android.content.Intent
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.BulletSpan
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.graphics.Typeface
import android.view.View

data class MarkdownPalette(
    val text: Int,
    val muted: Int,
    val accent: Int,
    val codeText: Int,
    val codeBackground: Int,
)

/**
 * Small offline Markdown renderer for GitHub release notes and in-app messages.
 * Supports headings, bold, italic, inline code, fenced code blocks, bullet/numbered lists,
 * links, horizontal rules and paragraphs.
 */
object MarkdownRenderer {

    private val HEADING = Regex("^(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val BULLET = Regex("^\\s*[-*+]\\s+(.*)$")
    private val NUMBERED = Regex("^\\s*(\\d+)[.)]\\s+(.*)$")
    private val RULE = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")

    fun render(markdown: String, palette: MarkdownPalette, density: Float): CharSequence {
        val out = SpannableStringBuilder()
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val dp = { value: Int -> (value * density + 0.5f).toInt() }
        var i = 0
        var inList = false

        fun blockGap() {
            if (out.isEmpty()) return
            if (out.length >= 2 && out[out.length - 1] == '\n' && out[out.length - 2] == '\n') return
            if (out[out.length - 1] == '\n') out.append('\n') else out.append("\n\n")
        }

        while (i < lines.size) {
            val raw = lines[i]
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                inList = false
                i++
                continue
            }

            if (trimmed.startsWith("```")) {
                inList = false
                i++
                val code = StringBuilder()
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[i])
                    i++
                }
                if (i < lines.size) i++
                blockGap()
                val start = out.length
                out.append(code.toString())
                val end = out.length
                if (end > start) {
                    out.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(RelativeSizeSpan(0.88f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(ForegroundColorSpan(palette.codeText), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(BackgroundColorSpan(palette.codeBackground), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(LeadingMarginSpan.Standard(dp(10)), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                out.append('\n')
                continue
            }

            val heading = HEADING.matchEntire(trimmed)
            if (heading != null) {
                inList = false
                blockGap()
                val level = heading.groupValues[1].length
                val text = heading.groupValues[2].trim()
                val start = out.length
                appendInline(out, text, palette, density, bold = true)
                val end = out.length
                if (end > start) {
                    out.setSpan(
                        RelativeSizeSpan(
                            when (level) {
                                1 -> 1.35f
                                2 -> 1.22f
                                3 -> 1.1f
                                else -> 1.02f
                            },
                        ),
                        start,
                        end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    out.setSpan(
                        ForegroundColorSpan(if (level <= 2) palette.accent else palette.text),
                        start,
                        end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                out.append('\n')
                i++
                continue
            }

            if (RULE.matches(trimmed)) {
                inList = false
                blockGap()
                val start = out.length
                out.append("────────────")
                out.setSpan(
                    ForegroundColorSpan(palette.muted),
                    start,
                    out.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                out.append('\n')
                i++
                continue
            }

            val bullet = BULLET.matchEntire(raw)
            if (bullet != null) {
                if (!inList) {
                    blockGap()
                    inList = true
                }
                val content = bullet.groupValues[1].trim()
                val start = out.length
                appendInline(out, content, palette, density)
                val end = out.length
                if (end > start) {
                    out.setSpan(BulletSpan(dp(6), palette.accent), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                out.append('\n')
                i++
                continue
            }

            val numbered = NUMBERED.matchEntire(raw)
            if (numbered != null) {
                if (!inList) {
                    blockGap()
                    inList = true
                }
                val num = numbered.groupValues[1]
                val content = numbered.groupValues[2].trim()
                val start = out.length
                out.append("$num. ")
                appendInline(out, content, palette, density)
                val end = out.length
                out.setSpan(
                    LeadingMarginSpan.Standard(dp(18)),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                out.append('\n')
                i++
                continue
            }

            // Plain paragraph: join consecutive non-block lines with spaces.
            inList = false
            val paragraph = ArrayList<String>()
            while (i < lines.size) {
                val line = lines[i]
                val t = line.trim()
                if (t.isEmpty() || t.startsWith("```") || HEADING.matches(t) ||
                    RULE.matches(t) || BULLET.matches(line) || NUMBERED.matches(line)
                ) {
                    break
                }
                paragraph.add(t)
                i++
            }
            if (paragraph.isNotEmpty()) {
                blockGap()
                appendInline(out, paragraph.joinToString(" "), palette, density)
                out.append('\n')
            } else {
                // Defensive fallback in case a line matched no handler.
                i++
            }
        }

        while (out.isNotEmpty() && out[out.length - 1] == '\n') {
            out.delete(out.length - 1, out.length)
        }
        return out
    }

    private fun appendInline(
        out: SpannableStringBuilder,
        text: String,
        palette: MarkdownPalette,
        density: Float,
        bold: Boolean = false,
        italic: Boolean = false,
    ) {
        val allStart = out.length
        var i = 0
        while (i < text.length) {
            val c = text[i]

            if (c == '\\' && i + 1 < text.length && text[i + 1] in "\\`*_{}[]()#+-.!") {
                out.append(text[i + 1])
                i += 2
                continue
            }

            if (text.startsWith("**", i) || text.startsWith("__", i)) {
                val delim = text.substring(i, i + 2)
                val close = text.indexOf(delim, i + 2)
                if (close > i + 2) {
                    appendInline(
                        out,
                        text.substring(i + 2, close),
                        palette,
                        density,
                        bold = true,
                        italic = italic,
                    )
                    i = close + 2
                    continue
                }
            }

            if (c == '*' && !text.startsWith("**", i)) {
                val close = text.indexOf('*', i + 1)
                if (close > i + 1) {
                    appendInline(
                        out,
                        text.substring(i + 1, close),
                        palette,
                        density,
                        bold = bold,
                        italic = true,
                    )
                    i = close + 1
                    continue
                }
            }

            if (c == '`') {
                val close = text.indexOf('`', i + 1)
                if (close > i + 1) {
                    val start = out.length
                    out.append(text, i + 1, close)
                    val end = out.length
                    if (end > start) {
                        out.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        out.setSpan(RelativeSizeSpan(0.92f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        out.setSpan(
                            ForegroundColorSpan(palette.codeText),
                            start,
                            end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                        out.setSpan(
                            BackgroundColorSpan(palette.codeBackground),
                            start,
                            end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                    }
                    i = close + 1
                    continue
                }
            }

            if (c == '[') {
                val closeBracket = text.indexOf(']', i + 1)
                if (closeBracket > i + 1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
                    val closeParen = text.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket + 2) {
                        val label = text.substring(i + 1, closeBracket)
                        val url = text.substring(closeBracket + 2, closeParen).trim()
                        val start = out.length
                        appendInline(out, label, palette, density, bold = bold, italic = italic)
                        val end = out.length
                        if (url.isNotEmpty() && end > start) {
                            out.setSpan(
                                object : ClickableSpan() {
                                    override fun onClick(widget: View) {
                                        runCatching {
                                            widget.context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(url)),
                                            )
                                        }
                                    }

                                    override fun updateDrawState(ds: TextPaint) {
                                        super.updateDrawState(ds)
                                        ds.color = palette.accent
                                        ds.isUnderlineText = true
                                    }
                                },
                                start,
                                end,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                        i = closeParen + 1
                        continue
                    }
                }
            }

            out.append(c)
            i++
        }
        if (out.length > allStart) {
            if (bold) {
                out.setSpan(
                    StyleSpan(Typeface.BOLD),
                    allStart,
                    out.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            if (italic) {
                out.setSpan(
                    StyleSpan(Typeface.ITALIC),
                    allStart,
                    out.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }
    }
}
