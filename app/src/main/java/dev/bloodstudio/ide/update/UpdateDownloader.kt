package dev.bloodstudio.ide.update

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException

/** Downloads a release APK from GitHub into app cache with progress and cancellation. */
object UpdateDownloader {

    fun download(
        url: String,
        dest: File,
        onProgress: (downloaded: Long, total: Long) -> Unit,
        isCancelled: () -> Boolean,
        timeoutMs: Int = 30000,
    ): Result<File> = runCatching {
        val parent = dest.parentFile ?: throw IOException("Invalid download path")
        check(parent.exists() || parent.mkdirs()) { "Could not create download folder" }
        val part = File(parent, dest.name + ".part")
        if (part.exists()) part.delete()

        var current = URL(url)
        var connection: HttpURLConnection? = null
        try {
            var hops = 0
            while (true) {
                if (isCancelled()) throw CancellationException("Download cancelled")
                val conn = current.openConnection() as? HttpURLConnection
                    ?: throw IOException("Unsupported download URL")
                connection = conn
                conn.requestMethod = "GET"
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", "BloodStudio-Android")
                conn.setRequestProperty("Accept", "application/octet-stream")
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")
                        ?: throw IOException("Redirect without location")
                    conn.disconnect()
                    if (++hops > 6) throw IOException("Too many redirects")
                    current = URL(current, location)
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw IOException("HTTP $code")
                }
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: 0L
                var done = 0L
                conn.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (isCancelled()) throw CancellationException("Download cancelled")
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            onProgress(done, total)
                        }
                        output.flush()
                    }
                }
                if (isCancelled()) throw CancellationException("Download cancelled")
                if (total > 0 && done != total) {
                    throw IOException("Incomplete download ($done/$total bytes)")
                }
                break
            }
        } catch (t: Throwable) {
            part.delete()
            throw t
        } finally {
            runCatching { connection?.disconnect() }
        }

        // Basic sanity check: an APK is a ZIP archive, not an HTML error page.
        val magic = ByteArray(2)
        FileInputStream(part).use { input ->
            if (input.read(magic) != 2 ||
                magic[0] != 'P'.code.toByte() ||
                magic[1] != 'K'.code.toByte()
            ) {
                part.delete()
                throw IOException("Downloaded file is not an APK")
            }
        }
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
        dest
    }
}
