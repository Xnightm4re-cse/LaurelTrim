package studio.laureltrim.data

import studio.laureltrim.contract.*

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import studio.laureltrim.core.BuildConfig
import studio.laureltrim.core.R

@EntryPoint
@InstallIn(SingletonComponent::class)
interface PushDependencies { fun repository(): SalonRepository }

object Push {
    const val CHANNEL = "salon_updates"
    fun initialize(context: Context, management: Boolean) {
        val appId = if (management) BuildConfig.FIREBASE_MANAGEMENT_APP_ID else BuildConfig.FIREBASE_CUSTOMER_APP_ID
        if (listOf(appId, BuildConfig.FIREBASE_PROJECT_ID, BuildConfig.FIREBASE_API_KEY, BuildConfig.FIREBASE_SENDER_ID).any { it.isBlank() }) return
        if (FirebaseApp.getApps(context).none { it.name == FirebaseApp.DEFAULT_APP_NAME }) {
            FirebaseApp.initializeApp(context, FirebaseOptions.Builder().setApplicationId(appId).setApiKey(BuildConfig.FIREBASE_API_KEY)
                .setProjectId(BuildConfig.FIREBASE_PROJECT_ID).setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID).build())
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Salon updates", NotificationManager.IMPORTANCE_DEFAULT))
        enqueue(context)
    }
    fun enqueue(context: Context) {
        if (FirebaseApp.getApps(context).isEmpty()) return
        val work = OneTimeWorkRequestBuilder<DeviceWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(context).enqueueUniqueWork("register-salon-device", ExistingWorkPolicy.REPLACE, work)
    }
    fun repository(context: Context) = EntryPointAccessors.fromApplication(context.applicationContext, PushDependencies::class.java).repository()
}

class DeviceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = Push.repository(applicationContext)
        if (repo.vault.read() == null) return Result.success()
        return try { repo.register(FirebaseMessaging.getInstance().token.await()); Result.success() }
        catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (e is ApiError && e.status in 400..499 && e.status != 429) Result.failure() else Result.retry()
        }
    }
}

class SalonMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) { Push.enqueue(this) }
    override fun onMessageReceived(message: RemoteMessage) {
        val member = runBlocking { Push.repository(this@SalonMessagingService).vault.read()?.userId } ?: return
        if (message.data["profile_id"] != member) return
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return
        val id = message.data["notification_id"].hashCode()
        val intent = PendingIntent.getActivity(this, id, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(this, Push.CHANNEL).setSmallIcon(R.drawable.salon_mark)
            .setContentTitle("Laurel & Trim").setContentText("You have a new salon update.").setAutoCancel(true).setContentIntent(intent).build()
        getSystemService(NotificationManager::class.java).notify(id, notification)
    }
}
