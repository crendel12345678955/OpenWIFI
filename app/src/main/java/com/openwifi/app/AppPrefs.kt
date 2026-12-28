package com.openwifi.app

import android.content.Context

object AppPrefs {
    private const val PREF_NAME = "openwifi_prefs"

    const val DEFAULT_DNS1 = "9.9.9.9"
    const val DEFAULT_DNS2 = "149.112.112.112"
    const val DEFAULT_ARGS = "-s1 -o1 -Ar -o1 -At -f-1 -r1+s -As -a1"
    const val DEFAULT_PRESET_NAME = "Универсальная"

    fun getDns1(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getString("dns1", DEFAULT_DNS1)?.trim().orEmpty().ifEmpty { DEFAULT_DNS1 }
    }

    fun getDns2(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getString("dns2", DEFAULT_DNS2)?.trim().orEmpty()
    }

    fun getCmdArgs(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getString("cmd_args", DEFAULT_ARGS)?.trim().orEmpty().ifEmpty { DEFAULT_ARGS }
    }

    fun getPresetName(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getString("preset_name", DEFAULT_PRESET_NAME) ?: DEFAULT_PRESET_NAME
    }

    fun isIpv6Enabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean("ipv6_enabled", false)
    }

    fun save(
        context: Context,
        dns1: String,
        dns2: String,
        cmdArgs: String,
        presetName: String,
        ipv6Enabled: Boolean
    ) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString("dns1", dns1.trim().ifEmpty { DEFAULT_DNS1 })
            .putString("dns2", dns2.trim())
            .putString("cmd_args", cmdArgs.trim().ifEmpty { DEFAULT_ARGS })
            .putString("preset_name", presetName)
            .putBoolean("ipv6_enabled", ipv6Enabled)
            .apply()
    }
}
