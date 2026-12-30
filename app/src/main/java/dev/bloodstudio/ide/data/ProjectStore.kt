package dev.bloodstudio.ide.data

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * File-backed project storage. Projects live under [root] and mirror the layout produced by
 * `blood new` (package.blood, main.blood, .gitignore, .gitattributes, AGENTS.md).
 */
class ProjectStore(private val root: File) {

    init {
        if (!root.exists()) root.mkdirs()
    }

    fun projects(): List<File> =
        root.listFiles()
            ?.filter { it.isDirectory && File(it, "package.blood").isFile }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()

    /** Creates the starter project on first launch and returns an existing project otherwise. */
    fun ensureSampleProject(): File {
        projects().firstOrNull()?.let { return it }
        return createProject("hello").getOrThrow()
    }

    fun createProject(rawName: String, blank: Boolean = false): Result<File> = runCatching {
        val name = validatePackageName(rawName)
        val dir = File(root, name)
        require(!dir.exists()) { "A project named \"$name\" already exists." }
        check(dir.mkdirs()) { "Could not create project directory." }
        File(dir, "package.blood").writeText(packageManifest(name))
        File(dir, "main.blood").writeText(if (blank) blankMainTemplate(name) else mainTemplate(name))
        File(dir, ".gitignore").writeText(GITIGNORE)
        File(dir, ".gitattributes").writeText(GITATTRIBUTES)
        File(dir, "AGENTS.md").writeText(AGENTS_MD)
        dir
    }

    fun deleteProject(project: File): Result<Unit> = runCatching {
        val base = root.canonicalFile
        val target = project.canonicalFile
        require(target.parentFile?.canonicalFile == base) { "Refusing to delete a project outside the projects folder." }
        require(File(target, "package.blood").isFile) { "Not a Blood project." }
        check(target.deleteRecursively()) { "Could not delete project." }
    }

    /** All files of [project], skipping the `.blood` build cache directory. */
    fun listFiles(project: File): List<File> {
        val base = project.canonicalFile
        return base.walkTopDown()
            .onEnter { it == base || it.name != ".blood" }
            .filter { it.isFile }
            .sortedWith(
                compareBy<File> { relativePath(project, it).substringBeforeLast('/', "") }
                    .thenBy { it.name },
            )
            .toList()
    }

    fun relativePath(project: File, file: File): String =
        file.canonicalFile.relativeTo(project.canonicalFile).path.replace(File.separatorChar, '/')

    fun createFile(project: File, relativePath: String, initialContent: String = ""): Result<File> =
        runCatching {
            val target = resolveInside(project, relativePath)
            require(!target.exists()) { "\"$relativePath\" already exists." }
            val parent = target.parentFile ?: error("Invalid path.")
            check(parent.exists() || parent.mkdirs()) { "Could not create directory." }
            check(target.createNewFile()) { "Could not create file." }
            target.writeText(initialContent)
            target
        }

    fun renameFile(project: File, file: File, newRelativePath: String): Result<File> = runCatching {
        val target = resolveInside(project, newRelativePath)
        require(!target.exists()) { "\"$newRelativePath\" already exists." }
        check(target.parentFile?.let { it.exists() || it.mkdirs() } == true) {
            "Could not create directory."
        }
        check(file.renameTo(target)) { "Could not rename file." }
        target
    }

    fun deleteFile(project: File, file: File): Result<Unit> = runCatching {
        val base = project.canonicalFile
        require(file.canonicalFile.path.startsWith(base.path + File.separator)) {
            "Refusing to delete a file outside the project."
        }
        require(file.isFile) { "Only files can be deleted." }
        check(file.delete()) { "Could not delete file." }
    }

    fun exportZip(project: File, zipFile: File): Result<File> = runCatching {
        val baseName = project.canonicalFile.name
        check(zipFile.parentFile?.let { it.exists() || it.mkdirs() } == true) {
            "Could not create the ZIP destination directory."
        }
        ZipOutputStream(zipFile.outputStream().buffered()).use { out ->
            for (file in listFiles(project)) {
                out.putNextEntry(ZipEntry("$baseName/${relativePath(project, file)}"))
                file.inputStream().use { it.copyTo(out) }
                out.closeEntry()
            }
        }
        zipFile
    }

