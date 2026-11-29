// Reads tokens.json (W3C design-token format: groups of {"$type", "$value", "$description"}) into typed values.
// Every `{group.token}` reference is resolved here, so the emitters only ever see final values.
package app.yeahbuddy.tools.tokens

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive

class TokenException(message: String) : IllegalArgumentException(message)

sealed interface TokenValue {
    /** 0xAARRGGBB, the order Android's Color(Long) uses. */
    data class Color(val argb: Long) : TokenValue

    /** pt on iOS, dp on Android, px on the web. */
    data class Dimension(val value: Double) : TokenValue

    data class Number(val value: Double) : TokenValue

    data class FontFamily(val names: List<String>) : TokenValue

    data class Typography(
        val fontFamily: List<String>,
        val fontSize: Double,
        val lineHeight: Double,
        val fontWeight: Int,
        /** Archivo's width axis (75 = condensed, 100 = normal); null for the platform UI font. */
        val width: Int?,
        val letterSpacingEm: Double,
        val tabularNumerals: Boolean,
    ) : TokenValue

    data class Shadow(
        val offsetX: Double,
        val offsetY: Double,
        val blur: Double,
        val spread: Double,
        val color: Color,
    ) : TokenValue

    data class Duration(val millis: Int) : TokenValue

    data class CubicBezier(val x1: Double, val y1: Double, val x2: Double, val y2: Double) : TokenValue
}

data class Token(val path: List<String>, val value: TokenValue, val description: String?)

data class TokenSet(val tokens: List<Token>, val groupDescriptions: Map<List<String>, String>)

object TokenParser {
    private const val TYPE = "\$type"
    private const val VALUE = "\$value"
    private const val DESCRIPTION = "\$description"
    private val reference = Regex("""^\{([^{}]+)}$""")

    private class RawToken(val path: List<String>, val type: String, val value: JsonElement, val description: String?)

    fun parse(json: String): TokenSet {
        val raw = mutableListOf<RawToken>()
        val groups = mutableMapOf<List<String>, String>()
        collect(Json.parseToJsonElement(json) as JsonObject, emptyList(), inheritedType = null, raw, groups)
        val byPath = raw.associateBy { it.path.joinToString(".") }
        val tokens = raw.map { token ->
            val resolved = resolve(token.value, byPath, seen = listOf(token.path.joinToString(".")))
            Token(token.path, typed(token.type, resolved, token.path), token.description)
        }
        return TokenSet(tokens, groups)
    }

    private fun collect(
        node: JsonObject,
        path: List<String>,
        inheritedType: String?,
        out: MutableList<RawToken>,
        groups: MutableMap<List<String>, String>,
    ) {
        val type = node[TYPE]?.jsonPrimitive?.contentOrNull ?: inheritedType
        val description = node[DESCRIPTION]?.jsonPrimitive?.contentOrNull
        val value = node[VALUE]
        if (value != null) {
            out += RawToken(path, type ?: fail(path, "has a value but no \$type"), value, description)
            return
        }
        if (description != null && path.isNotEmpty()) groups[path] = description
        node.filterKeys { !it.startsWith("$") }.forEach { (key, child) ->
            if (child is JsonObject) collect(child, path + key, type, out, groups)
        }
    }

    private fun resolve(value: JsonElement, byPath: Map<String, RawToken>, seen: List<String>): JsonElement =
        when (value) {
            is JsonPrimitive -> {
                val target = value.contentOrNull?.let { reference.find(it)?.groupValues?.get(1) }
                when {
                    target == null || !value.isString -> value

                    target in seen -> throw TokenException("Reference cycle: ${(seen + target).joinToString(" -> ")}")

                    else -> {
                        val referenced = byPath[target]
                            ?: throw TokenException("Token ${seen.first()} references {$target}, which doesn't exist")
                        resolve(referenced.value, byPath, seen + target)
                    }
                }
            }

            is JsonArray -> JsonArray(value.map { resolve(it, byPath, seen) })

            is JsonObject -> JsonObject(value.mapValues { resolve(it.value, byPath, seen) })
        }

