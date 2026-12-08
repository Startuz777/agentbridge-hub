package com.ridmark.agentbridgehub.core

import com.ridmark.agentbridgehub.data.HubKeyStore
import com.ridmark.agentbridgehub.external.LanIpDetector
import com.ridmark.agentbridgehub.network.HttpClientFactory
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException

/** One line of the agent self-diagnostic: a verdict, a label and a short factual detail. */
data class ConnectionCheckItem(
    /** `true` when this check passed. */
    val ok: Boolean,
    /** Short Russian label of what was checked. */
    val label: String,
    /** Factual result (status code, address, or the reason it could not be checked). */
    val detail: String
)

/**
 * Local self-diagnostic of one external agent.
 *
 * Everything runs against the hub's own loopback endpoint (`127.0.0.1:<port>`), so the result
 * describes what this device can actually serve — no external network is touched. The checks
 * reuse the project's existing HTTP client ([HttpClientFactory]); the route set is the real
 * one implemented by [com.ridmark.agentbridgehub.external.ExternalAgentServer].
 *
 * Side effect worth knowing: the `GET /card` check registers/heartbeats the agent, so it flips
 * it to online for the ~90 s offline threshold. The returned list says so explicitly.
 *
 * Must be called off the main thread; it performs blocking network I/O.
 */
object ConnectionCheck {

    /** Runs the diagnostics and returns one item per check, in display order. */
    suspend fun run(agentId: String): List<ConnectionCheckItem> {
        val items = mutableListOf<ConnectionCheckItem>()
        val runtime = HubServerRuntime.status.value
        val port = runtime.port

        items += if (runtime.running) {
            ConnectionCheckItem(true, "Сервер запущен", "слушает порт $port")
        } else {
            ConnectionCheckItem(
                false,
                "Сервер не запущен",
                "нажмите «Запустить» на экране «Хаб» и повторите проверку"
            )
        }

        val key = HubKeyStore.get(agentId)
        if (key.isNullOrBlank()) {
            items += ConnectionCheckItem(
                false,
                "Ключ агента в хранилище",
                "ключ неизвестен: переподключиться по этому ключу агент не сможет"
            )
            items += ConnectionCheckItem(false, "GET /health", "не выполнено: неизвестен ключ агента")
            items += ConnectionCheckItem(false, "GET /card", "не выполнено: неизвестен ключ агента")
            items += lanItem()
            return items
        }
        items += ConnectionCheckItem(true, "Ключ агента в хранилище", HubKeys.masked(key))

        if (!runtime.running) {
            items += ConnectionCheckItem(false, "GET /health", "не выполнено: сервер не запущен")
            items += ConnectionCheckItem(false, "GET /card", "не выполнено: сервер не запущен")
            items += lanItem()
            return items
        }

        val base = "http://127.0.0.1:$port"
        val client = HttpClientFactory.create()
        try {
            val health = client.get("$base/health")
            items += ConnectionCheckItem(
                health.status == HttpStatusCode.OK,
                "GET /health",
                "${health.status.value} ${health.status.description}"
            )

            val card = client.get("$base/agent/$agentId/card?hubKey=$key")
            val body = card.bodyAsText()
            val online = body.contains("\"online\":true")
            val gatewayOk = card.status == HttpStatusCode.OK
            items += ConnectionCheckItem(
                gatewayOk && online,
                "GET /card",
                when {
                    !gatewayOk -> "${card.status.value}: ${body.take(BODY_SNIPPET)}"
                    online -> "200, online:true — агент переведён в ОНЛАЙН (сбросится по таймауту ~90 с)"
                    else -> "200, но online:false — ключ принят, запись агента не обновилась"
                }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            items += ConnectionCheckItem(
                false,
                "HTTP-запросы к серверу",
                t.message ?: t.javaClass.simpleName
            )
        } finally {
            client.close()
        }

        items += lanItem()
        return items
    }

    /** LAN verdict: the address when there is one, otherwise the detector's own explanation. */
    private fun lanItem(): ConnectionCheckItem {
        val ip = LanIpDetector.getLanIp()
        return if (ip != null) {
            ConnectionCheckItem(true, "LAN-адрес", ip)
        } else {
            ConnectionCheckItem(false, "LAN-адрес", LanIpDetector.describeSummary())
        }
    }

    /** How many characters of an unexpected response body are echoed back to the UI. */
    private const val BODY_SNIPPET = 140
}
