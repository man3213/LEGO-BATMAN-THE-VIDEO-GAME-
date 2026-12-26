package com.example

import android.graphics.PixelFormat
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Process
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.data.DeviceProfileDetector
import com.example.data.LauncherRepository
import com.example.data.LegoBatmanCheck
import com.example.data.LegoBatmanValidator
import com.example.nativebridge.LibretroNative
import com.example.ui.StatusPill
import com.example.ui.VirtualPadOverlay
import com.example.ui.theme.GothamGold
import com.example.ui.theme.GothamGoldBorder
import com.example.ui.theme.GothamMidnight
import com.example.ui.theme.GothamNavy
import com.example.ui.theme.GothamSurfaceElevated
import com.example.ui.theme.GothamTextMuted
import com.example.ui.theme.GothamTextPrimary
import com.example.ui.theme.GothamTextSecondary
import com.example.ui.theme.LegoBatmanPs2Theme
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import java.io.File
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.roundToInt

class EmulationActivity : ComponentActivity() {

    companion object {
        const val EXTRA_GAME_PATH = "game_path"
        const val EXTRA_GAME_NAME = "game_name"
        const val EXTRA_GAME_TITLE = "game_title"
        const val EXTRA_RESOLUTION = "resolution"
        const val EXTRA_FRAMESKIP = "frameskip"
        const val EXTRA_ASPECT_MODE = "aspect_mode"
        const val EXTRA_RENDERING_MODE = "rendering_mode"
        const val EXTRA_LINEAR_FILTER = "linear_filter"
        const val EXTRA_HW_TRANSFORM = "hw_transform"
        const val EXTRA_VERTEX_CACHE = "vertex_cache"
        const val EXTRA_FAST_MEMORY = "fast_memory"
        const val EXTRA_DISABLE_SLOW_EFFECTS = "disable_slow_effects"
        const val EXTRA_LAZY_TEX_CACHE = "lazy_tex_cache"
        const val EXTRA_SW_SKINNING = "sw_skinning"
        const val EXTRA_CACHE_ISO = "cache_iso"
        const val EXTRA_DEVICE_TIER = "device_tier"
        const val EXTRA_ACTIVE_BIOS = "active_bios"
        const val EXTRA_SHOW_FPS = "show_fps"
        const val EXTRA_VIRTUAL_PAD = "virtual_pad"
        const val EXTRA_PAD_OPACITY = "pad_opacity"
        const val EXTRA_PAD_SCALE = "pad_scale"
        const val EXTRA_HAPTIC = "haptic_feedback"
        const val EXTRA_PREVIEW_MODE = "preview_mode"
    }

    private var glView: GLSurfaceView? = null
    private var engineRunning = false
    private var isMenuOpen = false
    private var analogL2Pressed = false
    private var analogR2Pressed = false
    private var onMenuToggleRequested: (() -> Unit)? = null
    private var onInputPreviewUpdate: ((String) -> Unit)? = null

    private var fpsFrameCount = 0
    private var fpsLastTimeNs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setBackgroundDrawable(null)
        hideSystemBars()

        val previewMode = intent.getBooleanExtra(EXTRA_PREVIEW_MODE, false)
        val gamePath = intent.getStringExtra(EXTRA_GAME_PATH) ?: ""
        val gameName = intent.getStringExtra(EXTRA_GAME_NAME) ?: "lego_batman_ps2.iso"
        val gameTitle = intent.getStringExtra(EXTRA_GAME_TITLE) ?: "LEGO Batman PS2"
        val resolution = intent.getStringExtra(EXTRA_RESOLUTION) ?: "640x448"
        val frameskip = intent.getStringExtra(EXTRA_FRAMESKIP) ?: "auto"
        val aspectMode = intent.getIntExtra(EXTRA_ASPECT_MODE, 0)
        val linearFilter = intent.getBooleanExtra(EXTRA_LINEAR_FILTER, true)
        val hwTransform = intent.getBooleanExtra(EXTRA_HW_TRANSFORM, true)
        val disableSlowEffects = intent.getBooleanExtra(EXTRA_DISABLE_SLOW_EFFECTS, true)
        val activeBios = intent.getStringExtra(EXTRA_ACTIVE_BIOS) ?: ""
        val initialShowFps = intent.getBooleanExtra(EXTRA_SHOW_FPS, true)
        val initialVirtualPad = intent.getBooleanExtra(EXTRA_VIRTUAL_PAD, true)
        val padOpacity = intent.getFloatExtra(EXTRA_PAD_OPACITY, 0.72f)
        val padScale = intent.getFloatExtra(EXTRA_PAD_SCALE, 1.0f)
        val hapticEnabled = intent.getBooleanExtra(EXTRA_HAPTIC, true)

