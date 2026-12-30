package dev.bloodstudio.ide

import dev.bloodstudio.ide.compiler.BloodDiagnostic
import dev.bloodstudio.ide.compiler.DiagnosticsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DiagnosticsParserTest {

    @Test
    fun parsesFaultJsonDiags() {
        val line = """{"stage":"check","item":"demo.main","why":{"kind":"rejected","diags":[{"code":"E0200","site":{"kind":"text","file":"/proj/main.blood","line":5,"col":9,"lo":40,"hi":43,"text":"foo","form":"file"},"fix":"did you mean foo?","args":[{"kind":"word","text":"foo"}]}]},"notes":[],"blocked_callers":0}"""
        val diags = DiagnosticsParser.parse(line, File("/proj"))
        assertEquals(1, diags.size)
        val d = diags[0]
        assertEquals("main.blood", d.file)
        assertEquals(5, d.line)
        assertEquals(9, d.column)
        assertEquals(5, d.endLine)
        assertEquals(12, d.endColumn)
        assertEquals("E0200", d.code)
        assertEquals(BloodDiagnostic.Severity.ERROR, d.severity)
        assertTrue(d.message.contains("E0200"))
        assertTrue(d.message.contains("did you mean foo?"))
    }

    @Test
    fun parsesUnsupportedGap() {
        val line = """{"stage":"check","item":"demo.main","why":{"kind":"unsupported","gap":{"feature":"inline asm","site":{"kind":"whole"},"detail":"not on this target","fix":"remove it"}},"notes":[],"blocked_callers":0}"""
        val diags = DiagnosticsParser.parse(line)
        assertEquals(1, diags.size)
        assertTrue(diags[0].message.contains("unsupported"))
        assertTrue(diags[0].message.contains("inline asm"))
        assertEquals("unsupported", diags[0].code)
    }

    @Test
    fun parsesTextDiagnostics() {
        val output = "main.blood:3:7: error: unknown name `x`\nmain.blood:9: warning: unused value\nsome log line\n"
        val diags = DiagnosticsParser.parse(output, File("/proj"))
        assertEquals(2, diags.size)
        assertEquals("main.blood", diags[0].file)
        assertEquals(3, diags[0].line)
        assertEquals(7, diags[0].column)
        assertEquals("unknown name `x`", diags[0].message)
        assertEquals(BloodDiagnostic.Severity.ERROR, diags[0].severity)
        assertEquals(BloodDiagnostic.Severity.WARNING, diags[1].severity)
        assertEquals(9, diags[1].line)
    }

    @Test
    fun parsesCheckReportJson() {
        val report = """{"route":"query-v2","stage":"check","ok":false,"diagnostics":["[check] rejected type_mismatch: expected `str`, found `u64` (demo.type_err) at main.blood:17:9 (expr 4)\n  --> main.blood:17:9\n   |\n17 |     s + 1"]}"""
        val diags = DiagnosticsParser.parse(report, File("/proj"))
        assertEquals(1, diags.size)
        val d = diags[0]
        assertEquals("main.blood", d.file)
        assertEquals(17, d.line)
        assertEquals(9, d.column)
        assertEquals("type_mismatch", d.code)
        assertTrue(d.message.contains("type_mismatch"))
        assertEquals(BloodDiagnostic.Severity.ERROR, d.severity)
    }

    @Test
    fun parsesLoadStageReportDiagnostic() {
        val report = """{"ok":false,"stage":"load","diagnostics":["[load] rejected unbound_name: missing_name (main.blood) at main.blood:16:13\n  --> main.blood:16:13\n   |\n16 |     let x = missing_name"]}"""
        val diags = DiagnosticsParser.parse(report)
        assertEquals(1, diags.size)
        assertEquals("unbound_name", diags[0].code)
        assertEquals(16, diags[0].line)
        assertEquals(13, diags[0].column)
    }

    @Test
    fun okReportHasNoDiagnostics() {
        assertEquals(0, DiagnosticsParser.parse("""{"ok":true,"stage":"check","diagnostics":[]}""").size)
    }

    @Test
    fun parsesJsonErrorObject() {
        val diags = DiagnosticsParser.parse("""{"ok":false,"error":"no workspace found"}""")
        assertEquals(1, diags.size)
        assertEquals("no workspace found", diags[0].message)
        assertNotNull(diags[0].severity)
    }

    @Test
    fun ignoresNonDiagnosticLines() {
        assertEquals(0, DiagnosticsParser.parse("Checking demo...\nok\n").size)
    }
}
