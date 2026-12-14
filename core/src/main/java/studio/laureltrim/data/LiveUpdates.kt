package studio.laureltrim.data

import studio.laureltrim.contract.*

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import studio.laureltrim.core.BuildConfig
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LiveUpdates @Inject constructor(private val repository: SalonRepository) : ChangeSignal {
    private val client = OkHttpClient()
    private val lastSignalMs = AtomicLong(0L)
    private val joinedOnce = AtomicBoolean(false)

    override fun changes(): Flow<Unit> {
        val fallback = flow {
            while (true) {
                delay(60_000L)
                // Silent stale-while-revalidate heartbeat; skip only if a live event just fired.
                if (System.currentTimeMillis() - lastSignalMs.get() >= 5_000L) {
                    emit(Unit)
                }
            }
        }
        val events = socket().retryWhen { cause, attempt ->
            if (cause is CancellationException) false else { delay((1000L shl attempt.coerceAtMost(5).toInt())); true }
        }
        return merge(events, fallback)
    }

    private fun socket(): Flow<Unit> = callbackFlow {
        var access = repository.accessToken()
        val topic = "realtime:studio"
        val address = BuildConfig.SUPABASE_URL.toHttpUrl().newBuilder().addPathSegments("realtime/v1/websocket")
            .addQueryParameter("apikey",BuildConfig.SUPABASE_KEY).addQueryParameter("vsn","1.0.0").build()
        val watch = obj("event" to "*","schema" to "public","table" to "salon_changes")
        val socket = client.newWebSocket(Request.Builder().url(address).build(), object : WebSocketListener() {
            override fun onOpen(socket: WebSocket, response: Response) {
                val config = obj("broadcast" to obj("self" to false),"presence" to obj("key" to ""),
                    "postgres_changes" to JSONArray().put(watch))
                socket.send(obj("topic" to topic,"event" to "phx_join","ref" to "1",
                    "payload" to obj("config" to config,"access_token" to access)).toString())
            }
            override fun onMessage(socket: WebSocket, text: String) {
                val frame=runCatching { JSONObject(text) }.getOrNull() ?: return
                when(frame.str("event")) {
                    "postgres_changes" -> {
                        lastSignalMs.set(System.currentTimeMillis())
                        trySend(Unit)
                    }
                    "phx_error", "phx_close" -> close(IOException("Realtime disconnected"))
                    "phx_reply" -> {
                        val status = frame.child("payload").str("status")
                        if (status == "error") close(IOException("Realtime unavailable"))
                        else if (status == "ok" && frame.str("topic") == topic && joinedOnce.getAndSet(true)) {
                            lastSignalMs.set(System.currentTimeMillis())
                            trySend(Unit)
                        }
                    }
                }
            }
            override fun onFailure(socket: WebSocket, t: Throwable, response: Response?) { close(t) }
            override fun onClosed(socket: WebSocket, code: Int, reason: String) { close(IOException("Realtime disconnected")) }
        })
        val heartbeat = launch {
            var sequence=2L
            while (isActive) {
                delay(25000)
                val refreshed=repository.accessToken()
                if(refreshed!=access) {
                    access=refreshed
                    socket.send(obj("topic" to topic,"event" to "access_token","payload" to obj("access_token" to access),"ref" to (sequence++).toString()).toString())
                }
                socket.send(obj("topic" to "phoenix","event" to "heartbeat","payload" to obj(),"ref" to (sequence++).toString()).toString())
            }
        }
        awaitClose { heartbeat.cancel(); socket.cancel() }
    }
}
