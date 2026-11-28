package net.finomen.gastag

interface KeyValueStore {
    fun getString(key: String): String?

    fun putString(key: String, value: String)
}
