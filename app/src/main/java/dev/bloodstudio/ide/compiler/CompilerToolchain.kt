package dev.bloodstudio.ide.compiler

import android.content.Context
import android.os.Build
import dev.bloodstudio.ide.BuildConfig
import java.io.File
import java.io.FileNotFoundException
import java.util.zip.ZipInputStream

/**
 * Locates the bundled native Blood compiler (`libblood.so` in `nativeLibraryDir`) and unpacks the
 * bundled toolchain assets into app storage on first use:
 *
 *  - `toolchain.zip` → `toolchain/std-store/`, `toolchain/share/`, license files (sealed stdlib).
 *  - `clang-toolchain.zip` → `toolchain/clang/toolchains/llvm/prebuilt/linux-x86_64/...`
 *    (clang 21, ld.lld, bionic sysroot, clang resource headers; NDK-compatible layout).
 *
 * Nothing here is simulated: when a component is not bundled in a particular build, the toolchain
 * reports exactly what is missing.
 */
class CompilerToolchain private constructor(
    val compiler: File,
    val stdStore: File?,
    val shareDir: File?,
    val clangRoot: File?,
    val clangPrebuilt: File?,
    val homeDir: File,
    val tmpDir: File,
    val cacheDir: File,
    val toolchainDir: File,
    val available: Boolean,
    val unavailableReason: String?,
    val canBuildNative: Boolean,
    val buildUnavailableReason: String?,
) {

    fun environment(extra: Map<String, String> = emptyMap()): Map<String, String> {
        val env = HashMap<String, String>()
        env["HOME"] = homeDir.path
        env["TMPDIR"] = tmpDir.path
        env["BLOOD_CACHE_DIR"] = cacheDir.path
        // Do not set BLOOD_OFFLINE: `blood pkg add/update/fetch` need network access to Git.
        env["BLOOD_TOOLCHAIN"] = "local"
        stdStore?.let { env["BLOOD_STD_STORE"] = it.path }

        val pathParts = ArrayList<String>()
        pathParts.add(compiler.parentFile?.path ?: "")
        if (clangPrebuilt != null) {
            env["ANDROID_NDK_HOME"] = clangRoot?.path ?: ""
            env["LD_LIBRARY_PATH"] = File(clangPrebuilt, "lib").path
            pathParts.add(File(clangPrebuilt, "bin").path)
        }
        val gitDir = File(toolchainDir, "git")
        val gitBin = File(gitDir, "bin/git")
        if (gitBin.isFile && gitBin.canExecute()) {
            env["BLOOD_GIT"] = gitBin.path
            pathParts.add(File(gitDir, "bin").path)
        }
        pathParts.add(File(toolchainDir, "bin").path)
        pathParts.add("/system/bin")
        pathParts.add("/system/xbin")
        env["PATH"] = pathParts.filter { it.isNotEmpty() }.joinToString(":")
        env.putAll(extra)
        return env
    }

    companion object {
        // Fingerprint of the bundled toolchain assets (computed at build time). Installing an
        // updated APK over an old one changes this stamp whenever any bundled toolchain asset
        // changed, forcing a clean re-extraction without uninstalling the app.
        private val TOOLCHAIN_STAMP = ".ready-" + BuildConfig.TOOLCHAIN_FINGERPRINT
        private val SHELL_STAMP = ".shell-" + BuildConfig.TOOLCHAIN_FINGERPRINT
        private const val STDLIB_ASSET = "toolchain.zip"
        private const val CLANG_ASSET = "clang-toolchain.zip"
        private const val GIT_ASSET = "git-toolchain.zip"
        private const val SHELL_ASSET = "shell-toolchain.zip"
        private val BASHRC = """
            export TERM=xterm-256color
            export COLORTERM=truecolor
            export LANG=en_US.UTF-8
            export PS1='\[\e[38;5;203m\]blood\[\e[0m\] \[\e[38;5;245m\]\W\[\e[0m\] \$ '
            clear() { printf '\033[H\033[2J\033[3J'; }
            alias ll='ls -la'
            alias ..='cd ..'
            alias la='ls -A'
            if [ -t 1 ]; then
              printf '\n\033[1;38;5;203m'
              cat <<'LKTEAM'
            #    #  #      #### ####  ##  #  #
            #    # #        #   #    #  # ####
            #    ##   ####  #   ###  #### #  #
            #    # #        #   #    #  # #  #
            #### #  #       #   #### #  # #  #
            LKTEAM
              printf '\033[0m\033[1;38;5;255mBlood Studio\033[0m \033[38;5;245m·\033[0m \033[38;5;203mCreado por LK-TEAM\033[0m\n\n'
            fi
        """.trimIndent() + "\n"

        fun prepare(context: Context, onProgress: (String) -> Unit = {}): CompilerToolchain {
            val nativeDir = File(context.applicationInfo.nativeLibraryDir)
            val compiler = File(nativeDir, "libblood.so")
            val toolchainDir = File(context.filesDir, "toolchain")
            val stdStore = File(toolchainDir, "std-store")
            val shareDir = File(toolchainDir, "share")
            val clangRoot = File(toolchainDir, "clang")
            val clangPrebuilt = File(clangRoot, "toolchains/llvm/prebuilt/linux-x86_64")
            val home = File(context.filesDir, "home").apply { mkdirs() }
            val tmp = File(context.cacheDir, "tmp").apply { mkdirs() }
            val cache = File(context.filesDir, "blood-cache").apply { mkdirs() }
            preparePrivateDir(home, cleanBloodChildren = false)
            preparePrivateDir(tmp, cleanBloodChildren = true)

            // Expose the compiler as `blood` on PATH for the terminal (the binary itself is
            // libblood.so inside nativeLibraryDir). That directory path changes between installs,
            // so the wrapper is rewritten on every launch.
            runCatching {
                val binDir = File(toolchainDir, "bin").apply { mkdirs() }
                val wrapper = File(binDir, "blood")
                val script = "#!/system/bin/sh\nexec \"${compiler.path}\" \"\$@\"\n"
                if (!wrapper.isFile || wrapper.readText() != script) wrapper.writeText(script)
                wrapper.setExecutable(true, false)
            }

            var stdlibError: String? = null
            var clangError: String? = null

            val gitDir = File(toolchainDir, "git")
            val stamp = File(toolchainDir, TOOLCHAIN_STAMP)
            if (!stamp.exists()) {
                // The sealed stdlib store is bound to the exact compiler image, and the clang/git
                // toolchains may contain patched scripts/libs. Whenever the bundled assets change,
                // wipe the extracted copies and unpack the new ones freshly so an in-place app
                // update never keeps stale toolchain files.
                runCatching { stdStore.deleteRecursively() }
                runCatching { shareDir.deleteRecursively() }
                runCatching { clangRoot.deleteRecursively() }
                runCatching { gitDir.deleteRecursively() }
                try {
                    onProgress("Unpacking standard library…")
                    extractAsset(context, STDLIB_ASSET, toolchainDir, onProgress)
                } catch (e: FileNotFoundException) {
                    stdlibError = "This build does not bundle $STDLIB_ASSET (std-store/share)."
                } catch (e: Exception) {
                    stdlibError = "Could not unpack $STDLIB_ASSET: ${e.message}"
                }
                try {
                    onProgress("Unpacking clang toolchain…")
                    extractAsset(context, CLANG_ASSET, clangRoot, onProgress)
                } catch (e: FileNotFoundException) {
                    clangError = "This build does not bundle $CLANG_ASSET (clang/lld/sysroot)."
                } catch (e: Exception) {
                    clangError = "Could not unpack $CLANG_ASSET: ${e.message}"
                }
                if (stdlibError == null && clangError == null) {
                    try {
                        onProgress("Unpacking git…")
                        extractAsset(context, GIT_ASSET, gitDir, onProgress)
                    } catch (_: FileNotFoundException) {
                        // Optional component: package installation needs it, compiling does not.
                    } catch (_: Exception) {
                    }
                    try {
                        stamp.writeText(BuildConfig.TOOLCHAIN_FINGERPRINT + "\n")
                    } catch (_: Exception) {
                    }
                }
            }

            val shellDir = File(toolchainDir, "shell")
            val shellStamp = File(shellDir, SHELL_STAMP)
            if (!File(shellDir, "bin/bash").isFile || !shellStamp.isFile) {
                try {
                    onProgress("Unpacking shell…")
                    shellDir.deleteRecursively()
                    extractAsset(context, SHELL_ASSET, shellDir, onProgress)
                    if (File(shellDir, "bin/bash").isFile) {
                        runCatching { shellStamp.writeText(BuildConfig.TOOLCHAIN_FINGERPRINT + "\n") }
                    }
                } catch (_: FileNotFoundException) {
                    // Optional: the terminal falls back to /system/bin/sh.
                } catch (_: Exception) {
                }
            }
            runCatching {
                val rc = File(toolchainDir, "shell/bashrc")
                rc.parentFile?.mkdirs()
                if (!rc.isFile || rc.readText() != BASHRC) rc.writeText(BASHRC)
            }
            // Termux ncurses helpers shipped inside the clang bin dir cannot load their libs here
            // (and `clear` is provided by bashrc as a shell function instead).
            for (extra in listOf("clear", "reset", "tset", "ncursesw6-config")) {
                runCatching { File(clangPrebuilt, "bin/$extra").delete() }
            }

            val clangBin = File(clangPrebuilt, "bin/clang")
            val clangReady = clangBin.isFile && clangBin.canExecute() &&
                File(clangPrebuilt, "sysroot/usr/include").isDirectory &&
                File(clangPrebuilt, "bin/ld.lld").isFile

            val unavailableReason = when {
                !compiler.isFile -> "Native compiler not bundled (missing libblood.so in nativeLibraryDir)."
                !compiler.canExecute() -> "Bundled compiler is not executable: ${compiler.path}"
                stdlibError != null -> stdlibError
                !stdStore.isDirectory -> "std-store is missing from the bundled toolchain."
                Build.SUPPORTED_ABIS.none { it == "arm64-v8a" } && Build.CPU_ABI != "arm64-v8a" ->
                    "Blood Studio's bundled compiler requires an arm64-v8a device."
                else -> null
            }

            val buildUnavailableReason = when {
                unavailableReason != null -> unavailableReason
                clangError != null -> clangError
                !clangReady -> "clang toolchain is missing from the bundled toolchain (clang, ld.lld or sysroot)."
                else -> null
            }

            return CompilerToolchain(
                compiler = compiler,
                stdStore = stdStore.takeIf { it.isDirectory },
                shareDir = shareDir.takeIf { it.isDirectory },
                clangRoot = clangRoot.takeIf { clangReady },
                clangPrebuilt = clangPrebuilt.takeIf { clangReady },
                homeDir = home,
                tmpDir = tmp,
                cacheDir = cache,
                toolchainDir = toolchainDir,
                available = unavailableReason == null,
                unavailableReason = unavailableReason,
                canBuildNative = buildUnavailableReason == null,
                buildUnavailableReason = buildUnavailableReason,
            )
        }

        /**
         * Blood requires its private lock/worker directories to be exactly mode 0700 (no setgid).
         * Android app directories can carry a setgid bit that new child directories inherit, so
         * clear the mode on [dir] and remove stale `blood-*` lock/worker directories created under
         * the inherited bit.
         */
        private fun preparePrivateDir(dir: File, cleanBloodChildren: Boolean) {
            if (!dir.exists()) dir.mkdirs()
            runCatching { android.system.Os.chmod(dir.path, 0x1C0) } // 0o700
            if (!cleanBloodChildren) return
            dir.listFiles()?.forEach { child ->
                if (child.name.startsWith("blood-")) {
                    runCatching {
                        if (child.isDirectory) child.deleteRecursively() else child.delete()
                    }
                }
            }
        }

        private fun extractAsset(
            context: Context,
            assetName: String,
            dest: File,
            onProgress: (String) -> Unit,
        ) {
            val destRoot = dest.canonicalFile
            destRoot.mkdirs()
            context.assets.open(assetName).use { input ->
                ZipInputStream(input.buffered()).use { zin ->
                    val buffer = ByteArray(64 * 1024)
                    var count = 0
                    var entry = zin.nextEntry
                    while (entry != null) {
                        val name = entry.name.replace('\\', '/').trimStart('/')
                        if (name.isNotEmpty() && name.split('/').none { it == ".." || it == "." }) {
                            val out = File(destRoot, name).canonicalFile
                            if (out.path.startsWith(destRoot.path + File.separator)) {
                                if (entry.isDirectory) {
                                    out.mkdirs()
                                } else {
                                    out.parentFile?.mkdirs()
                                    out.outputStream().buffered().use { os ->
                                        while (true) {
                                            val n = zin.read(buffer)
                                            if (n < 0) break
                                            os.write(buffer, 0, n)
                                        }
                                    }
                                    val executable = name.startsWith("bin/") || name.contains("/bin/") ||
                                        name.startsWith("libexec/") || name.contains("/libexec/") ||
                                        name.endsWith(".so")
                                    if (executable) {
                                        out.setExecutable(true, false)
                                    }
                                }
                            }
                        }
                        count++
                        if (count % 200 == 0) onProgress("Unpacking $assetName… ($count files)")
                        zin.closeEntry()
                        entry = zin.nextEntry
                    }
                }
            }
        }
    }
}
