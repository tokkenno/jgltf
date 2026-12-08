package com.aitorgf.jgltf.importer.obj

/** Selects the image channel that an MTL scalar map reads, as named by the `-imfchan` option. */
internal enum class TextureChannel {
    RED, GREEN, BLUE, MATTE, LUMINANCE;

    /** Returns this channel of a packed ARGB pixel as a value between 0 and 255. */
    fun sample(argb: Int): Int = when (this) {
        RED -> argb ushr 16 and 0xff
        GREEN -> argb ushr 8 and 0xff
        BLUE -> argb and 0xff
        MATTE -> argb ushr 24 and 0xff
        LUMINANCE -> Math.round(
            0.2126 * (argb ushr 16 and 0xff) + 0.7152 * (argb ushr 8 and 0xff) + 0.0722 * (argb and 0xff),
        ).toInt()
    }

    companion object {
        /** Returns the channel for an `-imfchan` value (`r`, `g`, `b`, `m`, `l` or `z`), or null if unknown. */
        fun parse(value: String): TextureChannel? = when (value.lowercase()) {
            "r" -> RED
            "g" -> GREEN
            "b" -> BLUE
            "m" -> MATTE
            "l", "z" -> LUMINANCE
            else -> null
        }
    }
}
