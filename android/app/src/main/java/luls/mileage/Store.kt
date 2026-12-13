package luls.mileage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import luls.mileage.core.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

fun tripDistance(t: JSONObject): String = if (!t.isNull("corrected_m")) t.getString("corrected_m") else
    (t.getString("measured_m").toBigDecimal() + t.optString("estimated_m", "0").toBigDecimal()).toPlainString()

object Codec {
    fun point(p: Fix) = JSONObject().put("id", p.id).put("utcMs", p.utcMs).put("elapsedMs", p.elapsedMs)
        .put("lat", p.lat).put("lon", p.lon).put("accuracy", p.accuracy)
        .put("speed", p.speed).put("bearing", p.bearing).put("altitude", p.altitude)
    fun point(j: JSONObject) = Fix(j.getString("id"), j.getLong("utcMs"), j.getLong("elapsedMs"),
        j.getDouble("lat"), j.getDouble("lon"), j.getDouble("accuracy"),
        if (j.has("speed")) j.getDouble("speed") else null,
        if (j.has("bearing")) j.getDouble("bearing") else null,
        if (j.has("altitude")) j.getDouble("altitude") else null)
    fun state(s: Snapshot) = JSONObject().put("phase", s.phase.name).put("sessionId", s.sessionId)
        .put("manual", s.manual).put("startedUtcMs", s.startedUtcMs).put("lastObservedElapsedMs", s.lastObservedElapsedMs)
        .put("anchor", s.anchor?.let(::point)).put("buffer", JSONArray(s.buffer.map(::point)))
        .put("movingCount", s.movingCount).put("distanceM", s.distanceM).put("gapCount", s.gapCount)
        .put("stopSinceMs", s.stopSinceMs).put("lastMotionMs", s.lastMotionMs).put("motion", s.motion.name).put("boot", s.boot)
    fun state(j: JSONObject): Snapshot = Snapshot(
        Phase.valueOf(j.getString("phase")), j.optString("sessionId").ifEmpty { null }, j.optBoolean("manual"),
        long(j, "startedUtcMs"), long(j, "lastObservedElapsedMs"), j.optJSONObject("anchor")?.let(::point),
        j.optJSONArray("buffer")?.let { a -> (0 until a.length()).map { point(a.getJSONObject(it)) } } ?: emptyList(),
        j.optInt("movingCount"), j.optDouble("distanceM", 0.0), j.optInt("gapCount"), long(j, "stopSinceMs"),
        long(j, "lastMotionMs"), Motion.valueOf(j.optString("motion", "UNKNOWN")), j.optInt("boot"))
    private fun long(j: JSONObject, key: String) = if (j.has(key)) j.getLong(key) else null
}

