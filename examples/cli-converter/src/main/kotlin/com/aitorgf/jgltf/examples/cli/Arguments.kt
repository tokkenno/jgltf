package com.aitorgf.jgltf.examples.cli

import com.aitorgf.jgltf.api.GltfFormat
import java.nio.file.Path

internal const val USAGE = """Usage: cli-converter INPUT OUTPUT [options]
  INPUT: .obj, .ply, .stl, .drc, .gltf or .glb
  --mtl FILE                  Override OBJ materials or supply materials for DRC
  --draco-attributes MAP      Draco attribute IDs, e.g. POSITION=0,TEXCOORD_0=1
                              Default: POSITION=0
  --format gltf|glb           Default: infer from OUTPUT suffix
  --resources embedded|separate
                              Default: embedded
  --translate X,Y,Z           Translation in glTF units
  --rotate X,Y,Z              Degrees around X, then Y, then Z
  --scale S|X,Y,Z            Uniform or per-axis scale
  --simplify RATIO            Fraction of triangles to keep, from 0 to 1
  --draco                     Compress eligible output meshes with Draco
  -h, --help                  Show this help
"""

/** Parses the input and output paths and validates the optional flags. */
internal fun parseArguments(args: Array<String>): Options {
    require(args.size >= 2 && args.take(2).none { it.startsWith("--") }) { "Expected INPUT and OUTPUT" }
    val input = Path.of(args[0])
    val output = Path.of(args[1])
    val flags = mutableMapOf<String, String>()
    val supported = setOf("--mtl", "--draco-attributes", "--format", "--resources",
        "--translate", "--rotate", "--scale", "--simplify")
    val arguments = args.asSequence().drop(2).iterator()
    while (arguments.hasNext()) {
        val flag = arguments.next()
        require(flag in supported || flag == "--draco") { "Unknown option: $flag" }
        val value = if (flag == "--draco") "" else {
            require(arguments.hasNext()) { "Missing value for $flag" }
            arguments.next().also { require(!it.startsWith("--")) { "Missing value for $flag" } }
        }
        require(flags.put(flag, value) == null) { "Repeated option: $flag" }
    }
    val type = extension(input)
    require(type in setOf("obj", "ply", "stl", "drc", "gltf", "glb")) { "Unsupported input format: $input" }
    require("--mtl" !in flags || type == "obj" || type == "drc") { "--mtl requires OBJ or DRC input" }
    require("--draco-attributes" !in flags || type == "drc") { "--draco-attributes requires DRC input" }
    val format = when (flags["--format"] ?: extension(output)) {
        "gltf" -> GltfFormat.GLTF
        "glb" -> GltfFormat.GLB
        else -> throw IllegalArgumentException("Expected an output suffix .gltf or .glb, or --format gltf|glb")
    }
    val separate = when (flags["--resources"]) {
        null, "embedded" -> false
        "separate" -> true
        else -> throw IllegalArgumentException("--resources must be embedded or separate")
    }
    val ratio = flags["--simplify"]?.let {
        val value = it.toDoubleOrNull()
        require(value != null && value in 0.0..1.0) { "--simplify must be a number from 0 to 1" }
        value
    }
    return Options(input, output, format, separate, flags["--mtl"]?.let { Path.of(it) },
        flags["--draco-attributes"]?.let(::attributeIds) ?: mapOf("POSITION" to 0), ratio,
        flags["--translate"]?.let { vector(it, "--translate") },
        flags["--rotate"]?.let { vector(it, "--rotate") },
        flags["--scale"]?.let { vector(it, "--scale", uniform = true) },
        draco = "--draco" in flags)
}

/** Returns the lowercase suffix used to recognize model formats. */
internal fun extension(path: Path): String = path.fileName.toString().substringAfterLast('.', "").lowercase()

/** Reads a vector of finite values, expanding a scalar when [uniform] is allowed. */
private fun vector(text: String, option: String, uniform: Boolean = false): List<Double> {
    val values = text.split(',').map {
        val number = it.toDoubleOrNull()
        require(number != null && number.isFinite()) { "Invalid number for $option: $it" }
        number
    }
    if (uniform && values.size == 1) return List(3) { values.single() }
    require(values.size == 3) { "$option requires three comma-separated components" }
    return values
}

/** Parses unique nonnegative Draco IDs for glTF attribute semantics, including POSITION. */
private fun attributeIds(text: String): Map<String, Int> {
    val attributes = mutableMapOf<String, Int>()
    for (entry in text.split(',')) {
        val parts = entry.split('=', limit = 2)
        val name = parts[0]
        val id = parts.getOrNull(1)?.toIntOrNull()
        require(name.isNotBlank() && id != null && id >= 0) { "Expected SEMANTIC=ID: $entry" }
        require(attributes.put(name, id) == null) { "Repeated Draco semantic: $name" }
    }
    require("POSITION" in attributes && attributes.values.toSet().size == attributes.size) {
        "Draco attributes require POSITION and unique IDs"
    }
    return attributes
}
