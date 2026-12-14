package com.apkprint.thermal

import android.content.Context
import com.google.mlkit.vision.text.Text
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

/**
 * Formats ML Kit Vision Text into neat 32-column 58mm thermal receipt rows
 * with 5 selectable display modes and editable nominal + admin fee.
 */
object ReceiptFormatter {

    private const val LINE_WIDTH = 32

    fun extractAlignedLines(visionText: Text): List<Pair<String, String?>> {
        val allLines = visionText.textBlocks.flatMap { it.lines }
            .filter { it.boundingBox != null && it.text.isNotBlank() }

        if (allLines.isEmpty()) return emptyList()

        val sorted = allLines.sortedBy { it.boundingBox!!.centerY() }
        val rows = mutableListOf<MutableList<Text.Line>>()

        for (line in sorted) {
            val box = line.boundingBox!!
            val tolerance = (box.height() * 0.55f).coerceAtLeast(12f)
            val matchingRow = rows.lastOrNull { row ->
                val refY = row.first().boundingBox!!.centerY()
                abs(box.centerY() - refY) <= tolerance
            }
            if (matchingRow != null) {
                matchingRow.add(line)
            } else {
                rows.add(mutableListOf(line))
            }
        }

        return rows.map { row ->
            row.sortBy { it.boundingBox!!.left }
            if (row.size == 1) {
                cleanAscii(row[0].text) to null
            } else {
                val left = cleanAscii(row.first().text)
                val right = cleanAscii(row.drop(1).joinToString(" ") { it.text })
                left to right
            }
        }
    }

