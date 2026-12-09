package com.aitorgf.jgltf

import com.aitorgf.jgltf.extensions.ExtensionContext
import com.aitorgf.jgltf.extensions.ExtensionHandler
import com.aitorgf.jgltf.validation.Diagnostic
import com.aitorgf.jgltf.validation.Severity
import kotlin.test.assertEquals

/** Records extension callbacks and marks payloads to verify round trips. */
internal class RecordingExtensionHandler(
    private val name: String,
    private val calls: MutableList<String>,
) : ExtensionHandler {
    /** Returns the extension name used by the round-trip fixture. */
    override fun extensionName(): String = name

    /** Records the read callback, checks its pointer, and marks the loaded payload. */
    override fun read(context: ExtensionContext) {
        calls += "read"
        assertEquals("/nodes/0/extensions/$name", context.path)
        context.payload.put("inspected", true)
    }

    /** Records the validation callback and returns a test diagnostic at the payload pointer. */
    override fun validate(context: ExtensionContext): List<Diagnostic> {
        calls += "validate"
        return listOf(Diagnostic(Severity.WARNING, "TEST", context.path, "Custom diagnostic"))
    }

    /** Records the write callback and marks the serialization copy. */
    override fun write(context: ExtensionContext) {
        calls += "write"
        context.payload.put("serialized", true)
    }
}
