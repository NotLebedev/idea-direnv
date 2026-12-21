package com.notlebedev.direnv.core


import java.io.IOException
import java.io.InputStream
import java.nio.file.Path
import java.util.concurrent.TimeUnit

data class ExportResult(
    val exitCode: Int? = null,
    val stdout: String = "",
    val stderrTail: String = "",
    val notFound: Boolean = false,
    val timedOut: Boolean = false,
    val aborted: Boolean = false,
    val truncated: Boolean = false,
)

fun interface CommandRunner {
    fun run(
        envrcDir: Path,
        env: Map<String, String>,
        timeoutMs: Long,
        cancellation: () -> Boolean,
    ): ExportResult
}

object DirenvCommandRunner : CommandRunner {
    const val MAX_OUTPUT_BYTES = 16 * 1024 * 1024
    private const val STDERR_TAIL_CHARS = 64 * 1024
    private const val POLL_MS = 50L

    fun forExecutable(executable: String): CommandRunner = CommandRunner { envrcDir, env, timeoutMs, cancellation ->
        runWithExecutable(executable, envrcDir, env, timeoutMs, cancellation)
    }

    override fun run(
        envrcDir: Path,
        env: Map<String, String>,
        timeoutMs: Long,
        cancellation: () -> Boolean,
    ): ExportResult = runWithExecutable("direnv", envrcDir, env, timeoutMs, cancellation)

    private fun runWithExecutable(
        executableName: String,
        envrcDir: Path,
        env: Map<String, String>,
        timeoutMs: Long,
        cancellation: () -> Boolean,
    ): ExportResult {
        if (cancellation()) return ExportResult(aborted = true)

        val requested = executableName.trim().ifEmpty { "direnv" }
        val executable = resolveExecutable(requested, env["PATH"], envrcDir)
            ?: return ExportResult(notFound = true)
        val process = try {
            ProcessBuilder(executable, "export", "json")
                .directory(envrcDir.toFile())
                .also { builder ->
                    builder.environment().clear()
                    builder.environment().putAll(env)
                }
                .start()
        } catch (e: IOException) {
            val message = e.message ?: ""
            val notFound = message.contains("No such file") || message.contains("error=2")
            return if (notFound) {
                ExportResult(notFound = true)
            } else {
                ExportResult(exitCode = 1, stderrTail = message)
            }
        }
        val stdout = StringBuilder()
        var stdoutChars = 0
        var stdoutTruncated = false
        val stderr = StringBuilder()
        val stdoutThread = Thread {
            process.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = try {
                        input.read(buffer)
                    } catch (_: IOException) {
                        -1
                    }
                    if (read < 0) break
                    if (stdoutTruncated) continue
                    val remaining = MAX_OUTPUT_BYTES - stdoutChars
                    if (remaining <= 0) {
                        stdoutTruncated = true
                        continue
                    }
                    val take = minOf(read, remaining)
                    stdout.append(String(buffer, 0, take, Charsets.UTF_8))
                    stdoutChars += take
                    if (read > take) stdoutTruncated = true
                }
            }
        }.apply {
            name = "direnv-stdout"
            isDaemon = true
            start()
        }
        val stderrThread = Thread {
            process.errorStream.use { input ->
                readStderrTail(input, stderr)
            }
        }.apply {
            name = "direnv-stderr"
            isDaemon = true
            start()
        }

        val deadline = System.nanoTime() + maxOf(1L, timeoutMs) * 1_000_000L
        var aborted = false
        var timedOut = false
        try {
            while (true) {
                if (cancellation()) {
                    aborted = true
                    break
                }
                if (process.waitFor(POLL_MS, TimeUnit.MILLISECONDS)) break
                if (System.nanoTime() >= deadline) {
                    timedOut = true
                    break
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            aborted = true
        }

        if (aborted || timedOut) destroyTree(process)
        joinQuietly(stdoutThread)
        joinQuietly(stderrThread)
        val exitCode = if (aborted || timedOut) null else process.exitValue()
        return ExportResult(
            exitCode = exitCode,
            stdout = stdout.toString(),
            stderrTail = stderr.toString(),
            timedOut = timedOut,
            aborted = aborted,
            truncated = stdoutTruncated,
        )
    }

    private fun readStderrTail(input: InputStream, out: StringBuilder) {
        val buffer = ByteArray(4096)
        while (true) {
            val read = try {
                input.read(buffer)
            } catch (_: IOException) {
                -1
            }
            if (read < 0) break
            out.append(String(buffer, 0, read, Charsets.UTF_8))
            if (out.length > STDERR_TAIL_CHARS * 2) {
                out.delete(0, out.length - STDERR_TAIL_CHARS)
            }
        }
        if (out.length > STDERR_TAIL_CHARS) {
            out.delete(0, out.length - STDERR_TAIL_CHARS)
        }
    }

    private fun destroyTree(process: Process) {
        val handle = process.toHandle()
        val descendants = try {
            handle.descendants().toList()
        } catch (_: Exception) {
            emptyList()
        }
        handle.destroy()
        descendants.forEach { runCatching { it.destroy() } }
        try {
            process.waitFor(200, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        runCatching {
            handle.descendants().toList().forEach { it.destroyForcibly() }
            handle.destroyForcibly()
        }
        try {
            process.waitFor(1, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun joinQuietly(thread: Thread) {
        try {
            thread.join(1000)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
    private fun resolveExecutable(name: String, path: String?, workDir: Path): String? {
        val suffixes = if (System.getProperty("os.name").lowercase().contains("win")) {
            listOf("", ".exe", ".bat", ".cmd")
        } else {
            listOf("")
        }
        if (name.contains('/') || name.contains('\\') || java.io.File(name).isAbsolute) {
            val direct = java.io.File(name).let {
                if (it.isAbsolute) it else java.io.File(workDir.toFile(), name)
            }
            for (suffix in suffixes) {
                val candidate = if (suffix.isEmpty()) direct else java.io.File(direct.parentFile, direct.name + suffix)
                if (candidate.isFile && candidate.canExecute()) return candidate.absolutePath
            }
            return null
        }
        val dirs = (path ?: return null).split(java.io.File.pathSeparatorChar).filter { it.isNotEmpty() }
        for (rawDir in dirs) {
            val dirFile = java.io.File(rawDir).let { if (it.isAbsolute) it else java.io.File(workDir.toFile(), rawDir) }
            for (suffix in suffixes) {
                val candidate = java.io.File(dirFile, name + suffix)
                if (candidate.isFile && candidate.canExecute()) return candidate.absolutePath
            }
        }
        return null
    }
}
