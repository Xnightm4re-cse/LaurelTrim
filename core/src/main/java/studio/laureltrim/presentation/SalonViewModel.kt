package studio.laureltrim.presentation

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import studio.laureltrim.contract.*
import studio.laureltrim.data.PhotoCompressor
import studio.laureltrim.domain.AppointmentRequest
import studio.laureltrim.domain.AppointmentQuote
import studio.laureltrim.domain.Appointments
import studio.laureltrim.domain.RefreshCache

enum class Gate { STARTING, LOGIN, READY, FAILED }
data class ScreenState(
    val gate: Gate = Gate.STARTING, val identity: JSONObject = obj(), val busy: Boolean = false,
    val message: String = "", val nextAuth: String = "", val revision: Int = 0,
    val uploadStatus: String = "",
) {
    val zone: ZoneId get() = ZoneId.of(identity.child("branch").str("timezone", "UTC"))
    val currency get() = identity.child("branch").str("currency")
    val staffId get() = identity.child("staff").str("id")
    val unreadCount: Int get() = identity.optInt("unread", 0).coerceAtLeast(0)
    val isOwner: Boolean get() = identity.rows("roles").any { it.str("code").equals("owner", ignoreCase = true) }
    fun can(permission: String) = permission in identity.strings("permissions")
}
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}

@HiltViewModel
class SalonViewModel @Inject constructor(private val repository: SalonWorkspace, private val appointments: Appointments, private val updates: ChangeSignal, @ApplicationContext private val context: Context) : ViewModel() {
    private val mutable = MutableStateFlow(ScreenState())
    val state = mutable.asStateFlow()
    val configured get() = repository.configured
    private var management = false
    private var started = false
    private var gateJob: Job? = null
    private val cache = RefreshCache<JSONObject>()

