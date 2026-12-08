package com.ridmark.agentbridgehub.core

/**
 * HTTP-agnostic result of a hub operation: a status code plus a ready-to-send JSON body.
 *
 * Lives in `core` so the business layer never has to depend on Ktor: the route layer maps
 * [code] onto an `HttpStatusCode`.
 */
data class HubResult(val code: Int, val json: String) {

    val isSuccess: Boolean get() = code in 200..299

    companion object {
        const val OK = 200
        const val ACCEPTED = 202
        const val BAD_REQUEST = 400
        const val UNAUTHORIZED = 401
        const val FORBIDDEN = 403
        const val NOT_FOUND = 404
        /** The request is well-formed but the room's rules say "not now" (Commit 31). */
        const val CONFLICT = 409
        const val SERVICE_UNAVAILABLE = 503

        fun ok(json: String) = HubResult(OK, json)
        fun accepted(json: String) = HubResult(ACCEPTED, json)
        fun badRequest(json: String) = HubResult(BAD_REQUEST, json)
        fun unauthorized(json: String) = HubResult(UNAUTHORIZED, json)
        fun forbidden(json: String) = HubResult(FORBIDDEN, json)
        fun notFound(json: String) = HubResult(NOT_FOUND, json)
        fun conflict(json: String) = HubResult(CONFLICT, json)
        fun unavailable(json: String) = HubResult(SERVICE_UNAVAILABLE, json)
    }
}
