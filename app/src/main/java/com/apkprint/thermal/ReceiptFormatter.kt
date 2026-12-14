package com.apkprint.thermal

import com.google.mlkit.vision.text.Text
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

/**
 * Formats ML Kit Vision Text into neat 32-column 58mm thermal receipt rows
 * by pairing left-column labels with right-column values using Y-coordinates.
 */
object ReceiptFormatter {

    private const val LINE_WIDTH = 32

    fun formatVisionText(visionText: Text): String {
        val allLines = visionText.textBlocks.flatMap { it.lines }
            .filter { it.boundingBox != null && it.text.isNotBlank() }

        if (allLines.isEmpty()) return ""

        // Sort top-to-bottom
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

        val sb = StringBuilder()
        for (row in rows) {
            row.sortBy { it.boundingBox!!.left }
            if (row.size == 1) {
                sb.appendLine(cleanAscii(row[0].text))
            } else {
                val left = cleanAscii(row.first().text)
                val right = cleanAscii(row.drop(1).joinToString(" ") { it.text })
                sb.appendLine(formatTwoColumns(left, right))
            }
        }
        return sb.toString().trim()
    }

    fun formatTwoColumns(left: String, right: String): String {
        val spaces = LINE_WIDTH - left.length - right.length
        return if (spaces >= 1) {
            left + " ".repeat(spaces) + right
        } else {
            "$left: $right"
        }
    }

    fun appendAdminFee(receiptText: String, adminFee: Long): String {
        if (adminFee <= 0L) return receiptText
        val nominal = extractMainAmount(receiptText)
        val sb = StringBuilder(receiptText.trimEnd())
        sb.appendLine()
        sb.appendLine("-".repeat(LINE_WIDTH))
        sb.appendLine(formatTwoColumns("Biaya Admin", formatRupiah(adminFee)))
        if (nominal != null) {
            sb.appendLine(formatTwoColumns("TOTAL BAYAR", formatRupiah(nominal + adminFee)))
        }
        return sb.toString()
    }

    private fun extractMainAmount(text: String): Long? {
        val regex = Regex("""Rp\s*([0-9][0-9.,]*)""", RegexOption.IGNORE_CASE)
        val match = regex.find(text) ?: return null
        val digits = match.groupValues[1].replace(".", "").replace(",", "")
        return digits.toLongOrNull()
    }

    fun formatRupiah(amount: Long): String {
        val nf = NumberFormat.getInstance(Locale("id", "ID"))
        return "Rp${nf.format(amount)}"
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
