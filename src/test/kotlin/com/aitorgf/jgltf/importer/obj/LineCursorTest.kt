package com.aitorgf.jgltf.importer.obj

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** Checks in-place tokenization and number parsing against the JDK parser. */
class LineCursorTest {
    /** Checks that the fast path and the fallback give exactly the JDK's result for many number shapes. */
    @Test
    fun `numbers parse exactly like the JDK`() {
        val random = Random(42)
        val samples = listOf(
            "0", "-0", "+1", "1.", ".5", "-.25", "3.14159", "-28.8937", "0.259702425", "1e5", "1E-5", "-2.5e+3",
            "123456789012345", "1234567890123456789", "0.1234567890123456789", "1e22", "1e23", "1e-22", "1e-23",
            "4.9e-324", "1.7976931348623157e308", "NaN", "Infinity", "-Infinity", "0x1p3", "000123.4500",
        ) + List(20_000) {
            val digits = random.nextInt(1, 18)
            val text = (1..digits).joinToString("") { random.nextInt(10).toString() }
            val point = random.nextInt(0, digits + 1)
            val sign = if (random.nextBoolean()) "-" else ""
            val exponent = if (random.nextInt(4) == 0) "e${random.nextInt(-30, 31)}" else ""
            sign + text.substring(0, point) + "." + text.substring(point) + exponent
        }
        for (sample in samples) {
            val parsed = LineCursor.parseDouble(" $sample ", 1, sample.length + 1)
            assertEquals(java.lang.Double.parseDouble(sample).toRawBits(), parsed.toRawBits(), sample)
        }
    }

    /** Checks that invalid tokens fail with the token as the message. */
    @Test
    fun `invalid numbers report the token`() {
        for (token in listOf("x", "-", ".", "1e", "1.2.3", "1-2", "e5")) {
            assertEquals(token, assertFailsWith<NumberFormatException> { LineCursor.parseDouble(token, 0, token.length) }.message)
        }
    }

    /** Checks that tokens are consumed in order across mixed whitespace and that the rest is trimmed. */
    @Test
    fun `cursor walks tokens and returns the rest`() {
        val cursor = LineCursor()
        cursor.reset("v \t1.5   -2\tname with spaces  ")
        cursor.position = 1
        assertEquals(1.5, cursor.nextDouble())
        assertEquals(-2.0, cursor.nextDouble())
        assertEquals("name with spaces", cursor.rest())
        assertFalse(cursor.skipWhitespace())
    }
}
