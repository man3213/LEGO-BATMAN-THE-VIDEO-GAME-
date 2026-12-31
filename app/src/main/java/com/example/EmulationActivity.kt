package com.example

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.view.PixelCopy
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface as M3Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import com.example.data.BlendingAccuracyMode
import com.example.data.ColorPreset
import com.example.data.DeviceProfileDetector
import com.example.data.DeviceTier
import com.example.data.HwDownloadMode
import com.example.data.LauncherRepository
import com.example.data.LegoBatmanCheck
import com.example.data.LegoBatmanValidator
import com.example.data.Ps2RegionDetector
import com.example.data.RenderBackendMode
import com.example.data.ThermalStateLabel
import com.example.nativebridge.LibretroNative
import com.example.ui.SaveStateSlotsPanel
import com.example.ui.StatusPill
import com.example.ui.VirtualPadOverlay
import com.example.ui.theme.GothamGold
import com.example.ui.theme.GothamGoldBorder
import com.example.ui.theme.GothamGoldContainer
import com.example.ui.theme.GothamMidnight
import com.example.ui.theme.GothamNavy
import com.example.ui.theme.GothamSurfaceElevated
import com.example.ui.theme.GothamTextMuted
import com.example.ui.theme.GothamTextPrimary
import com.example.ui.theme.GothamTextSecondary
import com.example.ui.theme.LegoBatmanPs2Theme
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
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
        const val EXTRA_BACKEND_MODE = "backend_mode"
        const val EXTRA_RESOLUTION = "resolution"
        const val EXTRA_FRAMESKIP = "frameskip"
        const val EXTRA_ASPECT_MODE = "aspect_mode"
        const val EXTRA_RENDERING_MODE = "rendering_mode"
        const val EXTRA_BLENDING_ACCURACY = "blending_accuracy"
        const val EXTRA_HW_DOWNLOAD_MODE = "hw_download_mode"
        const val EXTRA_AUTO_FLUSH = "auto_flush"
        const val EXTRA_HALF_PIXEL_OFFSET = "half_pixel_offset"
        const val EXTRA_LINEAR_FILTER = "linear_filter"
        const val EXTRA_HW_TRANSFORM = "hw_transform"
        const val EXTRA_VERTEX_CACHE = "vertex_cache"
        const val EXTRA_FAST_MEMORY = "fast_memory"
        const val EXTRA_DISABLE_SLOW_EFFECTS = "disable_slow_effects"
        const val EXTRA_LAZY_TEX_CACHE = "lazy_tex_cache"
        const val EXTRA_SW_SKINNING = "sw_skinning"
        const val EXTRA_CACHE_ISO = "cache_iso"
        const val EXTRA_ENABLE_SHADER_CACHE = "enable_shader_cache"
        const val EXTRA_SYNC_REFRESH_RATE = "sync_refresh_rate"
        const val EXTRA_THERMAL_PROTECTION = "thermal_protection"
        const val EXTRA_ALLOW_HLE_FALLBACK = "allow_hle_fallback"
        const val EXTRA_BRIGHTNESS = "color_brightness"
        const val EXTRA_CONTRAST = "color_contrast"
        const val EXTRA_GAMMA = "color_gamma"
        const val EXTRA_SATURATION = "color_saturation"
        const val EXTRA_EXPAND_TV_RANGE = "color_expand_tv"
        const val EXTRA_SWAP_RB = "color_swap_rb"
        const val EXTRA_REGION_SERIAL = "region_serial"
        const val EXTRA_REGION_VSYNC_HZ = "region_vsync_hz"
        const val EXTRA_DEVICE_TIER = "device_tier"
        const val EXTRA_ACTIVE_BIOS = "active_bios"
        const val EXTRA_SHOW_FPS = "show_fps"
        const val EXTRA_VIRTUAL_PAD = "virtual_pad"
        const val EXTRA_PAD_OPACITY = "pad_opacity"
        const val EXTRA_PAD_SCALE = "pad_scale"
        const val EXTRA_HAPTIC = "haptic_feedback"
        const val EXTRA_PREVIEW_MODE = "preview_mode"

        private const val BACKEND_VULKAN = "VULKAN"
        private const val BACKEND_GLES = "GLES"
    }

    private var glView: GLSurfaceView? = null
    private var vulkanView: SurfaceView? = null
    private var vulkanRunner: VulkanRenderRunner? = null
    private var engineRunning = false
    private var activityPaused = false
    private var isMenuOpen = false
    private var analogL2Pressed = false
    private var analogR2Pressed = false
    private var onMenuToggleRequested: (() -> Unit)? = null
    private var onInputPreviewUpdate: ((String) -> Unit)? = null
    private var onThermalChangedUi: ((ThermalStateLabel) -> Unit)? = null
    private var thermalListener: Any? = null

    private var fpsFrameCount = 0
    private var fpsLastTimeNs = 0L

    @OptIn(ExperimentalLayoutApi::class)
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
        val backendMode = intent.getStringExtra(EXTRA_BACKEND_MODE)?.let { name ->
            RenderBackendMode.entries.firstOrNull { it.name == name }
        } ?: RenderBackendMode.AUTO_VULKAN
        val resolution = intent.getStringExtra(EXTRA_RESOLUTION) ?: "640x448"
        val frameskip = intent.getStringExtra(EXTRA_FRAMESKIP) ?: "auto"
        val aspectMode = intent.getIntExtra(EXTRA_ASPECT_MODE, 0)
        val blendingAccuracy = intent.getStringExtra(EXTRA_BLENDING_ACCURACY)?.let { name ->
            BlendingAccuracyMode.entries.firstOrNull { it.name == name }
        } ?: BlendingAccuracyMode.MEDIUM
        val hwDownloadMode = intent.getStringExtra(EXTRA_HW_DOWNLOAD_MODE)?.let { name ->
            HwDownloadMode.entries.firstOrNull { it.name == name }
        } ?: HwDownloadMode.ACCURATE
        val autoFlush = intent.getBooleanExtra(EXTRA_AUTO_FLUSH, true)
        val halfPixelOffset = intent.getBooleanExtra(EXTRA_HALF_PIXEL_OFFSET, false)
        val linearFilter = intent.getBooleanExtra(EXTRA_LINEAR_FILTER, true)
        val hwTransform = intent.getBooleanExtra(EXTRA_HW_TRANSFORM, true)
        val fastMemoryRequested = intent.getBooleanExtra(EXTRA_FAST_MEMORY, true)
        val disableSlowEffects = intent.getBooleanExtra(EXTRA_DISABLE_SLOW_EFFECTS, true)
        val enableShaderCache = intent.getBooleanExtra(EXTRA_ENABLE_SHADER_CACHE, true)
        val syncRefreshRate = intent.getBooleanExtra(EXTRA_SYNC_REFRESH_RATE, true)
        val thermalProtection = intent.getBooleanExtra(EXTRA_THERMAL_PROTECTION, true)
        val initBrightness = intent.getFloatExtra(EXTRA_BRIGHTNESS, 0.0f)
        val initContrast = intent.getFloatExtra(EXTRA_CONTRAST, 1.0f)
        val initGamma = intent.getFloatExtra(EXTRA_GAMMA, 1.0f)
        val initSaturation = intent.getFloatExtra(EXTRA_SATURATION, 1.0f)
        val initExpandTv = intent.getBooleanExtra(EXTRA_EXPAND_TV_RANGE, false)
        val initSwapRB = intent.getBooleanExtra(EXTRA_SWAP_RB, false)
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
        val regionProfile = Ps2RegionDetector.detectFromNameAndFile(gameName, gamePath.ifBlank { null })
        val overrideHz = intent.getDoubleExtra(EXTRA_REGION_VSYNC_HZ, 0.0)
        val targetVsyncHz = if (overrideHz in 45.0..65.0) overrideHz else regionProfile.region.targetVsyncHz
        val regionSerial = intent.getStringExtra(EXTRA_REGION_SERIAL).orEmpty().ifBlank { regionProfile.serial }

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

        val (resW, resH) = parseResolution(resolution)
        val fboW = resW.coerceAtLeast(640).coerceAtMost(deviceProfile.recommendedFboWidth.coerceAtLeast(640))
        val fboH = resH.coerceAtLeast(512).coerceAtMost(deviceProfile.recommendedFboHeight.coerceAtLeast(512))
        val upscaleInt = when {
            resW >= 1920 -> 3
            resW >= 1280 -> 2
            else -> 1
        }
        val isLowTier = deviceProfile.tier == DeviceTier.LOW
        val effectiveFastmem = fastMemoryRequested && deviceProfile.fastmemSafe
        val biosToUse = activeBios.ifBlank {
            repo.listBiosFiles().firstOrNull { it.isMainRom }?.name.orEmpty()
        }

        val vkLoaderReady = if (canRunNative) {
            try {
                LibretroNative.isVulkanLoaderAvailable()
            } catch (_: Throwable) {
                false
            }
        } else {
            false
        }
        val wantsVulkan = hwTransform && when (backendMode) {
            RenderBackendMode.FORCE_VULKAN -> true
            RenderBackendMode.FORCE_GLES -> false
            RenderBackendMode.AUTO_VULKAN -> deviceProfile.supportsVulkan11 && vkLoaderReady
        }
        val initialBackend = if (wantsVulkan) BACKEND_VULKAN else BACKEND_GLES

        fun writeIniForBackend(useVulkan: Boolean) {
            repo.writePs2IniConfig(
                useVulkan = useVulkan,
                upscaleMultiplier = upscaleInt,
                aspectMode = aspectMode,
                linearFilter = linearFilter,
                hwTransform = hwTransform,
                disableSlowEffects = disableSlowEffects,
                isLowTier = isLowTier,
                frameskip = frameskip,
                biosFileName = biosToUse,
                blendingAccuracy = blendingAccuracy,
                hwDownloadMode = hwDownloadMode,
                autoFlush = autoFlush,
                halfPixelOffset = halfPixelOffset,
                fastMemory = effectiveFastmem,
                enableShaderCache = enableShaderCache,
                enablePatches = true,
                regionSerial = regionSerial
            )
        }

        fun pushAllCoreOptions(useVulkan: Boolean) {
            LibretroNative.setPreferredBackend(useVulkan)
            LibretroNative.setTargetFpsOverride(targetVsyncHz)
            LibretroNative.updateColorOptions(
                initBrightness,
                initContrast,
                initGamma,
                initSaturation,
                initExpandTv,
                initSwapRB
            )
            LibretroNative.setMaxFboSize(fboW, fboH)

            val pcsx2ResMult = "${upscaleInt}x"
            // Play! core only exposes 1x | 2x | 4x | 8x
            val playResMult = if (resW >= 1280) "2x" else "1x"

            // Play! (optional HLE fallback)
            LibretroNative.setCoreVar("play_res_multi", playResMult)
            LibretroNative.setCoreVar("play_bilinear_filtering", if (linearFilter) "enabled" else "disabled")
            LibretroNative.setCoreVar("play_presentation_mode", "Fit Screen")

            // PCEE2 / PCSX2 ARM64 core options
            val rendererName = when {
                !hwTransform -> "Software"
                useVulkan -> "Vulkan"
                else -> "OpenGL"
            }
            val effectiveBlendCore = if (isLowTier && disableSlowEffects && blendingAccuracy.iniValue > 1) {
                BlendingAccuracyMode.BASIC.coreValue
            } else {
                blendingAccuracy.coreValue
            }
            if (biosToUse.isNotBlank()) {
                LibretroNative.setCoreVar("pcsx2_bios", biosToUse)
            }
            LibretroNative.setCoreVar("pcsx2_fastboot", "enabled")
            LibretroNative.setCoreVar("pcsx2_fast_boot", "enabled")
            LibretroNative.setCoreVar("pcsx2_upscale_multiplier", pcsx2ResMult)
            LibretroNative.setCoreVar("pcsx2_enable_hw_hacks", "enabled")
            LibretroNative.setCoreVar("pcsx2_auto_flush", if (autoFlush) "enabled" else "disabled")
            LibretroNative.setCoreVar("pcsx2_half_pixel_offset", if (halfPixelOffset) "Normal (Vertex)" else "disabled")
            LibretroNative.setCoreVar("pcsx2_mtvu", "enabled")
            LibretroNative.setCoreVar("pcsx2_renderer", rendererName)
            LibretroNative.setCoreVar("pcsx2_bilinear_filtering", if (linearFilter) "bilinear" else "nearest")
            LibretroNative.setCoreVar("pcsx2_ee_cycle_rate", if (isLowTier && disableSlowEffects) "-1" else "0")
            LibretroNative.setCoreVar("pcsx2_ee_cycle_skip", if (frameskip == "2") "1" else "0")
            LibretroNative.setCoreVar("pcsx2_speedhacks_presets", if (isLowTier) "2" else "1")
            LibretroNative.setCoreVar("pcsx2_mipmapping", "basic")
            LibretroNative.setCoreVar("pcsx2_mipmap", "basic")
            LibretroNative.setCoreVar("pcsx2_fxaa", "disabled")
            LibretroNative.setCoreVar("pcsx2_anisotropic_filter", "0")
            LibretroNative.setCoreVar("pcsx2_blending_accuracy", effectiveBlendCore)
            LibretroNative.setCoreVar("pcsx2_hw_download_mode", hwDownloadMode.coreValue)
            LibretroNative.setCoreVar("pcsx2_widescreen_hint", if (aspectMode == 0) "enabled" else "disabled")
        }

        if (canRunNative && coreFile != null) {
            try {
                engineRunning = true
                writeIniForBackend(useVulkan = wantsVulkan)

                // CRITICAL: call configure() FIRST so subsequent overrides aren't cleared by native state init
                LibretroNative.configure(
                    corePath = coreFile.absolutePath,
                    gamePath = gamePath,
                    systemDir = repo.getSystemDir().absolutePath,
                    saveDir = repo.getSavesDir().absolutePath,
                    aspectMode = aspectMode,
                    linearFilter = linearFilter
                )
                pushAllCoreOptions(useVulkan = wantsVulkan)
            } catch (t: Throwable) {
                engineRunning = false
                Toast.makeText(
                    this,
                    "Gagal menyiapkan engine PS2 native: ${t.localizedMessage ?: "error"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        registerThermalListener()

        setContent {
            LegoBatmanPs2Theme {
                var showPad by remember { mutableStateOf(initialVirtualPad) }
                var showFps by remember { mutableStateOf(initialShowFps) }
                var showMenu by remember { mutableStateOf(false) }
                var currentFps by remember { mutableIntStateOf(0) }
                var frameTimeMs by remember { mutableFloatStateOf(0f) }
                var activeBackend by remember { mutableStateOf(initialBackend) }
                var backendBadge by remember { mutableStateOf(if (initialBackend == BACKEND_VULKAN) "VK" else "GL${deviceProfile.glesMajor}") }
                var thermalState by remember { mutableStateOf(deviceProfile.thermalState) }
                var brightness by remember { mutableFloatStateOf(initBrightness) }
                var contrast by remember { mutableFloatStateOf(initContrast) }
                var gamma by remember { mutableFloatStateOf(initGamma) }
                var saturation by remember { mutableFloatStateOf(initSaturation) }
                var expandTv by remember { mutableStateOf(initExpandTv) }
                var swapRB by remember { mutableStateOf(initSwapRB) }
                var activeColorPreset by remember { mutableStateOf(ColorPreset.CUSTOM) }
                var lastInputLabel by remember { mutableStateOf("Sentuh tombol atau analog untuk menguji") }
                var fallbackNotice by remember { mutableStateOf<String?>(null) }
                var selectedSaveSlot by remember { mutableIntStateOf(0) }
                var saveSlots by remember { mutableStateOf(repo.listSaveStateSlots(gameName)) }

                onThermalChangedUi = { thermalState = it }
                onMenuToggleRequested = {
                    val next = !showMenu
                    showMenu = next
                    isMenuOpen = next
                    if (next) saveSlots = repo.listSaveStateSlots(gameName)
                    if (engineRunning) LibretroNative.setPaused(next)
                }
                onInputPreviewUpdate = { label -> lastInputLabel = label }

                fun pushLiveColor(b: Float, c: Float, g: Float, s: Float, tv: Boolean, rb: Boolean) {
                    if (engineRunning) {
                        LibretroNative.updateColorOptions(b, c, g, s, tv, rb)
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                ) {
                    if (canRunNative && engineRunning) {
                        if (activeBackend == BACKEND_VULKAN) {
                            VulkanEmulationSurface(
                                targetVsyncHz = targetVsyncHz,
                                syncRefreshRate = syncRefreshRate,
                                onFpsMeasured = { measured, ft ->
                                    if (showFps) currentFps = measured
                                    frameTimeMs = ft
                                    val liveName = try { LibretroNative.getActiveBackendName() } catch (_: Throwable) { "" }
                                    if (liveName.isNotBlank()) backendBadge = liveName
                                },
                                onVulkanFailed = { err ->
                                    if (backendMode == RenderBackendMode.AUTO_VULKAN) {
                                        writeIniForBackend(useVulkan = false)
                                        try {
                                            pushAllCoreOptions(useVulkan = false)
                                        } catch (_: Throwable) {
                                        }
                                        vulkanRunner?.stop()
                                        vulkanRunner = null
                                        vulkanView = null
                                        activeBackend = BACKEND_GLES
                                        backendBadge = "GL${deviceProfile.glesMajor}"
                                        fallbackNotice = err.ifBlank {
                                            "Driver Vulkan tidak aktif — beralih otomatis ke OpenGL ES ${deviceProfile.glesVersion}."
                                        }
                                        Toast.makeText(
                                            this@EmulationActivity,
                                            "Vulkan tidak aktif pada core/driver ini — beralih otomatis ke OpenGL ES ${deviceProfile.glesVersion} (seluruh opsi PS2 dipertahankan).",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            this@EmulationActivity,
                                            if (err.isNotBlank()) "$err (ubah backend ke Auto / GLES 3.2)" else "Gagal inisialisasi Vulkan zero-copy. Pilih Auto atau OpenGL ES 3.2.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                        finish()
                                    }
                                }
                            )
                        } else {
                            EmulationSurface(
                                glesMajor = deviceProfile.glesMajor,
                                targetVsyncHz = targetVsyncHz,
                                syncRefreshRate = syncRefreshRate,
                                onViewCreated = { glView = it },
                                onFpsMeasured = { measured, ft ->
                                    if (showFps) currentFps = measured
                                    frameTimeMs = ft
                                    val liveName = try { LibretroNative.getActiveBackendName() } catch (_: Throwable) { "" }
                                    if (liveName.isNotBlank()) backendBadge = liveName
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
                        }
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (showFps && engineRunning) {
                            val fpsGoodThreshold = if (regionProfile.isPal) 40 else 45
                            val parts = buildList {
                                add("$currentFps FPS")
                                add(regionProfile.region.shortLabel)
                                if (coreLabel.isNotEmpty()) add(coreLabel)
                                add(backendBadge)
                            }
                            M3Surface(
                                shape = RoundedCornerShape(50),
                                color = GothamMidnight.copy(alpha = 0.76f),
                                border = BorderStroke(
                                    1.dp,
                                    if (coreLabel == "PLAY! HLE") StatusWarning else GothamGoldBorder
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = parts.joinToString(" • "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (currentFps >= fpsGoodThreshold) StatusSuccess else GothamGold
                                    )
                                    if (thermalProtection && thermalState.isHot) {
                                        Icon(
                                            imageVector = Icons.Rounded.LocalFireDepartment,
                                            contentDescription = "Perangkat panas",
                                            tint = StatusError,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                        IconButton(
                            onClick = {
                                saveSlots = repo.listSaveStateSlots(gameName)
                                if (engineRunning) LibretroNative.setPaused(true)
                                isMenuOpen = true
                                showMenu = true
                            },
                            modifier = Modifier
                                .background(GothamMidnight.copy(alpha = 0.76f), RoundedCornerShape(50))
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
                        val chipColors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = GothamGoldContainer,
                            selectedLabelColor = GothamGold,
                            containerColor = GothamNavy,
                            labelColor = GothamTextSecondary
                        )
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
                                Column(
                                    modifier = Modifier.verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (engineRunning) {
                                        val audioMs = try { LibretroNative.getAudioBufferMs() } catch (_: Throwable) { 0 }
                                        Text(
                                            text = "$backendBadge • %.1f ms/frame • ${regionProfile.vsyncLabel} • Audio ${audioMs}ms • ${thermalState.label}".format(frameTimeMs),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = GothamTextSecondary
                                        )
                                        fallbackNotice?.let { notice ->
                                            StatusPill(
                                                label = "Fallback GLES: $notice",
                                                color = StatusWarning
                                            )
                                        }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = showPad, onCheckedChange = { showPad = it })
                                        Text("Tampilkan Tombol Sentuh", color = GothamTextPrimary)
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = showFps, onCheckedChange = { showFps = it })
                                        Text("Tampilkan FPS & Status HUD", color = GothamTextPrimary)
                                    }
                                    if (engineRunning) {
                                        Text(
                                            text = "Koreksi Warna Cepat (Live)",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = GothamGold
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            listOf(
                                                ColorPreset.PS2_STANDARD,
                                                ColorPreset.VIVID_AMOLED,
                                                ColorPreset.BRIGHT_GOTHAM
                                            ).forEach { preset ->
                                                FilterChip(
                                                    selected = activeColorPreset == preset,
                                                    onClick = {
                                                        activeColorPreset = preset
                                                        brightness = preset.brightness
                                                        contrast = preset.contrast
                                                        gamma = preset.gamma
                                                        saturation = preset.saturation
                                                        expandTv = preset.expandTvRange
                                                        pushLiveColor(brightness, contrast, gamma, saturation, expandTv, swapRB)
                                                    },
                                                    label = { Text(preset.label) },
                                                    colors = chipColors,
                                                    modifier = Modifier.testTag("hud_color_${preset.name.lowercase()}")
                                                )
                                            }
                                        }
                                        Text(
                                            text = "Kecerahan: %+.0f%%".format(brightness * 100f),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = GothamTextSecondary
                                        )
                                        Slider(
                                            value = brightness,
                                            onValueChange = {
                                                brightness = it
                                                activeColorPreset = ColorPreset.CUSTOM
                                                pushLiveColor(brightness, contrast, gamma, saturation, expandTv, swapRB)
                                            },
                                            valueRange = -0.25f..0.25f,
                                            colors = SliderDefaults.colors(thumbColor = GothamGold, activeTrackColor = GothamGold)
                                        )
                                        Text(
                                            text = "Gamma: %.2f".format(gamma),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = GothamTextSecondary
                                        )
                                        Slider(
                                            value = gamma,
                                            onValueChange = {
                                                gamma = it
                                                activeColorPreset = ColorPreset.CUSTOM
                                                pushLiveColor(brightness, contrast, gamma, saturation, expandTv, swapRB)
                                            },
                                            valueRange = 0.70f..1.60f,
                                            colors = SliderDefaults.colors(thumbColor = GothamGold, activeTrackColor = GothamGold)
                                        )
                                        SaveStateSlotsPanel(
                                            slots = saveSlots,
                                            selectedSlot = selectedSaveSlot,
                                            onSelectSlot = { selectedSaveSlot = it },
                                            onSave = { slot ->
                                                val stateFile = repo.getSaveStateFile(gameName, slot)
                                                val thumbFile = repo.getSaveStateThumbFile(gameName, slot)
                                                val ok = LibretroNative.saveState(stateFile.absolutePath)
                                                if (ok) {
                                                    val targetView = if (activeBackend == BACKEND_VULKAN) vulkanView else glView
                                                    captureSurfaceThumbnail(targetView, thumbFile) {
                                                        saveSlots = repo.listSaveStateSlots(gameName)
                                                    }
                                                    saveSlots = repo.listSaveStateSlots(gameName)
                                                }
                                                Toast.makeText(
                                                    this@EmulationActivity,
                                                    if (ok) "State Slot $slot tersimpan!" else "Gagal menyimpan Slot $slot",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            },
                                            onLoad = { slot ->
                                                val stateFile = repo.getSaveStateFile(gameName, slot)
                                                val ok = LibretroNative.loadState(stateFile.absolutePath)
                                                Toast.makeText(
                                                    this@EmulationActivity,
                                                    if (ok) "State Slot $slot dimuat!" else "Slot $slot masih kosong / gagal muat",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            },
                                            onDelete = { slot ->
                                                val deleted = repo.deleteSaveStateSlot(gameName, slot)
                                                saveSlots = repo.listSaveStateSlots(gameName)
                                                Toast.makeText(
                                                    this@EmulationActivity,
                                                    if (deleted) "Slot $slot dihapus" else "Gagal menghapus Slot $slot",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        )
                                        OutlinedButton(
                                            onClick = {
                                                LibretroNative.resetGame()
                                                showMenu = false
                                                isMenuOpen = false
                                                LibretroNative.setPaused(false)
                                            },
                                            modifier = Modifier.fillMaxWidth().testTag("reset_game_button")
                                        ) {
                                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(stringResource(R.string.action_reset_game))
                                        }
                                    } else {
                                        Text(
                                            text = "Catatan: Save State, Load State, koreksi warna & Reset aktif otomatis setelah APK dibangun via GitHub Actions.",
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
                                    colors = ButtonDefaults.buttonColors(containerColor = GothamGold, contentColor = GothamNavy),
                                    modifier = Modifier.testTag("resume_emulation_button")
                                ) {
                                    Text(stringResource(R.string.action_resume))
                                }
                            },
                            dismissButton = {
                                OutlinedButton(
                                    onClick = {
                                        isMenuOpen = false
                                        finish()
                                    },
                                    modifier = Modifier.testTag("exit_emulation_button")
                                ) {
                                    Text(stringResource(R.string.action_exit_launcher), color = GothamTextSecondary)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    private fun registerThermalListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            val pm = getSystemService(PowerManager::class.java) ?: return
            val listener = PowerManager.OnThermalStatusChangedListener { status ->
                val mapped = when (status) {
                    PowerManager.THERMAL_STATUS_NONE,
                    PowerManager.THERMAL_STATUS_LIGHT -> ThermalStateLabel.NORMAL
                    PowerManager.THERMAL_STATUS_MODERATE -> ThermalStateLabel.WARM
                    PowerManager.THERMAL_STATUS_SEVERE -> ThermalStateLabel.HOT
                    PowerManager.THERMAL_STATUS_CRITICAL,
                    PowerManager.THERMAL_STATUS_EMERGENCY,
                    PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalStateLabel.CRITICAL
                    else -> ThermalStateLabel.UNKNOWN
                }
                runOnUiThread { onThermalChangedUi?.invoke(mapped) }
            }
            pm.addThermalStatusListener(listener)
            thermalListener = listener
        } catch (_: Throwable) {
        }
    }

    private fun unregisterThermalListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val listener = thermalListener as? PowerManager.OnThermalStatusChangedListener ?: return
        try {
            getSystemService(PowerManager::class.java)?.removeThermalStatusListener(listener)
        } catch (_: Throwable) {
        }
        thermalListener = null
    }

    private fun applySurfaceFrameRate(surface: Surface?, targetHz: Double, syncRefreshRate: Boolean) {
        if (!syncRefreshRate || surface == null || !surface.isValid) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                surface.setFrameRate(
                    targetHz.toFloat(),
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
                )
            } catch (_: Throwable) {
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
        activityPaused = true
        if (engineRunning) LibretroNative.setPaused(true)
        glView?.onPause()
    }

    override fun onResume() {
        super.onResume()
        activityPaused = false
        hideSystemBars()
        glView?.onResume()
        if (engineRunning && !isMenuOpen) LibretroNative.setPaused(false)
    }

    private inner class VulkanRenderRunner(
        private val surface: Surface,
        private val initWidth: Int,
        private val initHeight: Int,
        private val onFpsMeasured: (Int, Float) -> Unit,
        private val onFailed: (String) -> Unit
    ) {
        private val running = AtomicBoolean(false)
        @Volatile private var pendingResizeW = 0
        @Volatile private var pendingResizeH = 0
        @Volatile private var activeSurface: Surface = surface
        private var thread: Thread? = null

        fun start() {
            if (!running.compareAndSet(false, true)) return
            thread = Thread({
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
                } catch (_: Throwable) {
                }
                val ok = try {
                    LibretroNative.onVulkanSurfaceCreated(activeSurface, initWidth, initHeight)
                } catch (t: Throwable) {
                    false
                }
                if (!ok) {
                    running.set(false)
                    val err = try { LibretroNative.getLastError() } catch (_: Throwable) { "" }
                    runOnUiThread { onFailed(err) }
                    return@Thread
                }

                fpsFrameCount = 0
                fpsLastTimeNs = 0L

                while (running.get() && engineRunning) {
                    val rw = pendingResizeW
                    val rh = pendingResizeH
                    if (rw > 0 && rh > 0) {
                        pendingResizeW = 0
                        pendingResizeH = 0
                        try {
                            LibretroNative.onVulkanSurfaceChanged(activeSurface, rw, rh)
                        } catch (_: Throwable) {
                        }
                    }

                    if (activityPaused || isMenuOpen) {
                        try { Thread.sleep(16L) } catch (_: InterruptedException) { break }
                        continue
                    }

                    val emulated = try {
                        LibretroNative.onVulkanDrawFrame()
                    } catch (_: Throwable) {
                        false
                    }
                    val now = System.nanoTime()
                    if (fpsLastTimeNs == 0L) fpsLastTimeNs = now
                    if (emulated) fpsFrameCount++
                    val elapsed = now - fpsLastTimeNs
                    if (elapsed >= 1_000_000_000L) {
                        val measured = (fpsFrameCount * 1_000_000_000L / elapsed).toInt()
                        val ft = try { LibretroNative.getFrameTimeMs() } catch (_: Throwable) { 0f }
                        fpsFrameCount = 0
                        fpsLastTimeNs = now
                        runOnUiThread { onFpsMeasured(measured, ft) }
                    }
                }

                try {
                    LibretroNative.onVulkanSurfaceDestroyed()
                } catch (_: Throwable) {
                }
            }, "PS2-Vulkan-Render").apply { start() }
        }

        fun onResize(newSurface: Surface, w: Int, h: Int) {
            activeSurface = newSurface
            pendingResizeW = w
            pendingResizeH = h
        }

        fun stop() {
            running.set(false)
            val t = thread
            thread = null
            if (t != null && t != Thread.currentThread()) {
                try {
                    t.join(1500L)
                } catch (_: InterruptedException) {
                }
            }
        }
    }

    @Composable
    private fun VulkanEmulationSurface(
        targetVsyncHz: Double,
        syncRefreshRate: Boolean,
        onFpsMeasured: (Int, Float) -> Unit,
        onVulkanFailed: (String) -> Unit
    ) {
        val currentOnFps by rememberUpdatedState(onFpsMeasured)
        val currentOnFailed by rememberUpdatedState(onVulkanFailed)
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    vulkanView = this
                    holder.setFormat(PixelFormat.RGBA_8888)
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(h: SurfaceHolder) {
                            applySurfaceFrameRate(h.surface, targetVsyncHz, syncRefreshRate)
                            val w = width.coerceAtLeast(1)
                            val hgt = height.coerceAtLeast(1)
                            vulkanRunner?.stop()
                            val runner = VulkanRenderRunner(
                                surface = h.surface,
                                initWidth = w,
                                initHeight = hgt,
                                onFpsMeasured = { fps, ft -> currentOnFps(fps, ft) },
                                onFailed = { err -> currentOnFailed(err) }
                            )
                            vulkanRunner = runner
                            runner.start()
                        }

                        override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
                            applySurfaceFrameRate(h.surface, targetVsyncHz, syncRefreshRate)
                            if (width > 0 && height > 0) {
                                vulkanRunner?.onResize(h.surface, width, height)
                            }
                        }

                        override fun surfaceDestroyed(h: SurfaceHolder) {
                            vulkanRunner?.stop()
                            vulkanRunner = null
                        }
                    })
                }
            }
        )
    }

    @Composable
    private fun EmulationSurface(
        glesMajor: Int,
        targetVsyncHz: Double,
        syncRefreshRate: Boolean,
        onViewCreated: (GLSurfaceView) -> Unit,
        onFpsMeasured: (Int, Float) -> Unit,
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
                            applySurfaceFrameRate(holder.surface, targetVsyncHz, syncRefreshRate)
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
                            applySurfaceFrameRate(holder.surface, targetVsyncHz, syncRefreshRate)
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
                                val ft = try { LibretroNative.getFrameTimeMs() } catch (_: Throwable) { 0f }
                                fpsFrameCount = 0
                                fpsLastTimeNs = now
                                runOnUiThread { currentOnFpsMeasured(measured, ft) }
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
     * to eliminate 16-bit RGB_565 color banding and save TBDR memory bandwidth.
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

    private fun captureSurfaceThumbnail(surfaceView: SurfaceView?, outFile: File, onComplete: () -> Unit) {
        if (surfaceView == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val w = surfaceView.width
        val h = surfaceView.height
        if (w <= 0 || h <= 0 || !surfaceView.holder.surface.isValid) return
        val targetW = 320.coerceAtMost(w)
        val targetH = ((h.toFloat() / w.toFloat()) * targetW).roundToInt().coerceIn(90, 240)
        try {
            val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            PixelCopy.request(
                surfaceView,
                bitmap,
                { result ->
                    if (result == PixelCopy.SUCCESS) {
                        Thread {
                            try {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    bitmap.compress(Bitmap.CompressFormat.PNG, 85, fos)
                                }
                            } catch (_: Throwable) {
                            } finally {
                                bitmap.recycle()
                                runOnUiThread { onComplete() }
                            }
                        }.start()
                    } else {
                        bitmap.recycle()
                    }
                },
                Handler(Looper.getMainLooper())
            )
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        unregisterThermalListener()
        isMenuOpen = false
        activityPaused = true
        vulkanRunner?.stop()
        vulkanRunner = null
        vulkanView = null
        if (engineRunning) {
            engineRunning = false
            LibretroNative.setPaused(true)
            glView?.onPause()
            LibretroNative.shutdown()
        }
        glView = null
        super.onDestroy()
    }
}
