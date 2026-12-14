package studio.laureltrim.data

import studio.laureltrim.contract.*

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import studio.laureltrim.domain.Session

private val Context.salonStore by preferencesDataStore("salon", corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() })
@Singleton
class Vault @Inject constructor(@ApplicationContext context: Context) {
    private val store = context.salonStore
    private val sessionKey = stringPreferencesKey("session")
    @Synchronized private fun key(): SecretKey {
        val alias = "laureltrim.session.v1"
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    suspend fun read(): Session? {
        val data = store.data.first()[sessionKey] ?: return null
        return try {
            val blob = Base64.decode(data, Base64.NO_WRAP)
            require(blob.size >= 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob.copyOfRange(0, 12)))
            val j = JSONObject(String(cipher.doFinal(blob, 12, blob.size - 12), Charsets.UTF_8))
            Session(j.getString("a"), j.getString("r"), j.getString("u"), j.getLong("e"))
        } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException) {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry("laureltrim.session.v1") }
            clear(); null
        } catch (e: java.security.GeneralSecurityException) { clear(); null }
        catch (e: IllegalArgumentException) { clear(); null }
        catch (e: org.json.JSONException) { clear(); null }
    }
    suspend fun save(s: Session) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val raw = obj("a" to s.access, "r" to s.refresh, "u" to s.userId, "e" to s.expires).toString().toByteArray()
        val value = Base64.encodeToString(cipher.iv + cipher.doFinal(raw), Base64.NO_WRAP)
        store.edit { it[sessionKey] = value }
    }
    private val deviceKey = stringPreferencesKey("registered_device")
    suspend fun registeredDevice() = store.data.first()[deviceKey]
    suspend fun rememberDevice(token: String) { store.edit { it[deviceKey] = token } }
    suspend fun clear() { store.edit { it.clear() } }

    suspend fun requestId(actor: String, action: String, input: String): Pair<String, String> {
        val digest = MessageDigest.getInstance("SHA-256").digest((actor + "|" + action + "|" + input).toByteArray())
        val hash = Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP)
        val pref = stringPreferencesKey("request." + hash)
        val values = store.edit { if (it[pref] == null) it[pref] = UUID.randomUUID().toString() }
        return hash to requireNotNull(values[pref])
    }
    suspend fun acknowledge(hash: String) { store.edit { it.remove(stringPreferencesKey("request." + hash)) } }
}
