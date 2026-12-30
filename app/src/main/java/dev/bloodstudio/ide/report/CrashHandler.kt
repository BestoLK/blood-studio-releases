package dev.bloodstudio.ide.report

import android.content.Context

/** Saves uncaught exceptions with full device context so the next launch can offer a GitHub report. */
object CrashHandler {
    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val report = BugReporter.crashReport(app, thread, throwable)
                BugReporter.saveCrashReport(app, report)
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }
}
