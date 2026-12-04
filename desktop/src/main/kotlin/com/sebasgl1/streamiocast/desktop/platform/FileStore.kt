package com.sebasgl1.streamiocast.desktop.platform

import com.sebasgl1.streamiocast.platform.KeyValueStore
import java.io.File
import java.util.Properties

/** Preferencias guardadas en un archivo .properties de la carpeta de la app. */
class FileStore(private val file: File) : KeyValueStore {
    private val props = Properties()

    init {
        runCatching { if (file.isFile) file.inputStream().use { props.load(it) } }
    }

    override fun getString(key: String, default: String?): String? = synchronized(props) { props.getProperty(key) ?: default }
    override fun getInt(key: String, default: Int): Int = getString(key, null)?.toIntOrNull() ?: default
    override fun getLong(key: String, default: Long): Long = getString(key, null)?.toLongOrNull() ?: default
    override fun getBoolean(key: String, default: Boolean): Boolean = getString(key, null)?.toBooleanStrictOrNull() ?: default
    override fun contains(key: String): Boolean = synchronized(props) { props.containsKey(key) }

    override fun edit(): KeyValueStore.Editor = object : KeyValueStore.Editor {
        private val changes = LinkedHashMap<String, String?>()
        override fun putString(key: String, value: String?) = apply { changes[key] = value }
        override fun putInt(key: String, value: Int) = apply { changes[key] = value.toString() }
        override fun putLong(key: String, value: Long) = apply { changes[key] = value.toString() }
        override fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value.toString() }
        override fun remove(key: String) = apply { changes[key] = null }
        override fun apply() {
            synchronized(props) {
                for ((k, v) in changes) if (v == null) props.remove(k) else props.setProperty(k, v)
                save()
            }
        }
    }

    private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.outputStream().use { props.store(it, "Streamio Cast") }
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }
}
