package com.aitorgf.jgltf.examples.cli

import com.aitorgf.jgltf.api.GltfSession
import com.aitorgf.jgltf.extensions.ExtensionRegistry
import com.aitorgf.jgltf.extensions.draco.Draco
import com.aitorgf.jgltf.extensions.draco.DracoExtension
import com.aitorgf.jgltf.importer.obj.ObjImporter
import com.aitorgf.jgltf.importer.ply.PlyImporter
import com.aitorgf.jgltf.importer.stl.StlImporter
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfVersion
import com.aitorgf.jgltf.simplify.MeshSimplifier
import com.aitorgf.jgltf.simplify.SimplifyOptions
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import kotlin.system.exitProcess

/** Runs the converter and returns its status to the shell. */
fun main(args: Array<String>) {
    exitProcess(runConverter(args, System.out, System.err))
}

/** Runs a conversion, writing help to [out] and warnings and errors to [err]. */
internal fun runConverter(args: Array<String>, out: PrintStream, err: PrintStream): Int {
    if (args.singleOrNull() in setOf("-h", "--help")) {
        out.print(USAGE)
        return 0
    }
    val options = try {
        parseArguments(args)
    } catch (error: IllegalArgumentException) {
        err.println(error.message)
        err.print(USAGE)
        return 2
    }
    try {
        val session = GltfSession(ExtensionRegistry().register(DracoExtension))
        load(options, session, err).use { source ->
            if (source.version == GltfVersion.V1_0) {
                val migration = session.migrate(source)
                migration.document.use { document ->
                    migration.diagnostics.forEach { err.println(it) }
                    convert(document, options, session, err)
                }
            } else {
                convert(source, options, session, err)
            }
        }
        return 0
    } catch (error: IOException) {
        err.println(error.message)
    } catch (error: IllegalArgumentException) {
        err.println(error.message)
    } catch (error: LinkageError) {
        err.println("Could not load Draco: ${error.message}")
    }
    return 1
}

/** Loads a source document whose ownership passes to the caller. */
private fun load(options: Options, session: GltfSession, err: PrintStream): GltfDocument =
    when (extension(options.input)) {
        "obj" -> {
            val importer = ObjImporter(session = session)
            val result = options.materials?.let { importer.readWithMaterials(options.input, it) }
                ?: importer.read(options.input)
            result.warnings.forEach { err.println(it) }
            result.document
        }
        "ply" -> {
            val result = PlyImporter(session = session).read(options.input)
            result.warnings.forEach { err.println(it) }
            result.document
        }
        "stl" -> {
            val result = StlImporter(session = session).read(options.input)
            result.warnings.forEach { err.println(it) }
            result.document
        }
        "drc" -> session.create().let { document ->
            try {
                val mesh = if (options.materials == null) {
                    Draco.importMesh(document, Files.readAllBytes(options.input), options.attributeIds)
                } else {
                    Draco.importMesh(document, options.input, options.materials, options.attributeIds)
                }
                val node = document.nodes.add { it.mesh = mesh }
                document.scene = document.scenes.add { it.nodes = listOf(node) }
                document
            } catch (error: Throwable) {
                document.close()
                throw error
            }
        }
        else -> session.read(options.input)
    }

/** Applies scene transforms and decodes existing Draco meshes when geometry will be processed. */
private fun convert(document: GltfDocument, options: Options, session: GltfSession, err: PrintStream) {
    transformScenes(document, options)
    val usesDraco = document.json.path("extensionsUsed").any { it.asText() == DracoExtension.NAME }
    if (usesDraco && (options.ratio != null || options.draco)) {
        Draco.decompress(document).use { simplifyAndSave(it, options, session, err) }
    } else {
        simplifyAndSave(document, options, session, err)
    }
}

/** Optionally simplifies eligible triangle meshes before preparing the final output. */
private fun simplifyAndSave(document: GltfDocument, options: Options, session: GltfSession, err: PrintStream) {
    val ratio = options.ratio
    if (ratio == null) {
        compressAndSave(document, options, session)
    } else {
        val result = MeshSimplifier(SimplifyOptions(ratio = ratio)).simplify(document)
        result.document.use {
            result.diagnostics.forEach { diagnostic -> err.println(diagnostic) }
            compressAndSave(it, options, session)
        }
    }
}

/** Encodes eligible primitives with required Draco geometry when requested, then writes the output. */
private fun compressAndSave(document: GltfDocument, options: Options, session: GltfSession) {
    if (options.draco) {
        Draco.compress(document, keepFallback = false).use { save(it, options, session) }
    } else {
        save(document, options, session)
    }
}

/** Writes the requested container with embedded payloads or sidecar files. */
private fun save(document: GltfDocument, options: Options, session: GltfSession) {
    if (options.separate) session.writeSeparated(document, options.output, options.format)
    else session.write(document, options.output, options.format)
}
