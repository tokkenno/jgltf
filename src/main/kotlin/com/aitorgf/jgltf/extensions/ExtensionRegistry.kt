package com.aitorgf.jgltf.extensions

import java.util.concurrent.ConcurrentHashMap

/** Registry local to a GltfSession. Documents retain the handlers selected when they were opened. */
class ExtensionRegistry {
    private val handlers = ConcurrentHashMap<Pair<String, String>, ExtensionHandler>()

    /** Registers a handler for a name and asset version. Duplicate registrations are rejected. */
    @JvmOverloads
    fun register(name: String, handler: ExtensionHandler, assetVersion: String = "2.0"): ExtensionRegistry {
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
