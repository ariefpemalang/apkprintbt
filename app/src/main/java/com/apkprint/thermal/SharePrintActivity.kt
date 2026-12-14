package com.apkprint.thermal

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.AlignmentSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.apkprint.thermal.databinding.ActivitySharePrintBinding
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Receives shared or picked receipt images/PDFs, automatically scans them with
 * on-device ML Kit AI, offers 5 receipt layout modes, editable Nominal & Biaya Admin,
 * and Share + Print actions.
 */
class SharePrintActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySharePrintBinding
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var bitmapsToPrint: List<Bitmap> = emptyList()
    private var alignedLines: List<Pair<String, String?>> = emptyList()
    private var currentMode: Int = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySharePrintBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val printerName = PrinterPrefs.getPrinterName(this)
        val printerAddress = PrinterPrefs.getPrinterAddress(this)
        binding.tvPrinterStatus.text = if (printerName != null && printerAddress != null) {
            "Printer: $printerName ($printerAddress)"
        } else {
            "Printer belum dipilih! Buka tab Printer untuk memilih."
        }

        val sharedUri = getSharedUri(intent)
        if (sharedUri == null) {
            Toast.makeText(this, "Tidak ada file/gambar yang dibagikan", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        setupModeButtons()
        setupAmountWatchers()
        bindReceiptHeaderFooter()
        setupLineClickEditor()

        binding.btnShareReceipt.setOnClickListener { shareReceiptText() }
        binding.btnPrintNow.setOnClickListener { printNow() }

        loadAndAutoScan(sharedUri, intent.type)
    }

    override fun onDestroy() {
        super.onDestroy()
        uiScope.cancel()
        bitmapsToPrint.forEach { it.recycle() }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun setupLineClickEditor() {
        binding.etAiText.isFocusable = false
        binding.etAiText.isClickable = true
        binding.etAiText.setOnTouchListener { _, event ->
            if (event.action == android.view.MotionEvent.ACTION_UP) {
                val layout = binding.etAiText.layout ?: return@setOnTouchListener false
                val y = (event.y.toInt() - binding.etAiText.totalPaddingTop + binding.etAiText.scrollY).coerceAtLeast(0)
                val lineIndex = layout.getLineForVertical(y)
                val lines = binding.etAiText.text.toString().lines().toMutableList()
                if (lineIndex !in lines.indices) return@setOnTouchListener false

                val currentLine = lines[lineIndex]
                if (currentLine.isBlank() || currentLine.all { it == '-' || it == '=' }) return@setOnTouchListener false

                val hasColon = currentLine.contains(":")
                val parts = currentLine.split(Regex("\\s{2,}|:\\s*"), limit = 2)
                val label = parts.firstOrNull()?.trim().orEmpty().ifEmpty { "BARIS" }
                val rawVal = if (parts.size > 1) parts[1].trim() else currentLine.trim()
                val cleanVal = rawVal.removePrefix(":").trim().let { if (it == "-") "" else it }

                val dialogView = layoutInflater.inflate(R.layout.dialog_edit_line, null)
                val tvTitle = dialogView.findViewById<android.widget.TextView>(R.id.tvEditTitle)
                val etValue = dialogView.findViewById<android.widget.EditText>(R.id.etEditValue)
                val btnDone = dialogView.findViewById<android.widget.Button>(R.id.btnEditDone)

                tvTitle.text = "EDIT: $label"
                etValue.setText(cleanVal)
                etValue.setSelection(etValue.text.length)

                val dialog = AlertDialog.Builder(this)
                    .setView(dialogView)
                    .create()
                dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

                btnDone.setOnClickListener {
                    val newVal = etValue.text.toString().trim().ifEmpty { "-" }
                    lines[lineIndex] = if (parts.size > 1 && label.isNotEmpty()) {
                        if (hasColon) {
                            "${label.padEnd(10)}: $newVal"
                        } else {
                            ReceiptFormatter.formatTwoColumns(label, newVal)
                        }
                    } else {
                        newVal
                    }
                    binding.etAiText.setText(applyTokenSpans(lines.joinToString("\n")))
                    dialog.dismiss()
                }
                dialog.show()
                return@setOnTouchListener true
            }
            false
        }
    }

    private fun bindReceiptHeaderFooter() {
        val logo = PrinterPrefs.loadLogo(this)
        if (logo != null) {
            binding.ivPreviewLogo.setImageBitmap(logo)
        }
        binding.tvPreviewTitle.text = PrinterPrefs.getCompanyName(this)
        val addr = PrinterPrefs.getCompanyAddress(this)
        val phone = PrinterPrefs.getCompanyPhone(this)
        binding.tvPreviewSubtitle.text = buildString {
            if (addr.isNotEmpty()) appendLine(addr)
            if (phone.isNotEmpty()) append("HP: $phone")
        }.trim()
        binding.tvPreviewFooter.text = PrinterPrefs.getFooterText(this)
    }

    private fun updateModeButtonLabels(isTokenPln: Boolean) {
        if (isTokenPln) {
            binding.btnMode1.text = "1. Standar"
            binding.btnMode2.text = "2. Struk PPOB"
            binding.btnMode3.text = "3. Rincian Lengkap"
            binding.btnMode4.text = "4. Token Besar"
            binding.btnMode5.text = "5. Minimalis"
        } else {
            binding.btnMode1.text = "1. Standard"
            binding.btnMode2.text = "2. Minimalis"
            binding.btnMode3.text = "3. Modern"
            binding.btnMode4.text = "4. Bank Style"
            binding.btnMode5.text = "5. Compact"
        }
    }

    private fun setupModeButtons() {
        binding.btnMode1.setOnClickListener { selectMode(1) }
        binding.btnMode2.setOnClickListener { selectMode(2) }
        binding.btnMode3.setOnClickListener { selectMode(3) }
        binding.btnMode4.setOnClickListener { selectMode(4) }
        binding.btnMode5.setOnClickListener { selectMode(5) }
    }

    private fun selectMode(mode: Int) {
        currentMode = mode
        val buttons = listOf(
            binding.btnMode1,
            binding.btnMode2,
            binding.btnMode3,
            binding.btnMode4,
            binding.btnMode5
        )
        buttons.forEachIndexed { index, btn ->
            val isSelected = (index + 1) == mode
            btn.backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (isSelected) Color.parseColor("#4F46E5") else Color.parseColor("#FFFFFF")
            )
            btn.setTextColor(
                if (isSelected) Color.WHITE else Color.parseColor("#1E293B")
            )
        }
        refreshPreview()
    }

    private fun setupAmountWatchers() {
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                refreshPreview()
            }
        }
        binding.etNominal.addTextChangedListener(watcher)
        binding.etAdminFee.addTextChangedListener(watcher)
    }

    private fun refreshPreview() {
        if (alignedLines.isEmpty()) return
        val nominalOverride = binding.etNominal.text.toString().trim().toLongOrNull()
        val adminFee = binding.etAdminFee.text.toString().trim().toLongOrNull() ?: 0L
        val formatted = ReceiptFormatter.formatByMode(
            currentMode,
            alignedLines,
            nominalOverride,
            adminFee,
            this
        )
        binding.etAiText.setText(applyTokenSpans(formatted))
    }

    private fun applyTokenSpans(text: String): SpannableStringBuilder {
        val ssb = SpannableStringBuilder(text)
        val tokenLineRegex = Regex("""^\s*\d{4}(\s+\d{4}){1,2}\s*$""", RegexOption.MULTILINE)
        for (match in tokenLineRegex.findAll(text)) {
            val start = match.range.first
            val end = match.range.last + 1
            ssb.setSpan(RelativeSizeSpan(1.65f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ssb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ssb.setSpan(AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return ssb
    }

    private fun getSharedUri(intent: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
    }

    private fun loadAndAutoScan(uri: Uri, mimeType: String?) {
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
            runAiScan(loaded.first())
        }
    }

    private fun runAiScan(bitmap: Bitmap) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                alignedLines = ReceiptFormatter.extractAlignedLines(visionText)
                if (alignedLines.isEmpty()) {
                    binding.etAiText.setText("Teks tidak terdeteksi. Silakan ketik manual atau tekan PRINT untuk cetak gambar.")
                } else {
                    val rawJoined = alignedLines.joinToString("\n") { (k, v) -> if (v != null) "$k $v" else k }
                    val isToken = rawJoined.uppercase().let {
                        it.contains("TOKEN") || it.contains("STROOM") || it.contains("PLN") ||
                            Regex("""\b\d{4}[\s-]?\d{4}[\s-]?\d{4}[\s-]?\d{4}[\s-]?\d{4}\b""").containsMatchIn(rawJoined)
                    }
                    updateModeButtonLabels(isToken)
                    val detectedNominal = ReceiptFormatter.extractMainAmount(rawJoined)
                    if (detectedNominal != null && binding.etNominal.text.isNullOrBlank()) {
                        binding.etNominal.setText(detectedNominal.toString())
                    }
                    refreshPreview()
                }
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, "Scan AI gagal: ${e.message}", Toast.LENGTH_LONG).show()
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

    private fun shareReceiptText() {
        val view = binding.receiptPaperLayout
        if (view.width == 0 || view.height == 0) return

        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        view.draw(canvas)

        val file = java.io.File(cacheDir, "struk_share.png")
        file.outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bitmap.recycle()

        val uri = androidx.core.content.FileProvider.getUriForFile(
            this,
            "$packageName.fileprovider",
            file
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, "Bagikan Struk"))
    }

    private fun printNow() {
        val address = PrinterPrefs.getPrinterAddress(this)
        if (address.isNullOrBlank()) {
            Toast.makeText(this, R.string.error_no_printer_selected, Toast.LENGTH_LONG).show()
            return
        }

        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bluetoothManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            Toast.makeText(this, R.string.error_bluetooth_off, Toast.LENGTH_LONG).show()
            return
        }

        val textToPrint = binding.etAiText.text.toString().trim()
        binding.btnPrintNow.isEnabled = false
        uiScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (textToPrint.isNotEmpty() && alignedLines.isNotEmpty()) {
                        EscPosPrinter.printTextReceipt(adapter, address, textToPrint, this@SharePrintActivity)
                    } else if (bitmapsToPrint.isNotEmpty()) {
                        EscPosPrinter.printBitmaps(adapter, address, bitmapsToPrint, this@SharePrintActivity)
                    }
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
