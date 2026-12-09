package com.aitorgf.jgltf.examples.kotlin

import com.aitorgf.jgltf.extensions.ExtensionContext
import com.aitorgf.jgltf.extensions.ExtensionHandler
import com.aitorgf.jgltf.validation.Diagnostic
import com.aitorgf.jgltf.validation.Severity

/**
 * Handles the example extension `JGLTF_note`, whose payload is `{"text": "..."}` on any object.
 * It collects the notes it reads and warns about notes without text.
 */
class NoteExtensionHandler : ExtensionHandler {
    /** Returns the name of the note extension. */
    override fun extensionName(): String = NAME

    /** Notes found while reading documents, in the order they were found. */
    val notes = mutableListOf<String>()

    /** Records the text of each note found while reading. */
    override fun read(context: ExtensionContext) {
        notes += context.payload.path("text").asText()
    }

    /** Reports a `NOTE_EMPTY` warning when the payload has no text. */
    override fun validate(context: ExtensionContext): List<Diagnostic> =
        if (context.payload.path("text").asText().isBlank()) {
            listOf(Diagnostic(Severity.WARNING, "NOTE_EMPTY", "${context.path}/text", "The note has no text"))
        } else {
            emptyList()
        }

    companion object {
        /** Name of the extension handled by this class. */
        const val NAME = "JGLTF_note"
    }
}
