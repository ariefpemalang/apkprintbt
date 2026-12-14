package com.apkprint.thermal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * Persists the user's selected Bluetooth thermal printer and receipt header/footer settings.
 */
object PrinterPrefs {
    private const val PREFS_NAME = "apk_print_prefs"
    private const val KEY_ADDRESS = "printer_address"
    private const val KEY_NAME = "printer_name"
    private const val KEY_COMPANY_NAME = "company_name"
    private const val KEY_COMPANY_ADDRESS = "company_address"
    private const val KEY_FOOTER_TEXT = "footer_text"
    private const val LOGO_FILENAME = "receipt_logo.png"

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

    fun saveReceiptSettings(
        context: Context,
        companyName: String,
        companyAddress: String,
        footerText: String
    ) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_COMPANY_NAME, companyName.trim())
            .putString(KEY_COMPANY_ADDRESS, companyAddress.trim())
            .putString(KEY_FOOTER_TEXT, footerText.trim())
            .apply()
    }

    fun getCompanyName(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_COMPANY_NAME, "") ?: ""

    fun getCompanyAddress(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_COMPANY_ADDRESS, "") ?: ""

    fun getFooterText(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_FOOTER_TEXT, "") ?: ""

    fun saveLogo(context: Context, bitmap: Bitmap) {
        val file = File(context.filesDir, LOGO_FILENAME)
        file.outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    fun loadLogo(context: Context): Bitmap? {
        val file = File(context.filesDir, LOGO_FILENAME)
        return if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
    }

    fun clearLogo(context: Context) {
        val file = File(context.filesDir, LOGO_FILENAME)
        if (file.exists()) file.delete()
    }
}
