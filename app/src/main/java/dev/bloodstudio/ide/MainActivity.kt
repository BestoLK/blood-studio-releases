package dev.bloodstudio.ide

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Base64
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.bloodstudio.ide.compiler.BloodDiagnostic
import dev.bloodstudio.ide.compiler.CommandResult
import dev.bloodstudio.ide.compiler.CompilerRunner
import dev.bloodstudio.ide.compiler.CompilerToolchain
import dev.bloodstudio.ide.compiler.DiagnosticsParser
import dev.bloodstudio.ide.compiler.PackageManifestEditor
import dev.bloodstudio.ide.data.ProjectStore
import dev.bloodstudio.ide.editor.BloodPalette
import dev.bloodstudio.ide.editor.CodeEditorView
import dev.bloodstudio.ide.editor.EditorMarker
import dev.bloodstudio.ide.lsp.LspClient
import dev.bloodstudio.ide.lsp.LspDiagnostic
import dev.bloodstudio.ide.report.BugReporter
import dev.bloodstudio.ide.report.CrashHandler
import dev.bloodstudio.ide.report.CrashReport
import dev.bloodstudio.ide.terminal.TerminalSession
import dev.bloodstudio.ide.ui.FileAdapter
import dev.bloodstudio.ide.update.MarkdownPalette
import dev.bloodstudio.ide.update.MarkdownRenderer
import dev.bloodstudio.ide.update.ReleaseInfo
import dev.bloodstudio.ide.update.Updater
import dev.bloodstudio.ide.update.UpdateDownloader
import dev.bloodstudio.ide.ui.ProblemAdapter
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var store: ProjectStore
    private lateinit var editor: CodeEditorView
    private lateinit var fileList: ListView
    private lateinit var statusText: TextView
    private lateinit var compilerStatus: TextView

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var drawerProject: TextView

    private lateinit var bottomPanel: LinearLayout
    private lateinit var tabProblems: TextView
    private lateinit var tabOutput: TextView
    private lateinit var problemsList: ListView
    private lateinit var outputScroll: ScrollView
    private lateinit var outputText: TextView
    private lateinit var terminalOverlay: View
    private lateinit var terminalSubtitle: TextView
    private lateinit var terminalWeb: WebView
    private lateinit var keyCtrl: TextView
    private lateinit var keyAlt: TextView

    private lateinit var navProblemsIcon: ImageView
    private lateinit var navProblemsLabel: TextView
    private lateinit var navOutputIcon: ImageView
    private lateinit var navOutputLabel: TextView
    private lateinit var navTerminalIcon: ImageView
    private lateinit var navTerminalLabel: TextView
    private var currentTab: Tab = Tab.OUTPUT

    private lateinit var tabsScroll: View
    private lateinit var tabsRow: LinearLayout
    private lateinit var findBar: View
    private lateinit var findInput: EditText
    private lateinit var replaceInput: EditText
    private lateinit var findCount: TextView
    private val openFiles = ArrayList<File>()
    private val lspOpened = HashSet<String>()

    private var activeProcess: Process? = null
    @Volatile
    private var stopRequested = false
    private var running = false
    private var prefs: android.content.SharedPreferences? = null
    private var editorFontSize = 14f
    private var terminalFontSize = 13
    private var autoIndent = true
    private var autoClose = true
    private var autocompleteOn = true
    private var allowBeta = false
    private var cursorLine = 1
    private var cursorCol = 1

    private lateinit var busyOverlay: View
    private lateinit var busyText: TextView

    private lateinit var fileAdapter: FileAdapter
    private lateinit var problemsAdapter: ProblemAdapter

    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var toolchain: CompilerToolchain? = null

    @Volatile
    private var lsp: LspClient? = null
    private val lspProblems = HashMap<String, List<BloodDiagnostic>>()
    private val lspDocVersions = HashMap<String, Int>()
    private var lspActive = false

    private var palette: BloodPalette = BloodPalette.DARK
    private var project: File? = null
    private var currentFile: File? = null
    private var files: List<File> = emptyList()
    private var checkDiags: List<BloodDiagnostic> = emptyList()
    private var problems: List<BloodDiagnostic> = emptyList()
    private var dirty = false
    private var busy = false

    private var terminalSession: TerminalSession? = null
    private var terminalReady = false
    private var terminalCols = 80
    private var terminalRows = 24
    private var stickyCtrl = false
    private var stickyAlt = false
    private var terminalStartedFor: String? = null
    private var terminalStarting = false
    private val packageSearchRunnable = Runnable { runPackageSearch() }

    private val lspChangeRunnable = Runnable { pushLspChange() }

    private var pendingInstallApk: File? = null
    private var waitingInstallPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        CrashHandler.install(applicationContext)
        prefs = getSharedPreferences("settings", MODE_PRIVATE)
        allowBeta = prefs?.getBoolean("allow_beta", false) ?: false
        val savedTheme = prefs?.getString("theme", "system") ?: "system"
        val wantedMode = when (savedTheme) {
            "dark" -> AppCompatDelegate.MODE_NIGHT_YES
            "light" -> AppCompatDelegate.MODE_NIGHT_NO
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != wantedMode) {
            AppCompatDelegate.setDefaultNightMode(wantedMode)
        }
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setHomeAsUpIndicator(R.drawable.ic_menu)
        supportActionBar?.title = null
        supportActionBar?.subtitle = null

        drawerLayout = findViewById(R.id.drawerLayout)
        drawerProject = findViewById(R.id.drawerProject)
        editor = findViewById(R.id.editor)
        fileList = findViewById(R.id.fileList)
        statusText = findViewById(R.id.statusText)
        compilerStatus = findViewById(R.id.compilerStatus)
        bottomPanel = findViewById(R.id.bottomPanel)
        tabProblems = findViewById(R.id.tabProblems)
        tabOutput = findViewById(R.id.tabOutput)
        problemsList = findViewById(R.id.problemsList)
        outputScroll = findViewById(R.id.outputScroll)
        outputText = findViewById(R.id.outputText)
        terminalOverlay = findViewById(R.id.terminalOverlay)
        terminalSubtitle = findViewById(R.id.terminalSubtitle)
        terminalWeb = findViewById(R.id.terminalWeb)
        keyCtrl = findViewById(R.id.keyCtrl)
        keyAlt = findViewById(R.id.keyAlt)
        busyOverlay = findViewById(R.id.busyOverlay)
        busyText = findViewById(R.id.busyText)
        tabsScroll = findViewById(R.id.tabsScroll)
        tabsRow = findViewById(R.id.tabsRow)
        findBar = findViewById(R.id.findBar)
        findInput = findViewById(R.id.findInput)
        replaceInput = findViewById(R.id.replaceInput)
        findCount = findViewById(R.id.findCount)
        navProblemsIcon = findViewById(R.id.navProblemsIcon)
        navProblemsLabel = findViewById(R.id.navProblemsLabel)
        navOutputIcon = findViewById(R.id.navOutputIcon)
        navOutputLabel = findViewById(R.id.navOutputLabel)
        navTerminalIcon = findViewById(R.id.navTerminalIcon)
        navTerminalLabel = findViewById(R.id.navTerminalLabel)

        palette = if (isNightMode()) BloodPalette.DARK else BloodPalette.LIGHT
        editor.applyPalette(palette)
        editorFontSize = prefs?.getFloat("editor_font_size", 14f) ?: 14f
        terminalFontSize = prefs?.getInt("terminal_font_size", 13) ?: 13
        autoIndent = prefs?.getBoolean("auto_indent", true) ?: true
        autoClose = prefs?.getBoolean("auto_close", true) ?: true
        autocompleteOn = prefs?.getBoolean("autocomplete", true) ?: true
        editor.setFontSize(editorFontSize)
        editor.setEditorOptions(autoIndent, autoClose, autocompleteOn)
        editor.onCursorChanged = { line, col ->
            cursorLine = line
            cursorCol = col
            updateStatus()
        }
        editor.onContentChanged = {
            dirty = true
            updateStatus()
            scheduleLspChange()
            if (findBar.visibility == View.VISIBLE) updateFindCount()
        }

        fileAdapter = FileAdapter(this)
        fileList.adapter = fileAdapter
        fileList.setOnItemClickListener { _, _, position, _ ->
            files.getOrNull(position)?.let {
                drawerLayout.closeDrawer(GravityCompat.START)
                openFile(it)
            }
        }
        fileList.setOnItemLongClickListener { _, _, position, _ ->
            files.getOrNull(position)?.let { showFileActions(it) }
            true
        }

        problemsAdapter = ProblemAdapter(this)
        problemsList.adapter = problemsAdapter
        problemsList.setOnItemClickListener { _, _, position, _ ->
            problems.getOrNull(position)?.let { navigateToProblem(it) }
        }
        tabProblems.setOnClickListener { selectTab(Tab.PROBLEMS) }
        tabOutput.setOnClickListener { selectTab(Tab.OUTPUT) }
        findViewById<View>(R.id.tabHide).setOnClickListener { hidePanel() }
        findViewById<View>(R.id.navFiles).setOnClickListener {
            if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                drawerLayout.closeDrawer(GravityCompat.START)
            } else {
                drawerLayout.openDrawer(GravityCompat.START)
            }
        }
        findViewById<View>(R.id.navProblems).setOnClickListener { togglePanel(Tab.PROBLEMS) }
        findViewById<View>(R.id.navOutput).setOnClickListener { togglePanel(Tab.OUTPUT) }
        findViewById<View>(R.id.navTerminal).setOnClickListener { openTerminalOverlay() }
        findViewById<View>(R.id.terminalClose).setOnClickListener { closeTerminalOverlay() }
        findViewById<View>(R.id.terminalReset).setOnClickListener { restartTerminalSession() }
        setupTerminalWebView()
        setupExtraKeys()
        updateNavHighlight()

        findViewById<View>(R.id.findClose).setOnClickListener { hideFindBar() }
        findViewById<View>(R.id.findNext).setOnClickListener { findNextMatch() }
        findViewById<View>(R.id.findPrev).setOnClickListener { findPrevMatch() }
        findViewById<View>(R.id.replaceOne).setOnClickListener { replaceCurrentMatch() }
        findViewById<View>(R.id.replaceAll).setOnClickListener { replaceAllMatches() }
        findInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = updateFindCount()
        })
        findInput.setOnEditorActionListener { _, _, _ ->
            findNextMatch()
            true
        }

        findViewById<View>(R.id.btnOpenProject).setOnClickListener {
            drawerLayout.closeDrawer(GravityCompat.START)
            showProjectPicker()
        }
        findViewById<View>(R.id.btnNewProject).setOnClickListener {
            drawerLayout.closeDrawer(GravityCompat.START)
            showNewProjectDialog()
        }
        findViewById<View>(R.id.btnNewFile).setOnClickListener {
            drawerLayout.closeDrawer(GravityCompat.START)
            showNewFileDialog()
        }

        store = ProjectStore(File(filesDir, "projects"))
        store.ensureSampleProject()

        // Unpack the bundled compiler toolchain (stdlib + clang) off the main thread.
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED)
        busyOverlay.visibility = View.VISIBLE
        busyText.text = getString(R.string.preparing_toolchain)
        updateCompilerStatus("preparing…")
        worker.execute {
            val tc = ensureToolchain { message -> runOnUiThread { busyText.text = message } }
            runOnUiThread {
                busyOverlay.visibility = View.GONE
                drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED)
                updateCompilerStatus()
                if (!tc.available) {
                    toast("Compiler unavailable: ${tc.unavailableReason}")
                }
            }
        }

        val savedProject = savedInstanceState?.getString(KEY_PROJECT)
        val savedFile = savedInstanceState?.getString(KEY_FILE)
        val target = store.projects().firstOrNull { it.name == savedProject }
            ?: store.projects().first()
        openProject(target, savedFile)
        val crashReport = BugReporter.consumeCrashReport(this)
        if (crashReport != null) {
            mainHandler.post {
                if (!isFinishing && !isDestroyed) showCrashReportDialog(crashReport)
            }
        } else {
            // Check the public release repository once the first screen is up.
            mainHandler.postDelayed({
                if (!isFinishing && !isDestroyed) checkForUpdates(manual = false)
            }, 2500)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PROJECT, project?.name)
        outState.putString(KEY_FILE, currentFile?.let { file -> project?.let { relative(it, file) } })
    }

    override fun onResume() {
        super.onResume()
        if (waitingInstallPermission) {
            waitingInstallPermission = false
            val apk = pendingInstallApk
            pendingInstallApk = null
            if (apk != null && apk.isFile && canInstallPackages()) {
                installUpdateApk(apk)
            } else if (apk != null) {
                toast(getString(R.string.update_permission_not_granted))
            }
        }
    }

    override fun onPause() {
        super.onPause()
        saveCurrent()
        if (lspActive) {
            val file = currentFile
            val client = lsp
            if (file != null && client != null) {
                runCatching { client.didSave(file, editor.content()) }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        val client = lsp
        lsp = null
        lspActive = false
        runCatching { client?.shutdown() }
        runCatching { terminalSession?.close() }
        terminalSession = null
        activeProcess?.let { runCatching { it.destroyForcibly() } }
        activeProcess = null
        worker.shutdownNow()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val busyOrRunning = busy || running
        menu.findItem(R.id.action_stop)?.isVisible = busyOrRunning
        menu.findItem(R.id.action_run)?.isVisible = !busyOrRunning
        menu.findItem(R.id.action_check)?.isVisible = !busyOrRunning
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> {
            if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                drawerLayout.closeDrawer(GravityCompat.START)
            } else {
                drawerLayout.openDrawer(GravityCompat.START)
            }
            true
        }
        R.id.action_save -> {
            if (saveCurrent()) toast("Saved")
            true
        }
        R.id.action_check -> {
            launchCompiler("Check", listOf("check", "--format=json"), parseDiagnostics = true)
            true
        }
        R.id.action_test -> {
            launchCompiler("Test", listOf("test", "--engine", "vm"), parseDiagnostics = false)
            true
        }
        R.id.action_lint -> {
            launchCompiler("Lint", listOf("lint", "--format=json"), parseDiagnostics = true)
            true
        }
        R.id.action_build -> {
            runBuild()
            true
        }
        R.id.action_run -> {
            runBuildAndRun()
            true
        }
        R.id.action_stop -> {
            stopCurrent()
            true
        }
        R.id.action_find -> {
            toggleFindBar()
            true
        }
        R.id.action_undo -> {
            editor.undo()
            true
        }
        R.id.action_redo -> {
            editor.redo()
            true
        }
        R.id.action_goto_line -> {
            showGotoLineDialog()
            true
        }
        R.id.action_outline -> {
            showOutlineDialog()
            true
        }
        R.id.action_hover -> {
            hoverAtCursor()
            true
        }
        R.id.action_definition -> {
            definitionAtCursor()
            true
        }
        R.id.action_packages -> {
            showPackagesDialog()
            true
        }
        R.id.action_delete_project -> {
            confirmDeleteProject()
            true
        }
        R.id.action_export_zip -> {
            exportProjectZip()
            true
        }
        R.id.action_import_zip -> {
            importProjectZip()
            true
        }
        R.id.action_report_bug -> {
            showBugReportDialog()
            true
        }
        R.id.action_check_updates -> {
            checkForUpdates(manual = true)
            true
        }
        R.id.action_settings -> {
            showSettingsDialog()
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    // ---- compiler integration ----------------------------------------------------------------

    private fun ensureToolchain(onProgress: (String) -> Unit = {}): CompilerToolchain {
        toolchain?.let { return it }
        synchronized(this) {
            toolchain?.let { return it }
            val prepared = CompilerToolchain.prepare(applicationContext, onProgress)
            toolchain = prepared
            return prepared
        }
    }

    private fun runWorker(label: String, block: () -> Unit) {
        worker.execute {
            try {
                block()
            } catch (t: Throwable) {
                runOnUiThread {
                    busy = false
                    showPanel(Tab.OUTPUT)
                    outputText.text = "$label failed: ${t.javaClass.name}: ${t.message}\n"
                    updateCompilerStatus()
                }
            }
        }
    }

    private fun updateCompilerStatus(busyLabel: String? = null) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { updateCompilerStatus(busyLabel) }
            return
        }
        val tc = toolchain
        when {
            busyLabel != null -> {
                compilerStatus.text = busyLabel
                compilerStatus.setTextColor(ContextCompat.getColor(this, R.color.secondary))
            }
            tc == null -> {
                compilerStatus.text = "preparing…"
                compilerStatus.setTextColor(ContextCompat.getColor(this, R.color.on_surface_variant))
            }
            !tc.available -> {
                compilerStatus.text = "● compiler unavailable"
                compilerStatus.setTextColor(ContextCompat.getColor(this, R.color.error))
            }
            !tc.canBuildNative -> {
                compilerStatus.text = "● check/LSP ready · clang missing"
                compilerStatus.setTextColor(ContextCompat.getColor(this, R.color.warning))
            }
            else -> {
                val hasGit = File(tc.toolchainDir, "git/bin/git").isFile
                compilerStatus.text = if (hasGit) "● compiler · clang · git ready" else "● compiler · clang ready"
                compilerStatus.setTextColor(ContextCompat.getColor(this, R.color.ok))
            }
        }
    }

    private fun appendOutput(text: String) {
        outputText.append(text)
        outputScroll.post { outputScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun killProcess(proc: Process) {
        runCatching { proc.destroy() }
        Thread {
            try {
                Thread.sleep(350)
            } catch (_: InterruptedException) {
            }
            runCatching { proc.destroyForcibly() }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun stopCurrent() {
        if (!busy && !running) return
        stopRequested = true
        val proc = activeProcess
        if (proc != null) killProcess(proc)
        appendOutput("\n[stopping…]\n")
    }

    private fun launchCompiler(
        label: String,
        args: List<String>,
        parseDiagnostics: Boolean,
        requireBuildToolchain: Boolean = false,
        after: ((CommandResult) -> Unit)? = null,
    ) {
        if (busy) {
            toast("Compiler is busy — wait for the current command.")
            return
        }
        if (running) {
            toast("A program is running — stop it first.")
            return
        }
        val p = project ?: return
        saveCurrent()
        busy = true
        stopRequested = false
        invalidateOptionsMenu()
        showPanel(Tab.OUTPUT)
        outputText.text = ""
        appendOutput("$ blood ${args.joinToString(" ")}\n\n")
        updateCompilerStatus("$label…")
        runWorker(label) {
            val tc = ensureToolchain()
            if (requireBuildToolchain && !tc.canBuildNative) {
                runOnUiThread {
                    busy = false
                    activeProcess = null
                    showPanel(Tab.OUTPUT)
                    appendOutput("Build unavailable: ${tc.buildUnavailableReason}\n")
                    updateCompilerStatus()
                    invalidateOptionsMenu()
                }
                return@runWorker
            }
            val result = CompilerRunner(tc).run(p, args, timeoutSeconds = 600, onProcess = { proc ->
                activeProcess = proc
                if (stopRequested) killProcess(proc)
            })
            val diags = if (parseDiagnostics) DiagnosticsParser.parse(result.output, p) else emptyList()
            val wasStopped = stopRequested
            runOnUiThread {
                busy = false
                activeProcess = null
                stopRequested = false
                appendOutput(result.output)
                if (!result.output.endsWith("\n")) appendOutput("\n")
                appendOutput(if (wasStopped) "\n[stopped]\n" else "\nexit code ${result.exitCode} · ${result.durationMs} ms\n")
                if (parseDiagnostics) {
                    checkDiags = diags
                    rebuildProblems()
                    if (diags.isNotEmpty()) selectTab(Tab.PROBLEMS)
                }
                updateCompilerStatus()
                invalidateOptionsMenu()
                after?.invoke(result)
            }
        }
    }

    private fun buildOutFile(p: File): File =
        File(File(filesDir, "builds/${p.name}"), p.name)

    private fun runBuild() {
        val p = project ?: return
        val out = buildOutFile(p)
        launchCompiler(
            "Build",
            listOf("build", "--target", "android-arm64", "-o", out.path),
            parseDiagnostics = true,
            requireBuildToolchain = true,
        ) { res ->
            if (res.success) toast("Built ${out.name}")
        }
    }

    private fun runBuildAndRun() {
        if (busy || running) {
            toast("Already busy — stop the current run first.")
            return
        }
        val p = project ?: return
        saveCurrent()
        val out = buildOutFile(p)
        busy = true
        stopRequested = false
        invalidateOptionsMenu()
        showPanel(Tab.OUTPUT)
        outputText.text = ""
        appendOutput("$ blood build --target android-arm64 -o ${out.path}\n\n")
        updateCompilerStatus("Building…")
        runWorker("Build & run") {
            val tc = ensureToolchain()
            if (!tc.canBuildNative) {
                runOnUiThread {
                    busy = false
                    activeProcess = null
                    appendOutput("Build unavailable: ${tc.buildUnavailableReason}\n")
                    updateCompilerStatus()
                    invalidateOptionsMenu()
                }
                return@runWorker
            }
            val build = CompilerRunner(tc).buildAndroid(p, out, onProcess = { proc ->
                activeProcess = proc
                if (stopRequested) killProcess(proc)
            })
            val diags = DiagnosticsParser.parse(build.output, p)
            if (stopRequested) {
                runOnUiThread {
                    busy = false
                    activeProcess = null
                    stopRequested = false
                    appendOutput(build.output)
                    if (!build.output.endsWith("\n")) appendOutput("\n")
                    appendOutput("\n[stopped]\n")
                    checkDiags = diags
                    rebuildProblems()
                    updateCompilerStatus()
                    invalidateOptionsMenu()
                }
                return@runWorker
            }
            if (!build.success || !out.isFile) {
                runOnUiThread {
                    busy = false
                    activeProcess = null
                    stopRequested = false
                    appendOutput(build.output)
                    if (!build.output.endsWith("\n")) appendOutput("\n")
                    appendOutput("\nexit code ${build.exitCode} · ${build.durationMs} ms\n")
                    checkDiags = diags
                    rebuildProblems()
                    if (diags.isNotEmpty()) selectTab(Tab.PROBLEMS)
                    updateCompilerStatus()
                    invalidateOptionsMenu()
                }
                return@runWorker
            }

            runOnUiThread {
                running = true
                invalidateOptionsMenu()
                updateCompilerStatus("Running…")
                appendOutput(build.output)
                if (!build.output.endsWith("\n")) appendOutput("\n")
                appendOutput("\n$ ./${out.name}\n\n")
                selectTab(Tab.OUTPUT)
            }

            val runStarted = System.currentTimeMillis()
            var runExit = -1
            try {
                val pb = ProcessBuilder(out.path)
                pb.directory(p)
                pb.redirectErrorStream(true)
                pb.environment().clear()
                pb.environment().putAll(tc.environment())
                val proc = pb.start()
                activeProcess = proc
                if (stopRequested) killProcess(proc)
                runCatching { proc.outputStream.close() }
                proc.inputStream.bufferedReader().use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        runOnUiThread { appendOutput(line + "\n") }
                    }
                }
                runExit = proc.waitFor()
            } catch (e: Exception) {
                runOnUiThread { appendOutput("Could not run ${out.name}: ${e.javaClass.simpleName}: ${e.message}\n") }
            }
            val runMs = System.currentTimeMillis() - runStarted
            val wasStopped = stopRequested
            runOnUiThread {
                busy = false
                running = false
                activeProcess = null
                stopRequested = false
                appendOutput(if (wasStopped) "\n[stopped]\n" else "\nexit code $runExit · ${runMs} ms\n")
                updateCompilerStatus()
                invalidateOptionsMenu()
            }
        }
    }

    private fun refreshProblems() {
        problemsAdapter.submit(problems)
        tabProblems.text = if (problems.isEmpty()) "PROBLEMS" else "PROBLEMS (${problems.size})"
    }

    private fun navigateToProblem(d: BloodDiagnostic) {
        val p = project ?: return
        val target = d.file?.let { rel -> runCatching { store.resolveInside(p, rel) }.getOrNull() }
        if (target != null && target.isFile && target.canonicalPath != currentFile?.canonicalPath) {
            openFile(target)
        }
        editor.moveCursorTo(d.line, d.column)
    }

    private fun applyDiagnosticMarkers() {
        val p = project
        val f = currentFile
        if (p == null || f == null) {
            editor.setMarkers(emptyList())
            return
        }
        val rel = relative(p, f)
        val text = editor.content()
        val lineStarts = ArrayList<Int>()
        lineStarts.add(0)
        for (i in text.indices) {
            if (text[i] == '\n') lineStarts.add(i + 1)
        }
        fun offsetOf(line: Int, col: Int): Int {
            val idx = (line - 1).coerceIn(0, lineStarts.size - 1)
            val start = lineStarts[idx]
            val lineEnd = if (idx + 1 < lineStarts.size) lineStarts[idx + 1] - 1 else text.length
            return (start + (col - 1).coerceAtLeast(0)).coerceIn(start, lineEnd)
        }
        val markers = problems.filter { it.file == rel || it.file == null }.mapNotNull { d ->
            val start = offsetOf(d.line, d.column)
            var end = offsetOf(d.endLine, d.endColumn)
            if (end <= start) end = (start + 1).coerceAtMost(text.length)
            if (end > start) EditorMarker(start, end, d.severity) else null
        }
        editor.setMarkers(markers)
    }

    // ---- LSP ---------------------------------------------------------------------------------

    private fun startLsp(p: File) {
        stopLsp()
        worker.execute {
            val tc = ensureToolchain()
            if (!tc.available) return@execute
            val client = LspClient(
                toolchain = tc,
                projectDir = p,
                onDiagnostics = { uri, diags ->
                    runOnUiThread { handleLspDiagnostics(p, uri, diags) }
                },
                onLog = { line ->
                    if (line.startsWith("Could not start")) runOnUiThread { toast(line) }
                },
            )
            if (client.start()) {
                lsp = client
                client.initialize(p) { ok ->
                    runOnUiThread {
                        if (ok && project?.canonicalPath == p.canonicalPath) {
                            lspActive = true
                            openCurrentInLsp()
                        } else if (!ok && project?.canonicalPath == p.canonicalPath) {
                            toast("blood lsp failed to initialize")
                        }
                    }
                }
            }
        }
    }

    private fun stopLsp() {
        lspActive = false
        lspDocVersions.clear()
        lspOpened.clear()
        val client = lsp
        lsp = null
        if (client != null) {
            worker.execute { runCatching { client.shutdown() } }
        }
    }

    private fun openCurrentInLsp() {
        val client = lsp ?: return
        val file = currentFile ?: return
        if (!lspActive) return
        val uri = LspClient.uriOf(file)
        if (lspOpened.add(uri)) {
            lspDocVersions[uri] = 1
            client.didOpen(file, editor.content(), 1)
        }
    }

    private fun scheduleLspChange() {
        if (!lspActive) return
        mainHandler.removeCallbacks(lspChangeRunnable)
        mainHandler.postDelayed(lspChangeRunnable, 350)
    }

    private fun pushLspChange() {
        val client = lsp ?: return
        val file = currentFile ?: return
        if (!lspActive) return
        val uri = LspClient.uriOf(file)
        val version = (lspDocVersions[uri] ?: 1) + 1
        lspDocVersions[uri] = version
        client.didChange(file, editor.content(), version)
    }

    private fun handleLspDiagnostics(p: File, uri: String, diags: List<LspDiagnostic>) {
        if (project?.canonicalPath != p.canonicalPath) return
        val file = LspClient.fileOf(uri) ?: return
        val rel = runCatching { store.relativePath(p, file) }.getOrNull() ?: return
        val converted = diags.map { d ->
            val severity = when (d.severity) {
                1 -> BloodDiagnostic.Severity.ERROR
                2 -> BloodDiagnostic.Severity.WARNING
                else -> BloodDiagnostic.Severity.INFO
            }
            val prefix = d.code?.let { "[$it] " } ?: ""
            BloodDiagnostic(
                file = rel,
                line = d.range.start.line + 1,
                column = d.range.start.character + 1,
                endLine = d.range.end.line + 1,
                endColumn = d.range.end.character + 1,
                message = prefix + d.message,
                severity = severity,
                code = d.code,
            )
        }
        if (converted.isEmpty()) lspProblems.remove(rel) else lspProblems[rel] = converted
        rebuildProblems()
    }

    private fun rebuildProblems() {
        val seen = HashSet<String>()
        val merged = ArrayList<BloodDiagnostic>()
        val lspSorted = lspProblems.values.flatten()
            .sortedWith(compareBy({ it.file ?: "" }, { it.line }, { it.column }))
        for (d in checkDiags + lspSorted) {
            val key = "${d.file}:${d.line}:${d.column}:${d.message}"
            if (seen.add(key)) merged.add(d)
        }
        problems = merged
        refreshProblems()
        applyDiagnosticMarkers()
    }

    private fun hoverAtCursor() {
        val client = lsp
        val file = currentFile
        if (!lspActive || client == null || file == null) {
            toast("LSP is not running")
            return
        }
        val (line, col) = editor.cursorPosition()
        client.hover(file, line, col) { text ->
            runOnUiThread {
                if (text.isNullOrBlank()) {
                    toast("No hover information at cursor")
                } else {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("Hover")
                        .setMessage(text)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
        }
    }

    private fun definitionAtCursor() {
        val client = lsp
        val file = currentFile
        if (!lspActive || client == null || file == null) {
            toast("LSP is not running")
            return
        }
        val (line, col) = editor.cursorPosition()
        client.definition(file, line, col) { loc ->
            runOnUiThread {
                if (loc == null) {
                    toast("No definition found")
                    return@runOnUiThread
                }
                val target = LspClient.fileOf(loc.uri)
                if (target == null || !target.isFile) {
                    toast("Definition is not a local file: ${loc.uri}")
                    return@runOnUiThread
                }
                if (target.canonicalPath != currentFile?.canonicalPath) openFile(target)
                editor.moveCursorTo(loc.range.start.line + 1, loc.range.start.character + 1)
            }
        }
    }

    private enum class Tab { PROBLEMS, OUTPUT }

    private fun showPanel(tab: Tab) {
        bottomPanel.visibility = View.VISIBLE
        selectTab(tab)
    }

    private fun hidePanel() {
        bottomPanel.visibility = View.GONE
        updateNavHighlight()
    }

    private fun togglePanel(tab: Tab) {
        if (bottomPanel.visibility == View.VISIBLE && currentTab == tab) {
            hidePanel()
        } else {
            showPanel(tab)
        }
    }

    private fun selectTab(tab: Tab) {
        currentTab = tab
        problemsList.visibility = if (tab == Tab.PROBLEMS) View.VISIBLE else View.GONE
        outputScroll.visibility = if (tab == Tab.OUTPUT) View.VISIBLE else View.GONE
        tabProblems.alpha = if (tab == Tab.PROBLEMS) 1f else 0.55f
        tabOutput.alpha = if (tab == Tab.OUTPUT) 1f else 0.55f
        updateNavHighlight()
    }

    private fun updateNavHighlight() {
        val visible = bottomPanel.visibility == View.VISIBLE
        val accent = ContextCompat.getColor(this, R.color.accent)
        val muted = ContextCompat.getColor(this, R.color.on_surface_variant)
        fun apply(icon: ImageView, label: TextView, tab: Tab) {
            val active = visible && currentTab == tab
            val color = if (active) accent else muted
            icon.setColorFilter(color)
            label.setTextColor(color)
            label.setTypeface(null, if (active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        apply(navProblemsIcon, navProblemsLabel, Tab.PROBLEMS)
        apply(navOutputIcon, navOutputLabel, Tab.OUTPUT)
        val terminalOpen = terminalOverlay.visibility == View.VISIBLE
        val termColor = if (terminalOpen) accent else muted
        navTerminalIcon.setColorFilter(termColor)
        navTerminalLabel.setTextColor(termColor)
        navTerminalLabel.setTypeface(null, if (terminalOpen) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
    }

    // ---- terminal (PTY + xterm.js, full-screen) ----------------------------------------------

    private fun setupTerminalWebView() {
        terminalWeb.setBackgroundColor(0xFF0B0D12.toInt())
        terminalWeb.settings.javaScriptEnabled = true
        terminalWeb.settings.domStorageEnabled = true
        terminalWeb.settings.allowFileAccess = true
        terminalWeb.settings.allowContentAccess = false
        terminalWeb.settings.builtInZoomControls = false
        terminalWeb.settings.displayZoomControls = false
        terminalWeb.settings.textZoom = 100
        terminalWeb.webViewClient = WebViewClient()
        terminalWeb.addJavascriptInterface(TerminalBridge(), "AndroidTerminal")
    }

    private fun openTerminalOverlay() {
        terminalOverlay.visibility = View.VISIBLE
        val p = project
        terminalSubtitle.text = p?.path ?: ""
        if (!terminalReady) {
            terminalWeb.loadUrl("file:///android_asset/terminal/index.html")
        } else {
            terminalWeb.evaluateJavascript("window.termFit && window.termFit(); window.termFocus && window.termFocus();", null)
            ensureTerminalSession()
        }
        updateNavHighlight()
    }

    private fun closeTerminalOverlay() {
        terminalOverlay.visibility = View.GONE
        updateNavHighlight()
    }

    private fun restartTerminalSession() {
        terminalSession?.close()
        terminalSession = null
        terminalWeb.evaluateJavascript("window.termReset && window.termReset();", null)
        ensureTerminalSession()
    }

    private fun ensureTerminalSession() {
        val p = project ?: return
        if (terminalSession?.isRunning == true || terminalStarting) return
        startTerminalSession(p, terminalRows, terminalCols)
    }

    private fun startTerminalSession(p: File, rows: Int, cols: Int) {
        if (terminalStarting) return
        terminalStarting = true
        val key = p.canonicalPath
        terminalStartedFor = key
        worker.execute {
            val tc = ensureToolchain()
            val env = HashMap(tc.environment())
            env["TERM"] = "xterm-256color"
            env["COLORTERM"] = "truecolor"
            env["LANG"] = "en_US.UTF-8"
            env["HISTFILE"] = File(tc.homeDir, ".bash_history").path
            val bash = File(tc.toolchainDir, "shell/bin/bash")
            val rc = File(tc.toolchainDir, "shell/bashrc")
            val useBash = bash.isFile && bash.canExecute()
            val argv: Array<String> = if (useBash) {
                if (rc.isFile) arrayOf(bash.path, "--rcfile", rc.path, "-i") else arrayOf(bash.path, "-i")
            } else {
                arrayOf("/system/bin/sh", "-i")
            }
            val holder = arrayOfNulls<TerminalSession>(1)
            val session = TerminalSession(
                onOutput = { bytes ->
                    runOnUiThread {
                        if (terminalSession === holder[0]) sendTerminalOutput(bytes)
                    }
                },
                onExit = { code ->
                    runOnUiThread {
                        if (terminalSession === holder[0]) {
                            terminalSession = null
                            val notice = "\r\n[shell exited with code $code]\r\n"
                            sendTerminalOutput(notice.toByteArray(Charsets.UTF_8))
                        }
                    }
                },
            )
            holder[0] = session
            val ok = session.start(argv, p, env, rows, cols)
            runOnUiThread {
                terminalStarting = false
                if (project?.canonicalPath != key) {
                    session.close()
                    return@runOnUiThread
                }
                if (ok) {
                    terminalSession = session
                    terminalSubtitle.text = "${if (useBash) "bash" else "sh"} · ${p.path}"
                    terminalWeb.evaluateJavascript("window.termFit && window.termFit(); window.termFocus && window.termFocus();", null)
                } else {
                    val msg = "Could not start terminal (forkpty failed).\r\n"
                    sendTerminalOutput(msg.toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    private fun sendTerminalOutput(bytes: ByteArray) {
        if (terminalOverlay.visibility != View.VISIBLE) {
            // Still feed xterm so scrollback is up to date when reopened.
        }
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        terminalWeb.evaluateJavascript("window.termWrite && window.termWrite('$b64');", null)
    }

    private fun handleTerminalInput(data: String) {
        if (data.isEmpty()) return
        val session = terminalSession
        if (session == null || !session.isRunning) {
            ensureTerminalSession()
            return
        }
        var out = data
        if (stickyCtrl && data.length == 1) {
            val c = data[0].uppercaseChar().code
            out = if (c in 64..95) ((c - 64).toChar()).toString() else data
            stickyCtrl = false
            updateStickyKeys()
        } else if (stickyAlt && data.length == 1) {
            out = "\u001b$data"
            stickyAlt = false
            updateStickyKeys()
        }
        session.write(out)
    }

    private fun sendExtraKey(sequence: String) {
        val session = terminalSession ?: run { ensureTerminalSession(); return }
        session.write(sequence)
        terminalWeb.evaluateJavascript("window.termFocus && window.termFocus();", null)
    }

    private fun updateStickyKeys() {
        val active = ContextCompat.getDrawable(this, R.drawable.bg_key_active)
        val normal = ContextCompat.getDrawable(this, R.drawable.bg_key)
        keyCtrl.background = if (stickyCtrl) active else normal
        keyAlt.background = if (stickyAlt) active else normal
    }

    private fun setupExtraKeys() {
        val keys = mapOf(
            R.id.keyEsc to "\u001b",
            R.id.keyTab to "\t",
            R.id.keyLeft to "\u001b[D",
            R.id.keyDown to "\u001b[B",
            R.id.keyUp to "\u001b[A",
            R.id.keyRight to "\u001b[C",
            R.id.keyHome to "\u001b[H",
            R.id.keyEnd to "\u001b[F",
            R.id.keyPgUp to "\u001b[5~",
            R.id.keyPgDn to "\u001b[6~",
            R.id.keyMinus to "-",
            R.id.keyPipe to "|",
            R.id.keySlash to "/",
        )
        for ((id, seq) in keys) {
            findViewById<View>(id).setOnClickListener { sendExtraKey(seq) }
        }
        keyCtrl.setOnClickListener {
            stickyCtrl = !stickyCtrl
            stickyAlt = false
            updateStickyKeys()
        }
        keyAlt.setOnClickListener {
            stickyAlt = !stickyAlt
            stickyCtrl = false
            updateStickyKeys()
        }
    }

    private inner class TerminalBridge {
        @JavascriptInterface
        fun ready(cols: Int, rows: Int) {
            runOnUiThread {
                terminalReady = true
                terminalCols = cols.coerceAtLeast(20)
                terminalRows = rows.coerceAtLeast(5)
                val p = project ?: return@runOnUiThread
                if (terminalSession?.isRunning != true) startTerminalSession(p, terminalRows, terminalCols)
            }
        }

        @JavascriptInterface
        fun input(data: String) {
            runOnUiThread { handleTerminalInput(data) }
        }

        @JavascriptInterface
        fun resize(cols: Int, rows: Int) {
            terminalCols = cols.coerceAtLeast(20)
            terminalRows = rows.coerceAtLeast(5)
            terminalSession?.resize(terminalRows, terminalCols)
        }
    }

    override fun onBackPressed() {
        when {
            terminalOverlay.visibility == View.VISIBLE -> closeTerminalOverlay()
            drawerLayout.isDrawerOpen(GravityCompat.START) -> drawerLayout.closeDrawer(GravityCompat.START)
            else -> super.onBackPressed()
        }
    }

    // ---- packages ----------------------------------------------------------------------------

    private data class PackageEntry(val name: String, val kind: String, val description: String)

    private var packageDialog: androidx.appcompat.app.AlertDialog? = null
    private var packageAdapter: ArrayAdapter<String>? = null
    private var packageEntries: List<PackageEntry> = emptyList()
    private var packageSearchInput: EditText? = null
    private var packageList: ListView? = null

    private fun showPackagesDialog() {
        val p = project ?: return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(20)
            setPadding(pad, dp(8), pad, 0)
        }
        val search = EditText(this).apply {
            hint = "Search packages (csv, http, regex…)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
        }
        val list = ListView(this)
        val adapter = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1)
        list.adapter = adapter
        root.addView(search)
        root.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(340)))
        packageSearchInput = search
        packageList = list
        packageAdapter = adapter
        packageEntries = emptyList()

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                mainHandler.removeCallbacks(packageSearchRunnable)
                mainHandler.postDelayed(packageSearchRunnable, 300)
            }
        })
        list.setOnItemClickListener { _, _, position, _ ->
            val entry = packageEntries.getOrNull(position) ?: return@setOnItemClickListener
            packageDialog?.dismiss()
            addPackage(entry.name)
        }
        packageDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Blood packages")
            .setView(root)
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener {
                packageDialog = null
                packageAdapter = null
                packageEntries = emptyList()
                packageSearchInput = null
                packageList = null
            }
            .create()
        packageDialog?.show()
        mainHandler.postDelayed(packageSearchRunnable, 150)
    }

    private fun runPackageSearch() {
        val adapter = packageAdapter ?: return
        val query = packageSearchInput?.text?.toString()?.trim().orEmpty()
        val p = project ?: return
        val args = if (query.isEmpty()) listOf("pkg", "search") else listOf("pkg", "search", query)
        runWorker("Package search") {
            val tc = ensureToolchain()
            val result = CompilerRunner(tc).run(p, args, timeoutSeconds = 60)
            val entries = parsePackageSearch(result.output)
            runOnUiThread {
                if (packageAdapter !== adapter) return@runOnUiThread
                packageEntries = entries
                adapter.clear()
                adapter.addAll(entries.map { "${it.name}  [${it.kind}]\n${it.description}" })
                adapter.notifyDataSetChanged()
                if (entries.isEmpty()) {
                    adapter.add(if (result.success) "No packages found." else result.output.take(300))
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }

    private fun parsePackageSearch(output: String): List<PackageEntry> {
        val entries = ArrayList<PackageEntry>()
        val regex = Regex("""^(\S+)\s+\[(.*?)]\s+(.*?)(?:\s+\(blood pkg add .*\))?$""")
        for (line in output.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val m = regex.matchEntire(trimmed) ?: continue
            entries.add(PackageEntry(m.groupValues[1], m.groupValues[2], m.groupValues[3]))
        }
        return entries
    }

    private fun addPackage(name: String) {
        if (busy) {
            toast("Compiler is busy — wait for the current command.")
            return
        }
        val p = project ?: return
        saveCurrent()
        busy = true
        showPanel(Tab.OUTPUT)
        outputText.text = "$ blood pkg add $name\n\n"
        updateCompilerStatus("Adding $name…")
        runWorker("Add $name") {
            val tc = ensureToolchain()
            val runner = CompilerRunner(tc)
            var args = listOf("pkg", "add", name)
            var result = runner.run(p, args, timeoutSeconds = 300)
            val transcript = StringBuilder().append(result.output)
            // The compiler refuses packages whose capabilities/grants are not yet declared and
            // prints exactly what to add. Apply the grants to package.blood and retry with --caps.
            if (!result.success && result.output.contains("authority approval required")) {
                val req = PackageManifestEditor.parseRequirements(result.output)
                val manifest = File(p, "package.blood")
                if (manifest.isFile) {
                    val original = manifest.readText()
                    val updated = PackageManifestEditor.insertGrants(original, req.grants)
                    if (updated != original) manifest.writeText(updated)
                }
                if (req.capsFlag != null) args = args + PackageManifestEditor.capsArgs(req.capsFlag)
                transcript.append("\n— adding grants to package.blood and retrying: blood ${args.joinToString(" ")} —\n\n")
                result = runner.run(p, args, timeoutSeconds = 300)
                transcript.append(result.output)
            }
            val finalResult = result
            val finalArgs = args
            val finalTranscript = transcript.toString()
            runOnUiThread {
                busy = false
                outputText.text = buildString {
                    append("$ blood ${finalArgs.joinToString(" ")}\n\n")
                    append(finalTranscript)
                    if (!finalTranscript.endsWith("\n")) append('\n')
                    append("\nexit code ${finalResult.exitCode} · ${finalResult.durationMs} ms\n")
                }
                outputScroll.post { outputScroll.fullScroll(View.FOCUS_DOWN) }
                updateCompilerStatus()
                if (finalResult.success) {
                    refreshFiles()
                    val open = currentFile
                    if (open != null && !dirty && (open.name == "package.blood" || open.name == "package.lock")) {
                        editor.setContent(open.readText())
                        applyDiagnosticMarkers()
                    }
                    toast("Package $name added")
                } else {
                    toast("Could not add $name — see OUTPUT")
                }
            }
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    // ---- project & file handling -------------------------------------------------------------

    private fun openProject(target: File, fileToOpen: String? = null) {
        saveCurrent()
        project = target
        currentFile = null
        dirty = false
        openFiles.clear()
        lspOpened.clear()
        refreshTabs()
        findBar.visibility = View.GONE
        checkDiags = emptyList()
        lspProblems.clear()
        drawerProject.text = target.name
        if (terminalStartedFor != null && terminalStartedFor != target.canonicalPath) {
            terminalSession?.close()
            terminalSession = null
            terminalWeb.evaluateJavascript("window.termReset && window.termReset();", null)
            ensureTerminalSession()
        }
        rebuildProblems()
        refreshFiles()
        startLsp(target)

        val candidate = fileToOpen
            ?.let { runCatching { store.resolveInside(target, it) }.getOrNull() }
            ?.takeIf { it.isFile }
            ?: File(target, "main.blood").takeIf { it.isFile }
            ?: files.firstOrNull()

        if (candidate != null) {
            openFile(candidate)
        } else {
            editor.setContent("")
            editor.setMarkers(emptyList())
            dirty = false
            updateTitle()
            updateStatus()
        }
    }

    private fun refreshFiles() {
        val p = project ?: return
        files = store.listFiles(p)
        fileAdapter.submit(files.map { relative(p, it) })
        fileAdapter.setSelected(currentFile?.let { relative(p, it) })
        val index = currentFile?.let { files.indexOf(it) } ?: -1
        if (index >= 0) fileList.setItemChecked(index, true)
    }

    private fun openFile(file: File) {
        if (currentFile?.canonicalPath == file.canonicalPath) return
        saveCurrent()
        currentFile = file
        if (openFiles.none { it.canonicalPath == file.canonicalPath }) openFiles.add(file)
        project?.let { fileAdapter.setSelected(relative(it, file)) }
        editor.setContent(file.readText())
        dirty = false
        applyDiagnosticMarkers()
        if (lspActive) openCurrentInLsp()
        updateTitle()
        updateStatus()
        refreshTabs()
        val index = files.indexOf(file)
        if (index >= 0) fileList.setItemChecked(index, true)
    }

    private fun saveCurrent(): Boolean {
        val file = currentFile ?: return false
        if (!dirty) return false
        return runCatching { file.writeText(editor.content()) }
            .onSuccess {
                dirty = false
                updateStatus()
            }
            .onFailure { toast("Could not save: ${it.message}") }
            .isSuccess
    }

    private fun relative(p: File, file: File): String =
        runCatching { store.relativePath(p, file) }.getOrDefault(file.name)

    private fun updateTitle() {
        val p = project
        supportActionBar?.title = p?.name ?: getString(R.string.app_name)
        supportActionBar?.subtitle = currentFile?.let { file ->
            p?.let { relative(it, file) }
        }
        drawerProject.text = p?.name ?: ""
    }

    private fun updateStatus() {
        val p = project
        val file = currentFile
        statusText.text = when {
            p == null || file == null -> ""
            else -> {
                val text = editor.content()
                val lines = text.count { it == '\n' } + 1
                val mark = if (dirty) " *" else ""
                "${relative(p, file)}$mark · Ln $cursorLine, Col $cursorCol · $lines lines"
            }
        }
    }

    // ---- tabs ---------------------------------------------------------------------------------

    private fun refreshTabs() {
        tabsRow.removeAllViews()
        if (openFiles.isEmpty()) {
            tabsScroll.visibility = View.GONE
            return
        }
        tabsScroll.visibility = View.VISIBLE
        val p = project
        val accent = ContextCompat.getColor(this, R.color.accent)
        val normal = ContextCompat.getColor(this, R.color.on_surface_variant)
        val selectedBg = ContextCompat.getDrawable(this, R.drawable.bg_file_selected)
        for (f in openFiles.toList()) {
            val isCurrent = currentFile?.canonicalPath == f.canonicalPath
            val tab = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(5), dp(2), dp(5))
                background = if (isCurrent) selectedBg else null
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(4) }
                setOnClickListener { openFile(f) }
            }
            val name = TextView(this).apply {
                text = p?.let { relative(it, f) } ?: f.name
                textSize = 12f
                setTextColor(if (isCurrent) accent else normal)
                setTypeface(null, if (isCurrent) Typeface.BOLD else Typeface.NORMAL)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
                maxWidth = dp(150)
            }
            val close = TextView(this).apply {
                text = "×"
                textSize = 16f
                setTextColor(if (isCurrent) accent else normal)
                setPadding(dp(6), 0, dp(6), 0)
                setOnClickListener { closeTab(f) }
            }
            tab.addView(name)
            tab.addView(close)
            tabsRow.addView(tab)
        }
    }

    private fun closeTab(file: File) {
        val idx = openFiles.indexOfFirst { it.canonicalPath == file.canonicalPath }
        if (idx < 0) return
        val wasCurrent = currentFile?.canonicalPath == file.canonicalPath
        if (wasCurrent) {
            saveCurrent()
            dirty = false
        }
        openFiles.removeAt(idx)
        if (lspActive) {
            val uri = LspClient.uriOf(file)
            lspOpened.remove(uri)
            lspDocVersions.remove(uri)
            runCatching { lsp?.didClose(file) }
        }
        if (wasCurrent) {
            currentFile = null
            val next = openFiles.getOrNull((idx - 1).coerceAtLeast(0)) ?: openFiles.firstOrNull()
            if (next != null) {
                openFile(next)
            } else {
                editor.setContent("")
                editor.setMarkers(emptyList())
                project?.let { fileAdapter.setSelected(null) }
                updateTitle()
                updateStatus()
                refreshTabs()
            }
        } else {
            refreshTabs()
        }
    }

    // ---- find & replace ----------------------------------------------------------------------

    private fun toggleFindBar() {
        if (findBar.visibility == View.VISIBLE) hideFindBar() else showFindBar()
    }

    private fun showFindBar() {
        findBar.visibility = View.VISIBLE
        val text = editor.content()
        val sel = editor.selectionStart().coerceIn(0, text.length)
        val end = editor.selectionEnd().coerceIn(0, text.length)
        if (end > sel) findInput.setText(text.substring(sel, end).take(80))
        findInput.requestFocus()
        findInput.selectAll()
        updateFindCount()
    }

    private fun hideFindBar() {
        findBar.visibility = View.GONE
        editor.editText.requestFocus()
    }

    private fun updateFindCount() {
        if (!::findCount.isInitialized) return
        val q = findInput.text.toString()
        val total = editor.countMatches(q)
        if (q.isEmpty() || total == 0) {
            findCount.text = "0/$total"
            return
        }
        val hay = editor.content().lowercase()
        val needle = q.lowercase()
        val selStart = editor.selectionStart().coerceAtLeast(0)
        var idx = hay.indexOf(needle, 0)
        var n = 0
        var current = 0
        while (idx >= 0) {
            n++
            if (idx == selStart) {
                current = n
                break
            }
            idx = hay.indexOf(needle, idx + needle.length.coerceAtLeast(1))
        }
        findCount.text = if (current == 0) "–/$total" else "$current/$total"
    }

    private fun findNextMatch() {
        val q = findInput.text.toString()
        if (q.isEmpty()) return
        val from = editor.selectionEnd().coerceAtLeast(editor.selectionStart()).coerceAtLeast(0)
        editor.findNext(q, from)
        updateFindCount()
    }

    private fun findPrevMatch() {
        val q = findInput.text.toString()
        if (q.isEmpty()) return
        val text = editor.content()
        val hay = text.lowercase()
        val needle = q.lowercase()
        val from = editor.selectionStart() - 1
        var idx = if (from >= 0) hay.lastIndexOf(needle, from.coerceAtMost(hay.length - 1)) else -1
        if (idx < 0) idx = hay.lastIndexOf(needle)
        if (idx >= 0) {
            editor.editText.requestFocus()
            editor.editText.setSelection(idx, (idx + q.length).coerceAtMost(text.length))
            editor.editText.bringPointIntoView(idx)
        }
        updateFindCount()
    }

    private fun replaceCurrentMatch() {
        val q = findInput.text.toString()
        if (q.isEmpty()) return
        val rep = replaceInput.text.toString()
        val text = editor.content()
        val a = minOf(editor.selectionStart(), editor.selectionEnd()).coerceIn(0, text.length)
        val b = maxOf(editor.selectionStart(), editor.selectionEnd()).coerceIn(0, text.length)
        val selected = text.substring(a, b)
        if (b > a && selected.equals(q, ignoreCase = true)) {
            editor.replaceRange(a, b, rep)
            findNextMatch()
        } else {
            findNextMatch()
        }
        updateFindCount()
    }

    private fun replaceAllMatches() {
        val q = findInput.text.toString()
        if (q.isEmpty()) return
        val n = editor.replaceAll(q, replaceInput.text.toString())
        toast("Replaced $n occurrence(s)")
        updateFindCount()
        applyDiagnosticMarkers()
    }

    // ---- goto line / outline -----------------------------------------------------------------

    private fun showGotoLineDialog() {
        val input = EditText(this).apply {
            hint = "Line number"
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.action_goto_line)
            .setView(wrap(input))
            .setPositiveButton("Go") { _, _ ->
                val line = input.text.toString().trim().toIntOrNull()
                if (line != null && line >= 1) editor.moveCursorTo(line, 1) else toast("Invalid line")
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showOutlineDialog() {
        val client = lsp
        val file = currentFile
        if (!lspActive || client == null || file == null) {
            toast("LSP is not running")
            return
        }
        client.documentSymbols(file) { symbols ->
            runOnUiThread {
                if (symbols.isEmpty()) {
                    toast("No symbols found")
                    return@runOnUiThread
                }
                val labels = symbols.map { s ->
                    "${s.name}  ·  ${symbolKindName(s.kind)}  (L${s.selectionRange.start.line + 1})"
                }
                MaterialAlertDialogBuilder(this)
                    .setTitle("Outline — ${file.name}")
                    .setItems(labels.toTypedArray()) { _, which ->
                        val s = symbols.getOrNull(which) ?: return@setItems
                        editor.moveCursorTo(s.selectionRange.start.line + 1, s.selectionRange.start.character + 1)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun symbolKindName(kind: Int): String = when (kind) {
        2 -> "module"; 3 -> "namespace"; 5 -> "class"; 6 -> "method"; 7 -> "property"; 8 -> "field"
        9 -> "constructor"; 10 -> "enum"; 11 -> "interface"; 12 -> "function"; 13 -> "variable"
        14 -> "constant"; 22 -> "enum member"; 23 -> "struct"; else -> "symbol"
    }

    // ---- settings ----------------------------------------------------------------------------

    private fun showSettingsDialog() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        val editorLabel = TextView(this).apply { text = "Editor font size: ${editorFontSize.toInt()}sp" }
        val editorSeek = SeekBar(this).apply {
            max = 14
            progress = (editorFontSize - 10f).toInt().coerceIn(0, 14)
        }
        val termLabel = TextView(this).apply { text = "Terminal font size: ${terminalFontSize}px" }
        val termSeek = SeekBar(this).apply {
            max = 12
            progress = (terminalFontSize - 10).coerceIn(0, 12)
        }
        val themeLabel = TextView(this).apply { text = "Theme" }
        val themeGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val themes = listOf("system" to "System default", "dark" to "Dark", "light" to "Light")
        val currentTheme = prefs?.getString("theme", "system") ?: "system"
        for ((value, label) in themes) {
            val rb = RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                tag = value
                isChecked = value == currentTheme
            }
            themeGroup.addView(rb)
        }
        val autoIndentCb = CheckBox(this).apply { text = "Auto-indent on new line"; isChecked = autoIndent }
        val autoCloseCb = CheckBox(this).apply { text = "Auto-close brackets and quotes"; isChecked = autoClose }
        val autoCompCb = CheckBox(this).apply { text = "Autocomplete suggestions"; isChecked = autocompleteOn }
        val updatesLabel = TextView(this).apply {
            text = getString(R.string.settings_updates)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(14), 0, 0)
        }
        val betaCb = CheckBox(this).apply {
            text = getString(R.string.settings_beta_updates)
            isChecked = allowBeta
        }
        val checkBtn = Button(this).apply { text = getString(R.string.settings_check_now) }
        val reportBtn = Button(this).apply { text = getString(R.string.settings_report_bug) }
        val creditsView = TextView(this).apply {
            text = getString(R.string.credits, currentVersionName())
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }
        root.addView(editorLabel)
        root.addView(editorSeek)
        root.addView(termLabel)
        root.addView(termSeek)
        root.addView(themeLabel)
        root.addView(themeGroup)
        root.addView(autoIndentCb)
        root.addView(autoCloseCb)
        root.addView(autoCompCb)
        root.addView(updatesLabel)
        root.addView(betaCb)
        root.addView(checkBtn)
        root.addView(reportBtn)
        root.addView(creditsView)
        editorSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                editorLabel.text = "Editor font size: ${10 + progress}sp"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        termSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                termLabel.text = "Terminal font size: ${10 + progress}px"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        val scroll = ScrollView(this).apply { addView(root) }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.action_settings)
            .setView(scroll)
            .setPositiveButton("Apply") { _, _ ->
                editorFontSize = (10 + editorSeek.progress).toFloat()
                terminalFontSize = 10 + termSeek.progress
                autoIndent = autoIndentCb.isChecked
                autoClose = autoCloseCb.isChecked
                autocompleteOn = autoCompCb.isChecked
                allowBeta = betaCb.isChecked
                val checked = themeGroup.findViewById<RadioButton>(themeGroup.checkedRadioButtonId)
                val selected = checked?.tag as? String ?: "system"
                prefs?.edit()
                    ?.putFloat("editor_font_size", editorFontSize)
                    ?.putInt("terminal_font_size", terminalFontSize)
                    ?.putBoolean("auto_indent", autoIndent)
                    ?.putBoolean("auto_close", autoClose)
                    ?.putBoolean("autocomplete", autocompleteOn)
                    ?.putBoolean("allow_beta", allowBeta)
                    ?.putString("theme", selected)
                    ?.apply()
                applyEditorSettings()
                val mode = when (selected) {
                    "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                    "light" -> AppCompatDelegate.MODE_NIGHT_NO
                    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                }
                if (AppCompatDelegate.getDefaultNightMode() != mode) {
                    AppCompatDelegate.setDefaultNightMode(mode)
                }
                toast("Settings applied")
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        checkBtn.setOnClickListener {
            allowBeta = betaCb.isChecked
            prefs?.edit()?.putBoolean("allow_beta", allowBeta)?.apply()
            dialog.dismiss()
            checkForUpdates(manual = true)
        }
        reportBtn.setOnClickListener {
            dialog.dismiss()
            showBugReportDialog()
        }
        dialog.show()
    }

    private fun applyEditorSettings() {
        editor.setFontSize(editorFontSize)
        editor.setEditorOptions(autoIndent, autoClose, autocompleteOn)
        if (terminalReady) {
            terminalWeb.evaluateJavascript("window.termSetFontSize && window.termSetFontSize($terminalFontSize);", null)
        }
    }

    // ---- update system (public GitHub Releases API) ------------------------------------------

    private fun currentVersionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "0.0.0"
    } catch (_: Exception) {
        "0.0.0"
    }

    private fun checkForUpdates(manual: Boolean) {
        if (manual) toast(getString(R.string.update_checking))
        val allowPre = allowBeta
        Thread {
            try {
                val release = Updater.checkForUpdate(currentVersionName(), allowPre)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (release == null) {
                        if (manual) toast(getString(R.string.update_up_to_date, currentVersionName()))
                    } else if (manual || prefs?.getString("skipped_update", null) != release.tag) {
                        showUpdateDialog(release, manual)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (manual) {
                        toast(getString(R.string.update_check_failed, e.message ?: e.javaClass.simpleName))
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun showUpdateDialog(release: ReleaseInfo, manual: Boolean) {
        val night = isNightMode()
        val accent = ContextCompat.getColor(this, R.color.accent)
        val muted = if (night) 0xFF9AA3B2.toInt() else ContextCompat.getColor(this, R.color.on_surface_variant)
        val textColor = if (night) 0xFFE6EAF2.toInt() else 0xFF1F2430.toInt()
        val codeBg = if (night) 0xFF222936.toInt() else 0xFFF1F3F6.toInt()
        val codeFg = if (night) 0xFFFFB3BD.toInt() else 0xFF8B1E2D.toInt()
        val trackColor = if (night) 0xFF2B3240.toInt() else 0xFFE3E7EE.toInt()

        val metaText = buildString {
            append(
                if (release.prerelease) getString(R.string.update_channel_beta)
                else getString(R.string.update_channel_release),
            )
            if (release.publishedAt.isNotBlank()) {
                append("\n")
                append(getString(R.string.update_published, release.publishedAt.take(10)))
            }
        }
        val metaView = TextView(this).apply {
            text = metaText
            textSize = 12f
            setTextColor(muted)
            setLineSpacing(0f, 1.1f)
        }
        val notesView = TextView(this).apply {
            text = MarkdownRenderer.render(
                release.body.trim().ifEmpty { getString(R.string.update_no_notes) },
                MarkdownPalette(
                    text = textColor,
                    muted = muted,
                    accent = accent,
                    codeText = codeFg,
                    codeBackground = codeBg,
                ),
                resources.displayMetrics.density,
            )
            textSize = 14f
            setTextColor(textColor)
            setLineSpacing(0f, 1.15f)
            movementMethod = LinkMovementMethod.getInstance()
            highlightColor = Color.TRANSPARENT
            setPadding(0, dp(10), 0, dp(4))
        }
        val notesScroll = ScrollView(this).apply {
            addView(
                notesView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.40f).toInt().coerceAtLeast(dp(160)),
            )
            isVerticalScrollBarEnabled = true
        }
        val statusView = TextView(this).apply {
            textSize = 12f
            setTextColor(muted)
            visibility = View.GONE
        }
        val progressView = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
            visibility = View.GONE
            progressTintList = ColorStateList.valueOf(accent)
            progressBackgroundTintList = ColorStateList.valueOf(trackColor)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(8),
            ).apply { topMargin = dp(4) }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(4))
            addView(metaView)
            addView(notesScroll)
            addView(statusView)
            addView(progressView)
        }

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.update_available_title, release.tag))
            .setView(content)
            .setPositiveButton(R.string.update_download, null)
            .setNegativeButton(R.string.update_later, null)
        if (release.htmlUrl.isNotBlank() && release.htmlUrl != release.downloadUrl) {
            builder.setNeutralButton(R.string.update_release_page, null)
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            val positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val negative = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            val neutral: Button? = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            val cancelled = AtomicBoolean(false)
            var downloading = false

            fun startDownload() {
                if (downloading) return
                val url = release.downloadUrl
                if (url.isBlank()) {
                    toast(getString(R.string.update_no_link))
                    openUpdateUrl(release.htmlUrl)
                    return
                }
                downloading = true
                cancelled.set(false)
                positive.isEnabled = false
                positive.text = getString(R.string.update_downloading)
                negative.text = getString(android.R.string.cancel)
                statusView.visibility = View.VISIBLE
                statusView.text = getString(R.string.update_downloading)
                progressView.visibility = View.VISIBLE
                progressView.isIndeterminate = false
                progressView.progress = 0

                val dir = File(cacheDir, "updates").apply { mkdirs() }
                runCatching {
                    dir.listFiles()?.forEach { if (it.isFile) it.delete() }
                }
                val safeTag = release.tag.removePrefix("v").replace(Regex("[^A-Za-z0-9._-]"), "_")
                val dest = File(dir, "blood-studio-$safeTag.apk")
                var lastPercent = -1
                var lastSizePost = 0L
                Thread {
                    val result = UpdateDownloader.download(
                        url = url,
                        dest = dest,
                        onProgress = { done, total ->
                            if (total > 0) {
                                val percent = ((done * 100L) / total).toInt().coerceIn(0, 100)
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    runOnUiThread {
                                        if (isFinishing || isDestroyed || !dialog.isShowing) return@runOnUiThread
                                        progressView.isIndeterminate = false
                                        progressView.progress = percent
                                        statusView.text = getString(R.string.update_downloading_percent, percent)
                                    }
                                }
                            } else {
                                val now = System.currentTimeMillis()
                                if (now - lastSizePost >= 400) {
                                    lastSizePost = now
                                    runOnUiThread {
                                        if (isFinishing || isDestroyed || !dialog.isShowing) return@runOnUiThread
                                        progressView.isIndeterminate = true
                                        statusView.text = getString(
                                            R.string.update_downloading_size,
                                            formatBytes(done),
                                        )
                                    }
                                }
                            }
                        },
                        isCancelled = { cancelled.get() },
                    )
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        downloading = false
                        result.onSuccess { file ->
                            progressView.isIndeterminate = false
                            progressView.progress = 100
                            statusView.text = getString(R.string.update_download_complete)
                            if (dialog.isShowing) dialog.dismiss()
                            installUpdateApk(file)
                        }.onFailure { error ->
                            if (!cancelled.get()) {
                                positive.isEnabled = true
                                positive.text = getString(R.string.update_retry_download)
                                negative.text = getString(R.string.update_later)
                                progressView.visibility = View.GONE
                                statusView.visibility = View.VISIBLE
                                statusView.text = getString(
                                    R.string.update_download_failed,
                                    error.message ?: error.javaClass.simpleName,
                                )
                            }
                        }
                    }
                }.apply {
                    isDaemon = true
                    start()
                }
            }

            positive.setOnClickListener { startDownload() }
            negative.setOnClickListener {
                if (downloading) {
                    cancelled.set(true)
                    dialog.dismiss()
                } else {
                    if (!manual) {
                        prefs?.edit()?.putString("skipped_update", release.tag)?.apply()
                    }
                    dialog.dismiss()
                }
            }
            if (neutral != null) {
                neutral.setOnClickListener {
                    openUpdateUrl(release.htmlUrl.ifBlank { release.downloadUrl })
                }
            }
            dialog.setOnDismissListener { cancelled.set(true) }
        }
        dialog.show()
    }

    private fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()

    private fun installUpdateApk(file: File) {
        if (!file.isFile || file.length() < 1024) {
            toast(getString(R.string.update_install_failed, "download not found"))
            return
        }
        if (!canInstallPackages()) {
            pendingInstallApk = file
            waitingInstallPermission = true
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.update_permission_title)
                .setMessage(R.string.update_permission_message)
                .setPositiveButton(R.string.update_permission_open) { _, _ ->
                    runCatching {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:$packageName"),
                            ),
                        )
                    }.onFailure { error ->
                        waitingInstallPermission = false
                        pendingInstallApk = null
                        toast(
                            getString(
                                R.string.update_install_failed,
                                error.message ?: error.javaClass.simpleName,
                            ),
                        )
                    }
                }
                .setNegativeButton(android.R.string.cancel) { _, _ ->
                    waitingInstallPermission = false
                    pendingInstallApk = null
                }
                .setOnCancelListener {
                    waitingInstallPermission = false
                    pendingInstallApk = null
                }
                .show()
            return
        }
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                clipData = ClipData.newRawUri("update", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (error: Exception) {
            toast(
                getString(
                    R.string.update_install_failed,
                    error.message ?: error.javaClass.simpleName,
                ),
            )
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    private fun openUpdateUrl(url: String) {
        if (url.isBlank()) {
            toast(getString(R.string.update_no_link))
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            toast(getString(R.string.update_open_failed))
        }
    }

    // ---- project ZIP import / export ---------------------------------------------------------

    private fun exportProjectZip() {
        val p = project ?: return
        saveCurrent()
        val base = getExternalFilesDir(null) ?: filesDir
        val out = File(File(base, "exports").apply { mkdirs() }, "${p.name}.zip")
        runWorker("Export ZIP") {
            val res = store.exportZip(p, out)
            runOnUiThread {
                res.onSuccess { toast("Exported to ${it.absolutePath}") }
                    .onFailure { toast("Export failed: ${it.message}") }
            }
        }
    }

    private fun importProjectZip() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"),
            )
        }
        runCatching { startActivityForResult(intent, REQ_IMPORT_ZIP) }
            .onFailure { toast("No file picker available") }
    }

    @Deprecated("Activity result API kept for the SAF file picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMPORT_ZIP || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        runWorker("Import ZIP") {
            try {
                var name = "imported"
                contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val n = c.getString(0)
                        if (!n.isNullOrBlank()) name = n.removeSuffix(".zip").removeSuffix(".ZIP")
                    }
                }
                val tmp = File(cacheDir, "import-${System.currentTimeMillis()}.zip")
                contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { input.copyTo(it) }
                } ?: error("Cannot open the selected file")
                val res = store.importZip(tmp, name)
                tmp.delete()
                runOnUiThread {
                    res.onSuccess {
                        openProject(it)
                        toast("Imported project ${it.name}")
                    }.onFailure { toast("Import failed: ${it.message}") }
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Import failed: ${e.message}") }
            }
        }
    }

    // ---- hardware keyboard shortcuts ---------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // While the terminal overlay is open every key (Ctrl+C, Ctrl+Z, ESC, arrows…) belongs to the shell.
        if (terminalOverlay.visibility == View.VISIBLE) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.keyCode == KeyEvent.KEYCODE_F5) {
                runBuildAndRun()
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                when {
                    terminalOverlay.visibility == View.VISIBLE -> {
                        closeTerminalOverlay()
                        return true
                    }
                    findBar.visibility == View.VISIBLE -> {
                        hideFindBar()
                        return true
                    }
                    bottomPanel.visibility == View.VISIBLE -> {
                        hidePanel()
                        return true
                    }
                }
            }
            if (event.isCtrlPressed) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_S -> {
                        saveCurrent()
                        toast("Saved")
                        return true
                    }
                    KeyEvent.KEYCODE_F -> {
                        showFindBar()
                        return true
                    }
                    KeyEvent.KEYCODE_R -> {
                        runBuildAndRun()
                        return true
                    }
                    KeyEvent.KEYCODE_B -> {
                        runBuild()
                        return true
                    }
                    KeyEvent.KEYCODE_T -> {
                        launchCompiler("Test", listOf("test", "--engine", "vm"), parseDiagnostics = false)
                        return true
                    }
                    KeyEvent.KEYCODE_Z -> {
                        if (event.isShiftPressed) editor.redo() else editor.undo()
                        return true
                    }
                    KeyEvent.KEYCODE_Y -> {
                        editor.redo()
                        return true
                    }
                    KeyEvent.KEYCODE_G -> {
                        showGotoLineDialog()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---- dialogs -----------------------------------------------------------------------------

    private fun showNewFileDialog() {
        val p = project ?: return
        val input = pathInput("e.g. src/util.blood")
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.action_new_file)
            .setView(wrap(input))
            .setPositiveButton("Create") { _, _ ->
                store.createFile(p, input.text.toString())
                    .onSuccess {
                        refreshFiles()
                        openFile(it)
                    }
                    .onFailure { toast(it.message ?: "Could not create file") }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showNewProjectDialog() {
        val input = pathInput("project-name")
        val blankCb = CheckBox(this).apply { text = getString(R.string.new_project_blank) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(input)
            addView(blankCb)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.action_new_project)
            .setView(wrap(box))
            .setPositiveButton("Create") { _, _ ->
                store.createProject(input.text.toString(), blank = blankCb.isChecked)
                    .onSuccess { openProject(it) }
                    .onFailure { toast(it.message ?: "Could not create project") }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDeleteProject() {
        val p = project ?: return
        if (busy || running) {
            toast("Stop the current build or run before deleting the project.")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.delete_project_title, p.name))
            .setMessage(R.string.delete_project_message)
            .setPositiveButton("Delete") { _, _ -> deleteProject(p) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun deleteProject(target: File) {
        val isActive = project?.canonicalPath == target.canonicalPath
        if (isActive) {
            stopLsp()
            terminalSession?.close()
            terminalSession = null
            terminalStartedFor = null
            terminalWeb.evaluateJavascript("window.termReset && window.termReset();", null)
            project = null
            currentFile = null
            dirty = false
            openFiles.clear()
            lspOpened.clear()
            checkDiags = emptyList()
            lspProblems.clear()
            rebuildProblems()
            refreshTabs()
        }
        store.deleteProject(target)
            .onSuccess {
                if (isActive) {
                    val next = store.projects().firstOrNull() ?: store.ensureSampleProject()
                    openProject(next)
                    if (terminalOverlay.visibility == View.VISIBLE) ensureTerminalSession()
                    toast("Project ${target.name} deleted")
                } else {
                    toast("Project ${target.name} deleted")
                }
            }
            .onFailure {
                toast(it.message ?: "Could not delete project")
                if (isActive && project == null) {
                    val fallback = store.projects().firstOrNull() ?: store.ensureSampleProject()
                    openProject(fallback)
                }
            }
    }

    // ---- bug reporting ----------------------------------------------------------------------

    private fun showBugReportDialog() {
        showReportDialog(
            dialogTitle = getString(R.string.report_bug_title),
            initialTitle = "Bug: ",
            initialBody = BugReporter.issueTemplate(this),
            instructions = getString(R.string.report_bug_instructions),
        )
    }

    private fun showCrashReportDialog(report: CrashReport) {
        showReportDialog(
            dialogTitle = getString(R.string.report_crash_title),
            initialTitle = report.title,
            initialBody = report.body,
            instructions = getString(R.string.report_crash_instructions),
        )
    }

    private fun showReportDialog(
        dialogTitle: String,
        initialTitle: String,
        initialBody: String,
        instructions: String,
    ) {
        val info = TextView(this).apply {
            text = instructions
            textSize = 13f
            setPadding(0, 0, 0, dp(10))
        }
        val titleInput = pathInput(getString(R.string.report_title_hint)).apply {
            setText(initialTitle)
            setSelection(text.length)
        }
        val bodyInput = EditText(this).apply {
            hint = getString(R.string.report_body_hint)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            gravity = Gravity.TOP or Gravity.START
            minLines = 8
            maxLines = 14
            setText(initialBody)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(info)
            addView(titleInput)
            addView(bodyInput)
        }
        val scroll = ScrollView(this).apply { addView(wrap(column)) }
        MaterialAlertDialogBuilder(this)
            .setTitle(dialogTitle)
            .setView(scroll)
            .setPositiveButton(R.string.report_open_github) { _, _ ->
                val title = titleInput.text.toString().trim().ifEmpty { "Bug report" }
                val body = bodyInput.text.toString()
                openGitHubIssue(title, body)
            }
            .setNeutralButton(R.string.report_copy_details) { _, _ ->
                val title = titleInput.text.toString().trim().ifEmpty { "Bug report" }
                val body = bodyInput.text.toString()
                copyToClipboard("$title\n\n$body")
                toast(getString(R.string.report_copied))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openGitHubIssue(title: String, body: String) {
        val url = BugReporter.issueUrl(title, body)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            copyToClipboard("$title\n\n$body")
            toast(getString(R.string.report_open_failed))
        }
    }

    private fun copyToClipboard(text: String) {
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("Blood Studio report", text))
    }

    private fun showProjectPicker() {
        val projects = store.projects()
        val names = projects.map { it.name }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.action_switch_project)
            .setItems(names) { _, which ->
                projects.getOrNull(which)?.let { openProject(it) }
            }
            .setNeutralButton("New project") { _, _ -> showNewProjectDialog() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showFileActions(file: File) {
        val p = project ?: return
        val options = arrayOf("Rename", "Delete")
        MaterialAlertDialogBuilder(this)
            .setTitle(relative(p, file))
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showRenameDialog(p, file)
                    1 -> confirmDelete(p, file)
                }
            }
            .show()
    }

    private fun showRenameDialog(p: File, file: File) {
        val input = pathInput("")
        input.setText(relative(p, file))
        input.setSelection(input.text.length)
        MaterialAlertDialogBuilder(this)
            .setTitle("Rename file")
            .setView(wrap(input))
            .setPositiveButton("Rename") { _, _ ->
                store.renameFile(p, file, input.text.toString())
                    .onSuccess { renamed ->
                        if (currentFile?.canonicalPath == file.canonicalPath) currentFile = renamed
                        refreshFiles()
                        updateTitle()
                        updateStatus()
                    }
                    .onFailure { toast(it.message ?: "Could not rename file") }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDelete(p: File, file: File) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete ${relative(p, file)}?")
            .setMessage("This cannot be undone.")
            .setPositiveButton("Delete") { _, _ ->
                val wasOpen = currentFile?.canonicalPath == file.canonicalPath
                if (wasOpen) {
                    dirty = false
                    currentFile = null
                }
                store.deleteFile(p, file)
                    .onSuccess {
                        if (wasOpen) {
                            editor.setContent("")
                            editor.setMarkers(emptyList())
                            dirty = false
                        }
                        refreshFiles()
                        updateTitle()
                        updateStatus()
                    }
                    .onFailure { toast(it.message ?: "Could not delete file") }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pathInput(hintText: String): EditText = EditText(this).apply {
        hint = hintText
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setSingleLine(true)
    }

    private fun wrap(view: View): FrameLayout = FrameLayout(this).apply {
        val pad = (24 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad / 3, pad, 0)
        addView(view)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    private companion object {
        const val KEY_PROJECT = "project"
        const val KEY_FILE = "file"
        const val REQ_IMPORT_ZIP = 4101
    }
}
