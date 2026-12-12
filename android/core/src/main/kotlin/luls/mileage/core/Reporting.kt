package luls.mileage.core

import java.math.BigDecimal
import java.math.RoundingMode

object Reporting {
    val metersPerMile = BigDecimal("1609.344")
    fun reimbursementMinor(distanceM: String, ratePerMile: String): Long =
        BigDecimal(distanceM).divide(metersPerMile, 16, RoundingMode.HALF_UP)
            .multiply(BigDecimal(ratePerMile)).multiply(BigDecimal(100))
            .setScale(0, RoundingMode.HALF_UP).longValueExact()
    fun csvCell(value: String): String {
        val safe = if (value.trimStart().firstOrNull() in listOf('=', '+', '-', '@', '\t', '\r')) "'$value" else value
        return "\"${safe.replace("\"", "\"\"")}\""
    }
}
