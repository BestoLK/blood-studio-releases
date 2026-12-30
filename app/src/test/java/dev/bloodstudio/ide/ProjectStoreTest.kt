package dev.bloodstudio.ide.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun newStore() = ProjectStore(File(tmp.root, "projects"))

    @Test
    fun createsBloodNewLayout() {
        val store = newStore()
        val project = store.createProject("hello").getOrThrow()

        assertTrue(File(project, "package.blood").readText().contains("entry: \"hello.main\""))
        assertTrue(File(project, "main.blood").readText().contains("pub fn main() needs { std.sys.Stdio }"))
        assertTrue(File(project, "main.blood").readText().contains("test \"greets\""))
        assertTrue(File(project, ".gitignore").isFile)
        assertTrue(File(project, "AGENTS.md").isFile)
        assertEquals(listOf("hello"), store.projects().map { it.name })
    }

    @Test
    fun createsBlankProject() {
        val store = newStore()
        val project = store.createProject("blanky", blank = true).getOrThrow()
        assertEquals("namespace blanky\n\npub fn main() {\n}\n", File(project, "main.blood").readText())
        assertTrue(File(project, "package.blood").readText().contains("entry: \"blanky.main\""))
    }

    @Test
    fun deletesProjectSafely() {
        val store = newStore()
        val project = store.createProject("todelete").getOrThrow()
        val outside = File(tmp.root, "outside").apply { mkdirs() }
        assertTrue(store.deleteProject(outside).isFailure)
        store.deleteProject(project).getOrThrow()
        assertFalse(project.exists())
        assertTrue(store.projects().isEmpty())
    }

    @Test
    fun sampleProjectIsCreatedOnce() {
        val store = newStore()
        val first = store.ensureSampleProject()
        val second = store.ensureSampleProject()
        assertEquals("hello", first.name)
        assertEquals(first.canonicalPath, second.canonicalPath)
        assertEquals(1, store.projects().size)
    }

    @Test
    fun validatesProjectNames() {
        val store = newStore()
        assertTrue(store.createProject("").isFailure)
        assertTrue(store.createProject("1bad").isFailure)
        assertTrue(store.createProject("has space").isFailure)
        assertTrue(store.createProject("bad..name").isFailure)
        assertTrue(store.createProject("ok.name").isSuccess)
        assertTrue(store.createProject("ok.name").isFailure) // duplicate
    }

    @Test
    fun fileLifecycle() {
        val store = newStore()
        val project = store.createProject("demo").getOrThrow()

        val created = store.createFile(project, "src/util.blood", "namespace demo\n").getOrThrow()
        assertEquals("src/util.blood", store.relativePath(project, created))
        assertTrue(store.listFiles(project).any { it.name == "util.blood" })

        val renamed = store.renameFile(project, created, "lib/helpers.blood").getOrThrow()
        assertFalse(created.exists())
        assertEquals("lib/helpers.blood", store.relativePath(project, renamed))

        store.deleteFile(project, renamed).getOrThrow()
        assertFalse(renamed.exists())
    }

    @Test
    fun rejectsPathsEscapingTheProject() {
        val store = newStore()
        val project = store.createProject("safe").getOrThrow()

        assertTrue(store.createFile(project, "../evil.blood").isFailure)
        assertTrue(store.createFile(project, "a/../../evil.blood").isFailure)
        assertTrue(store.createFile(project, "..\\evil.blood").isFailure)
        assertFalse(File(project.parentFile, "evil.blood").exists())
    }

    @Test
    fun zipRoundTrip() {
        val store = newStore()
        val project = store.createProject("zipped").getOrThrow()
        store.createFile(project, "src/util.blood", "namespace zipped\n").getOrThrow()

        val zip = File(tmp.root, "zipped.zip")
        store.exportZip(project, zip).getOrThrow()
        assertTrue(zip.length() > 0)

        val imported = store.importZip(zip, "restored").getOrThrow()
        assertEquals("restored", imported.name)
        assertEquals(
            "namespace zipped\n",
            File(imported, "src/util.blood").readText(),
        )
        assertTrue(File(imported, "package.blood").readText().contains("name: \"zipped\""))
        assertTrue(store.importZip(zip, "restored").isFailure) // duplicate
    }

    @Test
    fun zipImportRejectsTraversalEntries() {
        val store = newStore()
        val zip = File(tmp.root, "evil.zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(java.util.zip.ZipEntry("../../escape.txt"))
            out.write("nope".toByteArray())
            out.closeEntry()
        }
        assertTrue(store.importZip(zip, "evil").isFailure)
        assertFalse(File(tmp.root.parentFile, "escape.txt").exists())
    }
}
