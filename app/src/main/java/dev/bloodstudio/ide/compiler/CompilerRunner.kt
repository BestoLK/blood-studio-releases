package dev.bloodstudio.ide.compiler

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class CommandResult(
    val exitCode: Int,
    val output: String,
    val durationMs: Long,
) {
    val success: Boolean get() = exitCode == 0
}

data class BloodDiagnostic(
    val file: String?,
    val line: Int,
    val column: Int,
    val endLine: Int,
    val endColumn: Int,
    val message: String,
    val severity: Severity,
    val code: String? = null,
) {
    enum class Severity { ERROR, WARNING, INFO }
}

/**
 * Runs the bundled Blood compiler as a child process inside a project directory. Output is real
 * compiler output; there is no synthetic or cached verdict here.
 */
class CompilerRunner(private val toolchain: CompilerToolchain) {

    fun run(
        projectDir: File,
        args: List<String>,
        timeoutSeconds: Long = 300,
        onLine: ((String) -> Unit)? = null,
        onProcess: ((Process) -> Unit)? = null,
    ): CommandResult {
        if (!toolchain.available) {
            return CommandResult(-1, "Blood compiler unavailable: ${toolchain.unavailableReason}", 0)
        }
        val started = System.currentTimeMillis()
        val pb = ProcessBuilder(listOf(toolchain.compiler.path) + args)
        pb.directory(projectDir)
        pb.redirectErrorStream(true)
        val env = pb.environment()
        env.clear()
        env.putAll(toolchain.environment())

        val process = try {
            pb.start()
        } catch (e: Exception) {
            return CommandResult(
                -1,
                "Could not start Blood compiler: ${e.javaClass.simpleName}: ${e.message}",
                System.currentTimeMillis() - started,
            )
        }

        onProcess?.invoke(process)
        val output = StringBuilder()
        try {
            process.inputStream.bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    output.append(line).append('\n')
                    onLine?.invoke(line)
                }
            }
        } catch (_: Exception) {
            // Process was destroyed (timeout) while reading.
        }

        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            output.append("\n[timed out after ${timeoutSeconds}s]\n")
            return CommandResult(-1, output.toString(), System.currentTimeMillis() - started)
        }
        return CommandResult(process.exitValue(), output.toString(), System.currentTimeMillis() - started)
    }

    fun check(projectDir: File): CommandResult =
        run(projectDir, listOf("check", "--format=json"))

    fun test(projectDir: File): CommandResult =
        run(projectDir, listOf("test", "--engine", "vm"))

    fun lint(projectDir: File): CommandResult =
        run(projectDir, listOf("lint"))

    fun buildAndroid(projectDir: File, outFile: File, onProcess: ((Process) -> Unit)? = null): CommandResult {
        outFile.parentFile?.mkdirs()
        return run(
            projectDir,
            listOf("build", "--target", "android-arm64", "-o", outFile.path),
            timeoutSeconds = 600,
            onProcess = onProcess,
        )
    }
}

/**
 * Parses machine-readable (`--format=json`) and human Blood compiler diagnostics. The JSON schema
 * is the one rendered by `compiler/diag/render/json.blood` (`FaultJson`): `{ stage, item, why:
 * { kind, diags: [{ code, site: { file, line, col, text }, fix, args }], gap } }`. Lines that are
 * not JSON are matched against the usual `file:line:col: error: message` form.
 */
object DiagnosticsParser {
    private val TEXT_WITH_COL = Regex("""^(.+?):(\d+):(\d+):\s*(error|warning|note|info)?:?\s*(.*)$""")
    private val TEXT_WITH_LINE = Regex("""^(.+?):(\d+):\s*(error|warning|note|info):\s*(.*)$""")

