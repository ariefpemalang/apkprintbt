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

        var layanan = findField("JENIS LAYANAN", "LAYANAN", "JENIS TRANSAKSI", "PEMBAYARAN KE", "PRODUK", "TUJUAN", "MERCHANT")
        var noPel = findField("AKUN DANA", "NO REKENING", "NO REK", "NOMER PELANGGAN", "NOMOR PELANGGAN", "NO PELANGGAN", "ID PEL", "IDPEL", "NOMOR HP", "NO HP", "NO. HP", "NO TELP")
        if (noPel == "-") {
            val phoneMatch = Regex("""\b(08\d{7,12}|(?:\+?62)8\d{7,12})\b""").find(rawJoined)
            if (phoneMatch != null) noPel = phoneMatch.value
        }
        var nama = findField("NAMA PELANGGAN", "NAMA", "PENERIMA", "ATAS NAMA")
        if (nama == "-") {
            val gopayNama = Regex("""Ditransfer\s+ke\s+(.+)""", RegexOption.IGNORE_CASE).find(rawJoined)
            if (gopayNama != null) nama = gopayNama.groupValues[1].trim()
        }
        val bankColonMatches = Regex("""\b(BANK\s+[A-Za-z0-9]+|BCA|BRI|BNI|MANDIRI|BSI|CIMB|PERMATA|DANAMON|JAGO|SEABANK)\s*:\s*(\d{8,20})\b""", RegexOption.IGNORE_CASE).findAll(rawJoined).toList()
        if (bankColonMatches.isNotEmpty()) {
            val lastBank = bankColonMatches.last()
            layanan = lastBank.groupValues[1].trim()
            noPel = lastBank.groupValues[2].trim()
        }
        if (nama == "-") {
            val keLine = alignedLines.firstOrNull { it.first.equals("Ke", ignoreCase = true) }
            if (keLine?.second != null) {
                nama = keLine.second!!.removeSuffix(">").trim()
            }
        }
        val bankAcctMatch = Regex("""(?:Tabungan\s+by|Ke\s+Bank)\s+([A-Za-z0-9\s]+?)\s+(\d{8,20})""", RegexOption.IGNORE_CASE).find(rawJoined)
        if (bankAcctMatch != null) {
            if (layanan == "-") layanan = bankAcctMatch.groupValues[1].trim()
            if (noPel == "-") noPel = bankAcctMatch.groupValues[2].trim()
        }
        val periode = findField("PERIODE", "BULAN", "BLN/THN")
        val ref = findField("NO REFF", "NO REF", "REF", "SN", "REFERENSI", "ID TRANSAKSI", "RRN")

        val dateStr = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(java.util.Date())
        val timeStr = java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(java.util.Date())

        when (mode) {
            1 -> { // 1. Standar
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("TANGGAL", dateStr))
                sb.appendLine(formatTwoColumns("WAKTU", timeStr))
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(centerText("KODE REFERENSI"))
                sb.appendLine(centerText(ref))
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(centerText("DATA PENERIMA"))
                sb.appendLine(formatTwoColumns("BANK TUJUAN", layanan))
                sb.appendLine(formatTwoColumns("NO REKENING", noPel))
                sb.appendLine(formatTwoColumns("PENERIMA", nama))
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("NOMINAL", formatRupiah(nominal).uppercase()))
                sb.appendLine(formatTwoColumns("ADMIN", formatRupiah(adminFee).uppercase()))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("TOTAL", formatRupiah(total).uppercase()))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine()
                sb.appendLine("-".repeat(LINE_WIDTH))
            }
            2 -> { // 2. Minimalis
                sb.appendLine(centerText("$dateStr $timeStr"))
                sb.appendLine()
                sb.appendLine("PENERIMA:")
                sb.appendLine(nama)
                sb.appendLine()
                sb.appendLine(formatTwoColumns("NOMINAL", formatRupiah(nominal).uppercase()))
                sb.appendLine(formatTwoColumns("ADMIN", formatRupiah(adminFee).uppercase()))
                sb.appendLine("-".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("TOTAL", formatRupiah(total).uppercase()))
                sb.appendLine()
                sb.appendLine("-".repeat(LINE_WIDTH))
            }
            3 -> { // 3. Modern
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine(centerText("BUKTI TRANSFER"))
                sb.appendLine("=".repeat(LINE_WIDTH))
                sb.appendLine(formatTwoColumns("TANGGAL", dateStr))
                sb.appendLine(formatTwoColumns("WAKTU", timeStr))
                sb.appendLine(formatTwoColumns("REF", ref))
                sb.appendLine()
                sb.appendLine("KEPADA:")
                sb.appendLine(formatTwoColumns("PENERIMA", nama))
                sb.appendLine(formatTwoColumns("BANK", layanan))
                sb.appendLine(formatTwoColumns("NO REKENING", noPel))
                sb.appendLine()
                sb.appendLine(centerText("TOTAL BAYAR"))
                sb.appendLine(centerText(formatRupiah(total).uppercase()))
                sb.appendLine()
                sb.appendLine("-".repeat(LINE_WIDTH))
            }
            4 -> { // 4. Bank Style
                sb.appendLine(centerText("BUKTI TRANSAKSI"))
                sb.appendLine("$dateStr $timeStr")
                sb.appendLine("NO REF      : $ref")
                sb.appendLine()
                sb.appendLine("TRANSAKSI   : TRANSFER BANK")
                sb.appendLine("BANK TUJUAN : $layanan")
                sb.appendLine("NO REKENING : $noPel")
                sb.appendLine("PENERIMA    : $nama")
                sb.appendLine("JUMLAH      : ${formatRupiah(nominal).uppercase()}")
                sb.appendLine("BIAYA ADMIN : ${formatRupiah(adminFee).uppercase()}")
                sb.appendLine("TOTAL       : ${formatRupiah(total).uppercase()}")
                sb.appendLine("STATUS      : SUKSES")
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
                token.lines().forEach { sb.appendLine(it.trim()) }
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
                token.lines().forEach { sb.appendLine(it.trim()) }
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
                token.lines().forEach { sb.appendLine(it.trim()) }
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
                token.lines().forEach { sb.appendLine(it.trim()) }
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
                token.lines().forEach { sb.appendLine(it.trim()) }
                sb.appendLine(centerText(formatRupiah(total)))
                sb.appendLine(centerText("REF $ref"))
            }
        }

        sb.appendLine()
        sb.appendLine(centerText("** TRANSAKSI BERHASIL **"))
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
