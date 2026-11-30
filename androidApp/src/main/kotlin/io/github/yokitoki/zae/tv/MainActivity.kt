package io.github.yokitoki.zae.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

/**
 * Точка входа приложения на Android TV.
 *
 * Экран общий (модуль `shared`); платформенная раскладка добавляется позже в M4.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ZaeTvTheme {
                TvHomeScreen()
            }
        }
    }
}
