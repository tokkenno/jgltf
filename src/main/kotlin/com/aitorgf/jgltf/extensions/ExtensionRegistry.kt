package com.aitorgf.jgltf.extensions

import java.util.concurrent.ConcurrentHashMap

/** Registry local to a GltfSession. Documents retain the handlers selected when they were opened. */
class ExtensionRegistry {
    private val handlers = ConcurrentHashMap<Pair<String, String>, ExtensionHandler>()

    /**
     * Registers [handler] under its extension name for [assetVersion] and returns this registry.
     *
     * @throws IllegalArgumentException if the name or version is blank, or the pair is already registered.
     */
    @JvmOverloads
    fun register(handler: ExtensionHandler, assetVersion: String = "2.0"): ExtensionRegistry {
        val name = handler.extensionName()
        require(name.isNotBlank() && assetVersion.isNotBlank())
        require(handlers.putIfAbsent(assetVersion to name, handler) == null) {
            "A handler is already registered for $name in glTF $assetVersion"
        }
        return this
    }

    /** Returns the current handlers for a glTF version, keyed by extension name. */
    internal fun snapshot(assetVersion: String): Map<String, ExtensionHandler> =
        handlers.entries.filter { it.key.first == assetVersion }.associate { it.key.second to it.value }
}
