package studio.laureltrim.contract

import org.json.JSONArray
import org.json.JSONObject

fun obj(vararg pairs: Pair<String, Any?>): JSONObject = JSONObject().apply {
    pairs.forEach { (key, value) -> if (value != null) put(key, value) }
}
fun JSONObject.str(key: String, fallback: String = ""): String = if (isNull(key)) fallback else optString(key, fallback)
fun JSONObject.child(key: String): JSONObject = optJSONObject(key) ?: JSONObject()
fun JSONObject.rows(key: String): List<JSONObject> = optJSONArray(key)?.objects().orEmpty()
fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
fun JSONObject.strings(key: String): List<String> = optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()

/** Deterministic, key-sorted JSON serialization for cache keys and compose stability keys. */
fun canonicalJson(value: Any?): String = when (value) {
    null, JSONObject.NULL -> "null"
    is JSONObject -> {
        val sortedKeys = buildList {
            val it = value.keys()
            while (it.hasNext()) add(it.next())
        }.sorted()
        sortedKeys.joinToString(prefix = "{", postfix = "}") { k ->
            JSONObject.quote(k) + ":" + canonicalJson(value.opt(k))
        }
    }
    is JSONArray -> (0 until value.length()).joinToString(prefix = "[", postfix = "]") { idx ->
        canonicalJson(value.opt(idx))
    }
    is String -> JSONObject.quote(value)
    is Number, is Boolean -> value.toString()
    else -> JSONObject.quote(value.toString())
}
