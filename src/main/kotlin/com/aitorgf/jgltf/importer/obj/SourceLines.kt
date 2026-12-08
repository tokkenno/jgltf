package com.aitorgf.jgltf.importer.obj

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets.UTF_8

/** Splits OBJ and MTL text into logical lines, joining lines that end with a backslash. */
internal object SourceLines {
    /**
     * Reads UTF-8 text until the end of the stream and passes each logical line to [consumer] with the
     * number of its first physical line. A leading byte order mark is removed. The stream is not closed.
     * Lines without continuation are passed as read, without copying.
     */
    fun read(input: InputStream, consumer: (Int, String) -> Unit) {
        val reader = BufferedReader(InputStreamReader(input, UTF_8), 1 shl 16)
        val pending = StringBuilder()
        var number = 0
        var start = 0
        while (true) {
            var line = reader.readLine() ?: break
            if (number++ == 0) line = line.removePrefix("\uFEFF")
            var last = line.length - 1
            while (last >= 0 && line[last].isWhitespace()) last--
            val continued = last >= 0 && line[last] == '\\'
            if (pending.isEmpty()) {
                start = number
                if (!continued) {
                    consumer(start, line)
                    continue
                }
            }
            if (continued) {
                pending.append(line, 0, last).append(' ')
                continue
            }
            pending.append(line)
            consumer(start, pending.toString())
            pending.setLength(0)
        }
        if (pending.isNotEmpty()) consumer(start, pending.toString())
    }
}
