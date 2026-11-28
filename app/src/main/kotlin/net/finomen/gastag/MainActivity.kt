package net.finomen.gastag

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import net.finomen.gastag.ble.AndroidBlePlatform
import net.finomen.gastag.ui.App

class MainActivity : ComponentActivity() {

    private val permissions = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { ensureBluetoothOn() }

    private val enableBtLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val ble = AndroidBlePlatform(this)
        val store = SharedPreferencesStore(this)
        setContent {
            App(ble, store, hasPermissions = ::hasPermissions, requestPermissions = ::requestPermissions)
        }
        requestPermissions()
    }

    private fun hasPermissions() = permissions.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestPermissions() {
        if (hasPermissions()) {
            ensureBluetoothOn()
        } else {
            permissionLauncher.launch(permissions)
        }
    }

    private fun ensureBluetoothOn() {
        if (!hasPermissions()) {
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (!adapter.isEnabled) {
            runCatching { enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
        }
    }
}
