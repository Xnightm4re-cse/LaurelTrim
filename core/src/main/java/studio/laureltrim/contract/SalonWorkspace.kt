package studio.laureltrim.contract

import kotlinx.coroutines.flow.Flow
import org.json.JSONObject
import studio.laureltrim.domain.Session

/** Account and staff workspace projections are permission-filtered by the server. */
interface SalonWorkspace {
    val configured: Boolean
    suspend fun currentSession(): Session?
    suspend fun authenticate(mode: String, email: String, password: String, name: String, code: String): Boolean
    suspend fun logout()
    suspend fun view(section: String, input: JSONObject = obj()): JSONObject
    suspend fun command(action: String, input: JSONObject): JSONObject
    suspend fun imageUrl(path: String): String
    suspend fun upload(path: String, bytes: ByteArray, mime: String)
}

interface ChangeSignal { fun changes(): Flow<Unit> }

class ApiError(val status: Int, message: String, val code: String = "") : Exception(message)
