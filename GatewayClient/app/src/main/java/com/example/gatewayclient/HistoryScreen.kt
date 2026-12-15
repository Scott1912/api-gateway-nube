package com.example.gatewayclient

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class AuditLogItem(
    val statusCode: Int,
    val endpoint: String,
    val cacheStatus: String,
    val latencyMs: Long,
    val time: String
)

data class MetricsUiState(
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val totalRequests: Int = 0,
    val blockedPercent: Double = 0.0,
    val cacheHitPercent: Double = 0.0,
    val avgLatencyMs: Double = 0.0,
    val logs: List<AuditLogItem> = emptyList(),
    val errorMessage: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    baseUrl: String,
    apiKey: String,
    state: MetricsUiState,
    onStateChange: (MetricsUiState) -> Unit
) {
    val scope = rememberCoroutineScope()
    var selectedFilter by remember { mutableIntStateOf(0) } // 0=Todas, 1=200 OK, 2=429 Bloq

    fun refreshMetrics() {
        scope.launch {
            onStateChange(state.copy(isLoading = true, errorMessage = null))
            val result = fetchMetrics(baseUrl, apiKey, state)
            onStateChange(result)
        }
    }

    // Consume GET /api/v1/metrics automáticamente al abrir la pantalla
    LaunchedEffect(baseUrl, apiKey) {
        refreshMetrics()
    }

    val filteredLogs = remember(state.logs, selectedFilter) {
        when (selectedFilter) {
            1 -> state.logs.filter { it.statusCode == 200 }
            2 -> state.logs.filter { it.statusCode == 429 }
            else -> state.logs
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Resumen KPI",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                FilledTonalButton(
                    onClick = { refreshMetrics() },
                    enabled = !state.isLoading
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Actualizar",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (state.isLoading) "Cargando..." else "Actualizar")
                }
            }
        }

        if (state.errorMessage != null) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = state.errorMessage,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        // Cuadrícula 2x2 de 4 tarjetas KPI
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    KpiCard(
                        title = "Total Req",
                        value = if (state.hasLoaded) "${state.totalRequests}" else "--",
                        accent = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    KpiCard(
                        title = "Bloqueadas % (429)",
                        value = if (state.hasLoaded) formatPercent(state.blockedPercent) else "--",
                        accent = Color(0xFFC62828),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    KpiCard(
                        title = "Cache HIT %",
                        value = if (state.hasLoaded) formatPercent(state.cacheHitPercent) else "--",
                        accent = Color(0xFF1B873F),
                        modifier = Modifier.weight(1f)
                    )
                    KpiCard(
                        title = "Latencia Prom ms",
                        value = if (state.hasLoaded) formatMs(state.avgLatencyMs) else "--",
                        accent = Color(0xFF1565C0),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Filtros y título de logs
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Auditoría reciente (${filteredLogs.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedFilter == 0,
                        onClick = { selectedFilter = 0 },
                        label = { Text("Todas") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = selectedFilter == 1,
                        onClick = { selectedFilter = 1 },
                        label = { Text("200 OK") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = selectedFilter == 2,
                        onClick = { selectedFilter = 2 },
                        label = { Text("429 Bloq") },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (filteredLogs.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (state.isLoading) {
                            "Consultando /api/v1/metrics..."
                        } else {
                            "No hay registros para el filtro seleccionado."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(filteredLogs) { log ->
                AuditLogRowCard(log)
            }
        }
    }
}

@Composable
private fun KpiCard(
    title: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = accent
            )
        }
    }
}

@Composable
private fun AuditLogRowCard(log: AuditLogItem) {
    val statusColor = when (log.statusCode) {
        in 200..299 -> Color(0xFF1B873F)
        429 -> Color(0xFFC62828)
        else -> Color(0xFFEF6C00)
    }
    val cacheColor = when (log.cacheStatus.uppercase()) {
        "HIT" -> Color(0xFF1B873F)
        "MISS" -> Color(0xFFEF6C00)
        "BYPASS" -> Color(0xFF546E7A)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${log.statusCode}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = statusColor
                    )
                    Text(
                        text = log.endpoint,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Text(
                    text = "${log.latencyMs} ms",
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = FontFamily.Monospace
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Cache: ${log.cacheStatus}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    color = cacheColor
                )
                Text(
                    text = log.time,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private suspend fun fetchMetrics(
    baseUrl: String,
    apiKey: String,
    previousState: MetricsUiState
): MetricsUiState {
    val url = "${baseUrl.trim().trimEnd('/')}/api/v1/metrics"
    return try {
        withContext(Dispatchers.IO) {
            val response = NetworkClient.api.getMetrics(url, apiKey.trim())
            val rawBody = response.body()?.string()
                ?: response.errorBody()?.string()
                ?: ""

            if (response.code() !in 200..299) {
                return@withContext previousState.copy(
                    isLoading = false,
                    errorMessage = "HTTP ${response.code()}: $rawBody"
                )
            }

            val root = JSONObject(rawBody)
            val summary = root.optJSONObject("summary")
                ?: root.optJSONObject("metrics")
                ?: root.optJSONObject("kpis")
                ?: root

            val logsArray = root.optJSONArray("recent_logs")
                ?: root.optJSONArray("logs")
                ?: JSONArray()

            val logs = mutableListOf<AuditLogItem>()
            for (i in 0 until logsArray.length()) {
                val obj = logsArray.optJSONObject(i) ?: continue
                logs.add(
                    AuditLogItem(
                        statusCode = obj.optInt("status_code", obj.optInt("status", 0)),
                        endpoint = obj.optString("endpoint", obj.optString("path", "/")),
                        cacheStatus = obj.optString("cache_status", obj.optString("x_cache", "-")),
                        latencyMs = obj.optLong("latency_ms", obj.optLong("latency", 0L)),
                        time = obj.optString(
                            "time",
                            obj.optString("created_at", obj.optString("timestamp", ""))
                        )
                    )
                )
            }

            val total = optIntAny(summary, "total_requests", "total_req", "total")
                ?: optIntAny(root, "total_requests", "total_req", "total")
                ?: logs.size

            val blockedPct = optDoubleAny(
                summary,
                "blocked_percent", "blocked_percentage", "blocked_rate", "rate_limited_percent", "blocked_pct"
            ) ?: optDoubleAny(
                root,
                "blocked_percent", "blocked_percentage", "blocked_rate", "rate_limited_percent", "blocked_pct"
            ) ?: run {
                val blockedCount = optIntAny(summary, "blocked_requests", "blocked_count", "blocked", "total_blocked")
                    ?: optIntAny(root, "blocked_requests", "blocked_count", "blocked", "total_blocked")
                when {
                    blockedCount != null && total > 0 -> (blockedCount * 100.0) / total
                    logs.isNotEmpty() -> (logs.count { it.statusCode == 429 } * 100.0) / logs.size
                    else -> 0.0
                }
            }

            val cacheHitPct = optDoubleAny(
                summary,
                "cache_hit_percent", "cache_hit_percentage", "cache_hit_rate", "hit_rate", "cache_hit_pct"
            ) ?: optDoubleAny(
                root,
                "cache_hit_percent", "cache_hit_percentage", "cache_hit_rate", "hit_rate", "cache_hit_pct"
            ) ?: run {
                val hits = optIntAny(summary, "cache_hits", "hits")
                    ?: optIntAny(root, "cache_hits", "hits")
                when {
                    hits != null && total > 0 -> (hits * 100.0) / total
                    logs.isNotEmpty() -> (logs.count { it.cacheStatus.equals("HIT", true) } * 100.0) / logs.size
                    else -> 0.0
                }
            }

            val avgLatency = optDoubleAny(
                summary,
                "avg_latency_ms", "average_latency_ms", "avg_latency", "latency_avg_ms"
            ) ?: optDoubleAny(
                root,
                "avg_latency_ms", "average_latency_ms", "avg_latency", "latency_avg_ms"
            ) ?: if (logs.isNotEmpty()) logs.map { it.latencyMs }.average() else 0.0

            MetricsUiState(
                isLoading = false,
                hasLoaded = true,
                totalRequests = total,
                blockedPercent = blockedPct,
                cacheHitPercent = cacheHitPct,
                avgLatencyMs = avgLatency,
                logs = logs,
                errorMessage = null
            )
        }
    } catch (e: Exception) {
        previousState.copy(
            isLoading = false,
            errorMessage = "ERROR DE CONEXIÓN: ${e.javaClass.simpleName}: ${e.message}"
        )
    }
}

private fun optIntAny(obj: JSONObject, vararg keys: String): Int? {
    for (key in keys) {
        if (obj.has(key) && !obj.isNull(key)) {
            val raw = obj.opt(key)
            when (raw) {
                is Number -> return raw.toInt()
                is String -> raw.trim().toIntOrNull()?.let { return it }
            }
        }
    }
    return null
}

private fun optDoubleAny(obj: JSONObject, vararg keys: String): Double? {
    for (key in keys) {
        if (obj.has(key) && !obj.isNull(key)) {
            val raw = obj.opt(key)
            when (raw) {
                is Number -> return raw.toDouble()
                is String -> raw.trim().removeSuffix("%").trim().toDoubleOrNull()?.let { return it }
            }
        }
    }
    return null
}

private fun formatPercent(value: Double): String =
    String.format(Locale.US, "%.1f%%", value)

private fun formatMs(value: Double): String =
    String.format(Locale.US, "%.1f ms", value)