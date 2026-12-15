package com.example.gatewayclient

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

const val KEY_FREE = "clave-free-123"
const val KEY_PRO = "clave-pro-456"

data class HealthUiState(
    val isLoading: Boolean = false,
    val checked: Boolean = false,
    val httpCode: Int? = null,
    val latencyMs: Long? = null,
    val gatewayStatus: String = "sin comprobar",
    val redisStatus: String = "sin comprobar",
    val postgresStatus: String = "sin comprobar",
    val errorMessage: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionScreen(
    baseUrl: String,
    onBaseUrlChange: (String) -> Unit,
    apiKey: String,
    onApiKeyChange: (String) -> Unit,
    healthState: HealthUiState,
    onHealthStateChange: (HealthUiState) -> Unit
) {
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        OutlinedTextField(
            value = baseUrl,
            onValueChange = onBaseUrlChange,
            label = { Text("URL base") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = apiKey,
            onValueChange = onApiKeyChange,
            label = { Text("X-API-Key") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FilterChip(
                selected = apiKey == KEY_FREE,
                onClick = { onApiKeyChange(KEY_FREE) },
                label = { Text("Plan Free (5/m)") },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = apiKey == KEY_PRO,
                onClick = { onApiKeyChange(KEY_PRO) },
                label = { Text("Plan Pro (20/m)") },
                modifier = Modifier.weight(1f)
            )
        }

        Button(
            onClick = {
                scope.launch {
                    onHealthStateChange(healthState.copy(isLoading = true, errorMessage = null))
                    val url = "${baseUrl.trim().trimEnd('/')}/health"
                    try {
                        val (code, rawBody, latency) = withContext(Dispatchers.IO) {
                            val start = System.currentTimeMillis()
                            val response = NetworkClient.api.getHealth(url)
                            val bodyStr = response.body()?.string()
                                ?: response.errorBody()?.string()
                                ?: ""
                            val elapsed = System.currentTimeMillis() - start
                            Triple(response.code(), bodyStr, elapsed)
                        }

                        val services = JSONObject(rawBody).optJSONObject("services")
                        onHealthStateChange(
                            HealthUiState(
                                isLoading = false,
                                checked = true,
                                httpCode = code,
                                latencyMs = latency,
                                gatewayStatus = services?.optString("gateway", "error") ?: "error",
                                redisStatus = services?.optString("redis", "error") ?: "error",
                                postgresStatus = services?.optString("postgres", "error") ?: "error",
                                errorMessage = if (code in 200..299) null else "Respuesta HTTP $code"
                            )
                        )
                    } catch (e: Exception) {
                        onHealthStateChange(
                            HealthUiState(
                                isLoading = false,
                                checked = true,
                                gatewayStatus = "error",
                                redisStatus = "error",
                                postgresStatus = "error",
                                errorMessage = "${e.javaClass.simpleName}: ${e.message}"
                            )
                        )
                    }
                }
            },
            enabled = !healthState.isLoading,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (healthState.isLoading) "PROBANDO..." else "PROBAR CONEXIÓN (/health)")
        }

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
                        text = "Estado de Servicios",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (healthState.httpCode != null && healthState.latencyMs != null) {
                        Text(
                            text = "HTTP ${healthState.httpCode} · ${healthState.latencyMs} ms",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                HorizontalDivider()

                ServiceStatusRow("gateway", healthState.gatewayStatus, healthState.checked)
                ServiceStatusRow("redis", healthState.redisStatus, healthState.checked)
                ServiceStatusRow("postgres", healthState.postgresStatus, healthState.checked)

                if (healthState.errorMessage != null) {
                    HorizontalDivider()
                    Text(
                        text = healthState.errorMessage,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

@Composable
private fun ServiceStatusRow(name: String, status: String, checked: Boolean) {
    val isOk = checked && status.equals("ok", ignoreCase = true)
    val badge = when {
        !checked -> "[ -- ]"
        isOk -> "[ OK ]"
        else -> "[ ERROR ]"
    }
    val badgeColor = when {
        !checked -> MaterialTheme.colorScheme.onSurfaceVariant
        isOk -> Color(0xFF1B873F)
        else -> MaterialTheme.colorScheme.error
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodyLarge,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = badge,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = badgeColor
        )
    }
}