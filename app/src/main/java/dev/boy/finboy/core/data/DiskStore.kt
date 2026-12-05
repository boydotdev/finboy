package dev.boy.finboy.core.data

import dev.boy.finboy.core.api.JellyfinJson
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/** One owner per file. A failed write leaves the previous committed value and flow untouched. */
class DiskStore<T>(
    private val file: File,
    private val serializer: KSerializer<T>,
    private val defaultValue: T,
    private val json: Json = JellyfinJson,
) {
    private val mutex = Mutex()
    @Volatile private var corruptRead = false
    /** Small local cold-start read only; no network or asynchronous placeholder overwrites. */
    fun read(): T {
        val bytes = try {
            Files.readAllBytes(file.toPath())
        } catch (_: NoSuchFileException) {
            return defaultValue
        }
        return try {
            json.decodeFromString(serializer, bytes.toString(Charsets.UTF_8))
        } catch (_: IllegalArgumentException) {
            // Keep a corrupt original for recovery. Read I/O errors propagate so an unreadable
            // outbox cannot masquerade as an empty, safe-to-overwrite queue.
            corruptRead = true
            defaultValue
        }
    }

    suspend fun write(value: T) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val parent = requireNotNull(file.absoluteFile.parentFile)
            if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Unable to create store directory")
            if (corruptRead && file.isFile) {
                val recovery = File.createTempFile(".${file.name}.recovery-", ".json", parent)
                try {
                    FileOutputStream(recovery).use { stream ->
                        file.inputStream().use { it.copyTo(stream) }
                        stream.flush()
                        stream.fd.sync()
                    }
                } catch (e: IOException) { recovery.delete(); throw e }
                corruptRead = false
            }
            val temp = File.createTempFile(".${file.name}.", ".tmp", parent)
            try {
                FileOutputStream(temp).use { stream ->
                    stream.write(json.encodeToString(serializer, value).toByteArray(Charsets.UTF_8))
                    stream.flush()
                    stream.fd.sync()
                }
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                // File data is synced before atomic rename. Sync the directory where supported.
                try {
                    FileChannel.open(parent.toPath(), StandardOpenOption.READ).use { it.force(true) }
                } catch (_: IOException) {
                    // Some Android filesystems do not expose directory channels.
                } catch (_: UnsupportedOperationException) {
                    // The atomic replacement above remains intact.
                }
            } finally {
                temp.delete()
            }
        }
    }
}
