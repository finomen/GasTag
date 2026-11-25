package net.finomen.gastag.ble

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

/**
 * True if [permission] has been granted.
 *
 * Named `check…Permission` on purpose: Android Lint recognises such calls as permission checks
 * guarding the Bluetooth calls that follow them.
 */
internal fun Context.checkBluetoothPermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