        val repo = LauncherRepository(applicationContext)
        val deviceProfile = DeviceProfileDetector.detect(applicationContext)
        val hasBios = repo.hasValidMainBios()
        val coreFile = repo.resolveBestPs2Core(hasBios)
        val saveStateFile = repo.getSaveStateFile(gameName)

        if (!previewMode && gamePath.isNotBlank() && File(gamePath).exists()) {
            val check = LegoBatmanValidator.validateFile(File(gamePath), gameName)
            if (check !is LegoBatmanCheck.Valid) {
                val msg = (check as? LegoBatmanCheck.Rejected)?.reason
                    ?: "Diblokir: Port ini khusus LEGO Batman: The Videogame PS2 (SLUS-21785 / SLES-55135 / SLPS-25908)."
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                finish()
                return
            }
        }

        val canRunNative = !previewMode &&
            LibretroNative.isBridgeAvailable &&
            coreFile != null &&
            gamePath.isNotBlank() &&
            File(gamePath).exists()

        val coreLabel = when {
            coreFile == null -> ""
            coreFile.name.contains("pcee2", ignoreCase = true) -> "PCEE2"
            coreFile.name.contains("pcsx2", ignoreCase = true) -> "PCSX2"
            coreFile.name.contains("play", ignoreCase = true) -> "PLAY! HLE"
            else -> "PS2"
        }

