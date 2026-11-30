package com.example.echoremote

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF062E6F),
    background = Color.Black,
    onBackground = Color.White,
    surface = Color(0xFF1E1F22),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF2A2B2F),
    onSurfaceVariant = Color(0xFF9AA0A6)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1A73E8),
    onPrimary = Color.White,
    background = Color(0xFFF8F9FA),
    onBackground = Color(0xFF202124),
    surface = Color.White,
    onSurface = Color(0xFF202124),
    surfaceVariant = Color(0xFFE3E5E8),
    onSurfaceVariant = Color(0xFF5F6368)
)

class MainActivity : ComponentActivity() {

    private lateinit var media: MediaConnector
    private lateinit var volume: VolumeState

    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private var darkMode by mutableStateOf(true)
    private var launchOnBoot by mutableStateOf(false)
    private var showArt by mutableStateOf(true)
    /** Screen brightness 0..1 while the app is showing, or -1 to follow the system setting. */
    private var brightness by mutableFloatStateOf(-1f)
    private val homeAlias by lazy { ComponentName(this, "$packageName.HomeAlias") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Always-on display: keep the screen awake while this app is showing.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()

        darkMode = prefs.getBoolean("dark_mode", true)
        showArt = prefs.getBoolean("show_art", true)
        brightness = prefs.getFloat("brightness", -1f)
        applyBrightness()
        launchOnBoot = isDefaultHome()

        // As a home screen, Back shouldn't close the app.
        onBackPressedDispatcher.addCallback(this) {
            if (!launchOnBoot) finish()
        }
        media = MediaConnector(applicationContext)
        volume = VolumeState(applicationContext)

        setContent {
            MaterialTheme(colorScheme = if (darkMode) DarkColors else LightColors) {
                PlayerScreen(
                    media = media,
                    volume = volume,
                    darkMode = darkMode,
                    onDarkModeChange = { enabled ->
                        darkMode = enabled
                        prefs.edit { putBoolean("dark_mode", enabled) }
                    },
                    showArt = showArt,
                    onShowArtChange = { enabled ->
                        showArt = enabled
                        prefs.edit { putBoolean("show_art", enabled) }
                    },
                    brightness = if (brightness < 0f) systemBrightness() else brightness,
                    usingSystemBrightness = brightness < 0f,
                    onBrightnessChange = { value ->
                        brightness = value.coerceIn(0.02f, 1f)
                        applyBrightness()
                        prefs.edit { putFloat("brightness", brightness) }
                    },
                    onUseSystemBrightness = {
                        brightness = -1f
                        applyBrightness()
                        prefs.edit { putFloat("brightness", -1f) }
                    },
                    launchOnBoot = launchOnBoot,
                    onChooseHome = ::chooseHomeApp,
                    onOpenOtherApps = ::openOtherLauncher,
                    onGrantAccess = {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        media.start()
        volume.start()
    }

    // ---- Launch on startup (home screen mode) ----

    // ---- Brightness ----
    // Set on this app's window, so no special permission is needed. It applies while
    // Echo Remote is on screen, which is all the time when it's used as the display.

    private fun applyBrightness() {
        window.attributes = window.attributes.apply {
            screenBrightness =
                if (brightness < 0f) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else brightness
        }
    }

    private fun systemBrightness(): Float = try {
        Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
    } catch (_: Exception) {
        0.5f
    }

    /** True when Echo Remote is the current default home screen. */
    private fun isDefaultHome(): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == packageName
    }

    override fun onResume() {
        super.onResume()
        // Re-check after coming back from the home app settings.
        launchOnBoot = isDefaultHome()
    }

    /**
     * Opens Android's "Default home app" screen. Echo Remote is listed there once its
     * home-screen entry is switched on, which this does first. Pick Echo Remote to launch on
     * startup, or the normal launcher to stop.
     */
    private fun chooseHomeApp() {
        packageManager.setComponentEnabledSetting(
            homeAlias,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (_: Exception) {
            startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /** Opens the Echo's normal launcher so other apps and Settings are still reachable. */
    private fun openOtherLauncher() {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val other = packageManager.queryIntentActivities(homeIntent, 0)
            .map { it.activityInfo }
            .firstOrNull { it.packageName != packageName && it.packageName != "com.android.settings" }
        if (other != null) {
            startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .setClassName(other.packageName, other.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } else {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    override fun onStop() {
        media.stop()
        volume.stop()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}
