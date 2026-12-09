package com.aitorgf.jgltf.examples.cli

import com.aitorgf.jgltf.api.GltfFormat
import java.nio.file.Path

/** Input, output and optional operations for one conversion. */
internal data class Options(
    val input: Path,
    val output: Path,
    val format: GltfFormat,
    val separate: Boolean,
    val materials: Path?,
    val attributeIds: Map<String, Int>,
    val ratio: Double?,
    val translation: List<Double>?,
    val rotation: List<Double>?,
    val scale: List<Double>?,
    val draco: Boolean,
)
