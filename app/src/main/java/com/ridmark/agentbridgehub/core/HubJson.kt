package com.ridmark.agentbridgehub.core

/**
 * Minimal JSON emitter used by the route layer and the business layer.
 *
 * The hub answers with hand-built JSON on purpose: the payloads are tiny, the shape is
 * fully controlled here, and no serializer is needed inside `core`. Everything that ends
 * up inside a string goes through [esc], so agent-provided text can never break the JSON.
 */
object HubJson {

    /** Quotes and escapes [value] as a JSON string literal (`null` becomes `null`). */
    fun esc(value: String?): String {
        if (value == null) return "null"
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (ch < ' ') {
                    sb.append("\\u")
                    sb.append(HEX[(ch.code shr 12) and 0xF])
                    sb.append(HEX[(ch.code shr 8) and 0xF])
                    sb.append(HEX[(ch.code shr 4) and 0xF])
                    sb.append(HEX[ch.code and 0xF])
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    /** `{"error":"<code>","message":"<message>"}` — the single error shape of the hub API. */
    fun error(code: String, message: String): String =
        "{\"error\":${esc(code)},\"message\":${esc(message)}}"

    private const val HEX = "0123456789abcdef"
}
