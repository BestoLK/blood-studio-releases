package dev.bloodstudio.ide.editor

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.InputType
import android.text.Selection
import android.text.TextWatcher
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import java.util.ArrayDeque

/** EditText that reports scroll and selection changes so the gutter and status bar stay in sync. */
class CodeEditText(context: Context) : EditText(context) {
    var onScroll: (() -> Unit)? = null
    var onCursor: (() -> Unit)? = null

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScroll?.invoke()
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        onCursor?.invoke()
    }
}

/**
 * Blood code editor: line-number gutter, syntax highlighting (official TextMate scopes),
 * diagnostic markers, undo/redo, auto-indent, bracket auto-close, heuristic autocompletion,
 * find/replace helpers and configurable font size.
 */
class CodeEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    private val gutter = LineNumberView(context)
    val editText = CodeEditText(context)

    private var palette = BloodPalette.DARK
    private var highlighting = false
    private var internalChange = false
    private var markers: List<EditorMarker> = emptyList()

    private var fontSizeSp = 14f
    private var autoIndentEnabled = true
    private var autoCloseEnabled = true
    private var autocompleteEnabled = true

    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var lastText = ""

    // Last user-inserted character (captured in onTextChanged, consumed in afterTextChanged).
    private var lastChangeStart = -1
    private var lastChangeBefore = 0
    private var lastChangeCount = 0
    private var lastInsertedChar: Char? = null

    private var popup: PopupWindow? = null

    /** Called after every text change, whether from typing, undo, or [setContent]. */
    var onContentChanged: (() -> Unit)? = null

    /** Called with 1-based (line, column) whenever the caret moves. */
    var onCursorChanged: ((Int, Int) -> Unit)? = null

    init {
        orientation = HORIZONTAL

        editText.apply {
            setBackgroundColor(Color.TRANSPARENT)
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp)
            includeFontPadding = false
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setHorizontallyScrolling(false)
            setPadding(dp(10f).toInt(), dp(10f).toInt(), dp(10f).toInt(), dp(10f).toInt())
            setLineSpacing(0f, 1.0f)
        }

        addView(gutter, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        addView(editText, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))

        gutter.attach(editText, palette)
        editText.onScroll = { gutter.sync() }
        editText.onCursor = {
            val (line, col) = cursorPosition()
            onCursorChanged?.invoke(line + 1, col + 1)
        }
        editText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (internalChange) return
                lastChangeStart = start
                lastChangeBefore = before
                lastChangeCount = count
                lastInsertedChar = if (count == 1 && before == 0 && s != null && start < s.length) s[start] else null
            }

            override fun afterTextChanged(s: Editable?) {
                if (s == null) return
                if (!highlighting) highlightNow(s)
                editText.post { gutter.sync() }
                if (!internalChange) handleUserEdit(s)
                onContentChanged?.invoke()
            }
        })
        applyPalette(palette)
    }

    // ---- appearance --------------------------------------------------------------------------

    private fun highlightNow(s: Editable? = editText.text) {
        val text = s ?: return
        highlighting = true
        try {
            applyBloodHighlighting(text, palette, markers)
        } finally {
            highlighting = false
        }
    }

    fun applyPalette(p: BloodPalette) {
        palette = p
        setBackgroundColor(p.background)
        editText.setTextColor(p.foreground)
        editText.setHintTextColor(p.gutterForeground)
        gutter.applyPalette(p)
        highlightNow()
        gutter.sync()
    }

    fun setFontSize(sp: Float) {
        fontSizeSp = sp.coerceIn(10f, 26f)
        editText.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp)
        gutter.sync()
    }

    fun setEditorOptions(autoIndent: Boolean, autoClose: Boolean, autocomplete: Boolean) {
        autoIndentEnabled = autoIndent
        autoCloseEnabled = autoClose
        autocompleteEnabled = autocomplete
        if (!autocomplete) dismissAutocomplete()
    }

    /** Replaces diagnostic background markers and repaints the editor. */
    fun setMarkers(newMarkers: List<EditorMarker>) {
        markers = newMarkers
        highlightNow()
    }

    // ---- content & undo/redo -----------------------------------------------------------------

    fun setContent(content: String) {
        dismissAutocomplete()
        internalChange = true
        try {
            editText.setText(content)
            editText.setSelection(0)
        } finally {
            internalChange = false
        }
        undoStack.clear()
        redoStack.clear()
        lastText = content
        highlightNow()
        gutter.sync()
    }

    fun content(): String = editText.text?.toString() ?: ""

    fun canUndo(): Boolean = undoStack.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun undo() {
        if (undoStack.isEmpty()) return
        val current = editText.text?.toString() ?: ""
        redoStack.addLast(current)
        val previous = undoStack.removeLast()
        applySnapshot(previous)
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val current = editText.text?.toString() ?: ""
        undoStack.addLast(current)
        val next = redoStack.removeLast()
        applySnapshot(next)
    }

    private fun applySnapshot(text: String) {
        dismissAutocomplete()
        internalChange = true
        try {
            editText.setText(text)
            val pos = text.length.coerceAtLeast(0)
            editText.setSelection(pos)
        } finally {
            internalChange = false
        }
        lastText = text
        highlightNow()
        gutter.sync()
    }

    private fun pushUndo(before: String) {
        if (undoStack.size >= 60) undoStack.removeFirst()
        undoStack.addLast(before)
        redoStack.clear()
    }

    // ---- user edit handling (auto-indent, auto-close, undo, autocomplete) ---------------------

    private fun handleUserEdit(s: Editable) {
        val before = lastText
        val ch = lastInsertedChar
        val at = lastChangeStart
        lastInsertedChar = null
        val singleInsert = lastChangeCount == 1 && lastChangeBefore == 0 && ch != null && at >= 0

        if (singleInsert && ch != null) {
            if (autoIndentEnabled && ch == '\n') {
                applyAutoIndent(s, at)
            } else if (autoCloseEnabled && (ch == '(' || ch == '[' || ch == '{' || ch == '"')) {
                applyAutoClose(s, at, ch)
            }
        }

        val text = s.toString()
        if (text != before) {
            pushUndo(before)
            lastText = text
        }

        if (singleInsert && ch != null && (ch.isLetterOrDigit() || ch == '_')) {
            showAutocomplete(s)
        } else {
            dismissAutocomplete()
        }
    }

    private fun applyAutoIndent(s: Editable, newlineAt: Int) {
        var lineStart = 0
        if (newlineAt > 0) {
            val prevNl = s.lastIndexOf('\n', (newlineAt - 1).coerceAtLeast(0))
            lineStart = if (prevNl < 0) 0 else prevNl + 1
        }
        val prevLine = if (newlineAt > lineStart) s.subSequence(lineStart, newlineAt).toString() else ""
        val leading = prevLine.takeWhile { it == ' ' || it == '\t' }
        val trimmed = prevLine.trimEnd()
        val extra = if (trimmed.endsWith("{") || trimmed.endsWith("(") || trimmed.endsWith("[")) "    " else ""
        val indent = leading + extra
        val nextChar = if (newlineAt + 1 < s.length) s[newlineAt + 1] else null
        internalChange = true
        try {
            if (nextChar == '}' && indent.isNotEmpty()) {
                s.insert(newlineAt + 1, "\n$indent")
                Selection.setSelection(s, newlineAt + 1 + indent.length)
            } else if (indent.isNotEmpty()) {
                s.insert(newlineAt + 1, indent)
                Selection.setSelection(s, newlineAt + 1 + indent.length)
            } else {
                Selection.setSelection(s, newlineAt + 1)
            }
        } finally {
            internalChange = false
        }
    }

    private fun applyAutoClose(s: Editable, at: Int, open: Char) {
        val close = when (open) {
            '(' -> ')'
            '[' -> ']'
            '{' -> '}'
            '"' -> '"'
            else -> return
        }
        internalChange = true
        try {
            if (at + 1 < s.length && s[at + 1] == close) {
                Selection.setSelection(s, at + 1)
            } else {
                s.insert(at + 1, close.toString())
                Selection.setSelection(s, at + 1)
            }
        } finally {
            internalChange = false
        }
    }

    // ---- autocomplete (heuristic: document identifiers + Blood keywords) ---------------------

    private fun showAutocomplete(s: Editable) {
        if (!autocompleteEnabled) return
        val cursor = editText.selectionStart
        if (cursor <= 0 || editText.selectionEnd != cursor) {
            dismissAutocomplete()
            return
        }
        var start = cursor
        while (start > 0 && isIdentPart(s[start - 1])) start--
        val prefix = s.subSequence(start, cursor).toString()
        if (prefix.length < 2 || !isIdentStart(prefix[0])) {
            dismissAutocomplete()
            return
        }
        val words = LinkedHashSet<String>()
        for (k in BloodHighlighter.completionKeywords) {
            if (k.startsWith(prefix) && k != prefix) words.add(k)
        }
        var i = 0
        while (i < s.length) {
            if (isIdentStart(s[i])) {
                var j = i + 1
                while (j < s.length && isIdentPart(s[j])) j++
                if (j - i >= 2 && j - i <= 64) {
                    val w = s.subSequence(i, j).toString()
                    if (w.startsWith(prefix) && w != prefix) words.add(w)
                }
                i = j
            } else {
                i++
            }
        }
        val candidates = words.take(6)
        if (candidates.isEmpty()) {
            dismissAutocomplete()
            return
        }
        val layout = editText.layout ?: return
        val line = layout.getLineForOffset(cursor)
        val x = (layout.getPrimaryHorizontal(cursor) + editText.totalPaddingLeft - editText.scrollX).toInt()
        val y = (layout.getLineBottom(line) + editText.totalPaddingTop - editText.scrollY).toInt()

        val list = ListView(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, candidates)
            divider = null
            setBackgroundColor(0xFF1A1F29.toInt())
            // Never take focus away from the editor: a focusable popup closes the soft keyboard.
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        val popupWidth = dp(230f).toInt()
        // Non-focusable + INPUT_METHOD_NEEDED keeps the IME attached to the editor while the
        // suggestion list is visible; tapping a suggestion still reaches the ListView.
        val newPopup = PopupWindow(list, popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            isFocusable = false
            isTouchable = true
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NEEDED
            setBackgroundDrawable(ColorDrawable(0xFF2A313D.toInt()))
            elevation = dp(8f)
            setOnDismissListener { if (popup === this) popup = null }
        }
        list.setOnItemClickListener { _, _, position, _ ->
            val word = candidates.getOrNull(position) ?: return@setOnItemClickListener
            insertCompletion(start, cursor, word)
        }
        dismissAutocomplete()
        val loc = IntArray(2)
        editText.getLocationOnScreen(loc)
        popup = newPopup
        runCatching { newPopup.showAtLocation(editText, Gravity.TOP or Gravity.START, loc[0] + x, loc[1] + y) }
    }

    private fun insertCompletion(start: Int, end: Int, word: String) {
        val s = editText.text ?: return
        val before = s.toString()
        internalChange = true
        try {
            if (start >= 0 && end <= s.length && start <= end) {
                s.replace(start, end, word)
                Selection.setSelection(s, (start + word.length).coerceAtMost(s.length))
            }
        } finally {
            internalChange = false
        }
        val after = s.toString()
        if (after != before) {
            pushUndo(before)
            lastText = after
        }
        dismissAutocomplete()
        editText.requestFocus()
        highlightNow()
        gutter.sync()
    }

    fun dismissAutocomplete() {
        val p = popup
        popup = null
        runCatching { p?.dismiss() }
    }

    private fun isIdentStart(c: Char): Boolean = c == '_' || c.isLetter()
    private fun isIdentPart(c: Char): Boolean = c == '_' || c.isLetterOrDigit()

    // ---- caret & find/replace helpers --------------------------------------------------------

    /** Caret position as 0-based (line, UTF-16 column). */
    fun cursorPosition(): Pair<Int, Int> {
        val text = editText.text ?: return 0 to 0
        val sel = editText.selectionStart.coerceIn(0, text.length)
        var line = 0
        var lastNewline = -1
        for (i in 0 until sel) {
            if (text[i] == '\n') {
                line++
                lastNewline = i
            }
        }
        return line to (sel - lastNewline - 1)
    }

    /** Moves the caret to a 1-based [line] and [column] and scrolls it into view. */
    fun moveCursorTo(line: Int, column: Int) {
        val text = editText.text ?: return
        var offset = 0
        var currentLine = 1
        while (currentLine < line && offset < text.length) {
            val nl = text.indexOf('\n', offset)
            if (nl < 0) break
            offset = nl + 1
            currentLine++
        }
        var lineEnd = text.indexOf('\n', offset)
        if (lineEnd < 0) lineEnd = text.length
        val target = (offset + (column - 1).coerceAtLeast(0)).coerceIn(offset, lineEnd)
        editText.requestFocus()
        editText.setSelection(target.coerceIn(0, text.length))
        editText.bringPointIntoView(target.coerceIn(0, text.length))
    }

    /** Selects the next occurrence of [query] starting at [from] (wraps around). Returns its start or -1. */
    fun findNext(query: String, from: Int, matchCase: Boolean = false): Int {
        val text = editText.text?.toString() ?: return -1
        if (query.isEmpty()) return -1
        val hay = if (matchCase) text else text.lowercase()
        val needle = if (matchCase) query else query.lowercase()
        if (needle.length > hay.length) return -1
        var idx = hay.indexOf(needle, from.coerceIn(0, hay.length))
        if (idx < 0) idx = hay.indexOf(needle, 0)
        if (idx >= 0) {
            editText.requestFocus()
            editText.setSelection(idx, (idx + query.length).coerceAtMost(text.length))
            editText.bringPointIntoView(idx)
        }
        return idx
    }

    fun countMatches(query: String, matchCase: Boolean = false): Int {
        val text = editText.text?.toString() ?: return 0
        if (query.isEmpty()) return 0
        val hay = if (matchCase) text else text.lowercase()
        val needle = if (matchCase) query else query.lowercase()
        var count = 0
        var idx = hay.indexOf(needle, 0)
        while (idx >= 0) {
            count++
            idx = hay.indexOf(needle, idx + needle.length.coerceAtLeast(1))
        }
        return count
    }

    fun selectionStart(): Int = editText.selectionStart
    fun selectionEnd(): Int = editText.selectionEnd

    /** Replaces [start]..[end] with [replacement] (undoable). */
    fun replaceRange(start: Int, end: Int, replacement: String) {
        val s = editText.text ?: return
        val a = minOf(start, end).coerceIn(0, s.length)
        val b = maxOf(start, end).coerceIn(0, s.length)
        if (a == b) return
        val before = s.toString()
        internalChange = true
        try {
            s.replace(a, b, replacement)
            Selection.setSelection(s, (a + replacement.length).coerceAtMost(s.length))
        } finally {
            internalChange = false
        }
        val after = s.toString()
        if (after != before) {
            pushUndo(before)
            lastText = after
        }
        dismissAutocomplete()
        highlightNow()
        gutter.sync()
    }

    fun replaceAll(query: String, replacement: String, matchCase: Boolean = false): Int {
        val s = editText.text ?: return 0
        if (query.isEmpty()) return 0
        val before = s.toString()
        val regex = Regex(Regex.escape(query), if (matchCase) emptySet() else setOf(RegexOption.IGNORE_CASE))
        val matches = regex.findAll(before).count()
        if (matches == 0) return 0
        val after = regex.replace(before, Regex.escapeReplacement(replacement))
        internalChange = true
        try {
            s.replace(0, s.length, after)
        } finally {
            internalChange = false
        }
        pushUndo(before)
        lastText = s.toString()
        dismissAutocomplete()
        highlightNow()
        gutter.sync()
        return matches
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
