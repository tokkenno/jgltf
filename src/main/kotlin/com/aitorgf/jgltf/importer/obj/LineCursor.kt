package com.aitorgf.jgltf.importer.obj

/**
 * Walks the whitespace-separated tokens of one line without splitting it into substrings.
 *
 * Numbers are parsed in place. Decimal numbers with at most 15 significant digits and a decimal exponent
 * between -22 and 22 are converted exactly with one multiplication or division, which gives the correctly
 * rounded result; any other text falls back to [java.lang.Double.parseDouble].
 */
internal class LineCursor {
    /** Line being read. */
    var text = ""
        private set

    /** Index of the next character to read. */
    var position = 0

    /** Starts reading [line] from its first character. */
    fun reset(line: String) {
        text = line
        position = 0
    }

    /** Skips whitespace and tells whether a token follows. */
    fun skipWhitespace(): Boolean {
        while (position < text.length && text[position].isWhitespace()) position++
        return position < text.length
    }

    /** Returns the index just after the token that starts at [position], without consuming it. */
    fun tokenEnd(): Int {
        var end = position
        while (end < text.length && !text[end].isWhitespace()) end++
        return end
    }

    /**
     * Parses and consumes the next token as a number.
     *
     * @throws NumberFormatException with the token as its message if the token is not a number.
     * @throws NoSuchElementException if no token remains.
     */
    fun nextDouble(): Double {
        if (!skipWhitespace()) throw NoSuchElementException()
        val start = position
        val end = tokenEnd()
        position = end
        return parseDouble(text, start, end)
    }

    /** Returns the rest of the line without surrounding whitespace and consumes it. */
    fun rest(): String = text.substring(position).trim().also { position = text.length }

    companion object {
        private val powers = DoubleArray(23).also { it[0] = 1.0; for (i in 1 until it.size) it[i] = it[i - 1] * 10 }

        /**
         * Parses `text[start, end)` as a double.
         *
         * @throws NumberFormatException with the token as its message if it is not a number.
         */
        fun parseDouble(text: String, start: Int, end: Int): Double {
            var i = start
            val negative = i < end && text[i] == '-'
            if (i < end && (text[i] == '-' || text[i] == '+')) i++
            var mantissa = 0L
            var significant = 0
            var exponent = 0
            var digits = 0
            while (i < end && text[i] in '0'..'9') {
                if (significant < 16) mantissa = mantissa * 10 + (text[i] - '0') else exponent++
                if (mantissa != 0L) significant++
                digits++
                i++
            }
            if (i < end && text[i] == '.') {
                i++
                while (i < end && text[i] in '0'..'9') {
                    if (significant < 16) {
                        mantissa = mantissa * 10 + (text[i] - '0')
                        exponent--
                    }
                    if (mantissa != 0L) significant++
                    digits++
                    i++
                }
            }
            if (digits > 0 && i < end && (text[i] == 'e' || text[i] == 'E')) {
                i++
                val negativeExponent = i < end && text[i] == '-'
                if (i < end && (text[i] == '-' || text[i] == '+')) i++
                val exponentStart = i
                var value = 0
                while (i < end && text[i] in '0'..'9') {
                    if (value < 100_000) value = value * 10 + (text[i] - '0')
                    i++
                }
                if (i == exponentStart) return fallback(text, start, end)
                exponent += if (negativeExponent) -value else value
            }
            if (digits == 0 || i != end || significant > 15 || exponent !in -22..22) return fallback(text, start, end)
            val magnitude = if (exponent >= 0) mantissa * powers[exponent] else mantissa / powers[-exponent]
            return if (negative) -magnitude else magnitude
        }

        /** Parses with the JDK, reporting failures with the token as the message. */
        private fun fallback(text: String, start: Int, end: Int): Double {
            val token = text.substring(start, end)
            return try {
                java.lang.Double.parseDouble(token)
            } catch (error: NumberFormatException) {
                throw NumberFormatException(token)
            }
        }
    }
}