    fun parse(output: String, projectRoot: File? = null): List<BloodDiagnostic> {
        val out = ArrayList<BloodDiagnostic>()
        val seen = HashSet<String>()
        for (rawLine in output.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("{")) {
                val parsed = parseJsonLine(line, projectRoot)
                if (parsed.isNotEmpty()) {
                    for (d in parsed) addUnique(out, seen, d)
                    continue
                }
            }
            parseTextLine(line, projectRoot)?.let { addUnique(out, seen, it) }
        }
        return out
    }

    private fun addUnique(out: MutableList<BloodDiagnostic>, seen: MutableSet<String>, d: BloodDiagnostic) {
        val key = "${d.file}:${d.line}:${d.column}:${d.code}:${d.message}"
        if (seen.add(key)) out.add(d)
    }

    private fun parseJsonLine(line: String, projectRoot: File?): List<BloodDiagnostic> {
        val obj = try {
            JSONObject(line)
        } catch (_: Exception) {
            return emptyList()
        }
        val result = ArrayList<BloodDiagnostic>()

        if (obj.has("error") && obj.optBoolean("ok", true).not()) {
            val message = obj.optString("error")
            if (message.isNotEmpty()) {
                result.add(
                    BloodDiagnostic(
                        file = null, line = 1, column = 1, endLine = 1, endColumn = 1,
                        message = message, severity = BloodDiagnostic.Severity.ERROR,
                    ),
                )
            }
            return result
        }

        // Real `blood check --format=json` report: { ok, stage, diagnostics: ["...", ...], ... }
        // where each diagnostic is the human block ("[check] rejected type_mismatch: ... at
        // file:line:col" followed by "  --> file:line:col" and a source excerpt).
        val reportDiagnostics = obj.optJSONArray("diagnostics")
        if (reportDiagnostics != null) {
            for (i in 0 until reportDiagnostics.length()) {
                val text = reportDiagnostics.optString(i)
                if (text.isNotEmpty()) {
                    parseReportDiagnostic(text, projectRoot)?.let { result.add(it) }
                }
            }
            return result
        }

        val why = obj.optJSONObject("why") ?: return result
        val kind = why.optString("kind")
        val item = obj.optString("item")
        val stage = obj.optString("stage")

        why.optJSONArray("diags")?.let { diags ->
            for (i in 0 until diags.length()) {
                val diag = diags.optJSONObject(i) ?: continue
                val code = diag.optString("code").takeIf { it.isNotEmpty() }
                val site = diag.optJSONObject("site")
                val fix = diag.optString("fix").takeIf { it.isNotEmpty() }
                val argsText = diagArgsText(diag.optJSONArray("args"))
                val message = buildString {
                    if (!item.isNullOrEmpty()) append(item).append(": ")
                    append(code ?: "diagnostic")
                    if (argsText.isNotEmpty()) append(" — ").append(argsText)
                    if (fix != null) append(" · fix: ").append(fix)
                }
                result.add(diagFromSite(site, code, message, BloodDiagnostic.Severity.ERROR, projectRoot))
            }
        }

        why.optJSONObject("gap")?.let { gap ->
            val feature = gap.optString("feature")
            val detail = gap.optString("detail")
            val fix = gap.optString("fix")
            val message = buildString {
                append("unsupported: ").append(feature)
                if (detail.isNotEmpty()) append(" — ").append(detail)
                if (fix.isNotEmpty()) append(" · fix: ").append(fix)
            }
            result.add(
                diagFromSite(
                    gap.optJSONObject("site"), "unsupported", message,
                    BloodDiagnostic.Severity.ERROR, projectRoot,
                ),
            )
        }

        if (result.isEmpty() && kind.isNotEmpty() && kind != "rejected") {
            val text = buildString {
                append(kind)
                if (item.isNotEmpty()) append(": ").append(item)
                if (stage.isNotEmpty()) append(" (").append(stage).append(")")
            }
            result.add(
                BloodDiagnostic(
                    file = null, line = 1, column = 1, endLine = 1, endColumn = 1,
                    message = text, severity = BloodDiagnostic.Severity.ERROR,
                ),
            )
        }
        return result
    }

    private fun diagFromSite(
        site: JSONObject?,
        code: String?,
        message: String,
        severity: BloodDiagnostic.Severity,
        projectRoot: File?,
    ): BloodDiagnostic {
        val file = site?.optString("file")?.takeIf { it.isNotEmpty() }
        val line = site?.optInt("line", 1)?.coerceAtLeast(1) ?: 1
        val col = site?.optInt("col", 1)?.coerceAtLeast(1) ?: 1
        val text = site?.optString("text")?.takeIf { it.isNotEmpty() }
        val (endLine, endCol) = if (text != null) {
            val lines = text.split('\n')
            if (lines.size == 1) line to (col + text.length) else (line + lines.size - 1) to (lines.last().length + 1)
        } else {
            line to (col + 1)
        }
        return BloodDiagnostic(
            file = normalizeFile(file, projectRoot),
            line = line,
            column = col,
            endLine = endLine,
            endColumn = endCol,
            message = message,
            severity = severity,
            code = code,
        )
    }

    private val ANSI = Regex("\u001B\\[[0-9;]*m")
    private val ARROW_LOC = Regex("""-->\s*(.+?):(\d+):(\d+)""")
    private val AT_LOC = Regex("""\bat\s+(\S+?):(\d+):(\d+)""")
    private val CODE_AFTER_REJECTED = Regex("""rejected\s+([A-Za-z_][A-Za-z0-9_]*)""")
    private val CODE_IN_BRACKETS = Regex("""^\[([A-Za-z_][A-Za-z0-9_]*)]""")

    private fun parseReportDiagnostic(rawText: String, projectRoot: File?): BloodDiagnostic? {
        val text = rawText.replace(ANSI, "").trim()
        if (text.isEmpty()) return null
        val lines = text.lines()
        val first = lines.first().trim()
        if (first.isEmpty()) return null

        var file: String? = null
        var line = 1
        var col = 1
        var found = false
        for (l in lines) {
            val m = ARROW_LOC.find(l)
            if (m != null) {
                file = m.groupValues[1]
                line = m.groupValues[2].toIntOrNull()?.coerceAtLeast(1) ?: 1
                col = m.groupValues[3].toIntOrNull()?.coerceAtLeast(1) ?: 1
                found = true
                break
            }
        }
        if (!found) {
            val m = AT_LOC.find(first)
            if (m != null) {
                file = m.groupValues[1]
                line = m.groupValues[2].toIntOrNull()?.coerceAtLeast(1) ?: 1
                col = m.groupValues[3].toIntOrNull()?.coerceAtLeast(1) ?: 1
            }
        }
        val code = CODE_AFTER_REJECTED.find(first)?.groupValues?.get(1)
            ?: CODE_IN_BRACKETS.find(first)?.groupValues?.get(1)
        val severity = if (first.startsWith("warning", ignoreCase = true) || first.contains(" warning", ignoreCase = true)) {
            BloodDiagnostic.Severity.WARNING
        } else {
            BloodDiagnostic.Severity.ERROR
        }
        return BloodDiagnostic(
            file = normalizeFile(file, projectRoot),
            line = line,
            column = col,
            endLine = line,
            endColumn = col + 1,
            message = first,
            severity = severity,
            code = code,
        )
    }

    private fun diagArgsText(args: JSONArray?): String {
        if (args == null) return ""
        val parts = ArrayList<String>()
        for (i in 0 until args.length()) {
            val a = args.optJSONObject(i) ?: continue
            val text = a.optString("text").takeIf { it.isNotEmpty() }
                ?: a.optString("ty").takeIf { it.isNotEmpty() }
                ?: if (a.has("value")) a.optLong("value").toString() else null
            if (text != null) parts.add(text)
        }
        return parts.joinToString(", ")
    }

    private fun parseTextLine(line: String, projectRoot: File?): BloodDiagnostic? {
        TEXT_WITH_COL.matchEntire(line)?.let { m ->
            val (file, ln, col, kind, msg) = m.destructured
            if (kind.isNotEmpty() || file.contains('.')) {
                val severity = when (kind.lowercase()) {
                    "warning" -> BloodDiagnostic.Severity.WARNING
                    "note", "info" -> BloodDiagnostic.Severity.INFO
                    else -> BloodDiagnostic.Severity.ERROR
                }
                val c = col.toIntOrNull()?.coerceAtLeast(1) ?: 1
                val l = ln.toIntOrNull()?.coerceAtLeast(1) ?: 1
                return BloodDiagnostic(
                    file = normalizeFile(file, projectRoot),
                    line = l, column = c, endLine = l, endColumn = c + 1,
                    message = msg.trim(), severity = severity,
                )
            }
        }
        TEXT_WITH_LINE.matchEntire(line)?.let { m ->
            val (file, ln, kind, msg) = m.destructured
            val severity = when (kind.lowercase()) {
                "warning" -> BloodDiagnostic.Severity.WARNING
                "note", "info" -> BloodDiagnostic.Severity.INFO
                else -> BloodDiagnostic.Severity.ERROR
            }
            val l = ln.toIntOrNull()?.coerceAtLeast(1) ?: 1
            return BloodDiagnostic(
                file = normalizeFile(file, projectRoot),
                line = l, column = 1, endLine = l, endColumn = 2,
                message = msg.trim(), severity = severity,
            )
        }
        return null
    }

    private fun normalizeFile(file: String?, projectRoot: File?): String? {
        if (file.isNullOrEmpty()) return null
        var f = file.replace('\\', '/')
        val root = projectRoot?.canonicalFile?.path?.replace('\\', '/')
        if (root != null) {
            if (f.startsWith("$root/")) f = f.removePrefix("$root/")
            val abs = File(f)
            if (abs.isAbsolute) {
                val rel = runCatching { abs.canonicalFile.relativeTo(projectRoot.canonicalFile).path }.getOrNull()
                if (rel != null && !rel.startsWith("..")) f = rel.replace('\\', '/')
            }
        }
        return f
    }
}
