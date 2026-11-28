package net.finomen.gastag

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal actual fun logWarning(tag: String, message: String, error: Throwable?) {
    Log.w(tag, message, error)
}

internal actual fun today(): String = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

class SharedPreferencesStore(context: Context, name: String = "settings") : KeyValueStore {
    private val prefs = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit { putString(key, value) }
    }
}