    fun start(staff: Boolean, retry: Boolean = false) {
        management = staff
        if (started && !retry) return
        started = true
        gateJob?.cancel()
        gateJob = viewModelScope.launch {
            mutable.update { it.copy(gate = Gate.STARTING, message = "") }
            try {
                if (repository.currentSession() == null) mutable.value = ScreenState(gate = Gate.LOGIN) else enter()
            } catch (e: Exception) { failGate(e) }
        }
    }
    private suspend fun enter() {
        val me = repository.view("identity")
        if (me.child(if (management) "staff" else "customer").str("id").isBlank()) {
            try { repository.logout() } finally { mutable.value = ScreenState(gate = Gate.LOGIN, message = "Use the app for your account type.") }
            return
        }
        mutable.value = ScreenState(gate = Gate.READY, identity = me)
    }
    private fun failGate(e: Exception) {
        if (e is CancellationException) throw e
        mutable.update { it.copy(gate = if (e is ApiError && e.status == 401) Gate.LOGIN else Gate.FAILED, busy = false, message = readable(e)) }
    }
    fun auth(mode: String, email: String, pass: String, name: String, code: String) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, message = "", nextAuth = "") }
        gateJob = viewModelScope.launch {
            try {
                if (repository.authenticate(mode,email,pass,name,code)) enter() else {
                    val next = when(mode) { "recover" -> "recovery"; "phone" -> "sms"; "join" -> "signup"; else -> mode }
                    mutable.update { it.copy(nextAuth = next, message = "Enter the verification code sent to your account.") }
                }
            } catch (e: Exception) { if (e is CancellationException) throw e; notice(readable(e)) }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }
    fun logout() {
        gateJob?.cancel()
        viewModelScope.launch {
            var message = ""
            try { repository.logout() } catch (e: IOException) { message = "Signed out on this device." } catch (e: ApiError) { message = "Signed out on this device." }
            finally { cache.clear(); mutable.value = ScreenState(gate = Gate.LOGIN, message = message) }
        }
    }
    fun clearAuthMessage() { mutable.update { it.copy(nextAuth = "", message = "") } }
    fun notice(text: String) { mutable.update { it.copy(message = text) } }
    fun refresh(refreshIdentity: Boolean = false) = silentRefresh(refreshIdentity)

    /**
     * Marks cached projections stale and triggers background revalidation without wiping
     * already-loaded UI state or flashing loading spinners.
     */
    fun silentRefresh(refreshIdentity: Boolean = false) {
        cache.markStale()
        mutable.update { it.copy(revision = it.revision + 1) }
        if (refreshIdentity) {
            viewModelScope.launch { revalidateIdentitySilently() }
        }
    }

    private suspend fun revalidateIdentitySilently() {
        try {
            val identity = repository.view("identity")
            mutable.update { it.copy(identity = identity) }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (e is ApiError && e.status == 401) handle(e)
        }
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    suspend fun observeChanges() {
        updates.changes().debounce(400).collect {
            silentRefresh()
            revalidateIdentitySilently()
        }
    }

    internal fun cacheKey(section: String, input: JSONObject): String =
        mutable.value.identity.child("profile").str("id") + "|" + section + "|" + canonicalJson(input)

    fun peek(section: String, input: JSONObject): JSONObject? = cache.peek(cacheKey(section, input))

    suspend fun read(section: String, input: JSONObject, silent: Boolean = false): JSONObject {
        val key = cacheKey(section, input)
        return cache.load(
            key = key,
            silent = silent,
            isAuthFailure = { it is ApiError && it.status == 401 }
        ) {
            repository.view(section, input)
        }
    }
    suspend fun slots(request: AppointmentRequest) = appointments.openings(request)
    suspend fun quote(request: AppointmentRequest) = appointments.price(request, management)
    fun confirm(request: AppointmentRequest, quote: AppointmentQuote?, done: () -> Unit) {
        val action = if (request.appointmentId == null) "book" else "reschedule"
        change(action, { obj("id" to appointments.confirm(request, quote, management), "status" to if (request.approvalRequired) "pending" else "confirmed") }) { done() }
    }
    fun command(action: String, input: JSONObject, done: (JSONObject) -> Unit = {}) =
        change(action, { repository.command(action, input) }, done)

    private fun change(action: String, operation: suspend () -> JSONObject, done: (JSONObject) -> Unit) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, message = "") }
        viewModelScope.launch {
            try {
                val result = operation()
                if (action == "customers_delete" || action == "staff_delete") {
                    cache.clear()
                }
                refresh()
                val code = result.str("employee_code")
                notice(if (code.isNotBlank()) "Employee ID · " + code else when(action) {
                    "book" -> if(result.str("status")=="pending") "Appointment awaiting approval" else "Appointment confirmed"; "reschedule" -> "Appointment rescheduled"; "checkout" -> "Refresh your wallet after checkout"
                    "online_refund" -> "Refund submitted for verification"; "update_email" -> "Check your email to confirm the change"
                    "update_password" -> "Password updated"
                    "customers_delete" -> {
                        val n = result.optInt("deleted_count", 1)
                        if (n == 1) "Customer permanently deleted" else "$n customers permanently deleted"
                    }
                    "staff_delete" -> {
                        val n = result.optInt("deleted_count", 1)
                        if (n == 1) "Staff account permanently deleted" else "$n staff accounts permanently deleted"
                    }
                    else -> "Saved"
                })
                done(result)
                // Settlement already succeeded. A failed dashboard refresh must not replay the mutation.
                try {
                    val me = repository.view("identity")
                    mutable.update { it.copy(identity = me) }
                } catch (e: IOException) { /* The next refresh will load the new balance. */ }
            } catch (e: Exception) { handle(e) } finally { mutable.update { it.copy(busy = false) } }
        }
    }
    fun handle(e: Exception): String {
        if (e is CancellationException) throw e
        if (e is ApiError && e.status == 401) { cache.clear(); mutable.value = ScreenState(gate = Gate.LOGIN, message = readable(e)) }
        return readable(e).also(::notice)
    }
    fun readable(e: Exception) = when(e) {
        is IOException -> "Couldn’t reach the salon. Check your connection and retry."
        else -> e.message?.take(240) ?: "The request could not be completed."
    }
    suspend fun photo(path: String) = repository.imageUrl(path)
    fun upload(uri: Uri, folder: String, owner: String, action: String, id: String?) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, uploadStatus = "Compressing photo…") }
        viewModelScope.launch {
            try {
                val compressed = PhotoCompressor.compress(context, uri)
                mutable.update { it.copy(uploadStatus = "Uploading photo…") }
                val path = folder + "/" + owner + "/" + UUID.randomUUID() + "." + compressed.extension
                repository.upload(path, compressed.bytes, compressed.mime)
                repository.command(action, obj("id" to id, "photo_path" to path))
                val me = repository.view("identity")
                mutable.update { it.copy(identity = me) }
                silentRefresh()
                notice("Photograph updated")
            } catch (e: Exception) { handle(e) } finally { mutable.update { it.copy(busy = false, uploadStatus = "") } }
        }
    }
}