/** OS private SQLite, WAL + FULL synchronous checkpoints. Android backup is disabled. */
class Store(context: Context) : SQLiteOpenHelper(context.applicationContext, "mileage.db", null, 1) {
    private val appContext = context.applicationContext
    init { setWriteAheadLoggingEnabled(true) }
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true); db.execSQL("PRAGMA synchronous=FULL") }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.execSQL("CREATE TABLE observations (id TEXT PRIMARY KEY, session_id TEXT, elapsed_ms INTEGER NOT NULL, payload TEXT NOT NULL, flags TEXT NOT NULL, accepted INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX obs_session ON observations(session_id,elapsed_ms)")
        db.execSQL("CREATE TABLE trips (id TEXT PRIMARY KEY, payload TEXT NOT NULL)")
        db.execSQL("CREATE TABLE vehicles (id TEXT PRIMARY KEY, payload TEXT NOT NULL)")
        db.execSQL("CREATE TABLE revisions (id TEXT PRIMARY KEY, trip_id TEXT NOT NULL, at TEXT NOT NULL, payload TEXT NOT NULL)")
        db.execSQL("CREATE TABLE outbox (resource_id TEXT PRIMARY KEY, operation_id TEXT NOT NULL, base_revision INTEGER NOT NULL, payload TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) { error("Explicit migration required from $old to $new") }
    fun meta(key: String): String? = readableDatabase.rawQuery("SELECT value FROM meta WHERE key=?", arrayOf(key)).use {
        if (it.moveToFirst()) it.getString(0) else null
    }
    fun putMeta(key: String, value: String) { writableDatabase.insertWithOnConflict("meta", null,
        ContentValues().apply { put("key", key); put("value", value) }, SQLiteDatabase.CONFLICT_REPLACE) }
    fun state() = meta("tracker")?.let { Codec.state(JSONObject(it)) } ?: Snapshot()
    fun saveState(s: Snapshot) = putMeta("tracker", Codec.state(s).toString())
    private inline fun <T> transaction(block: () -> T): T {
        val db = writableDatabase; db.beginTransaction()
        try { val value = block(); db.setTransactionSuccessful(); return value } finally { db.endTransaction() }
    }
    fun transition(out: Outcome) = transaction { saveState(out.state); out.finished?.let { complete(it) } }
    fun record(p: Fix, engine: TrackingEngine): Outcome = transaction {
        val before = state(); val out = engine.observe(before, p)
        if (before.phase == Phase.PAUSED) return@transaction out
        if (p.valid()) writableDatabase.insertWithOnConflict("observations", null, ContentValues().apply {
            put("id", p.id); put("session_id", out.finished?.sessionId ?: out.state.sessionId)
            put("elapsed_ms", p.elapsedMs); put("payload", Codec.point(p).toString())
            put("flags", JSONArray(out.flags.toList()).toString()); put("accepted", if (out.accepted) 1 else 0)
        }, SQLiteDatabase.CONFLICT_IGNORE)
        if (out.started) for (b in before.buffer) writableDatabase.execSQL(
            "UPDATE observations SET session_id=? WHERE id=? AND session_id IS NULL", arrayOf(out.state.sessionId, b.id))
        saveState(out.state)
        out.finished?.let { complete(it) }
        writableDatabase.delete("observations", "session_id IS NULL AND elapsed_ms<?", arrayOf((p.elapsedMs - 180_000).toString()))
        out
    }
    private fun complete(s: Snapshot) {
        val route = route(s.sessionId!!)
        val end = if (route.length() > 0) route.getJSONObject(route.length() - 1).getLong("utcMs") else s.startedUtcMs!!
        val trip = JSONObject().put("id", s.sessionId).put("source", if (s.manual) "manual_android_gps" else "automatic_android")
            .put("source_device", meta("deviceId") ?: UUID.randomUUID().toString().also { putMeta("deviceId", it) })
            .put("started_at", Instant.ofEpochMilli(s.startedUtcMs!!).toString()).put("ended_at", Instant.ofEpochMilli(end.coerceAtLeast(s.startedUtcMs!!)).toString())
            .put("timezone", ZoneId.systemDefault().id).put("origin", "").put("destination", "")
            .put("measured_m", s.distanceM.toBigDecimal().setScale(6, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()).put("estimated_m", "0")
            .put("classification", "unclassified").put("provenance", "recorder").put("purpose", "")
            .put("gap_count", s.gapCount).put("short_review", s.distanceM < 804.672).put("deleted", false)
            .put("version", 1).put("server_revision", 0).put("rate", meta("rate") ?: "0")
        val available=vehicles().filter{!it.optBoolean("archived")&&!it.optBoolean("deleted")}
        if(available.size==1)trip.put("vehicle_id",available.single().getString("id"))
        saveTrip(trip);AddressJobs.enqueue(appContext)
    }
    fun fillMissingLabels(id:String,origin:String,destination:String)=transaction{
        val current=trips().firstOrNull{it.getString("id")==id&&!it.optBoolean("deleted")}?:return@transaction
        val patch=JSONObject()
        if(current.optString("origin").isBlank()&&origin.isNotBlank())patch.put("origin",origin.take(500))
        if(current.optString("destination").isBlank()&&destination.isNotBlank())patch.put("destination",destination.take(500))
        if(patch.length()>0)updateTrip(id,patch)
    }
    fun route(id: String): JSONArray {
        val result = JSONArray()
        readableDatabase.rawQuery("SELECT payload,flags,accepted FROM observations WHERE session_id=? ORDER BY elapsed_ms", arrayOf(id)).use {
            while (it.moveToNext()) result.put(JSONObject(it.getString(0)).put("flags", JSONArray(it.getString(1))).put("accepted", it.getInt(2) == 1))
        }; return result
    }
    fun trips(): List<JSONObject> = readableDatabase.rawQuery("SELECT payload FROM trips", null).use { c ->
        buildList { while (c.moveToNext()) add(JSONObject(c.getString(0))) }.sortedByDescending { it.getString("started_at") }
    }
    fun saveTrip(trip: JSONObject) = transaction {
        val id = trip.getString("id")
        writableDatabase.rawQuery("SELECT payload FROM trips WHERE id=?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) writableDatabase.insertOrThrow("revisions", null, ContentValues().apply {
                put("id", UUID.randomUUID().toString()); put("trip_id", id); put("at", Instant.now().toString()); put("payload", c.getString(0))
            })
        }
        writableDatabase.insertWithOnConflict("trips", null, ContentValues().apply { put("id", id); put("payload", trip.toString()) }, SQLiteDatabase.CONFLICT_REPLACE)
        writableDatabase.insertWithOnConflict("outbox", null, ContentValues().apply {
            put("resource_id", id); put("operation_id", UUID.randomUUID().toString()); put("base_revision", trip.optInt("server_revision"))
            put("payload", trip.toString())
        }, SQLiteDatabase.CONFLICT_REPLACE)
        AutoSync.enqueue(appContext)
    }
    fun updateTrip(id: String, patch: JSONObject) = transaction {
        if (patch.has("deleted") && !patch.getBoolean("deleted")) {
            val library = trips().associateBy { it.getString("id") }
            fun containsParent(child: String, seen: MutableSet<String>): Boolean {
                if (!seen.add(child)) return false
                val parents = library[child]?.optJSONArray("lineage") ?: JSONArray()
                return (0 until parents.length()).any { parents.getString(it) == id || containsParent(parents.getString(it), seen) }
            }
            require(library.values.none { !it.optBoolean("deleted") && containsParent(it.getString("id"), mutableSetOf()) }) {
                "Resolve active merge/split descendants before restoring this parent to avoid double counting."
            }
        }
        val trip = trips().first { it.getString("id") == id }
        for (key in patch.keys()) trip.put(key, patch.get(key))
        trip.put("version", trip.getInt("version") + 1); saveTrip(trip)
    }
    fun vehicles(): List<JSONObject> = readableDatabase.rawQuery("SELECT payload FROM vehicles", null).use { c ->
        buildList { while (c.moveToNext()) add(JSONObject(c.getString(0))) }
    }
    fun saveVehicle(vehicle: JSONObject) {
        writableDatabase.insertWithOnConflict("vehicles", null, ContentValues().apply {
            put("id", vehicle.getString("id")); put("payload", vehicle.toString())
        }, SQLiteDatabase.CONFLICT_REPLACE)
        AutoSync.enqueue(appContext)
    }
    fun restoreBackup(input: JSONObject): Triple<Int, Int, Int> {
        val data = Backups.validate(input)
        return transaction {
            val existingTrips = trips().map { it.getString("id") }.toSet()
            val existingVehicles = vehicles().map { it.getString("id") }.toSet()
            val incomingVehicles = data.getJSONArray("vehicles")
            val knownVehicles = existingVehicles + (0 until incomingVehicles.length()).map { incomingVehicles.getJSONObject(it).getString("id") }
            var tripCount = 0; var vehicleCount = 0; var pointCount = 0
            for (i in 0 until incomingVehicles.length()) {
                val v = incomingVehicles.getJSONObject(i)
                if (v.getString("id") !in existingVehicles) { saveVehicle(v); vehicleCount++ }
            }
            val incomingTrips = data.getJSONArray("trips")
            for (i in 0 until incomingTrips.length()) {
                val t = JSONObject(incomingTrips.getJSONObject(i).toString())
                require(t.isNull("vehicle_id") || t.getString("vehicle_id") in knownVehicles) { "Backup references an unavailable vehicle" }
                if (t.getString("id") !in existingTrips) {
                    t.put("server_revision", 0).put("version", 1); saveTrip(t); tripCount++
                }
            }
            val routes = data.getJSONObject("routes")
            for (id in routes.keys()) {
                val points = routes.getJSONArray(id)
                for (i in 0 until points.length()) {
                    val p = points.getJSONObject(i); val point = Codec.point(p); val payload = Codec.point(point).toString()
                    val found = readableDatabase.rawQuery("SELECT session_id,payload,flags,accepted FROM observations WHERE id=?", arrayOf(point.id)).use { c ->
                        if (!c.moveToFirst()) false else {
                            require(c.getString(0) == id && c.getString(1) == payload && c.getString(2) == p.getJSONArray("flags").toString() && c.getInt(3) == if (p.getBoolean("accepted")) 1 else 0) { "Route-point identity collision; restore rolled back" }
                            true
                        }
                    }
                    if (!found) {
                        writableDatabase.insertOrThrow("observations", null, ContentValues().apply {
                            put("id", point.id); put("session_id", id); put("elapsed_ms", point.elapsedMs); put("payload", payload)
                            put("flags", p.getJSONArray("flags").toString()); put("accepted", if (p.getBoolean("accepted")) 1 else 0)
                        }); pointCount++
                    }
                }
            }
            Triple(tripCount, vehicleCount, pointCount)
        }
    }
    fun backup(): String = JSONObject().put("format", "luls-mileage-backup").put("version", 1)
        .put("trips", JSONArray(trips())).put("vehicles", JSONArray(vehicles())).put("routes", JSONObject().also { routes ->
            for (t in trips()) routes.put(t.getString("id"), route(t.getString("id")))
        }).toString(2)
    fun csv(selection: List<JSONObject> = trips()): String = buildString {
        append("date,origin,destination,classification,purpose,distance_m,rate_per_mile,parking_minor,tolls_minor,reimbursement_minor,gaps,source,round_trip\r\n")
        for (t in selection.filter { !it.optBoolean("deleted") }) {
            val distance = tripDistance(t)
            val minor = if (t.getString("classification") == "business") LocalReports.minor(t) else 0
            append(listOf(t.getString("started_at"), t.optString("origin"), t.optString("destination"),
                t.getString("classification"), t.optString("purpose"), distance, t.optString("rate", "0"), t.optLong("parking_minor").toString(), t.optLong("tolls_minor").toString(), minor.toString(), t.optInt("gap_count").toString(), t.optString("source"), (t.optJSONObject("planned_route")?.optBoolean("round_trip") ?: false).toString())
                .joinToString(",", transform = Reporting::csvCell)); append("\r\n")
        }
    }
}
