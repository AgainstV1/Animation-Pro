package com.animationpro.core.ai

import okhttp3.ResponseBody

/**
 * Minimal Server-Sent Events (SSE) parser reading `event:` / `data:` lines from an OkHttp stream.
 */
internal object SseParser {
    data class SseEvent(
        val event: String? = null,
        val data: String,
    )

    suspend fun readEvents(
        body: ResponseBody,
        onEvent: suspend (SseEvent) -> Unit,
    ) {
        val source = body.source()
        var currentEvent: String? = null
        val dataLines = mutableListOf<String>()

        while (!source.exhausted()) {
            val line = source.readUtf8Line() ?: break
            when {
                line.isEmpty() -> {
                    if (dataLines.isNotEmpty()) {
                        onEvent(SseEvent(event = currentEvent, data = dataLines.joinToString("\n")))
                        dataLines.clear()
                    }
                    currentEvent = null
                }

                line.startsWith(":") -> {
                    // SSE comment / keep-alive heartbeat
                }

                line.startsWith("event:") -> {
                    currentEvent = line.removePrefix("event:").trim()
                }

                line.startsWith("data:") -> {
                    dataLines.add(line.removePrefix("data:").trimStart())
                }
            }
        }
        if (dataLines.isNotEmpty()) {
            onEvent(SseEvent(event = currentEvent, data = dataLines.joinToString("\n")))
        }
    }
}
