package dev.bloodstudio.ide.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BloodHighlighterTest {

    private fun typeAt(source: String, index: Int): TokenType? =
        BloodHighlighter.tokenize(source).firstOrNull { index >= it.start && index < it.end }?.type

    @Test
    fun classifiesDeclarationAndTypes() {
        val src = "pub fn greet() -> str { \"hi\" }"
        assertEquals(TokenType.STORAGE_MODIFIER, typeAt(src, 0))
        assertEquals(TokenType.STORAGE_TYPE, typeAt(src, 4))
        assertEquals(TokenType.FUNCTION_CALL, typeAt(src, 7))
        assertEquals(TokenType.TYPE_NAME, typeAt(src, 18))
        assertEquals(TokenType.STRING, typeAt(src, 24))
    }

    @Test
    fun distinguishesLineAndDocComments() {
        val src = "// note\n/// docs\nlet x = 1"
        assertEquals(TokenType.COMMENT, typeAt(src, 0))
        assertEquals(TokenType.DOC_COMMENT, typeAt(src, 8))
        assertEquals(TokenType.KEYWORD_OTHER, typeAt(src, 18))
        assertEquals(TokenType.NUMBER, typeAt(src, 25))
    }

    @Test
    fun stringsHideKeywordsInsideThem() {
        val src = "let s = \"fn if while\"\nfn real() {}"
        assertEquals(TokenType.STRING, typeAt(src, 10))
        assertEquals(TokenType.STRING, typeAt(src, 14))
        assertEquals(TokenType.STORAGE_TYPE, typeAt(src, 23))
        assertEquals(TokenType.FUNCTION_CALL, typeAt(src, 26))
    }

    @Test
    fun rawStringsAreSingleTokens() {
        val src = "let s = r#\"// not a comment\"#"
        assertEquals(TokenType.STRING, typeAt(src, 8))
        assertEquals(TokenType.STRING, typeAt(src, 16))
    }

    @Test
    fun attributesVariantsAndConstants() {
        val src = "@derive(Eq)\nlet v = .Some(42u64)\nassert v is .Some(true)"
        assertEquals(TokenType.ATTRIBUTE, typeAt(src, 0))
        assertEquals(TokenType.TYPE_NAME, typeAt(src, 8))
        assertEquals(TokenType.KEYWORD_OTHER, typeAt(src, 14))
        assertEquals(TokenType.VARIANT, typeAt(src, 24))
        assertEquals(TokenType.NUMBER, typeAt(src, 30))
        assertEquals(TokenType.KEYWORD_OTHER, typeAt(src, 38))
        assertEquals(TokenType.CONSTANT, typeAt(src, 52))
    }

    @Test
    fun selfAndScalarTypes() {
        val src = "fn f(self: Self) -> bool { self.ok }"
        assertEquals(TokenType.SELF, typeAt(src, 7))
        assertEquals(TokenType.SELF, typeAt(src, 12))
        assertEquals(TokenType.TYPE_NAME, typeAt(src, 21))
        assertEquals(TokenType.SELF, typeAt(src, 30))
        assertNull(typeAt(src, 34))
    }

    @Test
    fun plainIdentifiersAreNotColoured() {
        assertNull(typeAt("foo bar", 0))
        assertNull(typeAt("foo bar", 4))
    }

    @Test
    fun operatorsAndCharLiterals() {
        val src = "let c = 'x'\nlet ok = a >= b && c"
        assertEquals(TokenType.CHAR, typeAt(src, 8))
        assertEquals(TokenType.OPERATOR, typeAt(src, 23))
        assertEquals(TokenType.OPERATOR, typeAt(src, 28))
    }

    @Test
    fun tokenRangesAreOrderedAndInBounds() {
        val src = "namespace hello\n\npub fn greet() -> str {\n    \"hello from hello\\n\"\n}\n"
        var previousEnd = 0
        for (token in BloodHighlighter.tokenize(src)) {
            assertEquals(true, token.start >= previousEnd)
            assertEquals(true, token.end > token.start)
            assertEquals(true, token.end <= src.length)
            previousEnd = token.end
        }
    }
}
