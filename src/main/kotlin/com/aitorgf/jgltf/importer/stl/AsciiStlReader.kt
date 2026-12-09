package com.aitorgf.jgltf.importer.stl

import java.io.IOException
import java.io.InputStream
import java.io.StreamTokenizer

/** Parses ASCII solids and their facet records without retaining the source text. */
internal class AsciiStlReader(input: InputStream) {
    private val tokens = StreamTokenizer(input.bufferedReader()).apply {
        resetSyntax()
        whitespaceChars(0, 32)
        wordChars(33, 65535)
        eolIsSignificant(true)
    }

    /** Appends the triangles of every solid in the stream to [mesh]. */
    fun read(mesh: StlMesh) {
        var keyword = token()?.removePrefix("\uFEFF")
        do {
            expect(keyword, "solid")
            skipLine()
            keyword = token()
            while (keyword == "facet") {
                expect(token(), "normal")
                repeat(3) { number() }
                expect(token(), "outer")
                expect(token(), "loop")
                val a = vertex()
                val b = vertex()
                val c = vertex()
                expect(token(), "endloop")
                expect(token(), "endfacet")
                mesh.face(a, b, c)
                keyword = token()
            }
            expect(keyword, "endsolid")
            skipLine()
            keyword = token()
        } while (keyword != null)
    }

    /** Reads one vertex record and checks that its position can be represented in glTF. */
    private fun vertex(): StlVector {
        expect(token(), "vertex")
        return stlPosition(number(), number(), number())
    }

    /** Reads a floating-point field, including scientific notation. */
    private fun number(): Float {
        val value = token()
        return value?.toFloatOrNull() ?: throw IOException("Invalid STL number at line ${tokens.lineno()}: $value")
    }

    /** Reads the next non-whitespace token or returns null at the end of the stream. */
    private fun token(): String? {
        var type = tokens.nextToken()
        while (type == StreamTokenizer.TT_EOL) type = tokens.nextToken()
        return tokens.sval?.lowercase()
    }

    /** Skips an optional solid name and the rest of its line. */
    private fun skipLine() {
        var type = tokens.nextToken()
        while (type != StreamTokenizer.TT_EOL && type != StreamTokenizer.TT_EOF) type = tokens.nextToken()
    }

    /** Rejects an unexpected or missing STL keyword with its approximate source line. */
    private fun expect(actual: String?, expected: String) {
        if (actual != expected) throw IOException("Expected '$expected' in STL at line ${tokens.lineno()}, found ${actual ?: "end of file"}")
    }
}
