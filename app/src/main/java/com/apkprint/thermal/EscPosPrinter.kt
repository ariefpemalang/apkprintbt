package com.apkprint.thermal

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import java.io.OutputStream
import java.util.UUID

/**
 * Handles Bluetooth SPP connection and ESC/POS raster bitmap printing for 58mm thermal printers.
 */
object EscPosPrinter {

    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    const val WIDTH_58MM_PX = 384
    private const val MAX_CHUNK_HEIGHT = 256

    @SuppressLint("MissingPermission")
    fun printBitmaps(
        adapter: BluetoothAdapter,
        macAddress: String,
        bitmaps: List<Bitmap>,
        context: Context? = null
    ) {
        val device = adapter.getRemoteDevice(macAddress)
        var socket: BluetoothSocket? = null
        try {
            socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
            if (adapter.isDiscovering) {
                adapter.cancelDiscovery()
            }
            socket.connect()
            val out = socket.outputStream
            // ESC @ (Initialize printer)
            out.write(byteArrayOf(0x1B, 0x40))

            if (context != null) {
                printHeader(out, context)
            }

            for (bitmap in bitmaps) {
                printBitmapRaster(out, bitmap)
            }

            if (context != null) {
                printFooter(out, context)
            }

            // Feed 4 lines and cut/advance
            out.write(byteArrayOf(0x1B, 0x64, 0x04))
            out.flush()
            Thread.sleep(300)
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun printTextReceipt(
        adapter: BluetoothAdapter,
        macAddress: String,
        bodyText: String,
        context: Context? = null
    ) {
        val device = adapter.getRemoteDevice(macAddress)
        var socket: BluetoothSocket? = null
        try {
            socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
            if (adapter.isDiscovering) {
                adapter.cancelDiscovery()
            }
            socket.connect()
            val out = socket.outputStream
            out.write(byteArrayOf(0x1B, 0x40)) // Init

            if (context != null) {
                printHeader(out, context)
            }

            out.write(byteArrayOf(0x1B, 0x61, 0x00)) // Left align
            val tokenLineRegex = Regex("""^\s*\d{4}(\s+\d{4}){1,2}\s*$""")
            for (line in bodyText.lines()) {
                if (tokenLineRegex.matches(line)) {
                    out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Center
                    out.write(byteArrayOf(0x1B, 0x21, 0x38)) // Bold + Double height + Double width
                    out.write(byteArrayOf(0x1D, 0x21, 0x11)) // 2x width & height
                    out.write("${line.trim()}\n".toByteArray(Charsets.UTF_8))
                    out.write(byteArrayOf(0x1D, 0x21, 0x00)) // Reset size
                    out.write(byteArrayOf(0x1B, 0x21, 0x00)) // Reset style
                    out.write(byteArrayOf(0x1B, 0x61, 0x00)) // Left align
                } else {
                    out.write("$line\n".toByteArray(Charsets.UTF_8))
                }
            }

            if (context != null) {
                printFooter(out, context)
            }

            out.write(byteArrayOf(0x1B, 0x64, 0x04)) // Feed 4 lines
            out.flush()
            Thread.sleep(300)
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun printHeader(out: OutputStream, context: Context) {
        val logo = PrinterPrefs.loadLogo(context)
        val companyName = PrinterPrefs.getCompanyName(context)
        val companyAddress = PrinterPrefs.getCompanyAddress(context)
        val companyPhone = PrinterPrefs.getCompanyPhone(context)

        if (logo != null) {
            val maxLogoW = 144
            val scaledLogo = if (logo.width > maxLogoW) {
                val h = (logo.height.toFloat() * maxLogoW / logo.width).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(logo, maxLogoW, h, true)
            } else {
                logo
            }
            val centeredBitmap = Bitmap.createBitmap(WIDTH_58MM_PX, scaledLogo.height, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(centeredBitmap)
            canvas.drawColor(Color.WHITE)
            val left = (WIDTH_58MM_PX - scaledLogo.width) / 2f
            canvas.drawBitmap(scaledLogo, left, 0f, null)

            printBitmapRaster(out, centeredBitmap)
            out.write(byteArrayOf(0x0A)) // Newline after raster image
            out.flush()
            Thread.sleep(200)
            centeredBitmap.recycle()
            if (scaledLogo !== logo) scaledLogo.recycle()
            logo.recycle()
        }

        if (companyName.isNotEmpty()) {
            out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Center
            out.write(byteArrayOf(0x1B, 0x21, 0x38)) // Bold + Double height + Double width
            out.write(byteArrayOf(0x1D, 0x21, 0x11)) // 2x width + 2x height
            out.write("$companyName\n".toByteArray(Charsets.UTF_8))
            out.write(byteArrayOf(0x1D, 0x21, 0x00)) // Normal size
            out.write(byteArrayOf(0x1B, 0x21, 0x00)) // Normal style
            out.flush()
        }

        if (companyAddress.isNotEmpty()) {
            out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Center
            out.write("$companyAddress\n".toByteArray(Charsets.UTF_8))
        }

        if (companyPhone.isNotEmpty()) {
            out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Center
            out.write("HP: $companyPhone\n".toByteArray(Charsets.UTF_8))
        }

        if (logo != null || companyName.isNotEmpty() || companyAddress.isNotEmpty() || companyPhone.isNotEmpty()) {
            out.write("--------------------------------\n".toByteArray(Charsets.UTF_8))
        }
    }

    private fun printFooter(out: OutputStream, context: Context) {
        val footer = PrinterPrefs.getFooterText(context)
        if (footer.isNotEmpty()) {
            out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Center
            out.write("\n$footer\n".toByteArray(Charsets.UTF_8))
        }
    }

    @SuppressLint("MissingPermission")
    fun printTestPage(adapter: BluetoothAdapter, macAddress: String, printerName: String) {
        val device = adapter.getRemoteDevice(macAddress)
        var socket: BluetoothSocket? = null
        try {
            socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
            if (adapter.isDiscovering) {
                adapter.cancelDiscovery()
            }
            socket.connect()
            val out = socket.outputStream
            out.write(byteArrayOf(0x1B, 0x40)) // Init
            out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Center align
            out.write("=== APK PRINT ===\n".toByteArray(Charsets.UTF_8))
            out.write("Printer: $printerName\n".toByteArray(Charsets.UTF_8))
            out.write("Lebar: 58mm (ESC/POS)\n".toByteArray(Charsets.UTF_8))
            out.write("Status: Siap Cetak Struk\n".toByteArray(Charsets.UTF_8))
            out.write("SeaBank / GoPay / ShopeePay\n".toByteArray(Charsets.UTF_8))
            out.write("=================\n".toByteArray(Charsets.UTF_8))
            out.write(byteArrayOf(0x1B, 0x64, 0x04)) // Feed 4 lines
            out.flush()
            Thread.sleep(300)
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Converts a Bitmap to 1-bit monochrome using Floyd-Steinberg dithering and sends it
     * in vertical chunks using ESC/POS GS v 0.
     */
    private fun printBitmapRaster(out: OutputStream, source: Bitmap) {
        val scaled = if (source.width != WIDTH_58MM_PX) {
            val targetHeight = (source.height.toFloat() * WIDTH_58MM_PX / source.width).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(source, WIDTH_58MM_PX, targetHeight, true)
        } else {
            source
        }

        val width = scaled.width
        val height = scaled.height
        val mono = floydSteinbergDither(scaled)
        val widthBytes = (width + 7) / 8

        var yOffset = 0
        while (yOffset < height) {
            val chunkHeight = minOf(MAX_CHUNK_HEIGHT, height - yOffset)
            val xL = (widthBytes and 0xFF).toByte()
            val xH = ((widthBytes shr 8) and 0xFF).toByte()
            val yL = (chunkHeight and 0xFF).toByte()
            val yH = ((chunkHeight shr 8) and 0xFF).toByte()

            // GS v 0 m xL xH yL yH
            out.write(byteArrayOf(0x1D, 0x76, 0x30, 0x00, xL, xH, yL, yH))

            val rowBuffer = ByteArray(widthBytes)
            for (y in 0 until chunkHeight) {
                val rowIdx = (yOffset + y) * width
                rowBuffer.fill(0)
                for (x in 0 until width) {
                    if (mono[rowIdx + x]) {
                        rowBuffer[x / 8] = (rowBuffer[x / 8].toInt() or (0x80 shr (x % 8))).toByte()
                    }
                }
                out.write(rowBuffer)
            }
            out.flush()
            yOffset += chunkHeight
        }

        if (scaled !== source) {
            scaled.recycle()
        }
    }

    private fun floydSteinbergDither(bitmap: Bitmap): BooleanArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val gray = FloatArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = Color.alpha(c)
            if (a < 128) {
                gray[i] = 255f
            } else {
                gray[i] = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
            }
        }

        val result = BooleanArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                val oldVal = gray[idx]
                val isBlack = oldVal < 128f
                result[idx] = isBlack
                val newVal = if (isBlack) 0f else 255f
                val err = oldVal - newVal

                if (x + 1 < w) gray[idx + 1] += err * 7f / 16f
                if (y + 1 < h) {
                    if (x - 1 >= 0) gray[idx + w - 1] += err * 3f / 16f
                    gray[idx + w] += err * 5f / 16f
                    if (x + 1 < w) gray[idx + w + 1] += err * 1f / 16f
                }
            }
        }
        return result
    }
}
