package com.smokylabs.macro

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFBB86FC),
                    background = Color(0xFF121212),
                    surface = Color(0xFF1E1E1E),
                    onPrimary = Color.Black,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MacroAppScreen()
                }
            }
        }
    }
}

data class LogEntry(val text: String, val timestamp: Long = System.currentTimeMillis())

@Composable
fun MacroAppScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var isServiceActive by remember { mutableStateOf(checkAccessibilityServiceState(context)) }
    val commandLog = remember { mutableStateListOf<LogEntry>() }
    val coroutineScope = rememberCoroutineScope()
    
    val currentExecution by MacroBus.executionState.collectAsState()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isServiceActive = checkAccessibilityServiceState(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        coroutineScope.launch {
            MacroBus.executionState.collect { state ->
                if (state != null) {
                    if (commandLog.size >= 20) {
                        commandLog.removeAt(commandLog.size - 1)
                    }
                    val logText = "[Macro: ${state.macroName}] Ejecutando ${state.currentStep.type.name} en X:${state.currentStep.x}, Y:${state.currentStep.y}"
                    commandLog.add(0, LogEntry(logText))
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Image(
                painter = painterResource(R.drawable.autoruta_logo),
                contentDescription = "Logo de AutoRuta",
                modifier = Modifier.size(72.dp),
                contentScale = ContentScale.Fit
            )
            Column {
                Text(
                    text = "AutoRuta",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Motor de automatización",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF8FEA6A)
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val isHealthy by MacroBus.isAccessibilityHealthy.collectAsState()
                
                Text(
                    text = "Estado del Servicio:",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = if (isServiceActive && isHealthy) "ACTIVO" else if (isServiceActive && !isHealthy) "REVOCADO SILENCIOSAMENTE" else "INACTIVO",
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (isServiceActive && isHealthy) Color(0xFF4CAF50) else Color(0xFFF44336),
                    fontWeight = FontWeight.Black
                )

                if (!isServiceActive || !isHealthy) {
                    Button(
                        onClick = {
                            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            context.startActivity(intent)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Text(if (!isHealthy && isServiceActive) "Reactivar Permisos" else "Activar Servicio")
                    }
                    if (!isHealthy && isServiceActive) {
                        Text(
                            text = "¡El sistema mató la accesibilidad! Por favor apaga y prende el servicio.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        
        if (currentExecution != null) {
            val state = currentExecution!!
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Ejecutando: ${state.macroName}", fontWeight = FontWeight.Bold)
                    Text("Paso ${state.stepIndex} de ${state.totalSteps}")
                    LinearProgressIndicator(
                        progress = { state.stepIndex.toFloat() / state.totalSteps.toFloat() },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                }
            }
        } else {
            Spacer(modifier = Modifier.height(60.dp)) // Placeholder
        }

        val DEFAULT_SMART_MACRO = MacroSequence(
            macroName = "DEFAULT_SMART_MACRO",
            steps = listOf(
                MacroStep(type = StepType.DELAY, delayAfterMs = 600L),
                MacroStep(type = StepType.TAP, x = 540f, y = 1400f, durationMs = 50L, delayAfterMs = 0L),
                MacroStep(type = StepType.DELAY, delayAfterMs = 300L),
                MacroStep(type = StepType.LONG_PRESS, x = 540f, y = 950f, durationMs = 800L, delayAfterMs = 0L),
                MacroStep(type = StepType.DELAY, delayAfterMs = 200L)
            )
        )

        Button(
            onClick = {
                coroutineScope.launch {
                    MacroBus.sequences.emit(DEFAULT_SMART_MACRO)
                }
            },
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.secondary
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Ejecutar Macro Inteligente de Prueba")
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Últimos Comandos (20)",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.align(Alignment.Start)
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.Black.copy(alpha = 0.3f), shape = MaterialTheme.shapes.medium)
                .padding(8.dp)
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(commandLog, key = { it.timestamp.toString() + it.text.hashCode() }) { log ->
                    Text(
                        text = ">> ${log.text}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Green.copy(alpha = 0.8f),
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                    )
                }
                if (commandLog.isEmpty()) {
                    item {
                        Text(
                            text = "Esperando comandos...",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.Gray,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

private fun checkAccessibilityServiceState(context: Context): Boolean {
    val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    val enabledServices = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_GENERIC)
    return enabledServices.any {
        it.resolveInfo.serviceInfo.packageName == context.packageName &&
        it.resolveInfo.serviceInfo.name == MacroExecutionService::class.java.name
    }
}
