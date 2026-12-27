package com.example.voicenotes.benchmark

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.voicenotes.data.AppColorPreference
import com.example.voicenotes.data.ThemeMode
import com.example.voicenotes.data.UserPreferencesRepository
import com.example.voicenotes.ui.theme.AIVoiceNotesTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class AsrBenchmarkActivity : AppCompatActivity() {
    @Inject lateinit var preferences: UserPreferencesRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val appearance by preferences.userPreferences.collectAsStateWithLifecycle(initialValue = null)
            AIVoiceNotesTheme(
                themeMode = appearance?.themeMode ?: ThemeMode.SYSTEM,
                appColor = appearance?.appColor ?: AppColorPreference()
            ) {
                AsrBenchmarkScreen(onBackClick = ::finish)
            }
        }
    }
}
