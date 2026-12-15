package com.example.gatewayclient

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                GatewayApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GatewayApp() {
    var selectedTab by remember { mutableIntStateOf(0) }
    var baseUrl by remember { mutableStateOf("http://localhost:8080") }
    var apiKey by remember { mutableStateOf(KEY_FREE) }
    var healthState by remember { mutableStateOf(HealthUiState()) }
    var consoleState by remember { mutableStateOf(ConsoleUiState()) }
    var metricsState by remember { mutableStateOf(MetricsUiState()) }

    val titles = listOf(
        "Conexión al Gateway",
        "Consola Rate Limiting",
        "Métricas y Auditoría"
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(titles[selectedTab]) }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "Conexión") },
                    label = { Text("Conexión") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.PlayArrow, contentDescription = "Pruebas") },
                    label = { Text("Pruebas") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.DateRange, contentDescription = "Historial") },
                    label = { Text("Historial") }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> ConnectionScreen(
                    baseUrl = baseUrl,
                    onBaseUrlChange = { baseUrl = it },
                    apiKey = apiKey,
                    onApiKeyChange = { newKey ->
                        apiKey = newKey
                        consoleState = ConsoleUiState()
                    },
                    healthState = healthState,
                    onHealthStateChange = { healthState = it }
                )
                1 -> ConsoleScreen(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    state = consoleState,
                    onStateChange = { consoleState = it }
                )
                2 -> HistoryScreen(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    state = metricsState,
                    onStateChange = { metricsState = it }
                )
            }
        }
    }
}