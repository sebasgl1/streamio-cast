package com.sebasgl1.streamiocast.platform

/**
 * Preferencias guardadas (clave → valor). En Android son las SharedPreferences; en Windows, un
 * archivo en la carpeta de la app. La forma imita a SharedPreferences para que el código compartido
 * no cambie: `prefs.edit().putString(k, v).apply()`.
 */
interface KeyValueStore {
    fun getString(key: String, default: String?): String?
    fun getInt(key: String, default: Int): Int
    fun getLong(key: String, default: Long): Long
    fun getBoolean(key: String, default: Boolean): Boolean
    fun contains(key: String): Boolean
    fun edit(): Editor

    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putInt(key: String, value: Int): Editor
        fun putLong(key: String, value: Long): Editor
        fun putBoolean(key: String, value: Boolean): Editor
        fun remove(key: String): Editor
        fun apply()
    }
}

/** Preferencias en memoria (pruebas). */
class MemoryStore : KeyValueStore {
    private val values = HashMap<String, Any?>()

    override fun getString(key: String, default: String?) = synchronized(values) { values[key] as? String ?: default }
    override fun getInt(key: String, default: Int) = synchronized(values) { values[key] as? Int ?: default }
    override fun getLong(key: String, default: Long) = synchronized(values) { values[key] as? Long ?: default }
    override fun getBoolean(key: String, default: Boolean) = synchronized(values) { values[key] as? Boolean ?: default }
    override fun contains(key: String) = synchronized(values) { values.containsKey(key) }

    override fun edit(): KeyValueStore.Editor = object : KeyValueStore.Editor {
        private val changes = ArrayList<Pair<String, Any?>>()
        private val removed = ArrayList<String>()
        override fun putString(key: String, value: String?) = apply { changes += key to value }
        override fun putInt(key: String, value: Int) = apply { changes += key to value }
        override fun putLong(key: String, value: Long) = apply { changes += key to value }
        override fun putBoolean(key: String, value: Boolean) = apply { changes += key to value }
        override fun remove(key: String) = apply { removed += key }
        override fun apply() = synchronized(values) {
            removed.forEach { values.remove(it) }
            changes.forEach { (k, v) -> if (v == null) values.remove(k) else values[k] = v }
        }
    }
}
