package com.aitorgf.jgltf.examples.java;

import com.aitorgf.jgltf.extensions.ExtensionContext;
import com.aitorgf.jgltf.extensions.ExtensionHandler;
import com.aitorgf.jgltf.validation.Diagnostic;
import com.aitorgf.jgltf.validation.Severity;
import java.util.ArrayList;
import java.util.List;

/**
 * Handles the example extension {@code JGLTF_note}, whose payload is {@code {"text": "..."}} on any
 * object. It collects the notes it reads and warns about notes without text. The write hook keeps the
 * interface's default, which leaves the payload unchanged.
 */
public final class NoteExtensionHandler implements ExtensionHandler {
    /** Name of the extension handled by this class. */
    public static final String NAME = "JGLTF_note";

    private final List<String> notes = new ArrayList<>();

    /** Returns the name of the note extension. */
    @Override
    public String extensionName() {
        return NAME;
    }

    /**
     * Returns the notes found while reading documents, in the order they were found.
     *
     * @return a live list of note texts
     */
    public List<String> getNotes() {
        return notes;
    }

    /**
     * Records the text of each note found while reading.
     *
     * @param context the extension occurrence
     */
    @Override
    public void read(ExtensionContext context) {
        notes.add(context.getPayload().path("text").asText());
    }

    /**
     * Reports a {@code NOTE_EMPTY} warning when the payload has no text.
     *
     * @param context the extension occurrence
     * @return the diagnostics for this occurrence
     */
    @Override
    public List<Diagnostic> validate(ExtensionContext context) {
        if (!context.getPayload().path("text").asText().isBlank()) {
            return List.of();
        }
        return List.of(new Diagnostic(Severity.WARNING, "NOTE_EMPTY", context.getPath() + "/text", "The note has no text"));
    }
}
