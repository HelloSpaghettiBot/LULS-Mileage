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
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Entirely local business report, excluding personal drives, notes and coordinates. */
object LocalReports {
    fun mileageMinor(t: JSONObject): Long = Reporting.reimbursementMinor(tripDistance(t), t.optString("rate", "0"))
    fun minor(t: JSONObject): Long = mileageMinor(t) + t.optLong("parking_minor") + t.optLong("tolls_minor")
    private fun money(cents: Long) = "$" + BigDecimal.valueOf(cents, 2).setScale(2).toPlainString()
    private fun miles(meters: BigDecimal) = meters.divide(BigDecimal("1609.344"), 2, RoundingMode.HALF_UP).toPlainString()
    fun pdf(input: List<JSONObject>, period: String): ByteArray {
        val trips = input.filter { !it.optBoolean("deleted") && it.optString("classification") == "business" }.sortedBy { it.getString("started_at") }
        require(trips.isNotEmpty()) { "There are no business drives in this report period" }
        val doc = PdfDocument()
        try {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f }
            var page: PdfDocument.Page? = null; var y = 0f; var number = 0
            fun text(value: String, x: Float = 36f) { page!!.canvas.drawText(value, x, y, paint) }
            fun nextPage() {
                page?.let { doc.finishPage(it) }
                number++; page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, number).create())
                y = 42f; paint.typeface = Typeface.DEFAULT_BOLD; paint.textSize = 17f; text("LULS Mileage · Business report")
                paint.typeface = Typeface.DEFAULT; paint.textSize = 10f
                y += 20; text("Generated ${Instant.now()} · Page $number")
                y += 18
            }
            fun line(value: String) {
                // Wrap by rendered width, preserving long place names and purposes.
                var remaining = value.replace('\n', ' ').replace('\r', ' ')
                do {
                    if (y > 780f) nextPage()
                    val count = paint.breakText(remaining, true, 523f, null).coerceAtLeast(1).coerceAtMost(remaining.length)
                    val space = if (count < remaining.length) remaining.lastIndexOf(' ', count) else -1
                    val end = if (space > count / 2) space else count
                    text(remaining.take(end)); y += 15; remaining = remaining.drop(end).trimStart()
                } while (remaining.isNotEmpty())
            }
            nextPage(); line("Period: $period")
            val meters = trips.fold(BigDecimal.ZERO) { total, t -> total + tripDistance(t).toBigDecimal() }
            line("${trips.size} business drives · ${miles(meters)} total miles")
            line("Mileage reimbursement: ${money(trips.sumOf(::mileageMinor))}")
            line("Parking: ${money(trips.sumOf { it.optLong("parking_minor") })} · Tolls: ${money(trips.sumOf { it.optLong("tolls_minor") })}")
            paint.typeface = Typeface.DEFAULT_BOLD; line("TOTAL REIMBURSEMENT: ${money(trips.sumOf(::minor))}"); paint.typeface = Typeface.DEFAULT
            line("Amounts use each drive's saved USD/mile rate; each mileage amount rounds to cents.")
            val dateFormat = DateTimeFormatter.ofPattern("MMM d, yyyy h:mm a z").withZone(ZoneId.systemDefault())
            for ((index, trip) in trips.withIndex()) {
                if (y > 660f) nextPage()
                y += 12; paint.typeface = Typeface.DEFAULT_BOLD
                line("Drive ${index+1} · ${dateFormat.format(Instant.parse(trip.getString("started_at")))}")
                paint.typeface = Typeface.DEFAULT
                line("To: ${dateFormat.format(Instant.parse(trip.getString("ended_at")))}")
                line("${trip.optString("origin").ifBlank { "Recorded start" }} → ${trip.optString("destination").ifBlank { "Recorded end" }}")
                line("Purpose: ${trip.optString("purpose").ifBlank { "Not entered" }}")
                line("${miles(tripDistance(trip).toBigDecimal())} miles × $${trip.optString("rate", "0")}/mile = ${money(mileageMinor(trip))}")
                line("Parking ${money(trip.optLong("parking_minor"))} + Tolls ${money(trip.optLong("tolls_minor"))} · Total ${money(minor(trip))}")
                line("Source: ${trip.optString("source").replace('_', ' ')}${if (trip.optJSONObject("planned_route")?.optBoolean("round_trip") == true) " · Round trip (both legs included)" else ""}")
            }
            y += 12; line("Employer reimbursement estimate; classification does not establish tax eligibility.")
            line("Corrected distance is used when supplied. GPS coverage gaps are excluded.")
            doc.finishPage(page!!)
            return ByteArrayOutputStream().use { doc.writeTo(it); it.toByteArray() }
        } finally { doc.close() }
    }
}
