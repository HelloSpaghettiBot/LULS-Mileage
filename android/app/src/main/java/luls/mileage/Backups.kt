package luls.mileage

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** Validate the complete file before the restore transaction touches the library. */
object Backups {
    private fun uuid(value: String) { require(UUID.fromString(value).toString() == value) { "Invalid record identity" } }
    private fun decimal(t: JSONObject, key: String, max: String, scale: Int) {
        if (t.isNull(key)) return
        val value = t.getString(key).toBigDecimal()
        require(value >= java.math.BigDecimal.ZERO && value <= max.toBigDecimal() && value.scale() <= scale) { "Invalid $key" }
    }
    fun validate(data: JSONObject): JSONObject {
        require(data.getString("format") == "luls-mileage-backup" && data.getInt("version") == 1) { "Unsupported LULS backup version" }
        require(data.keys().asSequence().all { it in setOf("format", "version", "trips", "vehicles", "routes") }) { "Unexpected backup section" }
        val trips = data.getJSONArray("trips"); val vehicles = data.getJSONArray("vehicles"); val routes = data.getJSONObject("routes")
        val tripIds = mutableSetOf<String>(); val vehicleIds = mutableSetOf<String>(); val pointIds = mutableSetOf<String>()
        for (i in 0 until vehicles.length()) {
            val v = vehicles.getJSONObject(i); val id = v.getString("id"); uuid(id)
            require(vehicleIds.add(id)) { "Duplicate vehicle identity" }
            require(v.get("name") is String && (!v.has("details") || v.get("details") is String)) { "Vehicle labels must be text" }
            require(v.getString("name").length in 1..100 && v.optString("details").length <= 300) { "Invalid vehicle" }
            require(v.keys().asSequence().all { it in setOf("id", "name", "details", "archived", "deleted") }) { "Unknown vehicle field" }
            for (key in listOf("archived", "deleted")) if (v.has(key)) require(v.get(key) is Boolean) { "Invalid $key" }
        }
        val fields = setOf("id", "source", "source_device", "started_at", "ended_at", "timezone", "origin", "destination", "measured_m", "estimated_m", "corrected_m", "classification", "provenance", "purpose", "notes", "category", "employer", "customer", "vehicle_id", "rate", "parking_minor", "tolls_minor", "gap_count", "short_review", "deleted", "lineage", "split_estimated", "version", "server_revision", "planned_route")
        for (i in 0 until trips.length()) {
            val t = trips.getJSONObject(i); val id = t.getString("id"); uuid(id); require(tripIds.add(id)) { "Duplicate trip identity" }
            require(t.keys().asSequence().all { it in fields }) { "Unknown trip field" }
            require(t.getString("source") in setOf("automatic_android", "manual_android_gps", "manual", "foreground_web", "import", "estimated")) { "Invalid trip source" }
            require(t.getString("classification") in setOf("business", "personal", "unclassified")) { "Invalid classification" }
            require(Instant.parse(t.getString("ended_at")) >= Instant.parse(t.getString("started_at"))) { "Trip end precedes start" }
            ZoneId.of(t.getString("timezone"))
            for (key in listOf("origin", "destination", "purpose", "notes", "category", "employer", "customer", "provenance"))
                if (t.has(key)) require(t.get(key) is String) { "$key must be text" }
            if (!t.isNull("source_device")) require(t.get("source_device") is String) { "Device label must be text" }
            for ((key, max) in mapOf("origin" to 500, "destination" to 500, "purpose" to 200, "notes" to 5000, "category" to 100, "employer" to 160, "customer" to 160, "provenance" to 100, "source_device" to 100))
                require(t.optString(key).length <= max) { "$key is too long" }
            require(!t.isNull("measured_m")) { "Original measured distance is required" }
            for (key in listOf("measured_m", "estimated_m", "corrected_m")) decimal(t, key, "100000000", 6)
            decimal(t, "rate", "100", 4)
            for (key in listOf("parking_minor", "tolls_minor", "gap_count")) if (t.has(key)) {
                val number = t.get(key).toString().toLongOrNull(); require(number != null && number in 0L..100_000_000L) { "Invalid $key" }
            }
            for (key in listOf("deleted", "short_review", "split_estimated")) if (t.has(key)) require(t.get(key) is Boolean) { "Invalid $key" }
            if (!t.isNull("planned_route")) {
                val plan = t.getJSONObject("planned_route")
                require(plan.keys().asSequence().all { it in setOf("origin", "destination", "round_trip", "provider", "outbound_m", "return_m", "duration_s", "geometry", "calculated_at") }) { "Unknown planned-route field" }
                require(plan.getString("provider") == "OSRM / FOSSGIS" && plan.get("round_trip") is Boolean) { "Invalid planned-route provider or trip type" }
                for (key in listOf("origin", "destination")) {
                    val place = plan.getJSONObject(key)
                    require(place.keys().asSequence().all { it in setOf("label", "lat", "lon") })
                    require(place.get("label") is String && place.getString("label").length in 1..500)
                    require(place.getDouble("lat").isFinite() && place.getDouble("lat") in -90.0..90.0 && place.getDouble("lon").isFinite() && place.getDouble("lon") in -180.0..180.0)
                }
                for (key in listOf("outbound_m", "return_m")) { require(plan.has(key) && !plan.isNull(key)); decimal(plan, key, "100000000", 6) }
                require(plan.getString("outbound_m").toBigDecimal() + plan.getString("return_m").toBigDecimal() <= "100000000".toBigDecimal())
                require(plan.getBoolean("round_trip") || plan.getString("return_m").toBigDecimal().signum() == 0)
                require(plan.get("duration_s").toString().toLongOrNull()?.let { it in 0L..63_072_000L } == true)
                Instant.parse(plan.getString("calculated_at"))
                val geometry = plan.getJSONArray("geometry"); require(geometry.length() in 2..4000)
                for (j in 0 until geometry.length()) {
                    val point = geometry.getJSONArray(j); require(point.length() == 2)
                    require(point.getDouble(0).isFinite() && point.getDouble(0) in -180.0..180.0 && point.getDouble(1).isFinite() && point.getDouble(1) in -90.0..90.0)
                }
            }
            if (!t.isNull("vehicle_id")) uuid(t.getString("vehicle_id"))
            if (t.has("lineage")) require(t.optJSONArray("lineage") != null) { "Invalid trip lineage" }
            t.optJSONArray("lineage")?.let { parents -> require(parents.length() <= 100); for (j in 0 until parents.length()) uuid(parents.getString(j)) }
        }
        for (id in routes.keys()) {
            uuid(id); require(id in tripIds) { "Route has no trip in this backup" }
            val points = routes.getJSONArray(id)
            for (i in 0 until points.length()) {
                val p = points.getJSONObject(i); val point = Codec.point(p)
                uuid(point.id); require(pointIds.add(point.id)) { "Duplicate route-point identity" }
                require(point.valid() && point.elapsedMs >= 0 && point.bearing?.isFinite() != false && point.altitude?.isFinite() != false) { "Invalid route point" }
                require(p.get("accepted") is Boolean) { "Invalid acceptance flag" }
                val flags = p.getJSONArray("flags"); require(flags.length() <= 20)
                for (j in 0 until flags.length()) require(flags.getString(j).length <= 100) { "Invalid quality flag" }
                require(p.keys().asSequence().all { it in setOf("id", "utcMs", "elapsedMs", "lat", "lon", "accuracy", "speed", "bearing", "altitude", "flags", "accepted") }) { "Unknown route-point field" }
            }
        }
        return data
    }
}
