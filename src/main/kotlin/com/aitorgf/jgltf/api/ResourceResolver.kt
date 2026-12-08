package com.aitorgf.jgltf.api

import java.io.IOException
import java.io.InputStream
import java.net.URI

/** Opens a resource stream that the library will close after reading. */
fun interface ResourceResolver {
    /** Opens the resource identified by the given URI. The library owns and closes the returned stream. */
    @Throws(IOException::class)
    fun open(uri: URI): InputStream
}
