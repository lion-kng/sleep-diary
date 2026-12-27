package com.sleepdiary.app.export

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The single authoritative JSON codec: strict keys/types, explicit nulls, stable declaration order.
 *
 * kotlinx.serialization accepts some quoted numeric strings for Int properties even in strict mode;
 * the raw JsonElement pass below closes that hole so "25" is not accepted as integer 25.
 */
object NightJson {
    private val compact = Json {
        explicitNulls = true
        encodeDefaults = true
        ignoreUnknownKeys = false
        isLenient = false
        coerceInputValues = false
    }

    private val pretty = Json(from = compact) {
        prettyPrint = true
    }

    private val legacy = Json(compact) { encodeDefaults = false }
    private val legacyPretty = Json(legacy) { prettyPrint = true }

    fun encode(envelope: NightEnvelope): String =
        (if (envelope.schemaVersion == 1) legacy else compact).encodeToString(NightEnvelope.serializer(), envelope)

    fun encodePretty(envelope: NightEnvelope): String =
        (if (envelope.schemaVersion == 1) legacyPretty else pretty).encodeToString(NightEnvelope.serializer(), envelope)

    private val OUTER_KEYS = setOf(
        "schema_version", "record_type", "revision", "deleted_at", "data",
        "captures", "created_at", "updated_at",
    )
    private val DATA_INTEGER_FIELDS = setOf(
        "entry_no", "sleep_latency_min", "night_awake_min", "morning_resleep_min", "sleepiness_0_10",
    )
    private val DATA_NON_NULL_STRINGS = setOf("wake_date", "case_a", "case_b")
    private val DATA_KEYS = CsvProjection.COLUMNS.toSet()
    private val CAPTURE_KEYS = setOf(
        "id", "session_id", "kind", "occurred_at", "occurred_epoch_ms", "offset_minutes",
        "zone_id", "local_wall", "recorded_at", "ref_capture_id",
    )
    private val CAPTURE_INTEGER_FIELDS = setOf("occurred_epoch_ms", "offset_minutes")
    private val CAPTURE_NULLABLE_STRINGS = setOf("ref_capture_id")
    private val INTEGER_LITERAL = Regex("""-?(?:0|[1-9][0-9]*)""")

    /** Missing/extra keys and wrong scalar types throw [SerializationException]. */
    fun decode(text: String): NightEnvelope {
        val root = compact.parseToJsonElement(text)
        if (root !is JsonObject) invalid("night JSON root must be an object")
        requireExactKeys(root, OUTER_KEYS, "$")
        requireInteger(root, "schema_version", "$", nullable = false)
        requireInteger(root, "revision", "$", nullable = false)
        requireString(root, "record_type", "$", nullable = false)
        requireString(root, "created_at", "$", nullable = false)
        requireString(root, "updated_at", "$", nullable = false)
        requireString(root, "deleted_at", "$", nullable = true)

        val data = root["data"] as? JsonObject ?: invalid("data must be an object")
        val keys = if ((root["schema_version"] as JsonPrimitive).content == "1") DATA_KEYS
            else DATA_KEYS + com.sleepdiary.app.domain.EXPERIENCE_COLUMNS
        requireExactKeys(data, keys, "data")
        for (key in keys) {
            if (key in DATA_INTEGER_FIELDS) {
                requireInteger(data, key, "data", nullable = key != "entry_no")
            } else {
                requireString(data, key, "data", nullable = key !in DATA_NON_NULL_STRINGS)
            }
        }

        val captures = root["captures"] as? JsonArray ?: invalid("captures must be an array")
        for ((index, element) in captures.withIndex()) {
            if (element !is JsonObject) invalid("captures[$index] must be an object")
            requireExactKeys(element, CAPTURE_KEYS, "captures[$index]")
            for (key in CAPTURE_KEYS) {
                when (key) {
                    in CAPTURE_INTEGER_FIELDS -> requireInteger(element, key, "captures[$index]", nullable = false)
                    in CAPTURE_NULLABLE_STRINGS -> requireString(element, key, "captures[$index]", nullable = true)
                    else -> requireString(element, key, "captures[$index]", nullable = false)
                }
            }
        }
        return compact.decodeFromJsonElement(NightEnvelope.serializer(), root)
    }

    private fun requireExactKeys(obj: JsonObject, expected: Set<String>, path: String) {
        val actual = obj.keys
        if (actual != expected) {
            val missing = expected - actual
            val extra = actual - expected
            invalid("$path keys mismatch; missing=$missing extra=$extra")
        }
    }

    private fun requireString(obj: JsonObject, key: String, path: String, nullable: Boolean) {
        val value: JsonElement = obj.getValue(key)
        if (value is JsonNull) {
            if (!nullable) invalid("$path.$key must be a string, not null")
            return
        }
        if (value !is JsonPrimitive || !value.isString) invalid("$path.$key must be a JSON string")
    }

    private fun requireInteger(obj: JsonObject, key: String, path: String, nullable: Boolean) {
        val value: JsonElement = obj.getValue(key)
        if (value is JsonNull) {
            if (!nullable) invalid("$path.$key must be an integer, not null")
            return
        }
        if (value !is JsonPrimitive || value.isString || !INTEGER_LITERAL.matches(value.content)) {
            invalid("$path.$key must be an unquoted JSON integer")
        }
    }

    private fun invalid(message: String): Nothing = throw SerializationException(message)
}
