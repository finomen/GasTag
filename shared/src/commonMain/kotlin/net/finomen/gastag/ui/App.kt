package net.finomen.gastag.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import net.finomen.gastag.KeyValueStore
import net.finomen.gastag.ble.BlePlatform

@Composable
fun App(
    ble: BlePlatform,
    store: KeyValueStore,
    hasPermissions: () -> Boolean = { true },
    requestPermissions: () -> Unit = {}
) {
    val colorScheme = if (isSystemInDarkTheme()) {
        darkColorScheme()
    } else {
        lightColorScheme()
    }
    MaterialTheme(colorScheme = colorScheme) {
        val vm = viewModel { MainViewModel(ble, store) }
        MainScreen(vm, hasPermissions = hasPermissions, requestPermissions = requestPermissions)
    }
}
