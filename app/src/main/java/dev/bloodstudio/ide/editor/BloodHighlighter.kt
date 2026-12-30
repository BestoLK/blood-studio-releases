package dev.bloodstudio.ide.editor

import android.text.Editable
import android.text.Spanned
import android.text.style.ForegroundColorSpan

enum class TokenType {
    COMMENT,
    DOC_COMMENT,
    KEYWORD_CONTROL,
    KEYWORD_OTHER,
    STORAGE_TYPE,
    STORAGE_MODIFIER,
    STRING,
    CHAR,
    NUMBER,
    TYPE_NAME,
    FUNCTION_CALL,
    VARIANT,
    CONSTANT,
    SELF,
    ATTRIBUTE,
    OPERATOR,
}

data class Token(val start: Int, val end: Int, val type: TokenType)

/**
 * Editor colours for the Blood syntax. Scopes mirror the official TextMate grammar in
 * anomalyco/blood (editors/textmate/blood.tmLanguage.json), which is MIT licensed.
 */
data class BloodPalette(
    val background: Int,
    val foreground: Int,
    val gutterForeground: Int,
    val gutterBackground: Int,
    val comment: Int,
    val docComment: Int,
    val keywordControl: Int,
    val keywordOther: Int,
    val storageType: Int,
    val storageModifier: Int,
    val string: Int,
    val number: Int,
    val typeName: Int,
    val functionCall: Int,
    val variant: Int,
    val constant: Int,
    val attribute: Int,
    val operator: Int,
) {
    fun colorFor(type: TokenType): Int = when (type) {
        TokenType.COMMENT -> comment
        TokenType.DOC_COMMENT -> docComment
        TokenType.KEYWORD_CONTROL -> keywordControl
        TokenType.KEYWORD_OTHER -> keywordOther
        TokenType.STORAGE_TYPE -> storageType
        TokenType.STORAGE_MODIFIER -> storageModifier
        TokenType.STRING, TokenType.CHAR -> string
        TokenType.NUMBER -> number
        TokenType.TYPE_NAME -> typeName
        TokenType.FUNCTION_CALL -> functionCall
        TokenType.VARIANT -> variant
        TokenType.CONSTANT -> constant
        TokenType.SELF -> keywordControl
        TokenType.ATTRIBUTE -> attribute
        TokenType.OPERATOR -> operator
    }

    companion object {
        val DARK = BloodPalette(
            background = 0xFF0B0D12.toInt(),
            foreground = 0xFFE7EAF0.toInt(),
            gutterForeground = 0xFF4B5462.toInt(),
            gutterBackground = 0xFF080A0E.toInt(),
            comment = 0xFF5C6675.toInt(),
            docComment = 0xFF7D8797.toInt(),
            keywordControl = 0xFFC792EA.toInt(),
            keywordOther = 0xFFF78C6C.toInt(),
            storageType = 0xFFFFCB6B.toInt(),
            storageModifier = 0xFFFF5370.toInt(),
            string = 0xFFC3E88D.toInt(),
            number = 0xFFF78C6C.toInt(),
            typeName = 0xFFFFCB6B.toInt(),
            functionCall = 0xFF82AAFF.toInt(),
            variant = 0xFF89DDFF.toInt(),
            constant = 0xFFF78C6C.toInt(),
            attribute = 0xFF89DDFF.toInt(),
            operator = 0xFFA6ACCD.toInt(),
        )

        val LIGHT = BloodPalette(
            background = 0xFFFFFFFF.toInt(),
            foreground = 0xFF1F2430.toInt(),
            gutterForeground = 0xFF9AA3B2.toInt(),
            gutterBackground = 0xFFF3F5F8.toInt(),
            comment = 0xFF6E7781.toInt(),
            docComment = 0xFF57606A.toInt(),
            keywordControl = 0xFFA626A4.toInt(),
            keywordOther = 0xFF986801.toInt(),
            storageType = 0xFFC18401.toInt(),
            storageModifier = 0xFFE45649.toInt(),
            string = 0xFF50A14F.toInt(),
            number = 0xFF986801.toInt(),
            typeName = 0xFFC18401.toInt(),
            functionCall = 0xFF4078F2.toInt(),
            variant = 0xFF0184BC.toInt(),
            constant = 0xFF986801.toInt(),
            attribute = 0xFF0184BC.toInt(),
            operator = 0xFF383A42.toInt(),
        )
    }
}

