package dev.bloodstudio.ide.terminal

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** JNI bindings to the tiny forkpty bridge in `src/main/cpp/bloodpty.c`. */
object BloodPty {
    init {
        System.loadLibrary("bloodpty")
    }

    external fun create(argv: Array<String>, cwd: String, env: Array<String>, rows: Int, cols: Int): IntArray?
    external fun resize(fd: Int, rows: Int, cols: Int)
    external fun waitFor(pid: Int): Int
    external fun close(fd: Int)
    external fun read(fd: Int, out: ByteArray): Int
    external fun write(fd: Int, data: ByteArray, off: Int, len: Int): Int
}

/** One interactive PTY session (a shell running inside a pseudo-terminal). */
class TerminalSession(
    private val onOutput: (ByteArray) -> Unit,
    private val onExit: (Int) -> Unit,
) {
    @Volatile
    private var fd: Int = -1

    @Volatile
    private var pid: Int = -1
    private val running = AtomicBoolean(false)
    private var reader: Thread? = null

    val isRunning: Boolean get() = running.get()

    fun start(argv: Array<String>, cwd: File, env: Map<String, String>, rows: Int, cols: Int): Boolean {
        close()
        val envArray = env.map { "${it.key}=${it.value}" }.toTypedArray()
        val result = try {
            BloodPty.create(argv, cwd.absolutePath, envArray, rows, cols)
        } catch (t: Throwable) {
            null
        } ?: return false
        if (result.size < 2 || result[0] < 0) return false
        fd = result[0]
        pid = result[1]
        running.set(true)
        reader = Thread({ readLoop() }, "blood-pty-reader").apply {
            isDaemon = true
            start()
        }
        return true
    }

    private fun readLoop() {
        val buffer = ByteArray(8192)
        while (running.get()) {
            val myFd = fd
            if (myFd < 0) break
            val n = try {
                BloodPty.read(myFd, buffer)
            } catch (t: Throwable) {
                -1
            }
            if (n > 0) {
                onOutput(buffer.copyOf(n))
            } else {
                // 0 / EIO / EBADF: the child exited or the master was closed.
                break
            }
        }
        running.set(false)
        val myPid = pid
        val code = if (myPid > 0) {
            try {
                BloodPty.waitFor(myPid)
            } catch (t: Throwable) {
                -1
            }
        } else {
            -1
        }
        onExit(code)
    }

    fun write(data: ByteArray) {
        val myFd = fd
        if (myFd < 0 || data.isEmpty()) return
        synchronized(this) {
            var off = 0
            while (off < data.size) {
                val n = try {
                    BloodPty.write(myFd, data, off, data.size - off)
                } catch (t: Throwable) {
                    -1
                }
                if (n <= 0) break
                off += n
            }
        }
    }

    fun write(text: String) = write(text.toByteArray(Charsets.UTF_8))

    fun resize(rows: Int, cols: Int) {
        val myFd = fd
        if (myFd >= 0 && rows > 0 && cols > 0) {
            runCatching { BloodPty.resize(myFd, rows, cols) }
        }
    }

    fun close() {
        running.set(false)
        val myFd = fd
        fd = -1
        if (myFd >= 0) runCatching { BloodPty.close(myFd) }
        val myPid = pid
        if (myPid > 0) {
            runCatching { android.os.Process.sendSignal(myPid, 15) } // SIGTERM
        }
    }
}