    private fun typed(type: String, value: JsonElement, path: List<String>): TokenValue = try {
        when (type) {
            "color" -> color(value.jsonPrimitive.content, path)
            "dimension" -> TokenValue.Dimension(value.jsonPrimitive.double)
            "number" -> TokenValue.Number(value.jsonPrimitive.double)
            "fontFamily" -> TokenValue.FontFamily(strings(value))
            "typography" -> typography(value as JsonObject, path)
            "shadow" -> shadow(value as JsonObject, path)
            "duration" -> duration(value.jsonPrimitive.content, path)
            "cubicBezier" -> bezier(value as JsonArray, path)
            else -> fail(path, "has unknown \$type \"$type\" (teach tools/design-tokens about it first)")
        }
    } catch (e: TokenException) {
        throw e
    } catch (e: IllegalArgumentException) {
        fail(path, "has a malformed $type value: ${e.message}")
    }

    /** "#RRGGBB" or "#RRGGBBAA" (CSS order) → 0xAARRGGBB. */
    private fun color(hex: String, path: List<String>): TokenValue.Color {
        val digits = hex.removePrefix("#")
        val validLength = digits.length == RGB_DIGITS || digits.length == RGBA_DIGITS
        if (!hex.startsWith("#") || !validLength || digits.any { it.digitToIntOrNull(HEX) == null }) {
            fail(path, "has colour \"$hex\"; expected #RRGGBB or #RRGGBBAA")
        }
        val rgb = digits.take(RGB_DIGITS).toLong(HEX)
        val alpha = digits.drop(RGB_DIGITS).ifEmpty { "FF" }.toLong(HEX)
        return TokenValue.Color((alpha shl ALPHA_SHIFT) or rgb)
    }

    private fun strings(value: JsonElement): List<String> = when (value) {
        is JsonArray -> value.map { it.jsonPrimitive.content }
        else -> listOf(value.jsonPrimitive.content)
    }

    private fun typography(value: JsonObject, path: List<String>): TokenValue.Typography {
        fun number(key: String) = value[key]?.jsonPrimitive?.double ?: fail(path, "typography needs $key")
        val tracking = value["letterSpacing"]?.jsonPrimitive?.content ?: "0"
        val features = value["fontFeature"]?.let(::strings).orEmpty()
        return TokenValue.Typography(
            fontFamily = strings(value["fontFamily"] ?: fail(path, "typography needs fontFamily")),
            fontSize = number("fontSize"),
            lineHeight = number("lineHeight"),
            fontWeight = number("fontWeight").toInt(),
            width = value["width"]?.jsonPrimitive?.int,
            letterSpacingEm = tracking.removeSuffix("em").toDoubleOrNull()
                ?: fail(path, "letterSpacing \"$tracking\" must be in em (e.g. -0.02em)"),
            tabularNumerals = "tnum" in features,
        )
    }

    private fun shadow(value: JsonObject, path: List<String>): TokenValue.Shadow {
        fun number(key: String) = value[key]?.jsonPrimitive?.doubleOrNull ?: fail(path, "shadow needs $key")
        return TokenValue.Shadow(
            offsetX = number("offsetX"),
            offsetY = number("offsetY"),
            blur = number("blur"),
            spread = number("spread"),
            color = color(value["color"]?.jsonPrimitive?.content ?: fail(path, "shadow needs color"), path),
        )
    }

    private fun duration(text: String, path: List<String>): TokenValue.Duration = when {
        text.endsWith("ms") -> text.removeSuffix("ms").toIntOrNull()
        text.endsWith("s") -> text.removeSuffix("s").toDoubleOrNull()?.let { (it * MILLIS_PER_SECOND).toInt() }
        else -> null
    }?.let(TokenValue::Duration) ?: fail(path, "has duration \"$text\"; expected e.g. 150ms or 0.15s")

    private fun bezier(value: JsonArray, path: List<String>): TokenValue.CubicBezier {
        val points = value.map { it.jsonPrimitive.double }
        if (points.size != BEZIER_POINTS) fail(path, "cubicBezier needs 4 numbers, got ${points.size}")
        val (x1, y1) = points
        val (x2, y2) = points.drop(2)
        return TokenValue.CubicBezier(x1, y1, x2, y2)
    }

    private fun fail(path: List<String>, problem: String): Nothing =
        throw TokenException("Token ${path.joinToString(".")} $problem")

    private const val MILLIS_PER_SECOND = 1000
    private const val BEZIER_POINTS = 4
    private const val HEX = 16
    private const val RGB_DIGITS = 6
    private const val RGBA_DIGITS = 8
    private const val ALPHA_SHIFT = 24
}