        if (canRunNative && coreFile != null) {
            try {
                engineRunning = true
                val (resW, resH) = parseResolution(resolution)
                // Always reserve at least 640x512 so PAL/interlaced PS2 frames never clip
                val fboW = resW.coerceAtLeast(640).coerceAtMost(deviceProfile.recommendedFboWidth.coerceAtLeast(640))
                val fboH = resH.coerceAtLeast(512).coerceAtMost(deviceProfile.recommendedFboHeight.coerceAtLeast(512))
                val upscaleInt = when {
                    resW >= 1920 -> 3
                    resW >= 1280 -> 2
                    else -> 1
                }
                val isLowTier = deviceProfile.tier == com.example.data.DeviceTier.LOW
                val biosToUse = activeBios.ifBlank {
                    repo.listBiosFiles().firstOrNull { it.isMainRom }?.name.orEmpty()
                }

                // Write tuned ARM64 PCSX2.ini consumed by PCEE2 for MTVU, accurate blending, and AutoFlush
                repo.writePs2IniConfig(
                    upscaleMultiplier = upscaleInt,
                    aspectMode = aspectMode,
                    linearFilter = linearFilter,
                    hwTransform = hwTransform,
                    disableSlowEffects = disableSlowEffects,
                    isLowTier = isLowTier,
                    frameskip = frameskip,
                    biosFileName = biosToUse
                )

                LibretroNative.setMaxFboSize(fboW, fboH)
                LibretroNative.configure(
                    corePath = coreFile.absolutePath,
                    gamePath = gamePath,
                    systemDir = repo.getSystemDir().absolutePath,
                    saveDir = repo.getSavesDir().absolutePath,
                    aspectMode = aspectMode,
                    linearFilter = linearFilter
                )

                val pcsx2ResMult = "${upscaleInt}x"
                // Play! core only exposes 1x | 2x | 4x | 8x (3x does not exist in Play!)
                val playResMult = if (resW >= 1280) "2x" else "1x"

                // Configure Play! (HLE ARM64 fallback) core options
                LibretroNative.setCoreVar("play_res_multi", playResMult)
                LibretroNative.setCoreVar("play_bilinear_filtering", if (linearFilter) "enabled" else "disabled")
                LibretroNative.setCoreVar("play_presentation_mode", "Fit Screen")

                // Configure PCEE2 / PCSX2 ARM64 core options (fixes black alpha boxes & boosts MTVU speed)
                if (biosToUse.isNotBlank()) {
                    LibretroNative.setCoreVar("pcsx2_bios", biosToUse)
                }
                LibretroNative.setCoreVar("pcsx2_fastboot", "enabled")
                LibretroNative.setCoreVar("pcsx2_fast_boot", "enabled")
                LibretroNative.setCoreVar("pcsx2_upscale_multiplier", pcsx2ResMult)
                LibretroNative.setCoreVar("pcsx2_enable_hw_hacks", "enabled")
                LibretroNative.setCoreVar("pcsx2_auto_flush", "enabled")
                LibretroNative.setCoreVar("pcsx2_half_pixel_offset", "disabled")
                LibretroNative.setCoreVar("pcsx2_mtvu", "enabled")
                LibretroNative.setCoreVar("pcsx2_renderer", if (hwTransform) "OpenGL" else "Software")
                LibretroNative.setCoreVar("pcsx2_bilinear_filtering", if (linearFilter) "bilinear" else "nearest")
                LibretroNative.setCoreVar("pcsx2_ee_cycle_rate", if (isLowTier && disableSlowEffects) "-1" else "0")
                LibretroNative.setCoreVar("pcsx2_ee_cycle_skip", if (frameskip == "2") "1" else "0")
                LibretroNative.setCoreVar("pcsx2_speedhacks_presets", if (isLowTier) "2" else "1")
                LibretroNative.setCoreVar("pcsx2_mipmapping", "basic")
                LibretroNative.setCoreVar("pcsx2_mipmap", "basic")
                LibretroNative.setCoreVar("pcsx2_fxaa", "disabled")
                LibretroNative.setCoreVar("pcsx2_anisotropic_filter", "0")
                LibretroNative.setCoreVar(
                    "pcsx2_blending_accuracy",
                    if (isLowTier && disableSlowEffects) "basic" else "medium"
                )
                LibretroNative.setCoreVar("pcsx2_widescreen_hint", if (aspectMode == 0) "enabled" else "disabled")
            } catch (t: Throwable) {
                engineRunning = false
                Toast.makeText(
                    this,
                    "Gagal menyiapkan engine PS2 native: ${t.localizedMessage ?: "error"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        setContent {
            LegoBatmanPs2Theme {
                var showPad by remember { mutableStateOf(initialVirtualPad) }
                var showFps by remember { mutableStateOf(initialShowFps) }
                var showMenu by remember { mutableStateOf(false) }
                var currentFps by remember { mutableIntStateOf(0) }
                var lastInputLabel by remember { mutableStateOf("Sentuh tombol atau analog untuk menguji") }

                onMenuToggleRequested = {
                    val next = !showMenu
                    showMenu = next
                    isMenuOpen = next
                    if (engineRunning) LibretroNative.setPaused(next)
                }
                onInputPreviewUpdate = { label -> lastInputLabel = label }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                ) {
                    if (canRunNative && engineRunning) {
                        EmulationSurface(
                            glesMajor = deviceProfile.glesMajor,
                            onViewCreated = { glView = it },
                            onFpsMeasured = { measured ->
                                if (showFps) currentFps = measured
                            },
                            onFatalError = { err ->
                                Toast.makeText(
                                    this@EmulationActivity,
                                    if (err.isNotBlank()) err else "Gagal memuat game PS2!",
                                    Toast.LENGTH_LONG
                                ).show()
                                finish()
                            }
                        )
                    } else {
                        Image(
                            painter = painterResource(R.drawable.img_bg_launcher),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha(0.32f)
                        )
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 48.dp)
                                .background(GothamMidnight.copy(alpha = 0.85f), RoundedCornerShape(20.dp))
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            StatusPill(
                                label = if (previewMode) "PREVIEW KONTROL PS2" else "CORE PS2 BELUM DIRAKIT",
                                color = if (previewMode) StatusInfo else StatusWarning
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = gameTitle,
                                style = MaterialTheme.typography.titleLarge,
                                color = GothamGold,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.engine_missing_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = GothamTextSecondary,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = lastInputLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusSuccess,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = { finish() },
                                border = BorderStroke(1.dp, GothamGoldBorder),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("back_to_launcher_button")
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = GothamGold)
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.action_exit_launcher), color = GothamGold)
                            }
                        }
                    }

                    if (showPad) {
                        VirtualPadOverlay(
                            opacity = padOpacity,
                            scale = padScale,
                            hapticEnabled = hapticEnabled,
                            onButton = { id, pressed ->
                                if (engineRunning) {
                                    LibretroNative.setButton(id, pressed)
                                } else {
                                    onInputPreviewUpdate?.invoke("Tombol ID $id: ${if (pressed) "DITEKAN" else "DILEPAS"}")
                                }
                            },
                            onAnalog = { x, y ->
                                if (engineRunning) {
                                    LibretroNative.setAnalog(x, y)
                                } else if (x != 0 || y != 0) {
                                    onInputPreviewUpdate?.invoke("Analog Kiri: X=$x, Y=$y")
                                }
                            }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (showFps && engineRunning) {
                            val badgeText = if (coreLabel.isNotEmpty()) "$currentFps FPS • $coreLabel" else "$currentFps FPS"
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = GothamMidnight.copy(alpha = 0.72f),
                                border = BorderStroke(
                                    1.dp,
                                    if (coreLabel == "PLAY! HLE") StatusWarning else GothamGoldBorder
                                )
                            ) {
                                Text(
                                    text = badgeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (currentFps >= 50) StatusSuccess else GothamGold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                if (engineRunning) LibretroNative.setPaused(true)
                                isMenuOpen = true
                                showMenu = true
                            },
                            modifier = Modifier
                                .background(GothamMidnight.copy(alpha = 0.72f), RoundedCornerShape(50))
                                .testTag("emulation_menu_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Menu,
                                contentDescription = stringResource(R.string.cd_menu),
                                tint = GothamGold
                            )
                        }
                    }

                    if (showMenu) {
                        AlertDialog(
                            onDismissRequest = {
                                showMenu = false
                                isMenuOpen = false
                                if (engineRunning) LibretroNative.setPaused(false)
                            },
                            containerColor = GothamSurfaceElevated,
                            title = {
                                Text(
                                    text = gameTitle,
                                    color = GothamGold,
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = showPad, onCheckedChange = { showPad = it })
                                        Text("Tampilkan Tombol Sentuh", color = GothamTextPrimary)
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = showFps, onCheckedChange = { showFps = it })
                                        Text("Tampilkan FPS Overlay", color = GothamTextPrimary)
                                    }
                                    if (engineRunning) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    val ok = LibretroNative.saveState(saveStateFile.absolutePath)
                                                    Toast.makeText(
                                                        this@EmulationActivity,
                                                        if (ok) "State tersimpan!" else "Gagal menyimpan state",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                },
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(stringResource(R.string.action_save_state))
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val ok = LibretroNative.loadState(saveStateFile.absolutePath)
                                                    Toast.makeText(
                                                        this@EmulationActivity,
                                                        if (ok) "State dimuat!" else "Belum ada save state",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                },
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(stringResource(R.string.action_load_state))
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                LibretroNative.resetGame()
                                                showMenu = false
                                                isMenuOpen = false
                                                LibretroNative.setPaused(false)
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(stringResource(R.string.action_reset_game))
                                        }
                                    } else {
                                        Text(
                                            text = "Catatan: Save State, Load State, dan Reset aktif otomatis setelah APK dibangun via GitHub Actions.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = GothamTextMuted
                                        )
                                    }
                                }
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        showMenu = false
                                        isMenuOpen = false
                                        if (engineRunning) LibretroNative.setPaused(false)
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = GothamGold, contentColor = GothamNavy)
                                ) {
                                    Text(stringResource(R.string.action_resume))
                                }
                            },
                            dismissButton = {
                                OutlinedButton(onClick = {
                                    isMenuOpen = false
                                    finish()
                                }) {
                                    Text(stringResource(R.string.action_exit_launcher), color = GothamTextSecondary)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {
            onMenuToggleRequested?.invoke()
            return true
        }
        val retroId = mapKeyToRetroId(keyCode)
        if (retroId >= 0) {
            if (engineRunning) LibretroNative.setButton(retroId, true)
            else onInputPreviewUpdate?.invoke("Gamepad tombol ID $retroId: DITEKAN")
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val retroId = mapKeyToRetroId(keyCode)
        if (retroId >= 0) {
            if (engineRunning) LibretroNative.setButton(retroId, false)
            else onInputPreviewUpdate?.invoke("Gamepad tombol ID $retroId: DILEPAS")
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if ((event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK &&
            event.action == MotionEvent.ACTION_MOVE
        ) {
            val lx = deadzone(event.getAxisValue(MotionEvent.AXIS_X))
            val ly = deadzone(event.getAxisValue(MotionEvent.AXIS_Y))
            val ax = (lx * 32767f).roundToInt()
            val ay = (ly * 32767f).roundToInt()

            val rx = deadzone(
                event.getAxisValue(MotionEvent.AXIS_Z).takeIf { abs(it) > 0.01f }
                    ?: event.getAxisValue(MotionEvent.AXIS_RX)
            )
            val ry = deadzone(
                event.getAxisValue(MotionEvent.AXIS_RZ).takeIf { abs(it) > 0.01f }
                    ?: event.getAxisValue(MotionEvent.AXIS_RY)
            )
            val rAx = (rx * 32767f).roundToInt()
            val rAy = (ry * 32767f).roundToInt()

            val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)

            val lTrigger = event.getAxisValue(MotionEvent.AXIS_LTRIGGER)
                .coerceAtLeast(event.getAxisValue(MotionEvent.AXIS_BRAKE))
            val rTrigger = event.getAxisValue(MotionEvent.AXIS_RTRIGGER)
                .coerceAtLeast(event.getAxisValue(MotionEvent.AXIS_GAS))

            val l2Now = lTrigger > 0.35f
            val r2Now = rTrigger > 0.35f

            if (engineRunning) {
                LibretroNative.setAnalog(ax, ay)
                LibretroNative.setRightAnalog(rAx, rAy)
                LibretroNative.setButton(LibretroNative.BTN_LEFT, hatX < -0.5f)
                LibretroNative.setButton(LibretroNative.BTN_RIGHT, hatX > 0.5f)
                LibretroNative.setButton(LibretroNative.BTN_UP, hatY < -0.5f)
                LibretroNative.setButton(LibretroNative.BTN_DOWN, hatY > 0.5f)
                if (l2Now != analogL2Pressed) {
                    analogL2Pressed = l2Now
                    LibretroNative.setButton(LibretroNative.BTN_L2, l2Now)
                }
                if (r2Now != analogR2Pressed) {
                    analogR2Pressed = r2Now
                    LibretroNative.setButton(LibretroNative.BTN_R2, r2Now)
                }
            } else {
                onInputPreviewUpdate?.invoke("Gamepad Analog: L=(%.2f, %.2f) R=(%.2f, %.2f)".format(lx, ly, rx, ry))
            }
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    private fun parseResolution(resolution: String): Pair<Int, Int> {
        val parts = resolution.lowercase().split('x')
        val w = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 640
        val h = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 448
        return w.coerceIn(640, 1920) to h.coerceIn(448, 1536)
    }

    private fun deadzone(v: Float): Float = if (abs(v) < 0.08f) 0f else v.coerceIn(-1f, 1f)

    private fun mapKeyToRetroId(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> LibretroNative.BTN_CROSS
        KeyEvent.KEYCODE_BUTTON_X -> LibretroNative.BTN_SQUARE
        KeyEvent.KEYCODE_BUTTON_SELECT -> LibretroNative.BTN_SELECT
        KeyEvent.KEYCODE_BUTTON_START -> LibretroNative.BTN_START
        KeyEvent.KEYCODE_DPAD_UP -> LibretroNative.BTN_UP
        KeyEvent.KEYCODE_DPAD_DOWN -> LibretroNative.BTN_DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> LibretroNative.BTN_LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> LibretroNative.BTN_RIGHT
        KeyEvent.KEYCODE_BUTTON_B -> LibretroNative.BTN_CIRCLE
        KeyEvent.KEYCODE_BUTTON_Y -> LibretroNative.BTN_TRIANGLE
        KeyEvent.KEYCODE_BUTTON_L1 -> LibretroNative.BTN_L
        KeyEvent.KEYCODE_BUTTON_R1 -> LibretroNative.BTN_R
        KeyEvent.KEYCODE_BUTTON_L2 -> LibretroNative.BTN_L2
        KeyEvent.KEYCODE_BUTTON_R2 -> LibretroNative.BTN_R2
        KeyEvent.KEYCODE_BUTTON_THUMBL -> LibretroNative.BTN_L3
        KeyEvent.KEYCODE_BUTTON_THUMBR -> LibretroNative.BTN_R3
        else -> -1
    }

    override fun onPause() {
        super.onPause()
        if (engineRunning) LibretroNative.setPaused(true)
        glView?.onPause()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        glView?.onResume()
        if (engineRunning && !isMenuOpen) LibretroNative.setPaused(false)
    }

    @Composable
    private fun EmulationSurface(
        glesMajor: Int,
        onViewCreated: (GLSurfaceView) -> Unit,
        onFpsMeasured: (Int) -> Unit,
        onFatalError: (String) -> Unit
    ) {
        val currentOnFpsMeasured by rememberUpdatedState(onFpsMeasured)
        val currentOnFatalError by rememberUpdatedState(onFatalError)
        val currentOnViewCreated by rememberUpdatedState(onViewCreated)
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                GLSurfaceView(ctx).apply {
                    setEGLContextClientVersion(glesMajor)
                    holder.setFormat(PixelFormat.RGBA_8888)
                    setEGLConfigChooser(TrueColorConfigChooser(glesMajor))
                    preserveEGLContextOnPause = true
                    setRenderer(object : GLSurfaceView.Renderer {
                        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                            fpsFrameCount = 0
                            fpsLastTimeNs = 0L
                            try {
                                Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
                            } catch (_: Throwable) {
                            }
                            val ok = LibretroNative.onSurfaceCreated()
                            if (!ok) {
                                val err = LibretroNative.getLastError()
                                runOnUiThread { currentOnFatalError(err) }
                            }
                        }

                        override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
                            LibretroNative.onSurfaceChanged(w, h)
                        }

                        override fun onDrawFrame(gl: GL10?) {
                            val emulated = LibretroNative.onDrawFrame()
                            val now = System.nanoTime()
                            if (fpsLastTimeNs == 0L) fpsLastTimeNs = now
                            if (emulated) fpsFrameCount++
                            val elapsed = now - fpsLastTimeNs
                            if (elapsed >= 1_000_000_000L) {
                                val measured = (fpsFrameCount * 1_000_000_000L / elapsed).toInt()
                                fpsFrameCount = 0
                                fpsLastTimeNs = now
                                runOnUiThread { currentOnFpsMeasured(measured) }
                            }
                        }
                    })
                    renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                    currentOnViewCreated(this)
                }
            }
        )
    }

    /**
     * Picks an 8-bit-per-channel true-color EGL config with zero window depth/stencil
     * to eliminate 16-bit RGB_565 color banding and save TBDR memory bandwidth (the core
     * owns depth/stencil on its offscreen FBO). Safely falls back on unusual GPUs.
     */
    private class TrueColorConfigChooser(private val glesMajor: Int) : GLSurfaceView.EGLConfigChooser {
        override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
            val renderableType = if (glesMajor >= 3) 0x00000040 else 0x00000004
            val candidates = listOf(
                intArrayOf(8, 8, 8, 8, 0, 0),
                intArrayOf(8, 8, 8, 0, 0, 0),
                intArrayOf(8, 8, 8, 8, 16, 0),
                intArrayOf(5, 6, 5, 0, 0, 0)
            )
            val numConfig = IntArray(1)
            val configs = arrayOfNulls<EGLConfig>(1)
            for (spec in candidates) {
                val attribs = intArrayOf(
                    EGL10.EGL_RENDERABLE_TYPE, renderableType,
                    EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                    EGL10.EGL_RED_SIZE, spec[0],
                    EGL10.EGL_GREEN_SIZE, spec[1],
                    EGL10.EGL_BLUE_SIZE, spec[2],
                    EGL10.EGL_ALPHA_SIZE, spec[3],
                    EGL10.EGL_DEPTH_SIZE, spec[4],
                    EGL10.EGL_STENCIL_SIZE, spec[5],
                    EGL10.EGL_NONE
                )
                if (egl.eglChooseConfig(display, attribs, configs, 1, numConfig) && numConfig[0] > 0) {
                    val chosen = configs[0]
                    if (chosen != null) return chosen
                }
            }
            val fallbackAttribs = intArrayOf(
                EGL10.EGL_RENDERABLE_TYPE, renderableType,
                EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                EGL10.EGL_NONE
            )
            if (egl.eglChooseConfig(display, fallbackAttribs, configs, 1, numConfig) && numConfig[0] > 0) {
                val chosen = configs[0]
                if (chosen != null) return chosen
            }
            throw IllegalArgumentException("No compatible EGLConfig found for PS2 renderer")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isMenuOpen = false
        if (engineRunning) {
            engineRunning = false
            LibretroNative.setPaused(true)
            glView?.onPause()
            LibretroNative.shutdown()
        }
        glView = null
    }
}
