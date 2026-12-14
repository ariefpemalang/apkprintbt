package com.apkprint.thermal

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.apkprint.thermal.databinding.ActivitySharePrintBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Receives shared images or PDFs (e.g. from SeaBank, GoPay, ShopeePay, DANA)
 * and prints them directly to the configured 58mm Bluetooth thermal printer.
 */
class SharePrintActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySharePrintBinding
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var bitmapsToPrint: List<Bitmap> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySharePrintBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val printerName = PrinterPrefs.getPrinterName(this)
        val printerAddress = PrinterPrefs.getPrinterAddress(this)
        binding.tvPrinterStatus.text = if (printerName != null && printerAddress != null) {
            "Printer: $printerName ($printerAddress)"
        } else {
            "Printer belum dipilih! Buka APK Print untuk memilih printer."
        }

        val sharedUri = getSharedUri(intent)
        if (sharedUri == null) {
            Toast.makeText(this, "Tidak ada file/gambar yang dibagikan", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        loadPreview(sharedUri, intent.type)

        binding.btnPrintNow.setOnClickListener {
            printNow()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        uiScope.cancel()
        bitmapsToPrint.forEach { it.recycle() }
    }

    private fun getSharedUri(intent: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
    }

    private fun loadPreview(uri: Uri, mimeType: String?) {
        uiScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                try {
                    if (mimeType == "application/pdf") {
                        renderPdfFromUri(uri)
                    } else {
                        contentResolver.openInputStream(uri)?.use { stream ->
                            val bmp = BitmapFactory.decodeStream(stream)
                            if (bmp != null) listOf(bmp) else emptyList()
                        } ?: emptyList()
                    }
                } catch (_: Exception) {
                    emptyList()
                }
            }

            if (loaded.isEmpty()) {
                Toast.makeText(this@SharePrintActivity, "Gagal membaca struk", Toast.LENGTH_LONG).show()
                finish()
                return@launch
            }

            bitmapsToPrint = loaded
            binding.ivPreview.setImageBitmap(loaded.first())
        }
    }

    private fun renderPdfFromUri(uri: Uri): List<Bitmap> {
        val result = mutableListOf<Bitmap>()
        contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                for (i in 0 until renderer.pageCount) {
                    renderer.openPage(i).use { page ->
                        val targetWidth = EscPosPrinter.WIDTH_58MM_PX
                        val targetHeight = (page.height.toFloat() * targetWidth / page.width)
                            .toInt()
                            .coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        result.add(bmp)
                    }
                }
            }
        }
        return result
    }

    private fun printNow() {
        val address = PrinterPrefs.getPrinterAddress(this)
        if (address.isNullOrBlank()) {
            Toast.makeText(this, R.string.error_no_printer_selected, Toast.LENGTH_LONG).show()
            return
        }
        if (bitmapsToPrint.isEmpty()) return

        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bluetoothManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            Toast.makeText(this, R.string.error_bluetooth_off, Toast.LENGTH_LONG).show()
            return
        }

        binding.btnPrintNow.isEnabled = false
        uiScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    EscPosPrinter.printBitmaps(adapter, address, bitmapsToPrint, this@SharePrintActivity)
                }
                Toast.makeText(this@SharePrintActivity, "Struk berhasil dicetak!", Toast.LENGTH_SHORT).show()
                finish()
            } catch (e: Exception) {
                Toast.makeText(
                    this@SharePrintActivity,
                    "Gagal cetak: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
                binding.btnPrintNow.isEnabled = true
            }
        }
    }
}
