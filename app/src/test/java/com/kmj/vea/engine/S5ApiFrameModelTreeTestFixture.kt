package com.kmj.vea.engine

/**
 * Migrates legacy flat unit-test JSON fixtures to the native nested frame
 * configuration layout. Production parsing remains strict and never calls
 * this compatibility adapter.
 */
internal object S5ApiFrameModelTreeTestFixture {
    private val configurationKeys = listOf(
        S5ApiFrameModelPropertyKeys.PRE_STAGE_OPERATOR_ENABLED,
        S5ApiFrameModelPropertyKeys.AUXILIARY_HISTORY_MATRIX_COLUMN_COUNT,
        S5ApiFrameModelPropertyKeys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT,
        S5ApiFrameModelPropertyKeys.FINAL_OUTPUT_VECTOR_WIDTH
    )

    fun parse(json: String): S5ModelObjectTree = parse(json.toByteArray(Charsets.UTF_8))

    fun parse(jsonBytes: ByteArray): S5ModelObjectTree {
        val parsed = S5ModelObjectTree.parseUtf8(jsonBytes)
        val root = LinkedHashMap(parsed.root.fields)
        if (root.containsKey(S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION)) {
            return parsed
        }

        val configuration = LinkedHashMap<String, S5ModelValue>()
        configurationKeys.forEach { key ->
            root.remove(key)?.let { configuration[key] = it }
        }
        root[S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION] =
            S5ModelValue.ObjectValue(configuration)
        return S5ModelObjectTree.parseUtf8(encode(S5ModelValue.ObjectValue(root)).toByteArray(Charsets.UTF_8))
    }

    private fun encode(value: S5ModelValue): String = when (value) {
        is S5ModelValue.ObjectValue -> value.fields.entries.joinToString(
            prefix = "{", postfix = "}", separator = ","
        ) { (key, child) -> "${quote(key)}:${encode(child)}" }
        is S5ModelValue.ArrayValue -> value.values.joinToString(
            prefix = "[", postfix = "]", separator = ","
        ) { encode(it) }
        is S5ModelValue.StringValue -> quote(value.value)
        is S5ModelValue.NumberValue -> value.value.toString()
        is S5ModelValue.BooleanValue -> value.value.toString()
        S5ModelValue.NullValue -> "null"
    }

    private fun quote(value: String): String = buildString(value.length + 2) {
        append('"')
        value.forEach { char ->
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000c' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char.code < 0x20) {
                    append("\\u")
                    append(char.code.toString(16).padStart(4, '0'))
                } else {
                    append(char)
                }
            }
        }
        append('"')
    }
}
