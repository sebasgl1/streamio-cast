package com.sebasgl1.streamiocast.platform

import android.content.Context
import android.content.SharedPreferences

/** Las preferencias compartidas con la versión de Windows, guardadas como SharedPreferences. */
class SharedPrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
    constructor(context: Context, name: String) : this(context.getSharedPreferences(name, Context.MODE_PRIVATE))

    override fun getString(key: String, default: String?): String? = prefs.getString(key, default)
    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)
    override fun getLong(key: String, default: Long): Long = prefs.getLong(key, default)
    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    override fun contains(key: String): Boolean = prefs.contains(key)

    override fun edit(): KeyValueStore.Editor = object : KeyValueStore.Editor {
        private val editor = prefs.edit()
        override fun putString(key: String, value: String?) = apply { editor.putString(key, value) }
        override fun putInt(key: String, value: Int) = apply { editor.putInt(key, value) }
        override fun putLong(key: String, value: Long) = apply { editor.putLong(key, value) }
        override fun putBoolean(key: String, value: Boolean) = apply { editor.putBoolean(key, value) }
        override fun remove(key: String) = apply { editor.remove(key) }
        override fun apply() = editor.apply()
    }
}
