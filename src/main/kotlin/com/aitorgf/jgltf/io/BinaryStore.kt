package com.aitorgf.jgltf.io

import com.aitorgf.jgltf.api.GltfStorage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/** Owns a document's binary resources and its lazily allocated temporary directory. */
internal class BinaryStore(val mode: GltfStorage) : AutoCloseable {
    val resources = mutableMapOf<URI, BinaryPayload>()
    val mediaTypes = mutableMapOf<URI, String>()
    private var directory: Path? = null
    private var closed = false

    /** Checks whether this store can still be used. */
    fun checkOpen() {
        check(!closed) { "glTF document is closed" }
    }

    /** Captures the stream, or exactly [length] bytes when a container declares its size. */
    fun capture(input: InputStream, length: Long? = null): BinaryPayload {
        if (length != null && length !in 0..Int.MAX_VALUE.toLong()) throw IOException("Binary payload is too large")
        checkOpen()
        if (mode == GltfStorage.MEMORY) {
            return BinaryPayload.memory(if (length == null) input.readBytes() else input.readSection(length))
        }
        return write { output ->
            if (length == null) input.transferTo(output) else output.copySection(input, length)
        }
    }

    /** Stores output in the selected backend and deletes an incomplete file on failure. */
    fun write(block: (OutputStream) -> Unit): BinaryPayload {
        checkOpen()
        if (mode == GltfStorage.MEMORY) {
            val output = ByteArrayOutputStream()
            block(output)
            return BinaryPayload.memory(output.toByteArray())
        }
        val path = newFile()
        try {
            Files.newOutputStream(path).use(block)
            val size = Files.size(path)
            if (size > Int.MAX_VALUE) throw IOException("Binary payload is too large")
            return BinaryPayload.disk(path, size.toInt())
        } catch (error: Throwable) {
            try {
                Files.deleteIfExists(path)
            } catch (cleanup: IOException) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    /** Retains [payload] independently of the source store's lifetime. */
    fun retain(payload: BinaryPayload): BinaryPayload {
        checkOpen()
        if (mode == GltfStorage.MEMORY && payload.file == null) return payload
        if (mode == GltfStorage.FILESYSTEM && payload.file != null) {
            val path = newFile()
            Files.delete(path)
            try {
                Files.createLink(path, payload.file)
                return BinaryPayload.disk(path, payload.size)
            } catch (_: IOException) {
                return write { payload.writeTo(it) }
            } catch (_: UnsupportedOperationException) {
                return write { payload.writeTo(it) }
            }
        }
        return write { payload.writeTo(it) }
    }

    /** Registers an embedded payload under an opaque URI used only inside the live document. */
    fun register(payload: BinaryPayload, mediaType: String): String {
        val uri = URI.create("urn:jgltf:${UUID.randomUUID()}")
        resources[uri] = payload
        mediaTypes[uri] = mediaType
        return uri.toString()
    }

    /** Allocates a private file below this store's temporary directory. */
    private fun newFile(): Path {
        val root = directory ?: Files.createTempDirectory("jgltf-").also { directory = it }
        return Files.createTempFile(root, "payload-", ".bin")
    }

    /** Releases all binaries and removes the private directory. Can be retried if deletion fails. */
    override fun close() {
        closed = true
        resources.clear()
        mediaTypes.clear()
        val root = directory ?: return
        Files.newDirectoryStream(root).use { paths -> paths.forEach { Files.deleteIfExists(it) } }
        Files.deleteIfExists(root)
        directory = null
    }
}
