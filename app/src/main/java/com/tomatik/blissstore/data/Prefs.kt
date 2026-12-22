package com.tomatik.blissstore.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

object Prefs {
    private lateinit var p: SharedPreferences
    private val wifi = mutableStateOf(false)
    private val auto = mutableStateOf(true)
    private val notif = mutableStateOf(true)

    fun init(context: Context) {
        p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        wifi.value = p.getBoolean("wifi", false)
        auto.value = p.getBoolean("auto", true)
        notif.value = p.getBoolean("notify", true)
    }

    var wifiOnly: Boolean
        get() = wifi.value
        set(v) { wifi.value = v; p.edit().putBoolean("wifi", v).apply() }
    var autoInstall: Boolean
        get() = auto.value
        set(v) { auto.value = v; p.edit().putBoolean("auto", v).apply() }
    var notifications: Boolean
        get() = notif.value
        set(v) { notif.value = v; p.edit().putBoolean("notify", v).apply() }
    var onboarded: Boolean
        get() = p.getBoolean("onboarded", false)
        set(v) { p.edit().putBoolean("onboarded", v).apply() }

    /** категории скачанных приложений, нужны для раздела «для вас» */
    var likedCategories: Set<String>
        get() = p.getStringSet("cats", emptySet())!!.toSet()
        set(v) { p.edit().putStringSet("cats", v).apply() }
}
