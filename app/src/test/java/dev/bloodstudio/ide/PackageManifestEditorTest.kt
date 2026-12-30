package dev.bloodstudio.ide

import dev.bloodstudio.ide.compiler.PackageManifestEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageManifestEditorTest {

    // Exact output produced by `blood pkg add http` (compiler v0.0.26) when grants are missing.
    private val httpOutput = """
        pkg: authority approval required (no files modified)
          direct dependency 'http' requires caps: [.Clock, .Fs, .Net, .Process, .Random, .Scheduler]
            manifest: Dep { name: "http", source: .Blood, caps: [.Clock, .Fs, .Net, .Process, .Random, .Scheduler] }
            flags:    --caps Clock,Fs,Net,Process,Random,Scheduler
          transitive dependency 'schedule' (via http -> schedule) requires caps: [.Clock]
            grants:   Grant { via: ["http", "schedule"], caps: [.Clock] }
          transitive dependency 'tls' (via http -> tls) requires caps: [.Fs]
            grants:   Grant { via: ["http", "tls"], caps: [.Fs] }
          transitive dependency 'tls.io' (via http -> tls.io) requires caps: [.Fs, .Net]
            grants:   Grant { via: ["http", "tls.io"], caps: [.Fs, .Net] }
    """.trimIndent()

    private val freshManifest = """
        Package {
            name: "hello"
            version: "0.1.0"
            entry: "hello.main"
        }
    """.trimIndent() + "\n"

    @Test
    fun parsesRealCompilerOutput() {
        val req = PackageManifestEditor.parseRequirements(httpOutput)
        assertEquals(
            listOf(
                """Grant { via: ["http", "schedule"], caps: [.Clock] }""",
                """Grant { via: ["http", "tls"], caps: [.Fs] }""",
                """Grant { via: ["http", "tls.io"], caps: [.Fs, .Net] }""",
            ),
            req.grants,
        )
        assertEquals("--caps Clock,Fs,Net,Process,Random,Scheduler", req.capsFlag)
        assertEquals(
            listOf("--caps", "Clock,Fs,Net,Process,Random,Scheduler"),
            PackageManifestEditor.capsArgs(req.capsFlag),
        )
    }

    @Test
    fun insertsGrantsIntoFreshManifest() {
        val req = PackageManifestEditor.parseRequirements(httpOutput)
        val updated = PackageManifestEditor.insertGrants(freshManifest, req.grants)
        assertTrue(updated.contains("grants: ["))
        for (g in req.grants) assertTrue(updated.contains(g))
        assertTrue(updated.trimEnd().endsWith("}"))
        // Existing fields are preserved.
        assertTrue(updated.contains("""name: "hello""""))
        assertTrue(updated.contains("""entry: "hello.main""""))
        // The grants block is inside the Package block: only one closing brace at the end.
        val body = updated.substringAfter("grants: [").substringBefore("]")
        assertFalse(body.contains("}"))
    }

    @Test
    fun insertGrantsIsIdempotent() {
        val req = PackageManifestEditor.parseRequirements(httpOutput)
        val once = PackageManifestEditor.insertGrants(freshManifest, req.grants)
        val twice = PackageManifestEditor.insertGrants(once, req.grants)
        assertEquals(once, twice)
    }

    @Test
    fun appendsToExistingGrantsList() {
        val existing = """
            Package {
                name: "hello"
                grants: [
                    Grant { via: ["http", "schedule"], caps: [.Clock] },
                ]
            }
        """.trimIndent() + "\n"
        val req = PackageManifestEditor.parseRequirements(httpOutput)
        val updated = PackageManifestEditor.insertGrants(existing, req.grants)
        // Only the two missing grants are added; the existing one is not duplicated.
        assertEquals(1, Regex("""via: \["http", "schedule"]""").findAll(updated).count())
        assertTrue(updated.contains("""via: ["http", "tls"], caps: [.Fs]"""))
        assertTrue(updated.contains("""via: ["http", "tls.io"], caps: [.Fs, .Net]"""))
        assertNotNull(updated)
    }

    @Test
    fun outputWithoutAuthorityIsIgnored() {
        val req = PackageManifestEditor.parseRequirements("pkg: added csv\n  + csv 0.1.0\n")
        assertTrue(req.grants.isEmpty())
        assertEquals(null, req.capsFlag)
    }
}
