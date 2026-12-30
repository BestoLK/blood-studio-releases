package dev.bloodstudio.ide.compiler

/**
 * Helpers for the `blood pkg add` authority flow. When a package needs capabilities the compiler
 * exits with `pkg: authority approval required (no files modified)` and prints the exact grants
 * and `--caps` flag to apply. These pure functions parse that output and insert the grants into
 * `package.blood` so the add can be retried automatically.
 */
object PackageManifestEditor {

    data class Requirements(val grants: List<String>, val capsFlag: String?)

    fun parseRequirements(output: String): Requirements {
        val grants = ArrayList<String>()
        var capsFlag: String? = null
        for (raw in output.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("flags:")) {
                val idx = line.indexOf("--caps")
                if (idx >= 0 && capsFlag == null) {
                    val caps = line.substring(idx + "--caps".length).trim().substringBefore(' ')
                    if (caps.isNotEmpty()) capsFlag = "--caps $caps"
                }
                continue
            }
            if (line.startsWith("grants:")) {
                val idx = line.indexOf("Grant {")
                if (idx >= 0) {
                    val grant = line.substring(idx).trim()
                    if (grant.endsWith("}")) grants.add(grant)
                }
            }
        }
        return Requirements(grants, capsFlag)
    }

    /** Splits a parsed `--caps A,B` flag into arguments for `blood pkg add`. */
    fun capsArgs(capsFlag: String?): List<String> =
        capsFlag?.split(' ')?.filter { it.isNotEmpty() } ?: emptyList()

    /**
     * Inserts [grants] into the `grants: [...]` list of a `Package { ... }` manifest, creating the
     * list before the closing brace when absent. Grants already present verbatim are skipped.
     */
    fun insertGrants(manifest: String, grants: List<String>): String {
        if (grants.isEmpty()) return manifest
        val newOnes = grants.filter { !manifest.contains(it) }
        if (newOnes.isEmpty()) return manifest

        val grantsIdx = manifest.indexOf("grants:")
        if (grantsIdx >= 0) {
            val open = manifest.indexOf('[', grantsIdx)
            if (open >= 0) {
                var depth = 0
                var i = open
                while (i < manifest.length) {
                    when (manifest[i]) {
                        '[' -> depth++
                        ']' -> {
                            depth--
                            if (depth == 0) break
                        }
                    }
                    i++
                }
                if (i < manifest.length) {
                    val before = manifest.substring(0, i).trimEnd()
                    val needsComma = !before.endsWith("[") && !before.endsWith(",")
                    val insertion = StringBuilder()
                    for ((k, g) in newOnes.withIndex()) {
                        insertion.append(if (needsComma || k > 0) ",\n        " else "\n        ").append(g)
                    }
                    return manifest.substring(0, i) + insertion + "\n    " + manifest.substring(i)
                }
            }
        }

        val close = manifest.lastIndexOf('}')
        if (close < 0) return manifest
        val before = manifest.substring(0, close).trimEnd()
        val block = StringBuilder(before).append("\n    grants: [\n")
        for ((k, g) in newOnes.withIndex()) {
            block.append("        ").append(g)
            if (k < newOnes.size - 1) block.append(',')
            block.append('\n')
        }
        block.append("    ]\n}\n")
        return block.toString()
    }
}
