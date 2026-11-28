package net.finomen.gastag.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.finomen.gastag.ble.BleScanner
import net.finomen.gastag.ble.FoundDevice
import net.finomen.gastag.echo.EchoClient
import net.finomen.gastag.echo.EchoMeasurement
import net.finomen.gastag.echo.EchoProtocol
import net.finomen.gastag.niimbot.LabelRenderer
import net.finomen.gastag.niimbot.NiimbotClient

enum class Target { ANALYZER, PRINTER }

enum class LinkState { DISCONNECTED, CONNECTING, CONNECTED }

data class Link(val state: LinkState = LinkState.DISCONNECTED, val deviceName: String? = null)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private var echo: EchoClient? = null
    private var printer: NiimbotClient? = null

    private val _analyzer = MutableStateFlow(Link())
    val analyzer: StateFlow<Link> = _analyzer.asStateFlow()

    private val _printer = MutableStateFlow(Link())
    val printerLink: StateFlow<Link> = _printer.asStateFlow()

    private val echoClient = MutableStateFlow<EchoClient?>(null)
    val measurement: StateFlow<EchoMeasurement?> = echoClient
        .flatMapLatest { it?.measurement ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _name = MutableStateFlow(prefs.getString("name", "") ?: "")
    val name: StateFlow<String> = _name.asStateFlow()

    private val _printing = MutableStateFlow(false)
    val printing: StateFlow<Boolean> = _printing.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _scanTarget = MutableStateFlow<Target?>(null)
    val scanTarget: StateFlow<Target?> = _scanTarget.asStateFlow()
    private val _scanResults = MutableStateFlow<List<FoundDevice>>(emptyList())
    val scanResults: StateFlow<List<FoundDevice>> = _scanResults.asStateFlow()
    private var scanJob: Job? = null

    fun startScan(target: Target) {
        stopScan()
        _scanResults.value = emptyList()
        _scanTarget.value = target
        scanJob = viewModelScope.launch {
            try {
                BleScanner.scan(getApplication()).collect { d ->
                    val match = when (target) {
                        Target.ANALYZER -> EchoProtocol.NAME_REGEX.matches(d.name) || d.name.startsWith("ECHO", true)
                        Target.PRINTER -> NiimbotClient.isPrinterName(d.name)
                    }
                    if (match) {
                        _scanResults.value = (_scanResults.value.filter { it.address != d.address } + d)
                            .sortedByDescending { it.rssi }
                    }
                }
            } catch (e: Exception) {
                ensureActive()
                _message.value = e.message
                _scanTarget.value = null
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        _scanTarget.value = null
    }

    fun select(d: FoundDevice) {
        val target = _scanTarget.value ?: return
        stopScan()
        when (target) {
            Target.ANALYZER -> connectAnalyzer(d)
            Target.PRINTER -> connectPrinter(d)
        }
    }

    // ---- connections ----

    private fun connectAnalyzer(d: FoundDevice) {
        disconnectAnalyzer()
        val client = EchoClient(getApplication(), d.device, viewModelScope)
        echo = client
        _analyzer.value = Link(LinkState.CONNECTING, d.name)
        viewModelScope.launch {
            try {
                client.connect()
                echoClient.value = client
                _analyzer.value = Link(LinkState.CONNECTED, d.name)
                client.connected.collect { up ->
                    if (!up && echo === client) {
                        _analyzer.value = Link(LinkState.DISCONNECTED, d.name)
                        _message.value = "Analyzer disconnected"
                    }
                }
            } catch (e: Exception) {
                ensureActive()
                if (echo === client) {
                    _analyzer.value = Link(LinkState.DISCONNECTED, d.name)
                    _message.value = "Analyzer: ${e.message}"
                }
            }
        }
    }

    fun disconnectAnalyzer() {
        echo?.let {
            echo = null
            it.close()
        }
        echoClient.value = null
        _analyzer.value = Link()
    }

    private fun connectPrinter(d: FoundDevice) {
        disconnectPrinter()
        val client = NiimbotClient(getApplication(), d.device, viewModelScope)
        printer = client
        _printer.value = Link(LinkState.CONNECTING, d.name)
        viewModelScope.launch {
            try {
                client.connect()
                _printer.value = Link(LinkState.CONNECTED, d.name)
                client.connected.collect { up ->
                    if (!up && printer === client) {
                        _printer.value = Link(LinkState.DISCONNECTED, d.name)
                        _message.value = "Printer disconnected"
                    }
                }
            } catch (e: Exception) {
                ensureActive()
                if (printer === client) {
                    _printer.value = Link(LinkState.DISCONNECTED, d.name)
                    _message.value = "Printer: ${e.message}"
                }
            }
        }
    }

    fun disconnectPrinter() {
        printer?.let {
            printer = null
            it.close()
        }
        _printer.value = Link()
    }

    // ---- settings ----

    fun setName(v: String) {
        _name.value = v
        prefs.edit { putString("name", v) }
    }

    fun clearMessage() {
        _message.value = null
    }

    fun mixText(m: EchoMeasurement?): String? {
        val o2 = m?.o2 ?: return null
        val he = m.he
        return if (he == null || he < 1.0) {
            String.format(Locale.US, "%.1f", o2)
        } else {
            String.format(Locale.US, "%.1f/%.1f", o2, he)
        }
    }

    fun today(): String = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

    fun renderLabel(m: EchoMeasurement?): Bitmap = LabelRenderer.render(mixText(m) ?: "--.-/--.-", _name.value, today())

    fun print() {
        val client = printer ?: return
        val m = measurement.value
        if (mixText(m) == null) {
            _message.value = "No O2 reading yet"
            return
        }
        if (_printing.value) {
            return
        }
        val bmp = renderLabel(m)
        _printing.value = true
        viewModelScope.launch {
            try {
                client.print(bmp, density = PRINT_DENSITY)
                _message.value = "Printed ${mixText(m)}"
            } catch (e: Exception) {
                ensureActive()
                _message.value = "Print failed: ${e.message}"
            } finally {
                _printing.value = false
            }
        }
    }

    companion object {
        private const val PRINT_DENSITY = 3
    }

    override fun onCleared() {
        stopScan()
        echo?.close()
        printer?.close()
    }
}
