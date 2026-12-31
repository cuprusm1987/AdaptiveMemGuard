package id.masabed.adaptivemem

import android.content.Context

class AppPolicyStore(context: Context) {
    private val prefs = context.getSharedPreferences("adaptive_mem_prefs", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_AUTO_ENABLED = "auto_enabled"
        private const val KEY_EMERGENCY_STOP = "emergency_stop_enabled"
        private const val KEY_WHITELIST = "whitelist_packages"

        val DEFAULT_PROTECTED = setOf(
            "id.masabed.adaptivemem",
            "moe.shizuku.privileged.api",
            "com.android.systemui",
            "com.android.phone",
            "com.android.settings",
            "com.google.android.inputmethod.latin",
            "com.whatsapp"
        )
    }

    var isAutoPilotEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_ENABLED, value).apply()

    var isEmergencyForceStopEnabled: Boolean
        get() = prefs.getBoolean(KEY_EMERGENCY_STOP, false)
        set(value) = prefs.edit().putBoolean(KEY_EMERGENCY_STOP, value).apply()

    fun getWhitelist(): Set<String> {
        val saved = prefs.getStringSet(KEY_WHITELIST, null)
        return (saved ?: emptySet()) + DEFAULT_PROTECTED
    }

    fun isProtected(packageName: String): Boolean = packageName in getWhitelist()

    fun toggleWhitelist(packageName: String) {
        if (packageName in DEFAULT_PROTECTED) return
        val current = prefs.getStringSet(KEY_WHITELIST, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (!current.add(packageName)) current.remove(packageName)
        prefs.edit().putStringSet(KEY_WHITELIST, current).apply()
    }
}
