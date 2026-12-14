package studio.laureltrim.data

import studio.laureltrim.contract.*

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import studio.laureltrim.core.BuildConfig
import studio.laureltrim.domain.SalonRules
import studio.laureltrim.domain.Session


@Singleton
class SalonRepository @Inject constructor(val vault: Vault, @ApplicationContext private val context: Context) : SalonWorkspace {
    override suspend fun currentSession() = vault.read()
    private val sessionLock = Mutex()
    private val origin = BuildConfig.SUPABASE_URL.trimEnd('/')
    override val configured get() = SalonRules.validServer(origin) && BuildConfig.SUPABASE_KEY.isNotBlank()

    private suspend fun request(path: String, payload: JSONObject? = null, access: String? = null,
                                method: String = "POST", bytes: ByteArray? = null, mime: String? = null): Any =
        withContext(Dispatchers.IO) {
            check(configured) { "Set LAUREL_SUPABASE_URL and LAUREL_SUPABASE_KEY in local.properties and rebuild." }
            val conn = URL(origin + path).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = method
                conn.connectTimeout = 10000
                conn.readTimeout = 20000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("apikey", BuildConfig.SUPABASE_KEY)
                if (access != null) conn.setRequestProperty("Authorization", "Bearer " + access)
                if (payload != null || bytes != null) {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", mime ?: "application/json")
                    conn.outputStream.use { it.write(bytes ?: payload.toString().toByteArray()) }
                }
                val status = conn.responseCode
                val raw = (if (status in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (status !in 200..299) {
                    val err = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                    val message = when (err.str("code")) {
                        "23P01" -> "That time was just booked. Choose another slot."
                        "23505" -> "This record already exists."
                        "23514", "22P02", "22007", "23502" -> "Check the values and try again."
                        "P0002" -> "This record is unavailable."
                        else -> err.str("message", err.str("msg", err.str("error_description", "Request failed (HTTP " + status + ")")))
                    }
                    throw ApiError(status, message, err.str("code"))
                }
                if (raw.isBlank() || raw == "null") JSONObject() else JSONTokener(raw).nextValue()
            } finally { conn.disconnect() }
        }

    private suspend fun persist(result: JSONObject) {
        val s = Session(result.getString("access_token"), result.getString("refresh_token"), result.getJSONObject("user").getString("id"),
            result.optLong("expires_at", Instant.now().epochSecond + result.optLong("expires_in", 3600)))
        vault.save(s)
    }
    private suspend fun token(failed: String? = null): String = sessionLock.withLock {
        val s = vault.read() ?: throw ApiError(401, "Sign in to continue")
        if (!s.needsRefresh(Instant.now().epochSecond) && failed != s.access) return@withLock s.access
        val result = try { request("/auth/v1/token?grant_type=refresh_token", obj("refresh_token" to s.refresh)) as JSONObject }
        catch (e: ApiError) { if (e.status in listOf(400, 401, 403)) { vault.clear(); throw ApiError(401, "Your session expired. Sign in again.") }; throw e }
        persist(result)
        result.getString("access_token")
    }
    internal suspend fun accessToken(): String = token()

    private suspend fun <T> authorized(block: suspend (String) -> T): T {
        val access = token()
        return try { block(access) } catch (e: ApiError) {
            if (e.status != 401) throw e
            block(token(access))
        }
    }

    override suspend fun authenticate(mode: String, email: String, password: String, name: String, code: String): Boolean {
        val identity = email.trim()
        val result = when (mode) {
            "staff" -> request("/functions/v1/staff", obj("action" to "login", "code" to identity, "password" to password))
            "login" -> request("/auth/v1/token?grant_type=password", obj((if (identity.startsWith("+")) "phone" else "email") to identity, "password" to password))
            "join" -> request("/auth/v1/signup", obj("email" to identity, "password" to password, "data" to obj("full_name" to name.trim())))
            "recover" -> request("/auth/v1/recover", obj("email" to identity))
            "phone" -> request("/auth/v1/otp", obj("phone" to identity, "create_user" to true))
            else -> request("/auth/v1/verify", obj((if (mode == "sms") "phone" else "email") to identity, "token" to code.trim(), "type" to mode))
        } as JSONObject
        if (!result.has("access_token")) return false
        if (mode == "recovery") {
            request("/auth/v1/user", obj("password" to password), result.getString("access_token"), method = "PUT")
        }
        sessionLock.withLock { persist(result) }
        Push.enqueue(context)
        return true
    }
    override suspend fun logout() {
        val session = vault.read()
        val registered = vault.registeredDevice()
        sessionLock.withLock { vault.clear() }
        if (session != null) {
            try {
                if (registered != null) request("/rest/v1/rpc/register_device",obj("device_token" to registered,"remove" to true),session.access)
            } finally { request("/auth/v1/logout?scope=local", access = session.access) }
        }
    }
    private suspend fun rpc(name: String, data: JSONObject): Any = authorized { request("/rest/v1/rpc/" + name, data, it) }
    override suspend fun view(section: String, input: JSONObject) = rpc("salon_view", obj("section" to section, "input" to input)) as JSONObject
    suspend fun slots(input: JSONObject) = (rpc("available_slots", obj("input" to input)) as JSONArray).objects()
    suspend fun quote(input: JSONObject) = rpc("booking_quote", obj("input" to input)) as JSONObject
    override suspend fun command(action: String, input: JSONObject): JSONObject {
        val hashInput = if (action.startsWith("staff_") || action == "update_password")
            JSONObject(input.toString()).apply { remove("password") }.toString()
        else input.toString()
        val (hash, id) = vault.requestId(vault.read()?.userId ?: throw ApiError(401,"Sign in required"), action, hashInput)
        val result = when (action) {
            "update_email" -> authorized { request("/auth/v1/user",obj("email" to input.getString("email")),it,method="PUT") } as JSONObject
            "update_password" -> {
                val newPassword = input.getString("password")
                val err = SalonRules.passwordError(newPassword, newPassword)
                require(err == null) { err ?: "Invalid password" }
                authorized { request("/auth/v1/user",obj("password" to newPassword),it,method="PUT") } as JSONObject
            }
            "staff_create", "staff_reset", "checkout", "online_refund" -> {
                val edge = if (action.startsWith("staff_")) "staff" else "checkout"
                val data = JSONObject(input.toString()).put("request_id", id).put("action", when (action) {
                    "online_refund" -> "refund"; "staff_create" -> "create"; "staff_reset" -> "reset"; else -> action
                })
                authorized { request("/functions/v1/" + edge, data, it) } as JSONObject
            }
            else -> {
                val payload=obj("action" to action,"input" to input,"request_id" to id)
                try { rpc("salon_command",payload) as JSONObject }
                catch (e: ApiError) {
                    if (e.code !in setOf("40001","40P01")) throw e
                    kotlinx.coroutines.delay(150)
                    rpc("salon_command",payload) as JSONObject
                }
            }
        }
        vault.acknowledge(hash)
        return result
    }
    suspend fun register(token: String) {
        rpc("register_device", obj("device_token" to token))
        vault.rememberDevice(token)
    }
    override suspend fun imageUrl(path: String): String {
        require(Regex("[a-zA-Z0-9_./-]+").matches(path) && ".." !in path)
        val result = authorized { request("/storage/v1/object/sign/salon-images/" + path, obj("expiresIn" to 600), it) } as JSONObject
        val signed = result.getString("signedURL")
        require(signed.startsWith("/object/sign/"))
        return origin + "/storage/v1" + signed
    }
    override suspend fun upload(path: String, bytes: ByteArray, mime: String) {
        require(bytes.size in 1..5242880 && mime in setOf("image/jpeg","image/png","image/webp")) { "Choose a JPEG, PNG or WebP under 5 MB" }
        authorized { request("/storage/v1/object/salon-images/" + path, access = it, bytes = bytes, mime = mime) }
    }
}