    fun formatByMode(
        mode: Int,
        alignedLines: List<Pair<String, String?>>,
        nominalOverride: Long?,
        adminFee: Long,
        context: Context
    ): String {
        val rawJoined = alignedLines.joinToString("\n") { (k, v) -> if (v != null) "$k $v" else k }
        if (isTokenPln(rawJoined)) {
            return formatTokenPlnByMode(mode, alignedLines, rawJoined, nominalOverride, adminFee, context)
        }

        val sb = StringBuilder()
        val company = PrinterPrefs.getCompanyName(context)
        val address = PrinterPrefs.getCompanyAddress(context)
        val phone = PrinterPrefs.getCompanyPhone(context)
        val footer = PrinterPrefs.getFooterText(context)

        fun findField(vararg keys: String): String {
            for ((k, v) in alignedLines) {
                if (keys.any { k.contains(it, ignoreCase = true) }) {
                    if (!v.isNullOrBlank()) return v
                    val afterColon = k.substringAfter(":", "").trim()
                    if (afterColon.isNotEmpty() && !keys.any { afterColon.equals(it, ignoreCase = true) }) {
                        return afterColon
                    }
                }
            }
            val rawLines = rawJoined.lines().map { it.trim() }.filter { it.isNotEmpty() }
            for (i in rawLines.indices) {
                val line = rawLines[i]
                for (key in keys) {
                    val regex = Regex("""^.*?\b${Regex.escape(key)}\b\s*[:\-]?\s*(.+)$""", RegexOption.IGNORE_CASE)
                    val m = regex.find(line)
                    if (m != null) {
                        val valPart = m.groupValues[1].trim()
                        if (valPart.isNotEmpty()) return valPart
                    }
                    if (line.equals(key, ignoreCase = true) && i + 1 < rawLines.size) {
                        return rawLines[i + 1]
                    }
                }
            }
            return "-"
        }

        val layanan = findField("JENIS LAYANAN", "LAYANAN", "JENIS TRANSAKSI", "PEMBAYARAN KE", "PRODUK", "TUJUAN", "MERCHANT")
        val noPel = findField("NOMER PELANGGAN", "NOMOR PELANGGAN", "NO PELANGGAN", "ID PEL", "IDPEL", "NO REK", "ID DANA", "NO HP")
        val nama = findField("NAMA PELANGGAN", "NAMA", "PENERIMA", "ATAS NAMA")
        val periode = findField("PERIODE", "BULAN", "BLN/THN")
        val ref = findField("NO REFF", "NO REF", "REF", "SN", "REFERENSI", "ID TRANSAKSI", "RRN")
        val nominal = nominalOverride ?: extractMainAmount(rawJoined) ?: 0L
        val total = nominal + adminFee

        // Header preview
        if (company.isNotEmpty()) sb.appendLine(centerText(company.uppercase()))
        if (address.isNotEmpty()) sb.appendLine(centerText(address))
        if (phone.isNotEmpty()) sb.appendLine(centerText("HP: $phone"))

        when (mode) {
            1 -> { // 1. Standar
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine(centerText("STRUK PEMBAYARAN TAGIHAN"))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine("JENIS LAYANAN  : $layanan")
                sb.appendLine("NOMOR PELANGGAN: $noPel")
                sb.appendLine("NAMA PELANGGAN : $nama")
                sb.appendLine("PERIODE        : $periode")
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("TAGIHAN", formatRupiah(nominal)))
                sb.appendLine(formatTwoColumns("ADMIN", formatRupiah(adminFee)))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("TOTAL", formatRupiah(total)))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine("REF: $ref")
            }
            2 -> { // 2. Detail PPOB
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(centerText("STRUK LUNAS"))
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine("JENIS LAYANAN  : $layanan")
                sb.appendLine("NOMOR PELANGGAN: $noPel")
                sb.appendLine("NAMA PELANGGAN : $nama")
                sb.appendLine("PERIODE        : $periode")
                sb.appendLine("NOMINAL        : $nominal")
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("TAGIHAN", formatRupiah(nominal)))
                sb.appendLine(formatTwoColumns("ADMIN", formatRupiah(adminFee)))
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("TOTAL", formatRupiah(total)))
                sb.appendLine("SN: $ref")
            }
            3 -> { // 3. Rincian Lengkap
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine(centerText("STRUK PEMBAYARAN TAGIHAN"))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine("NO REF         : $ref")
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine("LAYANAN        : $layanan")
                sb.appendLine("NO PELANGGAN   : $noPel")
                sb.appendLine("NAMA           : $nama")
                sb.appendLine("NOMINAL        : $nominal")
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine("RINCIAN BIAYA")
                sb.appendLine(formatTwoColumns("TAGIHAN", formatRupiah(nominal)))
                sb.appendLine(formatTwoColumns("ADMIN", formatRupiah(adminFee)))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("TOTAL BAYAR", formatRupiah(total)))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine(centerText("SIMPAN STRUK INI SEBAGAI BUKTI"))
                sb.appendLine(centerText("PEMBAYARAN"))
            }
            4 -> { // 4. Ringkas
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(centerText("TAGIHAN"))
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine("NO PELANGGAN: $noPel")
                sb.appendLine("NAMA        : $nama")
                sb.appendLine("LAYANAN     : $layanan")
                sb.appendLine("NOMINAL     : $nominal")
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("ADMIN", formatRupiah(adminFee)))
                sb.appendLine(formatTwoColumns("TOTAL", formatRupiah(total)))
                sb.appendLine("REF: $ref")
            }
            else -> { // 5. Minimalis
                sb.appendLine(centerText("TAGIHAN"))
                sb.appendLine(centerText(layanan))
                sb.appendLine(centerText(nama))
                sb.appendLine(centerText(noPel))
                sb.appendLine(centerText(formatRupiah(total)))
                sb.appendLine(centerText("REF $ref"))
            }
        }

        sb.appendLine()
        sb.appendLine(centerText("** TRANSAKSI BERHASIL **"))
        if (footer.isNotEmpty()) sb.appendLine(centerText(footer))

        return sb.toString().trim()
    }

    private fun isTokenPln(text: String): Boolean {
        val upper = text.uppercase()
        return upper.contains("TOKEN") || upper.contains("STROOM") || upper.contains("PLN") ||
            Regex("""\b\d{4}[\s-]?\d{4}[\s-]?\d{4}[\s-]?\d{4}[\s-]?\d{4}\b""").containsMatchIn(text)
    }

    private fun extractTokenNumber(text: String): String {
        val match = Regex("""\b(\d{4})[\s-]?(\d{4})[\s-]?(\d{4})[\s-]?(\d{4})[\s-]?(\d{4})\b""").find(text)
        return if (match != null) {
            "${match.groupValues[1]} ${match.groupValues[2]} ${match.groupValues[3]}\n${match.groupValues[4]} ${match.groupValues[5]}"
        } else {
            "0000 0000 0000\n0000 0000"
        }
    }

    private fun formatTokenPlnByMode(
        mode: Int,
        alignedLines: List<Pair<String, String?>>,
        rawJoined: String,
        nominalOverride: Long?,
        adminFee: Long,
        context: Context
    ): String {
        val sb = StringBuilder()
        val company = PrinterPrefs.getCompanyName(context)
        val footer = PrinterPrefs.getFooterText(context)
        val token = extractTokenNumber(rawJoined)
        val nominal = nominalOverride ?: extractMainAmount(rawJoined) ?: 0L
        val total = nominal + adminFee

        fun findField(vararg keys: String): String {
            for ((k, v) in alignedLines) {
                if (keys.any { k.contains(it, ignoreCase = true) }) {
                    if (!v.isNullOrBlank()) return v
                    val afterColon = k.substringAfter(":", "").trim()
                    if (afterColon.isNotEmpty() && !keys.any { afterColon.equals(it, ignoreCase = true) }) {
                        return afterColon
                    }
                }
            }
            val rawLines = rawJoined.lines().map { it.trim() }.filter { it.isNotEmpty() }
            for (i in rawLines.indices) {
                val line = rawLines[i]
                for (key in keys) {
                    val regex = Regex("""^.*?\b${Regex.escape(key)}\b\s*[:\-]?\s*(.+)$""", RegexOption.IGNORE_CASE)
                    val m = regex.find(line)
                    if (m != null) {
                        val valPart = m.groupValues[1].trim()
                        if (valPart.isNotEmpty()) return valPart
                    }
                    if (line.equals(key, ignoreCase = true) && i + 1 < rawLines.size) {
                        return rawLines[i + 1]
                    }
                }
            }
            return "-"
        }

        val idPel = findField("IDPEL", "ID PEL", "ID PELANGGAN", "NO PELANGGAN")
        val noMeter = findField("NO METER", "NO. METER", "NOMOR METER", "METER")
        val nama = findField("NAMA PELANGGAN", "NAMA", "ATAS NAMA")
        val tarif = findField("TARIF / DAYA", "TARIF/DAYA", "TRF/DY", "TARIF", "DAYA")
        val kwh = findField("JML KWH", "JML. KWH", "JUMLAH KWH", "KWH")
        val ref = findField("NO REFF", "NO REF", "NO. REF", "REF", "SN", "REFERENSI", "ID TRANSAKSI")

        if (company.isNotEmpty()) sb.appendLine(centerText(company.uppercase()))

        when (mode) {
            1 -> { // 1. Standar
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine(centerText("STRUK PEMBELIAN TOKEN LISTRIK"))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine("ID PEL    : $idPel")
                sb.appendLine("NO METER  : $noMeter")
                sb.appendLine("NAMA      : $nama")
                sb.appendLine("TARIF/DAYA: $tarif")
                sb.appendLine("JML KWH   : $kwh")
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(centerText("STROOM / TOKEN"))
                token.lines().forEach { sb.appendLine(centerText(it)) }
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("NOMINAL", formatRupiah(nominal)))
                sb.appendLine(formatTwoColumns("ADMIN", formatRupiah(adminFee)))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("TOTAL", formatRupiah(total)))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine("REF: $ref")
            }
            2 -> { // 2. Struk PPOB
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(centerText("PEMBELIAN TOKEN PLN"))
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine("METER  : $noMeter")
                sb.appendLine("NAMA   : $nama")
                sb.appendLine("TRF/DY : $tarif")
                sb.appendLine("KWH    : $kwh")
                sb.appendLine("-".repeat(LINE_WIDTH))
                token.lines().forEach { sb.appendLine(centerText(it)) }
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("NOMINAL", formatRupiah(nominal)))
                sb.appendLine(formatTwoColumns("ADMIN", formatRupiah(adminFee)))
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("TOTAL", formatRupiah(total)))
                sb.appendLine("SN: $ref")
            }
            3 -> { // 3. Rincian Lengkap
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine(centerText("STRUK PEMBELIAN LISTRIK PRABAYAR"))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine("NO METER  : $noMeter")
                sb.appendLine("IDPEL     : $idPel")
                sb.appendLine("NAMA      : $nama")
                sb.appendLine("TARIF/DAYA: $tarif")
                sb.appendLine("NO REF    : $ref")
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine("RINCIAN PEMBELIAN")
                sb.appendLine(formatTwoColumns("NOMINAL", formatRupiah(nominal)))
                sb.appendLine(formatTwoColumns("JML KWH", kwh))
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(centerText("STROOM / TOKEN"))
                token.lines().forEach { sb.appendLine(centerText(it)) }
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("ADMIN", formatRupiah(adminFee)))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("TOTAL BAYAR", formatRupiah(total)))
                sb.appendLine("=".repeat(LINE_WIDTH))
            }
            4 -> { // 4. Token Besar
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(centerText("TOKEN LISTRIK PRABAYAR"))
                sb.appendLine("-".repeat(LINE_WIDTH))
                token.lines().forEach { sb.appendLine(centerText(it)) }
                sb.appendLine(centerText("MASUKKAN 20 ANGKA DI METERAN"))
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine("NO METER : $noMeter")
                sb.appendLine("NAMA     : $nama")
                sb.appendLine("KWH      : $kwh")
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("TOTAL", formatRupiah(total)))
                sb.appendLine("REF: $ref")
            }
            else -> { // 5. Minimalis
                sb.appendLine(centerText("TOKEN PLN"))
                sb.appendLine(centerText(noMeter))
                sb.appendLine(centerText(nama))
                token.lines().forEach { sb.appendLine(centerText(it)) }
                sb.appendLine(centerText(formatRupiah(total)))
                sb.appendLine(centerText("REF $ref"))
            }
        }

        sb.appendLine()
        sb.appendLine(centerText("** TRANSAKSI BERHASIL **"))
        if (footer.isNotEmpty()) sb.appendLine(centerText(footer))
        return sb.toString().trim()
    }

    private fun appendLines(
        sb: StringBuilder,
        lines: List<Pair<String, String?>>,
        skipEmpty: Boolean
    ) {
        for ((left, right) in lines) {
            if (skipEmpty && left.isBlank() && right.isNullOrBlank()) continue
            if (right == null) {
                sb.appendLine(left)
            } else {
                sb.appendLine(formatTwoColumns(left, right))
            }
        }
    }

    fun formatTwoColumns(left: String, right: String): String {
        val spaces = LINE_WIDTH - left.length - right.length
        return if (spaces >= 1) {
            left + " ".repeat(spaces) + right
        } else {
            "$left: $right"
        }
    }

    private fun centerText(text: String): String {
        val trimmed = text.take(LINE_WIDTH)
        val pad = ((LINE_WIDTH - trimmed.length) / 2).coerceAtLeast(0)
        return " ".repeat(pad) + trimmed
    }

    fun extractMainAmount(text: String): Long? {
        val regex = Regex("""Rp\s*([0-9][0-9.,]*)""", RegexOption.IGNORE_CASE)
        val match = regex.find(text) ?: return null
        val digits = match.groupValues[1].replace(".", "").replace(",", "")
        return digits.toLongOrNull()
    }

    fun formatRupiah(amount: Long): String {
        val nf = NumberFormat.getInstance(Locale("id", "ID"))
        return "Rp ${nf.format(amount)}"
    }

    private fun cleanAscii(input: String): String {
        return input
            .replace("\u2022", "-")
            .replace("\u00B7", ".")
            .replace("\u2013", "-")
            .replace("\u2014", "-")
            .replace(Regex("[^\\x20-\\x7E]"), "")
            .trim()
    }
}
