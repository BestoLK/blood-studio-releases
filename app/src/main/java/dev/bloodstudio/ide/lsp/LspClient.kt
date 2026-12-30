package dev.bloodstudio.ide.lsp

import android.net.Uri
import dev.bloodstudio.ide.compiler.CompilerToolchain
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class LspPosition(val line: Int, val character: Int)

data class LspRange(val start: LspPosition, val end: LspPosition)

data class LspDiagnostic(
    val range: LspRange,
    val severity: Int,
    val message: String,
    val code: String?,
    val source: String?,
)

data class LspLocation(val uri: String, val range: LspRange)

data class LspSymbol(val name: String, val kind: Int, val range: LspRange, val selectionRange: LspRange)

/**
 * JSON-RPC 2.0 client for `blood lsp` (stdin/stdout, `Content-Length` framing). The server is the
 * real bundled compiler binary; its advertised capabilities are diagnostics, hover, definition,
 * document/workspace symbols and folding ranges (no completion/rename upstream).
 */
class LspClient(
    private val toolchain: CompilerToolchain,
    private val projectDir: File,
    private val onDiagnostics: (uri: String, diagnostics: List<LspDiagnostic>) -> Unit,
    private val onLog: (String) -> Unit = {},
) {
    private var process: Process? = null
    private var input: OutputStream? = null
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, (JSONObject?) -> Unit>()

    @Volatile
    private var running = false

    val isRunning: Boolean get() = running

    fun start(): Boolean {
        if (!toolchain.available || running) return running
        return try {
            val pb = ProcessBuilder(listOf(toolchain.compiler.path, "lsp"))
            pb.directory(projectDir)
            val env = pb.environment()
            env.clear()
            env.putAll(toolchain.environment())
            val p = pb.start()
            process = p
            input = p.outputStream
            running = true
            Thread({ readLoop(p) }, "blood-lsp-reader").apply { isDaemon = true; start() }
            Thread({
                try {
                    p.errorStream.bufferedReader().forEachLine { line -> onLog(line) }
                } catch (_: Exception) {
                }
            }, "blood-lsp-stderr").apply { isDaemon = true; start() }
            true
        } catch (e: Exception) {
            onLog("Could not start blood lsp: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
    }

    fun initialize(rootDir: File, onResult: (Boolean) -> Unit) {
        val params = JSONObject()
            .put("processId", android.os.Process.myPid())
            .put("rootUri", uriOf(rootDir))
            .put("rootPath", rootDir.absolutePath)
            .put(
                "capabilities",
                JSONObject().put(
                    "general",
                    JSONObject().put("positionEncodings", JSONArray().put("utf-16")),
                ),
            )
        request("initialize", params) { result ->
            if (result != null) {
                notify("initialized", JSONObject())
                onResult(true)
            } else {
                onResult(false)
            }
        }
    }

    fun didOpen(file: File, text: String, version: Int = 1) {
        notify(
            "textDocument/didOpen",
            JSONObject().put(
                "textDocument",
                JSONObject()
                    .put("uri", uriOf(file))
                    .put("languageId", "blood")
                    .put("version", version)
                    .put("text", text),
            ),
        )
    }

    fun didChange(file: File, text: String, version: Int) {
        notify(
            "textDocument/didChange",
            JSONObject()
                .put("textDocument", JSONObject().put("uri", uriOf(file)).put("version", version))
                .put(
                    "contentChanges",
                    JSONArray().put(JSONObject().put("text", text)),
                ),
        )
    }

    fun didSave(file: File, text: String) {
        notify(
            "textDocument/didSave",
            JSONObject()
                .put("textDocument", JSONObject().put("uri", uriOf(file)))
                .put("text", text),
        )
    }

    fun didClose(file: File) {
        notify("textDocument/didClose", JSONObject().put("textDocument", JSONObject().put("uri", uriOf(file))))
    }

    fun hover(file: File, line: Int, character: Int, onResult: (String?) -> Unit) {
        request(
            "textDocument/hover",
            textPositionParams(file, line, character),
        ) { result ->
            val contents = result?.opt("contents")
            val text = when (contents) {
                is JSONObject -> contents.optString("value")
                is JSONArray -> (0 until contents.length()).joinToString("\n") { i ->
                    val item = contents.opt(i)
                    if (item is JSONObject) item.optString("value") else item.toString()
                }
                is String -> contents
                else -> null
            }
            onResult(text?.takeIf { it.isNotEmpty() })
        }
    }

    fun definition(file: File, line: Int, character: Int, onResult: (LspLocation?) -> Unit) {
        request("textDocument/definition", textPositionParams(file, line, character)) { result ->
            val loc = when (result) {
                is JSONObject -> parseLocation(result)
                is JSONArray -> (0 until result.length()).mapNotNull { i ->
                    (result.opt(i) as? JSONObject)?.let { parseLocation(it) }
                }.firstOrNull()
                else -> null
            }
            onResult(loc)
        }
    }

    fun documentSymbols(file: File, onResult: (List<LspSymbol>) -> Unit) {
        request(
            "textDocument/documentSymbol",
            JSONObject().put("textDocument", JSONObject().put("uri", uriOf(file))),
        ) { result ->
            val out = ArrayList<LspSymbol>()
            if (result is JSONArray) {
                for (i in 0 until result.length()) {
                    val o = result.optJSONObject(i) ?: continue
                    val range = parseRange(o.optJSONObject("range")) ?: continue
                    val sel = parseRange(o.optJSONObject("selectionRange")) ?: range
                    out.add(LspSymbol(o.optString("name"), o.optInt("kind", 1), range, sel))
                }
            }
            onResult(out)
        }
    }

    fun workspaceSymbols(query: String, onResult: (List<LspSymbol>) -> Unit) {
        request("workspace/symbol", JSONObject().put("query", query)) { result ->
            val out = ArrayList<LspSymbol>()
            if (result is JSONArray) {
                for (i in 0 until result.length()) {
                    val o = result.optJSONObject(i) ?: continue
                    val loc = o.optJSONObject("location") ?: continue
                    val range = parseRange(loc.optJSONObject("range")) ?: continue
                    out.add(LspSymbol(o.optString("name"), o.optInt("kind", 1), range, range))
                }
            }
            onResult(out)
        }
    }

    fun shutdown() {
        if (!running) return
        request("shutdown", JSONObject()) {
            notify("exit", JSONObject())
        }
        Thread {
            try {
                Thread.sleep(400)
            } catch (_: InterruptedException) {
            }
            running = false
            runCatching { process?.destroy() }
            runCatching { process?.waitFor(1, java.util.concurrent.TimeUnit.SECONDS) }
            runCatching { process?.destroyForcibly() }
            process = null
            input = null
        }.apply { isDaemon = true; start() }
    }

    private fun textPositionParams(file: File, line: Int, character: Int): JSONObject =
        JSONObject()
            .put("textDocument", JSONObject().put("uri", uriOf(file)))
            .put("position", JSONObject().put("line", line).put("character", character))

    private fun request(method: String, params: JSONObject, callback: (JSONObject?) -> Unit) {
        if (!running) {
            callback(null)
            return
        }
        val id = nextId.getAndIncrement()
        pending[id] = callback
        writeMessage(
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", id)
                .put("method", method)
                .put("params", params),
        )
    }

    private fun notify(method: String, params: JSONObject) {
        if (!running) return
        writeMessage(
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("method", method)
                .put("params", params),
        )
    }

    private fun writeMessage(message: JSONObject) {
        val body = message.toString().toByteArray(StandardCharsets.UTF_8)
        synchronized(this) {
            val out = input ?: return
            try {
                out.write("Content-Length: ${body.size}\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                out.write(body)
                out.flush()
            } catch (e: Exception) {
                onLog("LSP write failed: ${e.message}")
            }
        }
    }

    private fun readLoop(p: Process) {
        try {
            val stream = BufferedInputStream(p.inputStream)
            while (running) {
                val headers = readHeaders(stream) ?: break
                val length = headers["content-length"]?.toIntOrNull() ?: break
                val body = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = stream.read(body, read, length - read)
                    if (n < 0) return
                    read += n
                }
                dispatch(JSONObject(String(body, StandardCharsets.UTF_8)))
            }
        } catch (_: Exception) {
        }
        running = false
        val callbacks = pending.values.toList()
        pending.clear()
        for (cb in callbacks) runCatching { cb(null) }
    }

    private fun readHeaders(stream: InputStream): Map<String, String>? {
        val headers = HashMap<String, String>()
        val line = StringBuilder()
        while (true) {
            val b = stream.read()
            if (b < 0) return null
            if (b == '\r'.code) continue
            if (b == '\n'.code) {
                if (line.isEmpty()) {
                    if (headers.isNotEmpty()) return headers
                } else {
                    val s = line.toString()
                    val idx = s.indexOf(':')
                    if (idx > 0) {
                        headers[s.substring(0, idx).trim().lowercase()] = s.substring(idx + 1).trim()
                    }
                    line.setLength(0)
                }
            } else {
                line.append(b.toChar())
            }
        }
    }

    private fun dispatch(msg: JSONObject) {
        val method = msg.optString("method", "")
        if (method.isEmpty() && msg.has("id")) {
            val idValue = msg.opt("id")
            val id = when (idValue) {
                is Number -> idValue.toInt()
                else -> idValue.toString().toIntOrNull()
            } ?: return
            val cb = pending.remove(id) ?: return
            val result = if (msg.has("error")) null else msg.opt("result")?.takeIf { it != JSONObject.NULL } as? JSONObject
            cb(result)
            return
        }
        when (method) {
            "textDocument/publishDiagnostics" -> {
                val params = msg.optJSONObject("params") ?: return
                val uri = params.optString("uri")
                val arr = params.optJSONArray("diagnostics") ?: JSONArray()
                val list = ArrayList<LspDiagnostic>()
                for (i in 0 until arr.length()) {
                    val d = arr.optJSONObject(i) ?: continue
                    val range = parseRange(d.optJSONObject("range")) ?: continue
                    val codeValue = d.opt("code")
                    list.add(
                        LspDiagnostic(
                            range = range,
                            severity = d.optInt("severity", 1),
                            message = d.optString("message"),
                            code = codeValue?.takeIf { it != JSONObject.NULL }?.toString(),
                            source = d.optString("source").takeIf { it.isNotEmpty() },
                        ),
                    )
                }
                onDiagnostics(uri, list)
            }
            "window/showMessage", "window/logMessage" -> {
                val params = msg.optJSONObject("params")
                val text = params?.optString("message").orEmpty()
                if (text.isNotEmpty()) onLog(text)
            }
        }
    }

    private fun parseRange(obj: JSONObject?): LspRange? {
        obj ?: return null
        val start = obj.optJSONObject("start") ?: return null
        val end = obj.optJSONObject("end") ?: return null
        return LspRange(
            LspPosition(start.optInt("line", 0), start.optInt("character", 0)),
            LspPosition(end.optInt("line", 0), end.optInt("character", 0)),
        )
    }

    private fun parseLocation(obj: JSONObject): LspLocation? {
        val uri = obj.optString("uri").takeIf { it.isNotEmpty() } ?: return null
        val range = parseRange(obj.optJSONObject("range")) ?: return null
        return LspLocation(uri, range)
    }

    companion object {
        fun uriOf(file: File): String = Uri.fromFile(file.canonicalFile).toString()

        fun fileOf(uri: String): File? {
            return try {
                val parsed = Uri.parse(uri)
                if (parsed.scheme == "file") File(parsed.path ?: return null) else null
            } catch (_: Exception) {
                null
            }
        }
    }
}
