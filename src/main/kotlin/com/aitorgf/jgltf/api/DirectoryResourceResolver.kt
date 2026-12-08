package com.aitorgf.jgltf.api

import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/**
 * Opens relative resource URIs as files below a base directory.
 *
 * It is the resolver used by the `Path` overloads of the glTF reader and the OBJ importer.
 * The URI path is decoded before it is resolved, so `mesh%20data.bin` opens `mesh data.bin`.
 *
 * @property directory directory against which every relative URI is resolved.
 */
class DirectoryResourceResolver(val directory: Path) : ResourceResolver {
    /**
     * Opens the file addressed by a relative URI.
     *
     * @throws IOException if the URI is absolute, has an authority, query or fragment, has an empty or
     * rooted path, or if the file cannot be opened.
     */
    @Throws(IOException::class)
    override fun open(uri: URI): InputStream {
        if (uri.isAbsolute || uri.rawAuthority != null || uri.rawQuery != null ||
            uri.rawFragment != null || uri.path.isNullOrEmpty() || uri.path.startsWith("/")
        ) {
            throw IOException("Expected a relative resource URI: $uri")
        }
        return Files.newInputStream(directory.resolve(uri.path))
    }
}
