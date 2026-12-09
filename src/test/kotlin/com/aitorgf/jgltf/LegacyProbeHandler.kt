package com.aitorgf.jgltf

import com.aitorgf.jgltf.extensions.ExtensionContext
import com.aitorgf.jgltf.extensions.ExtensionHandler

/** Marks a legacy payload when its version-specific handler is selected. */
internal class LegacyProbeHandler : ExtensionHandler {
    /** Returns the name of the legacy extension fixture. */
    override fun extensionName(): String = "TEST_version"

    /** Records that the read hook was invoked. */
    override fun read(context: ExtensionContext) {
        context.payload.put("invoked", true)
    }
}
