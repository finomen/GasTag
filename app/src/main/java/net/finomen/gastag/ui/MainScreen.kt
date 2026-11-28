package net.finomen.gastag.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.util.Locale
import net.finomen.gastag.echo.EchoMeasurement

@Composable
fun MainScreen(hasPermissions: () -> Boolean, requestPermissions: () -> Unit, vm: MainViewModel = viewModel()) {
    val analyzer by vm.analyzer.collectAsStateWithLifecycle()
    val printer by vm.printerLink.collectAsStateWithLifecycle()
    val measurement by vm.measurement.collectAsStateWithLifecycle()
    val name by vm.name.collectAsStateWithLifecycle()
    val printing by vm.printing.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val scanTarget by vm.scanTarget.collectAsStateWithLifecycle()
    val scanResults by vm.scanResults.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.clearMessage()
        }
    }

    fun scan(t: Target) {
        if (hasPermissions()) {
            vm.startScan(t)
        } else {
            requestPermissions()
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { pad ->
        Column(
            Modifier
                .padding(pad)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            DeviceRow("Analyzer", analyzer, onConnect = {
                scan(Target.ANALYZER)
            }, onDisconnect = vm::disconnectAnalyzer)
            DeviceRow("Printer", printer, onConnect = { scan(Target.PRINTER) }, onDisconnect = vm::disconnectPrinter)

            Measurements(measurement)

            OutlinedTextField(
                value = name,
                onValueChange = vm::setName,
                label = { Text("Name") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                onClick = vm::print,
                enabled = printer.state == LinkState.CONNECTED && measurement?.o2 != null && !printing,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            ) {
                if (printing) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text("Printing…")
                } else {
                    Text("Print label", fontSize = 18.sp)
                }
            }
        }
    }

    if (scanTarget != null) {
        AlertDialog(
            onDismissRequest = vm::stopScan,
            title = {
                val title = if (scanTarget == Target.ANALYZER) {
                    "Select ECHO analyzer"
                } else {
                    "Select NIIMBOT B1"
                }
                Text(title)
            },
            text = {
                if (scanResults.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Scanning…")
                    }
                } else {
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(scanResults, key = { it.address }) { d ->
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { vm.select(d) }
                                    .padding(vertical = 10.dp)
                            ) {
                                Text(d.name, fontWeight = FontWeight.SemiBold)
                                Text("${d.address}  ${d.rssi} dBm", style = MaterialTheme.typography.bodySmall)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = vm::stopScan) { Text("Cancel") } }
        )
    }
}

@Composable
private fun DeviceRow(title: String, link: Link, onConnect: () -> Unit, onDisconnect: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                val status = when (link.state) {
                    LinkState.DISCONNECTED -> "Not connected"
                    LinkState.CONNECTING -> "Connecting to ${link.deviceName}…"
                    LinkState.CONNECTED -> "Connected: ${link.deviceName}"
                }
                val statusColor = if (link.state == LinkState.CONNECTED) {
                    Color(0xFF2E7D32)
                } else {
                    Color.Unspecified
                }
                Text(status, style = MaterialTheme.typography.bodySmall, color = statusColor)
            }
            when (link.state) {
                LinkState.DISCONNECTED -> Button(onClick = onConnect) { Text("Connect") }
                LinkState.CONNECTING -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                LinkState.CONNECTED -> OutlinedButton(onClick = onDisconnect) { Text("Disconnect") }
            }
        }
    }
}

@Composable
private fun Measurements(m: EchoMeasurement?) {
    Card(Modifier.fillMaxWidth()) {
        val he = if (m?.inaccurateHelium == true) {
            null
        } else {
            m?.he
        }
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Value("O₂", m?.o2, "%", Modifier.weight(1f))
                Value("He", he, "%", Modifier.weight(1f))
            }
            Spacer(Modifier.size(8.dp))
            Row(Modifier.fillMaxWidth()) {
                Value("CO", m?.co, "ppm", Modifier.weight(1f))
                Value("Temp", m?.temperature, "°C", Modifier.weight(1f))
            }
            val flags = m?.flagNames().orEmpty()
            if (flags.isNotEmpty()) {
                Spacer(Modifier.size(8.dp))
                Text("⚠ " + flags.joinToString(", "), color = MaterialTheme.colorScheme.error)
            }
            if (m?.calibrating == true) {
                Text("Calibration in progress", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun Value(label: String, v: Double?, unit: String, modifier: Modifier) {
    Box(modifier) {
        Column {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    v?.let { String.format(Locale.US, "%.1f", it) } ?: "--",
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(4.dp))
                Text(unit, modifier = Modifier.padding(bottom = 6.dp))
            }
        }
    }
}
