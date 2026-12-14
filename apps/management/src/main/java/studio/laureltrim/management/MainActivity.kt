package studio.laureltrim.management

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.HiltAndroidApp
import studio.laureltrim.data.Push
import studio.laureltrim.presentation.SalonApp
import studio.laureltrim.presentation.SalonViewModel

@HiltAndroidApp
class SalonApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Push.initialize(this, management = true)
    }
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val model: SalonViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { SalonApp(model, management = true) }
    }
}
