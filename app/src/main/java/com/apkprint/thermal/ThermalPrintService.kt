package com.apkprint.thermal

import android.bluetooth.BluetoothManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.print.PrintAttributes
import android.print.PrintJobInfo
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android PrintService that appears in the system Print dialog (Cetak / Print)
 * for SeaBank, GoPay, ShopeePay, Chrome, and any other Android app.
 */
class ThermalPrintService : PrintService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession {
        return ThermalPrinterDiscoverySession(this)
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        printJob.cancel()
    }

    override fun onPrintJobQueued(printJob: PrintJob) {
        val address = PrinterPrefs.getPrinterAddress(this)
        if (address.isNullOrBlank()) {
            printJob.fail(getString(R.string.error_no_printer_selected))
            return
        }

        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bluetoothManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            printJob.fail(getString(R.string.error_bluetooth_off))
            return
        }

        val dataFd = printJob.document.data
        if (dataFd == null) {
            printJob.fail(getString(R.string.error_empty_document))
            return
        }

        printJob.start()

        serviceScope.launch {
            try {
                val bitmaps = renderPdfToBitmaps(dataFd)
                if (bitmaps.isEmpty()) {
                    printJob.fail(getString(R.string.error_empty_document))
                    return@launch
                }
                try {
                    EscPosPrinter.printBitmaps(adapter, address, bitmaps, this@ThermalPrintService)
                    printJob.complete()
                } finally {
                    bitmaps.forEach { it.recycle() }
                }
            } catch (e: SecurityException) {
                printJob.fail(getString(R.string.error_bluetooth_permission))
            } catch (e: Exception) {
                printJob.fail(e.message ?: getString(R.string.error_print_failed))
            }
        }
    }

    private fun renderPdfToBitmaps(fd: ParcelFileDescriptor): List<Bitmap> {
        val bitmaps = mutableListOf<Bitmap>()
        fd.use { parcelFd ->
            PdfRenderer(parcelFd).use { renderer ->
                for (i in 0 until renderer.pageCount) {
                    renderer.openPage(i).use { page ->
                        val targetWidth = EscPosPrinter.WIDTH_58MM_PX
                        val targetHeight = (page.height.toFloat() * targetWidth / page.width)
                            .toInt()
                            .coerceAtLeast(1)

                        val bitmap = Bitmap.createBitmap(
                            targetWidth,
                            targetHeight,
                            Bitmap.Config.ARGB_8888
                        )
                        val canvas = Canvas(bitmap)
                        canvas.drawColor(Color.WHITE)
                        page.render(
                            bitmap,
                            null,
                            null,
                            PdfRenderer.Page.RENDER_MODE_FOR_PRINT
                        )
                        bitmaps.add(bitmap)
                    }
                }
            }
        }
        return bitmaps
    }

    private class ThermalPrinterDiscoverySession(
        private val service: ThermalPrintService
    ) : PrinterDiscoverySession() {

        override fun onStartPrinterDiscovery(priorityList: MutableList<PrinterId>) {
            val savedName = PrinterPrefs.getPrinterName(service) ?: "Printer Thermal 58mm"
            val savedAddress = PrinterPrefs.getPrinterAddress(service) ?: "default_58mm"
            val printerId = service.generatePrinterId(savedAddress)

            val mediaSize58mm = PrintAttributes.MediaSize(
                "THERMAL_58MM",
                "Thermal 58mm",
                2283, // 58mm in mils (1/1000 inch)
                8267  // 210mm in mils
            )

            val capabilities = PrinterCapabilitiesInfo.Builder(printerId)
                .addMediaSize(mediaSize58mm, true)
                .addResolution(
                    PrintAttributes.Resolution("203dpi", "203 DPI", 203, 203),
                    true
                )
                .setColorModes(
                    PrintAttributes.COLOR_MODE_MONOCHROME,
                    PrintAttributes.COLOR_MODE_MONOCHROME
                )
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .build()

            val status = if (PrinterPrefs.getPrinterAddress(service) != null) {
                PrinterInfo.STATUS_IDLE
            } else {
                PrinterInfo.STATUS_UNAVAILABLE
            }

            val printerInfo = PrinterInfo.Builder(printerId, savedName, status)
                .setDescription("58mm Bluetooth ESC/POS")
                .setCapabilities(capabilities)
                .build()

            addPrinters(listOf(printerInfo))
        }

        override fun onStopPrinterDiscovery() {}
        override fun onValidatePrinters(printerIds: MutableList<PrinterId>) {}
        override fun onStartPrinterStateTracking(printerId: PrinterId) {}
        override fun onStopPrinterStateTracking(printerId: PrinterId) {}
        override fun onDestroy() {}
    }
}
