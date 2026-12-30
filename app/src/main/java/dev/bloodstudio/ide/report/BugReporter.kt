package dev.bloodstudio.ide.report

import android.content.Context
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

data class CrashReport(val title: String, val body: String)

/** Builds bug/crash reports with device context and GitHub issue links. */
object BugReporter {
    const val PUBLIC_ISSUES_URL = "https://github.com/BestoLK/blood-studio-releases/issues/new"
    private const val CRASH_FILE = "last_crash.txt"
    private const val MAX_URL_BODY = 4800
    private const val MAX_TRACE = 12000

    fun versionName(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
    } catch (_: Exception) {
        "unknown"
    }

    fun versionCode(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toString()
    } catch (_: Exception) {
        "unknown"
    }

    private fun deviceName(): String {
        val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        return when {
            model.isEmpty() -> manufacturer.ifEmpty { "unknown device" }
            manufacturer.isEmpty() || model.lowercase().startsWith(manufacturer.lowercase()) -> model
            else -> "$manufacturer $model"
        }
    }

    /** Markdown environment block automatically included in every issue. */
    fun deviceSummary(context: Context): String = buildString {
        appendLine("- **App:** Blood Studio ${versionName(context)} (build ${versionCode(context)})")
        appendLine("- **Android:** ${Build.VERSION.RELEASE ?: "?"} (API ${Build.VERSION.SDK_INT})")
        appendLine("- **Device:** ${deviceName()}")
        appendLine("- **ABI:** ${Build.SUPPORTED_ABIS.joinToString(", ").ifEmpty { Build.CPU_ABI ?: "unknown" }}")
    }

    fun environmentLine(context: Context): String =
        "Blood Studio ${versionName(context)} (${versionCode(context)}) · Android ${Build.VERSION.RELEASE} " +
            "(API ${Build.VERSION.SDK_INT}) · ${deviceName()} · ${Build.SUPPORTED_ABIS.joinToString("/")}"

    fun issueTemplate(context: Context): String = buildString {
        appendLine("### What happened")
        appendLine("<!-- Describe the bug clearly. Screenshots are welcome. -->")
        appendLine()
        appendLine("### Steps to reproduce")
        appendLine("1. ")
        appendLine("2. ")
        appendLine("3. ")
        appendLine()
        appendLine("### Expected behavior")
        appendLine()
        appendLine()
        appendLine("### Actual behavior")
        appendLine()
        appendLine()
        appendLine("### Logs / error output")
        appendLine("<!-- Paste OUTPUT/Problems text or any error message here, or write \"none\". -->")
        appendLine()
        appendLine("### Environment")
        append(deviceSummary(context))
    }

    fun crashReport(context: Context, thread: Thread, throwable: Throwable): CrashReport {
        val sw = StringWriter()
        PrintWriter(sw).use { throwable.printStackTrace(it) }
        val trace = sw.toString().trim().take(MAX_TRACE)
        val summary = throwable.javaClass.name +
            (throwable.message?.let { ": $it" } ?: "").replace('\n', ' ').take(120)
        val title = "Crash: $summary".take(140)
        val body = buildString {
            appendLine("### What happened")
            appendLine("Blood Studio crashed with `${throwable.javaClass.simpleName}` on thread `${thread.name}`.")
            appendLine("<!-- Add what you were doing right before the crash. -->")
            appendLine()
            appendLine("### Steps to reproduce")
            appendLine("1. ")
            appendLine("2. ")
            appendLine()
            appendLine("### Environment")
            append(deviceSummary(context))
            appendLine()
            appendLine("### Crash / stack trace")
            appendLine("```")
            appendLine(trace)
            appendLine("```")
        }
        return CrashReport(title, body)
    }

    /** Creates a prefilled GitHub issue URL; body is capped so the URL stays browser-friendly. */
    fun issueUrl(title: String, body: String): String {
        val cleanTitle = title.replace('\n', ' ').trim().take(120).ifEmpty { "Bug report" }
        val cappedBody = if (body.length > MAX_URL_BODY) {
            body.take(MAX_URL_BODY) + "\n\n… (truncated in URL — use Copy details for the full report)"
        } else {
            body
        }
        return Uri.parse(PUBLIC_ISSUES_URL).buildUpon()
            .appendQueryParameter("title", cleanTitle)
            .appendQueryParameter("body", cappedBody)
            .appendQueryParameter("labels", "bug")
            .build()
            .toString()
    }

    fun saveCrashReport(context: Context, report: CrashReport) {
        File(context.filesDir, CRASH_FILE).writeText(report.title.replace('\n', ' ') + "\n" + report.body)
    }

    /** Returns and clears the crash report saved by the previous session, if any. */
    fun consumeCrashReport(context: Context): CrashReport? {
        val file = File(context.filesDir, CRASH_FILE)
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull()
        runCatching { file.delete() }
        if (text.isNullOrBlank()) return null
        val title = text.substringBefore('\n').trim().ifEmpty { "Crash report" }
        val body = text.substringAfter('\n', "")
        if (body.isBlank()) return null
        return CrashReport(title, body)
    }
}