    fun importZip(zipFile: File, rawName: String? = null): Result<File> = runCatching {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(zipFile.inputStream().buffered()).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = entry.name.replace('\\', '/').trimStart('/')
                    require(name.isNotEmpty() && name.split('/').none { it == ".." || it == "." }) {
                        "Unsafe path in ZIP archive: ${entry.name}"
                    }
                    entries[name] = zin.readBytes()
                }
                entry = zin.nextEntry
            }
        }
        require(entries.isNotEmpty()) { "The ZIP archive is empty." }

        // Strip one shared top-level folder when it holds package.blood (exportZip layout).
        val tops = entries.keys.map { it.substringBefore('/') }.toSet()
        val prefix = if (tops.size == 1 && entries.containsKey("${tops.first()}/package.blood")) {
            "${tops.first()}/"
        } else {
            ""
        }
        val name = validatePackageName(rawName ?: zipFile.nameWithoutExtension)
        val dir = File(root, name)
        require(!dir.exists()) { "A project named \"$name\" already exists." }
        check(dir.mkdirs()) { "Could not create project directory." }
        try {
            for ((entryName, bytes) in entries) {
                val rel = entryName.removePrefix(prefix)
                if (rel.isEmpty()) continue
                val target = resolveInside(dir, rel)
                check(target.parentFile?.let { it.exists() || it.mkdirs() } == true) {
                    "Could not create directory."
                }
                target.writeBytes(bytes)
            }
        } catch (t: Throwable) {
            dir.deleteRecursively()
            throw t
        }
        dir
    }

    /** Resolves [relativePath] inside [project], refusing paths that escape it. */
    fun resolveInside(project: File, relativePath: String): File {
        val cleaned = relativePath.trim().replace('\\', '/').trimStart('/')
        require(cleaned.isNotEmpty()) { "Path is empty." }
        val base = project.canonicalFile
        val target = File(base, cleaned).canonicalFile
        require(target.path.startsWith(base.path + File.separator)) { "Path escapes the project." }
        return target
    }

    companion object {
        const val GITIGNORE = ".blood/\n*.exe\n*.dll\n*.pdb\n*.lib\n*.exp\n*.o\n*.obj\n"
        const val GITATTRIBUTES = "* text=auto eol=lf\n"
        const val AGENTS_MD = "This is a Blood package (`package.blood` + `.blood` files).\n" +
            "Run `blood guide` for syntax/laws, `blood guide std` for typed stdlib signatures, " +
            "and `blood guide list` for all topics.\n" +
            "Run `blood check` and `blood test` after edits (both auto-sync disk).\n"

        private val NAME_SEGMENT = Regex("^[A-Za-z_][A-Za-z0-9_-]*$")

        /** Package names follow Blood's rule: dot-separated segments, each starting with a letter or `_`. */
        fun validatePackageName(raw: String): String {
            val name = raw.trim()
            require(name.isNotEmpty() && name.length <= 128) { "Project name must be 1-128 characters." }
            for (segment in name.split('.')) {
                require(NAME_SEGMENT.matches(segment)) {
                    "Invalid project name \"$name\": use letters, digits, '_' and '-' (dots separate segments), each segment starting with a letter or '_'."
                }
            }
            return name
        }

        fun packageManifest(pkg: String): String =
            "Package {\n    name: \"$pkg\"\n    version: \"0.1.0\"\n    entry: \"$pkg.main\"\n}\n"

        /** Minimal valid entry point used by "Blank project" (no sample functions or tests). */
        fun blankMainTemplate(pkg: String): String =
            "namespace $pkg\n\n" +
                "pub fn main() {\n" +
                "}\n"

        // Byte-for-byte the templates from anomalyco/blood compiler/drive/cli/new.blood.
        fun mainTemplate(pkg: String): String =
            "namespace $pkg\n\n" +
                "pub fn greet() -> str {\n" +
                "    \"hello from $pkg\\n\"\n" +
                "}\n\n" +
                "pub fn main() needs { std.sys.Stdio } fails { std.sys.IoError } {\n" +
                "    std.sys.Stdio.write_out(greet())?\n" +
                "}\n\n" +
                "test \"greets\" {\n" +
                "    assert greet() == \"hello from $pkg\\n\"\n" +
                "}\n"
    }
}
