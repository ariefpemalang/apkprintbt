package com.apkprint.thermal

import android.content.Context

/**
 * Persists the user's selected Bluetooth thermal printer MAC address and name.
 */
object PrinterPrefs {
    private const val PREFS_NAME = "apk_print_prefs"
    private const val KEY_ADDRESS = "printer_address"
    private const val KEY_NAME = "printer_name"

    fun savePrinter(context: Context, name: String, address: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NAME, name)
            .putString(KEY_ADDRESS, address)
            .apply()
    }

    fun getPrinterAddress(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ADDRESS, null)

    fun getPrinterName(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_NAME, null)
}