/**
 * Pure tokenizer for Blood source. `//` and `///` are the only comment forms (the language
 * refuses `/* */`), so line comments are the only comment form scanned.
 */
object BloodHighlighter {
    private val STORAGE_TYPE = setOf(
        "fn", "struct", "enum", "trait", "impl", "service", "layer", "bundle", "type",
        "test", "prop", "namespace",
    )
    private val STORAGE_MODIFIER = setOf(
        "pub", "priv", "mut", "move", "view", "linear", "shareable", "extern", "default", "dyn",
    )
    private val KEYWORD_CONTROL = setOf(
        "if", "else", "match", "loop", "while", "for", "in", "continue", "return", "break",
        "try", "catch", "defer", "errdefer", "provide",
    )
    private val KEYWORD_OTHER = setOf(
        "let", "const", "requires", "ensures", "needs", "fails", "where", "from", "is",
        "assert", "fail", "quote",
    )
    private val CONSTANTS = setOf("true", "false")
    private val SCALAR_TYPES = setOf(
        "bool", "str", "u8", "u16", "u32", "u64", "i8", "i16", "i32", "i64", "f16", "f32", "f64",
    )
    private val NUMBER = Regex(
        "0[xX][0-9a-fA-F][0-9a-fA-F_]*" +
            "|0[oO][0-7][0-7_]*" +
            "|0[bB][01][01_]*" +
            "|[0-9][0-9_]*(?:\\.[0-9][0-9_]*)?" +
            "(?:[eE][+-]?[0-9][0-9_]*)?" +
            "(?:u8|u16|u32|u64|i8|i16|i32|i64|f16|f32|f64)?",
    )
    private const val OPERATOR_CHARS = "->=>==!=<=>=<<>>&&||??..+-*/%&|^!~=<>.?"

    /** Words offered by the editor's heuristic autocompletion (not LSP). */
    val completionKeywords: List<String> =
        (STORAGE_TYPE + STORAGE_MODIFIER + KEYWORD_CONTROL + KEYWORD_OTHER + CONSTANTS + SCALAR_TYPES +
            setOf("self", "Self", "simd", "buf")).sorted()

    fun tokenize(source: CharSequence): List<Token> {
        val out = ArrayList<Token>()
        val n = source.length
        var i = 0
        while (i < n) {
            val c = source[i]
            when {
                c == '/' && i + 1 < n && source[i + 1] == '/' -> {
                    val doc = i + 2 < n && source[i + 2] == '/'
                    var j = i
                    while (j < n && source[j] != '\n') j++
                    out.add(Token(i, j, if (doc) TokenType.DOC_COMMENT else TokenType.COMMENT))
                    i = j
                }

                c == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' &&
                    onlyWhitespaceSinceLineStart(source, i) -> {
                    val end = scanBlockString(source, i + 3)
                    out.add(Token(i, end, TokenType.STRING))
                    i = end
                }

                c == '"' -> i = scanString(source, i, i, 0, out)

                c == 'r' && isRawStringStart(source, i) && !isIdentPart(prevChar(source, i)) -> {
                    var hashes = 0
                    var q = i + 1
                    while (q < n && source[q] == '#') {
                        hashes++
                        q++
                    }
                    i = scanString(source, i, q, hashes, out)
                }

                (c == 'b' || c == 'c') && i + 1 < n && source[i + 1] == '"' &&
                    !isIdentPart(prevChar(source, i)) -> {
                    i = scanString(source, i, i + 1, 0, out)
                }

                c == 'r' && i + 2 < n && source[i + 1] == '#' && isIdentStart(source[i + 2]) &&
                    !isIdentPart(prevChar(source, i)) -> {
                    var j = i + 2
                    while (j < n && isIdentPart(source[j])) j++
                    i = j
                }

                c == '\'' -> {
                    var j = i + 1
                    while (j < n) {
                        val d = source[j]
                        if (d == '\\' && j + 1 < n) {
                            j += 2
                            continue
                        }
                        if (d == '\'') {
                            j++
                            break
                        }
                        if (d == '\n') break
                        j++
                    }
                    out.add(Token(i, j, TokenType.CHAR))
                    i = j
                }

                c == '@' && i + 1 < n && (isIdentStart(source[i + 1]) || source[i + 1] == '#') -> {
                    var j = i + 1
                    if (source[j] == '#') j++
                    while (j < n && isIdentPart(source[j])) j++
                    while (j + 1 < n && source[j] == '.' && isIdentStart(source[j + 1])) {
                        j++
                        while (j < n && isIdentPart(source[j])) j++
                    }
                    out.add(Token(i, j, TokenType.ATTRIBUTE))
                    i = j
                }

                c == '.' && i + 1 < n && source[i + 1].isUpperCase() -> {
                    var j = i + 1
                    while (j < n && isIdentPart(source[j])) j++
                    out.add(Token(i, j, TokenType.VARIANT))
                    i = j
                }

                c.isDigit() -> {
                    val m = NUMBER.matchAt(source, i)
                    if (m != null) {
                        var end = m.range.last + 1
                        if (end < n && isIdentPart(source[end])) {
                            // Not a valid literal (e.g. `123abc`): leave it uncoloured.
                            while (end < n && isIdentPart(source[end])) end++
                            i = end
                        } else {
                            out.add(Token(i, end, TokenType.NUMBER))
                            i = end
                        }
                    } else {
                        i++
                    }
                }

                isIdentStart(c) -> {
                    var j = i + 1
                    while (j < n && isIdentPart(source[j])) j++
                    val word = source.subSequence(i, j).toString()
                    val type = classify(word, source, j)
                    if (type != null) out.add(Token(i, j, type))
                    i = j
                }

                c in OPERATOR_CHARS -> {
                    var j = i + 1
                    while (j < n && source[j] in OPERATOR_CHARS) j++
                    out.add(Token(i, j, TokenType.OPERATOR))
                    i = j
                }

                else -> i++
            }
        }
        return out
    }

    private fun classify(word: String, source: CharSequence, end: Int): TokenType? = when {
        word in STORAGE_TYPE -> TokenType.STORAGE_TYPE
        word in STORAGE_MODIFIER -> TokenType.STORAGE_MODIFIER
        word in KEYWORD_CONTROL -> TokenType.KEYWORD_CONTROL
        word in KEYWORD_OTHER -> TokenType.KEYWORD_OTHER
        word in CONSTANTS -> TokenType.CONSTANT
        word == "self" || word == "Self" -> TokenType.SELF
        word in SCALAR_TYPES -> TokenType.TYPE_NAME
        (word == "simd" || word == "buf") && nextNonSpace(source, end) == '<' -> TokenType.TYPE_NAME
        word[0].isUpperCase() -> TokenType.TYPE_NAME
        nextNonSpace(source, end) == '(' -> TokenType.FUNCTION_CALL
        else -> null
    }

    private fun scanString(
        source: CharSequence,
        tokenStart: Int,
        quoteIndex: Int,
        hashes: Int,
        out: MutableList<Token>,
    ): Int {
        val n = source.length
        var j = quoteIndex + 1
        while (j < n) {
            val c = source[j]
            if (hashes == 0 && c == '\\') {
                j += 2
                continue
            }
            if (c == '"') {
                var k = 0
                while (k < hashes && j + 1 + k < n && source[j + 1 + k] == '#') k++
                if (k == hashes) {
                    j = j + 1 + hashes
                    break
                }
            }
            if (hashes == 0 && c == '\n') break
            j++
        }
        val end = minOf(j, n)
        out.add(Token(tokenStart, end, TokenType.STRING))
        return end
    }

    private fun scanBlockString(source: CharSequence, from: Int): Int {
        val n = source.length
        var lineStart = from
        while (lineStart < n) {
            var lineEnd = lineStart
            while (lineEnd < n && source[lineEnd] != '\n') lineEnd++
            var k = lineStart
            while (k < lineEnd && (source[k] == ' ' || source[k] == '\t')) k++
            if (k + 2 < lineEnd && k + 2 < n && source[k] == '"' && source[k + 1] == '"' &&
                source[k + 2] == '"' && (k + 3 >= n || source[k + 3] != '"')
            ) {
                return k + 3
            }
            lineStart = lineEnd + 1
        }
        return n
    }

    private fun isRawStringStart(source: CharSequence, i: Int): Boolean {
        var q = i + 1
        while (q < source.length && source[q] == '#') q++
        return q < source.length && source[q] == '"'
    }

    private fun onlyWhitespaceSinceLineStart(source: CharSequence, i: Int): Boolean {
        var k = i - 1
        while (k >= 0 && source[k] != '\n') {
            if (source[k] != ' ' && source[k] != '\t') return false
            k--
        }
        return true
    }

    private fun nextNonSpace(source: CharSequence, from: Int): Char? {
        var k = from
        while (k < source.length && (source[k] == ' ' || source[k] == '\t')) k++
        return if (k < source.length) source[k] else null
    }

    private fun prevChar(source: CharSequence, i: Int): Char? = if (i > 0) source[i - 1] else null

    private fun isIdentStart(c: Char?): Boolean = c != null && (c == '_' || c.isLetter())

    private fun isIdentPart(c: Char?): Boolean = c != null && (c == '_' || c.isLetterOrDigit())
}

/** A highlighted diagnostic range in editor text (0-based UTF-16 offsets). */
data class EditorMarker(
    val start: Int,
    val end: Int,
    val severity: dev.bloodstudio.ide.compiler.BloodDiagnostic.Severity,
)

/**
 * Replaces syntax-colour spans on [editable] with the result of [BloodHighlighter.tokenize] and
 * paints diagnostic [markers] as translucent background ranges.
 */
fun applyBloodHighlighting(
    editable: Editable,
    palette: BloodPalette,
    markers: List<EditorMarker> = emptyList(),
) {
    for (span in editable.getSpans(0, editable.length, ForegroundColorSpan::class.java)) {
        editable.removeSpan(span)
    }
    for (span in editable.getSpans(0, editable.length, android.text.style.BackgroundColorSpan::class.java)) {
        editable.removeSpan(span)
    }
    for (token in BloodHighlighter.tokenize(editable)) {
        if (token.end <= token.start) continue
        editable.setSpan(
            ForegroundColorSpan(palette.colorFor(token.type)),
            token.start,
            token.end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
    for (marker in markers) {
        val start = marker.start.coerceIn(0, editable.length)
        val end = marker.end.coerceIn(0, editable.length)
        if (end <= start) continue
        val color = when (marker.severity) {
            dev.bloodstudio.ide.compiler.BloodDiagnostic.Severity.ERROR -> 0x40FF3B30
            dev.bloodstudio.ide.compiler.BloodDiagnostic.Severity.WARNING -> 0x40FFB300
            dev.bloodstudio.ide.compiler.BloodDiagnostic.Severity.INFO -> 0x3364B5F6
        }
        editable.setSpan(
            android.text.style.BackgroundColorSpan(color),
            start,
            end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
}
