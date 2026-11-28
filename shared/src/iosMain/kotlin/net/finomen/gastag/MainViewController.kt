package net.finomen.gastag

import androidx.compose.ui.window.ComposeUIViewController
import net.finomen.gastag.ble.IosBlePlatform
import net.finomen.gastag.ui.App
import platform.UIKit.UIViewController

/** Entry point for the iOS app (called from Swift as `MainViewControllerKt.MainViewController()`). */
@Suppress("FunctionNaming", "ktlint:standard:function-naming")
fun MainViewController(): UIViewController {
    val ble = IosBlePlatform()
    val store = UserDefaultsStore()
    return ComposeUIViewController { App(ble, store) }
}
