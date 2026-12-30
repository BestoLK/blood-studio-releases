package dev.bloodstudio.ide.update

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A published GitHub release from the public release-only repository. */
data class ReleaseInfo(
    val tag: String,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val downloadUrl: String,
    val prerelease: Boolean,
    val publishedAt: String,
)

/** Semantic version with a pre-release suffix (`0.3.0-beta.1`). */
data class Version(val parts: List<Int>, val pre: List<String>?) : Comparable<Version> {
    override fun compareTo(other: Version): Int {
        for (i in 0 until 3) {
            val c = parts[i].compareTo(other.parts[i])
            if (c != 0) return c
        }
        if (pre == null && other.pre == null) return 0
        if (pre == null) return 1 // stable > pre-release
        if (other.pre == null) return -1
        val n = maxOf(pre.size, other.pre.size)
        for (i in 0 until n) {
            val a = pre.getOrNull(i) ?: return -1
            val b = other.pre.getOrNull(i) ?: return 1
            val c = comparePreToken(a, b)
            if (c != 0) return c
        }
        return 0
    }

    private fun comparePreToken(a: String, b: String): Int {
        val an = a.toIntOrNull()
        val bn = b.toIntOrNull()
        if (an != null && bn != null) return an.compareTo(bn)
        if (an != null) return -1
        if (bn != null) return 1
        return a.compareTo(b, ignoreCase = true)
    }
}

/**
 * Checks the public GitHub Releases API for Blood Studio updates.
 *
 * Release channel = latest stable release; Pre-release channel = also considers `prerelease`
 * GitHub releases (and `-beta`/`-alpha`/`-rc` version tags). The app's own version suffix
 * (`-debug` for debug builds) is ignored for comparison.
 */
object Updater {
    const val PUBLIC_OWNER = "BestoLK"
    const val PUBLIC_REPO = "blood-studio-releases"
    const val PUBLIC_REPO_URL = "https://github.com/$PUBLIC_OWNER/$PUBLIC_REPO"
    private const val RELEASES_API = "https://api.github.com/repos/$PUBLIC_OWNER/$PUBLIC_REPO/releases?per_page=30"

    fun parseVersion(raw: String): Version? {
        var s = raw.trim().removePrefix("v").removePrefix("V")
        s = s.substringBefore('+')
        if (s.endsWith("-debug")) s = s.removeSuffix("-debug")
        val main = s.substringBefore('-')
        val preRaw = if (s.contains('-')) s.substringAfter('-') else null
        if (main.isBlank()) return null
        val nums = main.split('.').map { it.toIntOrNull() ?: return null }
        val padded = (nums + listOf(0, 0, 0)).take(3)
        val pre = preRaw?.takeIf { it.isNotBlank() }?.split('.')
        return Version(padded, pre)
    }

    fun checkForUpdate(
        currentVersion: String,
        allowPrerelease: Boolean,
        timeoutMs: Int = 12000,
    ): ReleaseInfo? {
        val current = parseVersion(currentVersion) ?: return null
        val releases = fetchReleases(timeoutMs)
        var best: Pair<Version, ReleaseInfo>? = null
        for (item in releases) {
            val (ver, info) = item
            val isPre = info.prerelease || ver.pre != null
            if (isPre && !allowPrerelease) continue
            val candidate = best
            if (candidate == null || ver > candidate.first) best = ver to info
        }
        val bestRelease = best ?: return null
        return if (bestRelease.first > current) bestRelease.second else null
    }

    private fun fetchReleases(timeoutMs: Int): List<Pair<Version, ReleaseInfo>> {
        val conn = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "BloodStudio-Android")
        }
        try {
            val code = conn.responseCode
            if (code != 200) {
                val remaining = conn.getHeaderField("X-RateLimit-Remaining")
                if (code == 403 && remaining == "0") {
                    throw IOException("GitHub API rate limit exceeded")
                }
                throw IOException("GitHub API HTTP $code")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONArray(body)
            val result = ArrayList<Pair<Version, ReleaseInfo>>()
            for (i in 0 until arr.length()) {
                val o: JSONObject = arr.optJSONObject(i) ?: continue
                if (o.optBoolean("draft", false)) continue
                val tag = o.optString("tag_name").trim()
                val ver = parseVersion(tag) ?: continue
                val info = ReleaseInfo(
                    tag = tag,
                    name = o.optString("name").trim().ifEmpty { tag },
                    body = if (o.isNull("body")) "" else o.optString("body"),
                    htmlUrl = o.optString("html_url"),
                    downloadUrl = findApkUrl(o).ifEmpty { o.optString("html_url") },
                    prerelease = o.optBoolean("prerelease", false) || ver.pre != null,
                    publishedAt = o.optString("published_at"),
                )
                result.add(ver to info)
            }
            return result
        } finally {
            conn.disconnect()
        }
    }

    private fun findApkUrl(o: JSONObject): String {
        val assets: JSONArray = o.optJSONArray("assets") ?: return ""
        for (j in 0 until assets.length()) {
            val a = assets.optJSONObject(j) ?: continue
            val name = a.optString("name")
            if (name.endsWith(".apk", ignoreCase = true) && !name.contains("unsigned", ignoreCase = true)) {
                val url = a.optString("browser_download_url")
                if (url.startsWith("https://")) return url
            }
        }
        return ""
    }
}
