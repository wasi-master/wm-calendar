package com.wasimaster.wmcalendar.desktop

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * One desktop app per person. The first launch holds a lock on desktop.lock in the data folder
 * and listens on a loopback port it writes, with a random token, to desktop.port (owner-only). A
 * later launch finds the lock taken, sends its arguments (.ics paths, webcal: and https: links)
 * to that port with the token, and exits; the first one shows its window and handles them.
 *
 * The lock is the system's, so it goes with the process that held it, even after a crash. The
 * terminal app takes no part in this: it may run beside the desktop app at any time.
 */
internal class SingleInstance private constructor(
    private val channel: FileChannel?,
    private val lock: FileLock?,
    private val portFile: Path,
) {
    private val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private var server: ServerSocket? = null

    /** Starts taking later launches' arguments; [onLaunch] runs on a background thread, with an empty list for a bare launch. */
    fun listen(onLaunch: (List<String>) -> Unit) {
        val socket = try {
            ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        } catch (e: IOException) {
            log("No single-instance port: ${e.javaClass.simpleName}")
            return
        }
        server = socket
        try {
            FileIo.writeAtomic(portFile, "${socket.localPort}\n$token\n".toByteArray(Charsets.UTF_8))
        } catch (e: IOException) {
            log("Could not write desktop.port: ${e.javaClass.simpleName}")
        }
        thread(isDaemon = true, name = "wm-instance") {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: IOException) {
                    break
                }
                try {
                    client.use { c ->
                        c.soTimeout = 5000
                        val input = DataInputStream(c.getInputStream().buffered())
                        if (input.readUTF() != token) return@use
                        val count = input.readInt()
                        if (count !in 0..256) return@use
                        val args = List(count) { input.readUTF() }
                        c.getOutputStream().apply { write(1); flush() }
                        onLaunch(args)
                    }
                } catch (e: Exception) {
                    log("A second launch could not be read: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    fun release() {
        try {
            server?.close()
        } catch (e: IOException) {
            // Closing anyway.
        }
        try {
            Files.deleteIfExists(portFile)
            lock?.release()
            channel?.close()
        } catch (e: IOException) {
            // The system drops the lock with the process.
        }
    }

    companion object {
        /**
         * The lock for this launch, or null when another launch holds it; the arguments have then
         * been handed to it (or could not be) and this process should exit.
         */
        fun acquire(dataDir: Path, args: List<String>): SingleInstance? {
            val portFile = dataDir.resolve("desktop.port")
            val channel = try {
                FileChannel.open(dataDir.resolve("desktop.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            } catch (e: IOException) {
                log("No lock file, so no single-instance check: ${e.javaClass.simpleName}")
                return SingleInstance(null, null, portFile)
            }
            val lock = try {
                channel.tryLock()
            } catch (e: IOException) {
                // A file system without locks: run on, without the check.
                log("Could not lock desktop.lock: ${e.javaClass.simpleName}")
                return SingleInstance(channel, null, portFile)
            }
            if (lock != null) return SingleInstance(channel, lock, portFile)
            channel.close()
            if (!forward(portFile, args.map(::absolute))) {
                log("WM Calendar is already running but did not answer.")
            }
            return null
        }

        /** Paths made absolute, since the running app has another working folder. */
        private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]+:")

        private fun absolute(arg: String): String {
            // Two letters or more before the colon: a URI scheme, not a Windows drive.
            if (arg.startsWith("-") || scheme.containsMatchIn(arg)) return arg
            val file = File(arg)
            return if (file.exists()) file.absolutePath else arg
        }

        private fun forward(portFile: Path, args: List<String>): Boolean {
            // The first launch may still be starting and not have written its port yet.
            repeat(25) {
                if (send(portFile, args)) return true
                Thread.sleep(200)
            }
            return false
        }

        private fun send(portFile: Path, args: List<String>): Boolean {
            val lines = try {
                Files.readAllLines(portFile)
            } catch (e: IOException) {
                return false
            }
            val port = lines.getOrNull(0)?.trim()?.toIntOrNull() ?: return false
            val token = lines.getOrNull(1)?.trim() ?: return false
            return try {
                Socket().use { s ->
                    s.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 2000)
                    s.soTimeout = 5000
                    val out = DataOutputStream(s.getOutputStream().buffered())
                    out.writeUTF(token)
                    out.writeInt(args.size)
                    args.forEach { out.writeUTF(it) }
                    out.flush()
                    s.getInputStream().read() == 1
                }
            } catch (e: IOException) {
                false
            }
        }
    }
}
