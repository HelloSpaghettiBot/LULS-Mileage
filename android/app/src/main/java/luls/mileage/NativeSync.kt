package luls.mileage

import android.content.ContentValues
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.security.KeyStore
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Only an encrypted bearer token is stored; the password is used once and discarded. */
class TokenVault(context: Context) {
    private val prefs = context.getSharedPreferences("sync-vault", Context.MODE_PRIVATE)
    private val alias = "luls-mileage-sync-token"
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(alias)) return store.getKey(alias, null) as SecretKey
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    fun save(token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.doFinal(token.toByteArray())
        check(prefs.edit().putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("token", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit())
    }
    fun get(): String? {
        val encrypted = prefs.getString("token", null) ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(prefs.getString("iv", ""), Base64.NO_WRAP)))
        return cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)).toString(Charsets.UTF_8)
    }
    fun clear() { prefs.edit().clear().commit() }
}

class NativeSync(private val context: Context, private val store: Store) {
    companion object { private val syncLock = ReentrantLock() }
    private class ApiFailure(val status: Int, message: String) : Exception(message)
    private val vault = TokenVault(context)
    private fun request(path: String, body: JSONObject? = null, token: String? = vault.get()): String {
        val url = store.meta("apiUrl") ?: error("Connect a sync account first")
        val connection = URI(url + path).toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 10000; connection.readTimeout = 20000
        connection.requestMethod = if (body != null) "POST" else "GET"
        connection.setRequestProperty("Content-Type", "application/json")
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        try {
            if (body != null) { connection.doOutput = true; connection.outputStream.use { it.write(body.toString().toByteArray()) } }
            val status = connection.responseCode
            if (status !in 200..299) throw ApiFailure(status, if (path == "/auth/login" && status == 401) "Username or password is incorrect." else if (status == 401) "Session expired or device revoked. Reconnect to sync; local data is safe." else "Sync request failed ($status). Local records are unchanged.")
            return connection.inputStream.bufferedReader().use { reader ->
                val text = StringBuilder(); val buffer = CharArray(8192)
                while (true) { val n = reader.read(buffer); if (n < 0) break; text.append(buffer, 0, n); require(text.length <= 4_194_304) { "Server response exceeds limit" } }
                text.toString()
            }
        } finally { connection.disconnect() }
    }
    fun connect(apiUrl: String, email: String, password: String, uploadExisting: Boolean) = syncLock.withLock {
        val uri = URI(apiUrl.trim().trimEnd('/'))
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.query == null && uri.fragment == null) { "Use an HTTPS API URL, including /api/v1" }
        require(uri.path.endsWith("/api/v1")) { "API URL must end in /api/v1" }
        val previousUrl = store.meta("apiUrl"); store.putMeta("apiUrl", uri.toString())
        val device = store.meta("deviceId") ?: UUID.randomUUID().toString().also { store.putMeta("deviceId", it) }
        val login = try { JSONObject(request("/auth/login", JSONObject().put("email", email).put("password", password).put("device_id", device), null)) }
            catch (e: Exception) { store.putMeta("apiUrl", previousUrl ?: ""); throw e }
        if (login.getString("role") != "owner") {
            store.putMeta("apiUrl", previousUrl ?: "")
            error("Connect the mileage owner's account")
        }
        val previousAccount = store.meta("syncAccount")
        if (previousAccount != null && previousAccount != login.getString("id")) {
            store.putMeta("apiUrl", previousUrl ?: "")
            error("This local library is paired to another account. Export and use a separate local library before changing account.")
        }
        store.putMeta("syncUsername", email.trim()); vault.save(login.getString("access_token")); store.putMeta("syncAccount", login.getString("id"))
        store.putMeta("syncSince", if (uploadExisting) "1970-01-01T00:00:00Z" else store.meta("syncSince") ?: Instant.now().toString())
        store.putMeta("syncStatus", "Connected. Sync shares business drives with your company and keeps personal records private.")
        AddressConsent.applyLiveAuthorization(context, uri.toString())
        AddressJobs.enqueue(context)
    }
    private fun tripPayload(t: JSONObject) = JSONObject(t.toString()).also { it.remove("server_revision"); it.remove("version") }
    private fun key(kind: String, id: String) = "$kind:$id"
    private fun publish(kind: String, id: String, payload: JSONObject, base: Int, operationId: String? = null): Int {
        val resourceKey = key(kind, id)
        if (store.meta("conflict:$resourceKey") != null) error("Resolve sync conflict for $kind $id before continuing")
        val frozen = store.meta("inflight:$resourceKey")?.let(::JSONObject) ?: JSONObject()
            .put("operation_id", operationId ?: UUID.randomUUID().toString()).put("kind", kind).put("id", id)
            .put("base_revision", base).put("payload", payload).also { store.putMeta("inflight:$resourceKey", it.toString()) }
        val text = try { request("/sync/push", JSONObject().put("operations", JSONArray().put(frozen))) }
            catch (e: ApiFailure) {
                if (e.status in listOf(400, 404, 413, 422)) store.writableDatabase.delete("meta", "key=?", arrayOf("inflight:$resourceKey"))
                throw e
            }
        val response = JSONObject(text)
            .getJSONArray("results").getJSONObject(0)
        if (response.getString("status") != "committed") {
            store.putMeta("conflict:$resourceKey", response.toString()); error("A sync conflict needs review. Your local changes are preserved.")
        }
        val revision = response.getInt("revision")
        store.writableDatabase.beginTransaction()
        try {
            if (kind == "trip") {
                val current = store.trips().first { it.getString("id") == id }.put("server_revision", revision)
                store.writableDatabase.execSQL("UPDATE trips SET payload=? WHERE id=?", arrayOf(current.toString(), id))
                store.writableDatabase.execSQL("DELETE FROM outbox WHERE resource_id=? AND operation_id=?", arrayOf(id, frozen.getString("operation_id")))
                store.writableDatabase.execSQL("UPDATE outbox SET base_revision=? WHERE resource_id=?", arrayOf<Any>(revision, id))
            } else {
                store.putMeta("vehicleRevision:$id", revision.toString()); store.putMeta("vehicleSynced:$id", frozen.getJSONObject("payload").toString())
            }
            store.writableDatabase.delete("meta", "key=?", arrayOf("inflight:$resourceKey"))
            store.writableDatabase.setTransactionSuccessful()
        } finally { store.writableDatabase.endTransaction() }
        return revision
    }
    fun sync() = syncLock.withLock {
        require(vault.get() != null) { "Connect an account first" }
        store.putMeta("syncStatus", "Syncing…")
        try { synchronizeHistory() } catch (e: Exception) {
            store.putMeta("syncStatus", "Sync paused: ${e.message ?: "Connection unavailable"}. Local edits are retained.")
            throw e
        }
    }
    private fun synchronizeHistory() {
        AutoAddresses(context, store).fillMissing(2)
        for (v in store.vehicles()) if (v.toString() != store.meta("vehicleSynced:${v.getString("id")}"))
            publish("vehicle", v.getString("id"), v, store.meta("vehicleRevision:${v.getString("id")}")?.toIntOrNull() ?: 0)
        val since = Instant.parse(store.meta("syncSince") ?: Instant.now().toString())
        val pending = mutableListOf<Triple<String, String, Int>>()
        store.readableDatabase.rawQuery("SELECT resource_id,operation_id,base_revision FROM outbox ORDER BY rowid", null).use { c ->
            while (c.moveToNext()) pending += Triple(c.getString(0), c.getString(1), c.getInt(2))
        }
        for ((id, operation, base) in pending) {
            val t = store.trips().first { it.getString("id") == id }
            if (Instant.parse(t.getString("started_at")) < since && t.optString("classification") != "business" && t.optInt("server_revision") == 0) continue
            publish("trip", id, tripPayload(t), base, operation)
        }
        for (t in store.trips().filter { it.optInt("server_revision") > 0 && Instant.parse(it.getString("started_at")) >= since }) {
            val id = t.getString("id"); val route = store.route(id)
            var offset = store.meta("routeUploaded:$id")?.toIntOrNull() ?: 0
            while (offset < route.length()) {
                val end = minOf(route.length(), offset + 1000); val batch = JSONArray()
                for (i in offset until end) batch.put(route.getJSONObject(i))
                request("/trips/$id/route", JSONObject().put("points", batch)); offset = end; store.putMeta("routeUploaded:$id", offset.toString())
            }
        }
        var more = true
        while (more) {
            val page = JSONObject(request("/sync/pull?cursor_value=" + java.net.URLEncoder.encode(store.meta("syncCursor") ?: "", "UTF-8")))
            val changes = page.getJSONArray("changes")
            store.writableDatabase.beginTransaction()
            try {
                for (i in 0 until changes.length()) {
                    val change = changes.getJSONObject(i); val id = change.getString("id"); val p = change.getJSONObject("payload")
                    when (change.getString("kind")) {
                        "trip" -> {
                            val hasPending = store.readableDatabase.rawQuery("SELECT 1 FROM outbox WHERE resource_id=?", arrayOf(id)).use { it.moveToFirst() }
                            if (!hasPending) {
                                p.put("server_revision", change.getInt("revision")).put("version", change.getInt("revision"))
                                store.writableDatabase.insertWithOnConflict("trips", null, ContentValues().apply { put("id", id); put("payload", p.toString()) }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
                            }
                        }
                        "vehicle" -> {
                            val local = store.vehicles().firstOrNull { it.getString("id") == id }
                            if (local == null || local.toString() == store.meta("vehicleSynced:$id")) {
                                store.saveVehicle(p); store.putMeta("vehicleSynced:$id", p.toString()); store.putMeta("vehicleRevision:$id", change.getInt("revision").toString())
                            }
                        }
                    }
                }
                store.putMeta("syncCursor", page.getString("cursor")); store.writableDatabase.setTransactionSuccessful()
            } finally { store.writableDatabase.endTransaction() }
            more = page.getBoolean("has_more")
        }
        val cutoff = Instant.parse(store.meta("syncSince") ?: "1970-01-01T00:00:00Z")
        val queued = store.trips().filter { Instant.parse(it.getString("started_at")) >= cutoff || it.optString("classification") == "business" || it.optInt("server_revision") > 0 }.any { trip ->
            store.readableDatabase.rawQuery("SELECT 1 FROM outbox WHERE resource_id=?", arrayOf(trip.getString("id"))).use { it.moveToFirst() }
        }
        store.putMeta("lastSync", Instant.now().toString())
        store.putMeta("syncStatus", if (queued) "New edits are queued. Tap Sync now to send them." else "Up to date. Business drives are available to your company. Older personal history stays on this device.")
    }
    fun conflicts(): List<Pair<String, JSONObject>> = store.readableDatabase.rawQuery("SELECT key,value FROM meta WHERE key LIKE 'conflict:%'", null).use { c ->
        buildList { while (c.moveToNext()) add(c.getString(0) to JSONObject(c.getString(1))) }
    }
    fun resolve(key: String, keepLocal: Boolean) = syncLock.withLock {
        val conflict = JSONObject(store.meta(key) ?: error("Conflict unavailable"))
        val resource = key.removePrefix("conflict:"); val kind = resource.substringBefore(':'); val id = resource.substringAfter(':')
        val revision = conflict.getInt("revision")
        if (kind == "trip") {
            if (keepLocal) {
                val t = store.trips().first { it.getString("id") == id }.put("server_revision", revision); store.saveTrip(t)
            } else {
                val server = conflict.getJSONObject("server").put("server_revision", revision).put("version", revision)
                store.writableDatabase.execSQL("UPDATE trips SET payload=? WHERE id=?", arrayOf(server.toString(), id)); store.writableDatabase.delete("outbox", "resource_id=?", arrayOf(id))
            }
        } else {
            if (!keepLocal) store.saveVehicle(conflict.getJSONObject("server"))
            store.putMeta("vehicleRevision:$id", revision.toString())
            if (!keepLocal) store.putMeta("vehicleSynced:$id", conflict.getJSONObject("server").toString())
        }
        store.writableDatabase.delete("meta", "key IN (?,?)", arrayOf(key, "inflight:$resource"))
    }
    fun disconnect() = syncLock.withLock { AutoSync.disable(context); vault.clear(); store.putMeta("syncStatus", "Disconnected. Independent local history is retained.") }
}
