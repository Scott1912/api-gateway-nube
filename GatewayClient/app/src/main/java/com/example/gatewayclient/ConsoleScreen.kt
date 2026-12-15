package com.example.gatewayclient

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class ConsoleUiState(
    val isSending: Boolean = false,
    val limit: Int? = null,
    val remaining: Int? = null,
    val resetAtEpochMs: Long? = null,
    val lastHttpCode: Int? = null,
    val lastStatusText: String? = null,
    val lastCacheStatus: String? = null,
    val lastLatencyMs: Long? = null,
    val lastBodyJson: String? = null,
    val errorMessage: String? = null,
    val burstSummary: String? = null
)

@Composable
fun ConsoleScreen(
    baseUrl: String,
    apiKey: String,
    state: ConsoleUiState,
    onStateChange: (ConsoleUiState) -> Unit
) {
    val scope = rememberCoroutineScope()
    val defaultLimit = if (apiKey == KEY_PRO) 20 else 5
    val displayLimit = state.limit ?: defaultLimit

    var secondsLeft by remember(state.resetAtEpochMs) {
        mutableIntStateOf(computeSecondsLeft(state.resetAtEpochMs))
    }

    LaunchedEffect(state.resetAtEpochMs) {
        val target = state.resetAtEpochMs
        if (target == null) {
            secondsLeft = -1
            return@LaunchedEffect
        }
        while (true) {
            val remaining = computeSecondsLeft(target)
            secondsLeft = remaining
            if (remaining <= 0) break
            delay(500L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Tarjeta de cuota disponible
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Cuota disponible",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (apiKey == KEY_PRO) "Plan Pro" else if (apiKey == KEY_FREE) "Plan Free" else "Custom",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                val quotaText = if (state.remaining != null) {
                    "${state.remaining} / $displayLimit peticiones"
                } else {
                    "-- / $displayLimit peticiones"
                }

                Text(
                    text = quotaText,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )

                val progress = if (state.remaining != null && displayLimit > 0) {
                    (state.remaining.toFloat() / displayLimit.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }

                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp),
                    color = when {
                        state.remaining == null -> MaterialTheme.colorScheme.outline
                        state.remaining == 0 -> Color(0xFFC62828)
                        progress <= 0.25f -> Color(0xFFEF6C00)
                        else -> Color(0xFF1B873F)
                    }
                )

                Text(
                    text = if (secondsLeft >= 0) "Reinicia en: $secondsLeft s" else "Reinicia en: -- s",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Botones de disparo
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = {
                    scope.launch {
                        onStateChange(state.copy(isSending = true, errorMessage = null, burstSummary = null))
                        val updated = runSingleResourceRequest(
                            baseUrl = baseUrl,
                            apiKey = apiKey,
                            previousState = state,
                            defaultLimit = defaultLimit
                        )
                        onStateChange(updated.copy(isSending = false, burstSummary = null))
                    }
                },
                enabled = !state.isSending,
                modifier = Modifier.weight(1f)
            ) {
                Text("Enviar 1 req")
            }

            FilledTonalButton(
                onClick = {
                    scope.launch {
                        var current = state.copy(
                            isSending = true,
                            errorMessage = null,
                            burstSummary = "Ejecutando ráfaga (0/10)..."
                        )
                        onStateChange(current)

                        var okCount = 0
                        var blockedCount = 0
                        var errorCount = 0

                        for (i in 1..10) {
                            current = runSingleResourceRequest(
                                baseUrl = baseUrl,
                                apiKey = apiKey,
                                previousState = current,
                                defaultLimit = defaultLimit
                            )
                            when (current.lastHttpCode) {
                                200 -> okCount++
                                429 -> blockedCount++
                                else -> errorCount++
                            }
                            val summary = buildString {
                                append("Ráfaga ($i/10): $okCount OK · $blockedCount Bloq (429)")
                                if (errorCount > 0) append(" · $errorCount Err")
                            }
                            current = current.copy(isSending = i < 10, burstSummary = summary)
                            onStateChange(current)
                        }
                    }
                },
                enabled = !state.isSending,
                modifier = Modifier.weight(1f)
            ) {
                Text("Ráfaga x10")
            }
        }

        if (state.burstSummary != null) {
            Text(
                text = state.burstSummary,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }

        // Panel de última respuesta HTTP
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Última respuesta HTTP",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                HorizontalDivider()

                if (state.lastHttpCode == null && state.errorMessage == null) {
                    Text(
                        text = "Sin peticiones enviadas todavía. Usa los botones superiores para consultar GET /api/v1/resources.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    if (state.lastStatusText != null) {
                        val statusColor = when (state.lastHttpCode) {
                            in 200..299 -> Color(0xFF1B873F)
                            429 -> Color(0xFFC62828)
                            else -> Color(0xFFEF6C00)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = state.lastStatusText,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = statusColor
                            )
                            if (state.lastLatencyMs != null) {
                                Text(
                                    text = "${state.lastLatencyMs} ms",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "X-Cache:",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            val cacheVal = state.lastCacheStatus ?: "-"
                            val cacheColor = when (cacheVal.uppercase()) {
                                "HIT" -> Color(0xFF1B873F)
                                "MISS" -> Color(0xFFEF6C00)
                                "BYPASS" -> Color(0xFF546E7A)
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Text(
                                text = cacheVal,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = cacheColor
                            )
                        }
                    }

                    if (state.errorMessage != null) {
                        Text(
                            text = state.errorMessage,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    if (!state.lastBodyJson.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .padding(12.dp)
                        ) {
                            Text(
                                text = state.lastBodyJson,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    }
}

private suspend fun runSingleResourceRequest(
    baseUrl: String,
    apiKey: String,
    previousState: ConsoleUiState,
    defaultLimit: Int
): ConsoleUiState {
    val url = "${baseUrl.trim().trimEnd('/')}/api/v1/resources"
    return try {
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            val response = NetworkClient.api.getResources(url, apiKey.trim())
            val rawBody = response.body()?.string()
                ?: response.errorBody()?.string()
                ?: ""
            val elapsed = System.currentTimeMillis() - start

            val code = response.code()
            val headers = response.headers()

            val headerLimit = headers["X-RateLimit-Limit"]?.toIntOrNull()
            val headerRemaining = headers["X-RateLimit-Remaining"]?.toIntOrNull()
            val headerResetRaw = headers["X-RateLimit-Reset"]?.toLongOrNull()
                ?: headers["Retry-After"]?.toLongOrNull()
            val cacheStatus = headers["X-Cache"] ?: if (code == 429) "BYPASS" else "-"

            val bodyRetryAfter = extractRetryAfterFromJson(rawBody)
            val resetSeconds = parseResetToSeconds(headerResetRaw ?: bodyRetryAfter)
            val resetEpoch = resetSeconds?.let { System.currentTimeMillis() + it * 1000L }

            val resolvedLimit = headerLimit ?: previousState.limit ?: defaultLimit
            val resolvedRemaining = headerRemaining
                ?: if (code == 429) 0 else previousState.remaining

            val statusLabel = when (code) {
                200 -> "200 OK"
                429 -> "429 Too Many Requests"
                401 -> "401 Unauthorized"
                403 -> "403 Forbidden"
                else -> "$code ${response.message()}".trim()
            }

            ConsoleUiState(
                isSending = previousState.isSending,
                limit = resolvedLimit,
                remaining = resolvedRemaining,
                resetAtEpochMs = resetEpoch ?: previousState.resetAtEpochMs,
                lastHttpCode = code,
                lastStatusText = statusLabel,
                lastCacheStatus = cacheStatus,
                lastLatencyMs = elapsed,
                lastBodyJson = formatJson(rawBody),
                errorMessage = null,
                burstSummary = previousState.burstSummary
            )
        }
    } catch (e: Exception) {
        previousState.copy(
            lastHttpCode = null,
            lastStatusText = null,
            errorMessage = "ERROR DE CONEXIÓN: ${e.javaClass.simpleName}: ${e.message}"
        )
    }
}

private fun parseResetToSeconds(rawValue: Long?): Int? {
    if (rawValue == null) return null
    return if (rawValue > 1_000_000_000L) {
        val nowSec = System.currentTimeMillis() / 1000L
        maxOf(0L, rawValue - nowSec).toInt()
    } else {
        maxOf(0L, rawValue).toInt()
    }
}

private fun extractRetryAfterFromJson(rawBody: String): Long? {
    return try {
        val obj = JSONObject(rawBody)
        if (obj.has("retry_after")) obj.optLong("retry_after", -1L).takeIf { it >= 0L } else null
    } catch (_: Exception) {
        null
    }
}

private fun formatJson(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "(sin cuerpo)"
    return try {
        when {
            trimmed.startsWith("{") -> JSONObject(trimmed).toString(2)
            trimmed.startsWith("[") -> JSONArray(trimmed).toString(2)
            else -> trimmed
        }
    } catch (_: Exception) {
        trimmed
    }
}

private fun computeSecondsLeft(resetAtEpochMs: Long?): Int {
    if (resetAtEpochMs == null) return -1
    val diffMs = resetAtEpochMs - System.currentTimeMillis()
    if (diffMs <= 0L) return 0
    return ((diffMs + 999L) / 1000L).toInt()
}