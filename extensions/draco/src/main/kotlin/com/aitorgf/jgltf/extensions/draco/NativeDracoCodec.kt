package com.aitorgf.jgltf.extensions.draco

import com.aitorgf.jgltf.model.accessor.ComponentType
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Calls the Draco C++ encoder and decoder through JNI. */
internal class NativeDracoCodec {
    companion object {
        private val library by lazy(::loadLibrary)

        /** Loads the bundled native library or resolves an installed library through java.library.path. */
        private fun loadLibrary() {
            val path = DracoNativePlatform.resourcePath(System.getProperty("os.name"), System.getProperty("os.arch"))
            val resource = path?.let { NativeDracoCodec::class.java.getResourceAsStream(it) }
            if (path == null || resource == null) {
                System.loadLibrary("jgltf_draco")
                return
            }
            resource.use {
                val directory = Files.createTempDirectory("jgltf-draco-")
                val file = directory.resolve(path.substringAfterLast('/'))
                directory.toFile().deleteOnExit()
                file.toFile().deleteOnExit()
                Files.copy(it, file, StandardCopyOption.REPLACE_EXISTING)
                System.load(file.toAbsolutePath().toString())
            }
        }
    }

    /** Decodes requested [ids], optionally returning the material name assigned to every triangle. */
    fun decode(bytes: ByteArray, ids: Map<String, Int>, materials: Boolean = false): DracoMeshData {
        ensureLoaded()
        val decoded = decodeNative(bytes, ids.values.toIntArray(), materials)
        return DataInputStream(decoded.inputStream()).use { input ->
            val points = input.readInt()
            val faces = input.readInt()
            val indices = IntArray(Math.multiplyExact(faces, 3)) {
                input.readInt().also { if (it !in 0 until points) throw IOException("Draco point index out of range") }
            }
            val attributes = ids.keys.associateWith {
                val width = input.readInt()
                val code = input.readInt()
                val type = ComponentType.entries.firstOrNull { it.id == code }
                    ?: throw IOException("Unsupported Draco component type $code")
                val normalized = input.readInt() != 0
                val values = DoubleArray(Math.multiplyExact(points, width)) {
                    input.readDouble().also { if (!it.isFinite()) throw IOException("Non-finite Draco component") }
                }
                DracoAttribute(width, type, normalized, values)
            }
            val names = if (materials) List(faces) {
                val length = input.readInt()
                if (length <= 0 || length > input.available()) throw IOException("Invalid Draco material name")
                input.readNBytes(length).toString(Charsets.UTF_8)
            } else emptyList()
            DracoMeshData(attributes, indices, names)
        }
    }

    /** Encodes geometry, applying [quantization] to floating-point attributes and preserving integer values. */
    fun encode(geometry: DracoMeshData, quantization: DracoQuantization = DracoQuantization()): DracoEncodedMesh {
        ensureLoaded()
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeInt(geometry.pointCount)
            output.writeInt(geometry.indices.size / 3)
            geometry.indices.forEach(output::writeInt)
            for ((semantic, attribute) in geometry.attributes) {
                output.writeInt(attributeKind(semantic))
                output.writeInt(attribute.width)
                output.writeInt(attribute.componentType.id)
                output.writeInt(if (attribute.normalized) 1 else 0)
                attribute.values.forEach(output::writeDouble)
            }
        }
        val ids = IntArray(geometry.attributes.size)
        val bits = geometry.attributes.map { (semantic, attribute) ->
            if (attribute.componentType == ComponentType.FLOAT) quantization.bitsFor(semantic) else 0
        }.toIntArray()
        val encoded = encodeNative(bytes.toByteArray(), ids, bits)
        return DracoEncodedMesh(encoded, geometry.attributes.keys.zip(ids.toList()).toMap())
    }

    /** Maps a glTF semantic to the corresponding Draco geometry attribute kind. */
    private fun attributeKind(semantic: String): Int = when {
        semantic == "POSITION" -> 0
        semantic == "NORMAL" -> 1
        semantic.startsWith("COLOR_") -> 2
        semantic.startsWith("TEXCOORD_") -> 3
        else -> 4
    }

    /** Reports linkage failures as codec IO errors. */
    private fun ensureLoaded() {
        try {
            library
        } catch (error: LinkageError) {
            throw IOException("Cannot load the jgltf Draco JNI library", error)
        }
    }

    /** Decodes and returns the geometry in the JNI binary representation. */
    private external fun decodeNative(bytes: ByteArray, ids: IntArray, materials: Boolean): ByteArray

    /** Encodes the JNI geometry with per-attribute [bits] and fills [ids] with encoded attribute identifiers. */
    private external fun encodeNative(bytes: ByteArray, ids: IntArray, bits: IntArray): ByteArray
}
