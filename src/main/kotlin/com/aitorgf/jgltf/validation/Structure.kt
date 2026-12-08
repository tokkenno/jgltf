package com.aitorgf.jgltf.validation

import com.aitorgf.jgltf.extensions.pointer
import com.aitorgf.jgltf.model.intOrNull
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode

/** Validates fields relative to one JSON object and records diagnostics with their paths. */
internal class Structure(
    val node: ObjectNode,
    val path: String,
    val root: ObjectNode,
    private val diagnostics: MutableList<Diagnostic>,
    val references: ReferenceSink? = null,
) {
    /** Adds an error at the given field or the current object. */
    fun error(field: String, code: String, message: String) = report(Severity.ERROR, field, code, message)

    /** Adds a warning at the given field or the current object. */
    fun warning(field: String, code: String, message: String) = report(Severity.WARNING, field, code, message)

    /** Records a diagnostic with a pointer relative to the current object. */
    private fun report(severity: Severity, field: String, code: String, message: String) {
        diagnostics += Diagnostic(severity, code, if (field.isEmpty()) path else pointer(path, field), message)
    }

    /** Checks a property's presence and shape before returning its value. */
    private fun field(key: String, required: Boolean, check: (JsonNode) -> Boolean, expected: String): JsonNode? {
        val value = node.get(key)
        if (value == null) {
            if (required) error(key, "REQUIRED_PROPERTY", "Required property is missing")
        } else if (!check(value)) {
            error(key, "INVALID_PROPERTY", "Expected $expected")
            return null
        }
        return value
    }

    /** Checks a textual field and optionally constrains it to a set of values. */
    fun string(key: String, required: Boolean = false, choices: Set<String> = emptySet()) =
        field(key, required, { it.isTextual && (choices.isEmpty() || it.textValue() in choices) },
            if (choices.isEmpty()) "a string" else choices.joinToString()).let { it?.textValue() }

    /** Checks that a field is an integer within the given inclusive range. */
    fun integer(key: String, required: Boolean = false, min: Int = 0, max: Int = Int.MAX_VALUE) =
        field(key, required, { it.intOrNull()?.let { value -> value in min..max } == true },
            "an integer in $min..$max")?.intValue()

    /** Checks that an integer field contains an allowed format code. */
    fun code(key: String, choices: Set<Int>, required: Boolean = false) =
        field(key, required, { it.intOrNull() in choices }, choices.joinToString())?.intValue()

    /** Checks an optional boolean field. */
    fun boolean(key: String) = field(key, false, JsonNode::isBoolean, "a boolean")

    /** Checks a finite numeric field and applies an optional inclusive range. */
    fun number(key: String, required: Boolean = false, range: ClosedFloatingPointRange<Double>? = null) =
        field(key, required, { numeric(it, range) }, range?.let { "a number in $it" } ?: "a finite number")?.doubleValue()

    /** Checks a non-empty numeric array, including optional length and component range constraints. */
    fun vector(key: String, size: Int? = null, range: ClosedFloatingPointRange<Double>? = null) {
        val array = field(key, false, { it.isArray && it.size() == (size ?: it.size()) && it.size() > 0 },
            if (size == null) "a non-empty array" else "an array of length $size") ?: return
        array.forEachIndexed { index, value ->
            if (!numeric(value, range)) childAt(key, index).error("", "INVALID_PROPERTY", "Numeric component is invalid")
        }
    }

    /** Checks a child object and invokes its validator with a child JSON Pointer. */
    fun obj(key: String, required: Boolean = false, check: Structure.() -> Unit) {
        val value = field(key, required, JsonNode::isObject, "an object") as? ObjectNode ?: return
        at(pointer(path, key), value).check()
    }

    /** Checks an object array and invokes its validator for each valid entry. */
    fun objects(key: String, required: Boolean = false, check: Structure.(Int) -> Unit) {
        val array = field(key, required, { it.isArray && it.size() > 0 }, "a non-empty array") ?: return
        array.forEachIndexed { index, value ->
            val location = childAt(key, index, value as? ObjectNode ?: node)
            if (value is ObjectNode) location.check(index)
            else location.error("", "INVALID_PROPERTY", "Expected an object")
        }
    }

    /** Checks an object index against the target collection and reports it to the reference sink. */
    fun ref(key: String, collection: String, required: Boolean = false, target: JsonNode = root.path(collection)): Int? {
        val value = integer(key, required) ?: return null
        if (!target.isArray || target.get(value)?.isObject != true) {
            error(key, "INVALID_REFERENCE", "Index $value does not identify an object in $collection")
            return null
        }
        references?.add(collection, value) { node.put(key, it) }
        return value
    }

    /** Checks an array of distinct object indices and reports each to the reference sink. */
    fun refs(key: String, collection: String, required: Boolean = false) {
        val array = field(key, required, { it.isArray && it.size() > 0 }, "a non-empty array") as? ArrayNode ?: return
        val seen = mutableSetOf<Int>()
        array.forEachIndexed { index, value ->
            val ref = value.intOrNull()
            val location = childAt(key, index)
            if (ref == null || ref < 0 || root.path(collection).takeIf(JsonNode::isArray)?.get(ref)?.isObject != true) {
                location.error("", "INVALID_REFERENCE", "Expected an index into $collection")
            } else {
                references?.add(collection, ref) { array.set(index, it) }
                if (!seen.add(ref)) location.error("", "DUPLICATE_REFERENCE", "Index $ref occurs more than once")
            }
        }
    }

    /** Reads a list of distinct extension names while reporting invalid entries. */
    fun names(key: String): Set<String> {
        val array = field(key, false, { it.isArray && it.size() > 0 }, "a non-empty array") ?: return emptySet()
        val seen = mutableSetOf<String>()
        array.forEachIndexed { index, value ->
            val location = childAt(key, index)
            if (!value.isTextual || value.textValue().isBlank()) {
                location.error("", "INVALID_PROPERTY", "Expected an extension name")
            } else if (!seen.add(value.textValue())) {
                location.error("", "DUPLICATE_EXTENSION", "Extension is declared more than once")
            }
        }
        return seen
    }

    /** Creates a validation context at an explicit pointer with the same diagnostic collector. */
    fun at(childPath: String, value: ObjectNode = node) = Structure(value, childPath, root, diagnostics, references)

    /** Creates a validation context for an array entry. */
    private fun childAt(key: String, index: Int, value: ObjectNode = node) =
        at("${pointer(path, key)}/$index", value)

    /** Checks that a node contains a finite number within the optional range. */
    private fun numeric(value: JsonNode, range: ClosedFloatingPointRange<Double>?): Boolean =
        value.isNumber && value.doubleValue().isFinite() && (range == null || value.doubleValue() in range)
}
