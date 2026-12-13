package luls.mileage

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import luls.mileage.core.Reporting
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

/** Offline business snapshot: never includes private notes or raw coordinates. */
object LocalReports {
    fun minor(t: JSONObject): Long = Reporting.reimbursementMinor(tripDistance(t), t.optString("rate", "0")) +
        t.optLong("parking_minor") + t.optLong("tolls_minor")
    private fun money(cents: Long) = "$" + BigDecimal.valueOf(cents, 2).setScale(2).toPlainString()
    private fun miles(t: JSONObject) = tripDistance(t).toBigDecimal().divide(BigDecimal("1609.344"), 2, RoundingMode.HALF_UP).toPlainString()
    fun pdf(input: List<JSONObject>, period: String): ByteArray {
        val trips = input.filter { !it.optBoolean("deleted") && it.optString("classification") == "business" }
        require(trips.isNotEmpty()) { "There are no business drives in this report period" }
        val doc = PdfDocument()
        try {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f }
            var page: PdfDocument.Page? = null; var y = 0f; var number = 0
            fun text(value: String, x: Float = 36f) { page!!.canvas.drawText(value, x, y, paint) }
            fun nextPage() {
                page?.let { doc.finishPage(it) }
                number++; page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, number).create())
                y = 44f; paint.typeface = Typeface.DEFAULT_BOLD; paint.textSize = 17f; text("LULS Mileage · Business report")
                paint.typeface = Typeface.DEFAULT; paint.textSize = 10f
                y += 22; text(period.take(100)); y += 16; text("Generated ${Instant.now()} · Page $number")
                y += 22; text("${trips.size} drives · Reimbursement and expenses: ${money(trips.sumOf(::minor))}")
                y += 20; text("Date / route / purpose                                         Miles       Amount")
                y += 18
            }
            nextPage()
            for (trip in trips.sortedBy { it.getString("started_at") }) {
                if (y > 735f) nextPage()
                text(trip.getString("started_at").take(16).replace('T', ' '))
                text(miles(trip), 420f); text(money(minor(trip)), 490f)
                y += 15; text((trip.optString("origin").ifBlank { "Recorded start" } + " → " + trip.optString("destination").ifBlank { "Recorded end" }).take(82))
                y += 15; text(((if (trip.optString("source") == "estimated") "[Estimate] " else "") + (if (trip.optJSONObject("planned_route")?.optBoolean("round_trip") == true) "[Round trip] " else "") + trip.optString("purpose").ifBlank { "No purpose entered" }).take(82))
                y += 18
            }
            if (y > 735f) nextPage()
            y += 10; text("Employer reimbursement estimate; classification does not establish tax eligibility.")
            y += 15; text("GPS gaps are excluded from measured mileage. Corrected distance is used when supplied.")
            doc.finishPage(page!!)
            return ByteArrayOutputStream().use { doc.writeTo(it); it.toByteArray() }
        } finally { doc.close() }
    }
}
