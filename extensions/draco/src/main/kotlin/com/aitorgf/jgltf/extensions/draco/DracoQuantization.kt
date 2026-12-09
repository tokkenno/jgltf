package com.aitorgf.jgltf.extensions.draco

/**
 * Bit counts for Draco quantization of floating-point attributes. Zero keeps an attribute unquantized.
 * Integer attributes, including joint indices, retain their stored values.
 *
 * @property positionBits quantization for POSITION
 * @property normalBits quantization for NORMAL
 * @property texCoordBits quantization for TEXCOORD_n
 * @property colorBits quantization for COLOR_n
 * @property genericBits quantization for other floating-point attributes, including tangents and weights
 * @throws IllegalArgumentException if any bit count is outside 0 through 30 or [normalBits] is 1
 */
data class DracoQuantization @JvmOverloads constructor(
    val positionBits: Int = 0,
    val normalBits: Int = 0,
    val texCoordBits: Int = 0,
    val colorBits: Int = 0,
    val genericBits: Int = 0,
) {
    init {
        require(listOf(positionBits, normalBits, texCoordBits, colorBits, genericBits).all { it in 0..30 }) {
            "Draco quantization bits must be between 0 and 30"
        }
        require(normalBits != 1) { "Draco normal quantization needs at least 2 bits or 0 to disable it" }
    }

    /** Returns the bit count configured for a glTF attribute semantic. */
    internal fun bitsFor(semantic: String): Int = when {
        semantic == "POSITION" -> positionBits
        semantic == "NORMAL" -> normalBits
        semantic.startsWith("TEXCOORD_") -> texCoordBits
        semantic.startsWith("COLOR_") -> colorBits
        else -> genericBits
    }
}
