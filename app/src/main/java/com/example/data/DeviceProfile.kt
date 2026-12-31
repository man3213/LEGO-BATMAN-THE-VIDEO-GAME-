package com.example.data

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Build
import android.os.PowerManager
import android.view.Display
import java.io.File
import kotlin.math.roundToInt

enum class GpuFamily(val displayLabel: String) {
    ADRENO("Qualcomm Adreno"),
    MALI("ARM Mali"),
    POWERVR("Imagination PowerVR"),
    XCLIPSE("Samsung Xclipse"),
    OTHER("GPU Sistem")
}

data class GpuInfo(
    val renderer: String,
    val vendor: String,
    val family: GpuFamily
)

data class CpuSimdInfo(
    val hasNeon: Boolean = true,
    val hasCrc32: Boolean = false,
    val hasDotProd: Boolean = false,
    val hasFp16: Boolean = false
) {
    fun summaryLabel(): String = buildList {
        if (hasNeon) add("NEON/ASIMD")
        if (hasFp16) add("FP16")
        if (hasCrc32) add("CRC32")
        if (hasDotProd) add("DotProd")
    }.ifEmpty { listOf("ARM64 Base") }.joinToString(" • ")
}

enum class ThermalStateLabel(val label: String, val isHot: Boolean) {
    NORMAL("Normal", false),
    WARM("Hangat", false),
    HOT("Panas (Throttling)", true),
    CRITICAL("Sangat Panas!", true),
    UNKNOWN("Tidak Tersedia", false)
}

enum class DeviceTier(val label: String, val badge: String) {
    LOW(
        label = "Performa Ringan",
        badge = "LOW • 1x PS2"
    ),
    BALANCED(
        label = "Seimbang (Mid-Range)",
        badge = "MID • 1x-2x PS2"
    ),
    HIGH(
        label = "Performa Tinggi (Flagship)",
        badge = "HIGH • 2x-3x HD"
    )
}

data class DeviceHardwareProfile(
    val tier: DeviceTier,
    val totalRamGb: Float,
    val cpuCores: Int,
    val is64Bit: Boolean,
    val glesMajor: Int,
    val glesVersion: String,
    val socHint: String,
    val gpuName: String = "GPU Sistem",
    val gpuVendor: String = "",
    val gpuFamily: GpuFamily = GpuFamily.OTHER,
    val supportsVulkan11: Boolean = false,
    val vulkanVersionLabel: String = "Tidak Didukung",
    val vulkanLevel: Int = -1,
    val supportedRefreshRatesHz: List<Int> = listOf(60),
    val currentRefreshRateHz: Int = 60,
    val cpuSimd: CpuSimdInfo = CpuSimdInfo(),
    val thermalState: ThermalStateLabel = ThermalStateLabel.NORMAL,
    val recommendedFboWidth: Int,
    val recommendedFboHeight: Int,
    val summary: String
) {
    val fastmemSafe: Boolean get() = is64Bit && totalRamGb >= 4.5f

    val refreshRatesLabel: String
        get() = supportedRefreshRatesHz.joinToString("/") + " Hz"

    fun recommendedSettings(current: GraphicsSettings = GraphicsSettings()): GraphicsSettings {
        val recBackend = if (supportsVulkan11) RenderBackendMode.AUTO_VULKAN else RenderBackendMode.FORCE_GLES
        return when (tier) {
            DeviceTier.LOW -> current.copy(
                backendMode = recBackend,
                resolution = "640x448",
                frameskip = "auto",
                renderingMode = "Skip buffer effects",
                blendingAccuracy = BlendingAccuracyMode.BASIC,
                hwDownloadMode = HwDownloadMode.NO_READBACKS,
                autoFlush = true,
                halfPixelOffset = false,
                linearFilter = false,
                hardwareTransform = true,
                vertexCache = true,
                fastMemory = fastmemSafe,
                disableSlowEffects = true,
                lazyTextureCaching = true,
                softwareSkinning = true,
                enableShaderCache = true,
                syncRefreshRate = true,
                thermalProtection = true,
                cacheIsoInRam = false,
                showFps = true
            )
            DeviceTier.BALANCED -> current.copy(
                backendMode = recBackend,
                resolution = "640x448",
                frameskip = "auto",
                renderingMode = "Buffered rendering",
                blendingAccuracy = BlendingAccuracyMode.MEDIUM,
                hwDownloadMode = HwDownloadMode.ACCURATE,
                autoFlush = true,
                halfPixelOffset = false,
                linearFilter = true,
                hardwareTransform = true,
                vertexCache = true,
                fastMemory = fastmemSafe,
                disableSlowEffects = true,
                lazyTextureCaching = true,
                softwareSkinning = true,
                enableShaderCache = true,
                syncRefreshRate = true,
                thermalProtection = true,
                cacheIsoInRam = false,
                showFps = true
            )
            DeviceTier.HIGH -> current.copy(
                backendMode = recBackend,
                resolution = "1280x896",
                frameskip = "0",
                renderingMode = "Buffered rendering",
                blendingAccuracy = BlendingAccuracyMode.MEDIUM,
                hwDownloadMode = HwDownloadMode.ACCURATE,
                autoFlush = true,
                halfPixelOffset = false,
                linearFilter = true,
                hardwareTransform = true,
                vertexCache = true,
                fastMemory = fastmemSafe,
                disableSlowEffects = false,
                lazyTextureCaching = true,
                softwareSkinning = true,
                enableShaderCache = true,
                syncRefreshRate = true,
                thermalProtection = true,
                cacheIsoInRam = false,
                showFps = true
            )
        }
    }
}

object GpuInfoDetector {
    @Volatile
    private var cached: GpuInfo? = null

    fun detect(): GpuInfo {
        cached?.let { return it }
        val probed = probeViaEgl()
        val info = if (probed != null) {
            probed
        } else {
            val fallbackName = Build.HARDWARE.takeIf { it.isNotBlank() && it != "unknown" }
                ?.let { "GPU Sistem ($it)" }
                ?: "GPU Sistem"
            GpuInfo(renderer = fallbackName, vendor = "", family = GpuFamily.OTHER)
        }
        if (probed != null) cached = info
        return info
    }

    private fun probeViaEgl(): GpuInfo? {
        var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        return try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return null

            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null

            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
                numConfigs[0] <= 0 ||
                configs[0] == null
            ) {
                return null
            }

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (context == null || context == EGL14.EGL_NO_CONTEXT) return null

            val surfAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfAttribs, 0)
            if (surface == null || surface == EGL14.EGL_NO_SURFACE) return null

            val prevDisplay = EGL14.eglGetCurrentDisplay()
            val prevDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
            val prevRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
            val prevContext = EGL14.eglGetCurrentContext()

            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER)?.trim().orEmpty()
            val vendor = GLES20.glGetString(GLES20.GL_VENDOR)?.trim().orEmpty()

            if (prevDisplay != null && prevDisplay != EGL14.EGL_NO_DISPLAY && prevContext != null && prevContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglMakeCurrent(prevDisplay, prevDraw, prevRead, prevContext)
            } else {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            }

            if (renderer.isBlank()) return null
            GpuInfo(
                renderer = renderer,
                vendor = vendor,
                family = classifyGpuFamily(renderer, vendor)
            )
        } catch (_: Throwable) {
            null
        } finally {
            try {
                if (display != EGL14.EGL_NO_DISPLAY) {
                    if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                    if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                }
            } catch (_: Throwable) {
            }
        }
    }

    internal fun classifyGpuFamily(renderer: String, vendor: String): GpuFamily {
        val combined = "$renderer $vendor".lowercase()
        return when {
            combined.contains("adreno") || combined.contains("qualcomm") -> GpuFamily.ADRENO
            combined.contains("mali") || combined.contains("immortalis") || combined.contains("arm") -> GpuFamily.MALI
            combined.contains("powervr") || combined.contains("imagination") || combined.contains("imgtec") -> GpuFamily.POWERVR
            combined.contains("xclipse") || combined.contains("amd") -> GpuFamily.XCLIPSE
            else -> GpuFamily.OTHER
        }
    }
}

object DeviceProfileDetector {

    fun detect(context: Context): DeviceHardwareProfile {
        val am = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val ramGb = (memInfo.totalMem.toDouble() / (1024.0 * 1024.0 * 1024.0)).toFloat().coerceAtLeast(1.0f)
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val is64Bit = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()
        val reqGles = am?.deviceConfigurationInfo?.reqGlEsVersion ?: 0x00020000
        val glesMajor = if (reqGles >= 0x00030000) 3 else 2
        val glesStr = am?.deviceConfigurationInfo?.glEsVersion ?: "$glesMajor.0"
        val socHint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.ifBlank { Build.HARDWARE }
        } else {
            Build.HARDWARE
        }
        val gpuInfo = GpuInfoDetector.detect()
        val (vk11, vkLabel, vkLevel) = detectVulkan(context.packageManager)
        val (hzList, curHz) = detectRefreshRates(context)
        val simd = detectCpuSimd(is64Bit)
        val thermal = detectThermalState(context)

        val lowerSoc = socHint.lowercase()
        val lowerGpu = gpuInfo.renderer.lowercase()

        val looksFlagship = ramGb >= 9.5f ||
            lowerSoc.contains("sm8") ||
            lowerSoc.contains("sm7475") ||
            lowerSoc.contains("sm7550") ||
            lowerSoc.contains("mt69") ||
            lowerSoc.contains("mt689") ||
            lowerSoc.contains("dimensity 8") ||
            lowerSoc.contains("dimensity 9") ||
            lowerSoc.contains("tensor") ||
            lowerGpu.contains("adreno (tm) 7") ||
            lowerGpu.contains("adreno 7") ||
            lowerGpu.contains("adreno (tm) 8") ||
            lowerGpu.contains("adreno 8") ||
            lowerGpu.contains("adreno (tm) 650") ||
            lowerGpu.contains("adreno (tm) 660") ||
            lowerGpu.contains("immortalis") ||
            lowerGpu.contains("mali-g78") ||
            lowerGpu.contains("mali-g710") ||
            lowerGpu.contains("mali-g715") ||
            lowerGpu.contains("mali-g720") ||
            lowerGpu.contains("xclipse")

        val looksLowEnd = !is64Bit ||
            glesMajor < 3 ||
            ramGb <= 4.3f ||
            cores <= 4 ||
            lowerSoc.contains("mt6761") ||
            lowerSoc.contains("mt6762") ||
            lowerSoc.contains("mt6765") ||
            lowerSoc.contains("t606") ||
            lowerSoc.contains("t612") ||
            lowerSoc.contains("sc9863") ||
            lowerGpu.contains("mali-g51") ||
            lowerGpu.contains("mali-g52") ||
            lowerGpu.contains("powervr ge8") ||
            lowerGpu.contains("adreno (tm) 50")

        val tier = when {
            looksLowEnd -> DeviceTier.LOW
            looksFlagship -> DeviceTier.HIGH
            else -> DeviceTier.BALANCED
        }

        val (fboW, fboH) = when (tier) {
            DeviceTier.LOW -> 640 to 448
            DeviceTier.BALANCED -> 1280 to 896
            DeviceTier.HIGH -> 1920 to 1344
        }

        val backendHint = if (vk11) "Vulkan Zero-Copy" else "OpenGL ES $glesStr"
        val summary = when (tier) {
            DeviceTier.LOW -> "Mode ringan (${gpuInfo.renderer}): $backendHint, 1x PS2, Auto-FS & Proteksi Termal."
            DeviceTier.BALANCED -> "Mode seimbang (${gpuInfo.renderer}): $backendHint, 1x Native, Blending Medium & Audio 48kHz."
            DeviceTier.HIGH -> "Mode flagship (${gpuInfo.renderer}): $backendHint, 2x–3x HD, Blending Akurat & Cache Shader."
        }

        return DeviceHardwareProfile(
            tier = tier,
            totalRamGb = ramGb,
            cpuCores = cores,
            is64Bit = is64Bit,
            glesMajor = glesMajor,
            glesVersion = glesStr,
            socHint = socHint,
            gpuName = gpuInfo.renderer,
            gpuVendor = gpuInfo.vendor,
            gpuFamily = gpuInfo.family,
            supportsVulkan11 = vk11,
            vulkanVersionLabel = vkLabel,
            vulkanLevel = vkLevel,
            supportedRefreshRatesHz = hzList,
            currentRefreshRateHz = curHz,
            cpuSimd = simd,
            thermalState = thermal,
            recommendedFboWidth = fboW,
            recommendedFboHeight = fboH,
            summary = summary
        )
    }

    fun detectThermalState(context: Context): ThermalStateLabel {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ThermalStateLabel.UNKNOWN
        return try {
            val pm = context.getSystemService(PowerManager::class.java) ?: return ThermalStateLabel.UNKNOWN
            when (pm.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE,
                PowerManager.THERMAL_STATUS_LIGHT -> ThermalStateLabel.NORMAL
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalStateLabel.WARM
                PowerManager.THERMAL_STATUS_SEVERE -> ThermalStateLabel.HOT
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalStateLabel.CRITICAL
                else -> ThermalStateLabel.UNKNOWN
            }
        } catch (_: Throwable) {
            ThermalStateLabel.UNKNOWN
        }
    }

    private fun detectVulkan(pm: PackageManager): Triple<Boolean, String, Int> {
        return try {
            val info = pm.systemAvailableFeatures ?: return Triple(false, "Tidak Tersedia", -1)
            val verFeat = info.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
            val lvlFeat = info.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL }
            val rawVer = verFeat?.version ?: 0
            val level = lvlFeat?.version ?: -1
            if (rawVer <= 0) return Triple(false, "Tidak Didukung", level)
            val major = (rawVer shr 22) and 0x7F
            val minor = (rawVer shr 12) and 0x3FF
            val supports11 = major > 1 || (major == 1 && minor >= 1)
            val lvlStr = if (level >= 0) " (Lvl $level)" else ""
            Triple(supports11, "Vulkan $major.$minor$lvlStr", level)
        } catch (_: Throwable) {
            Triple(false, "Tidak Tersedia", -1)
        }
    }

    private fun detectRefreshRates(context: Context): Pair<List<Int>, Int> {
        return try {
            val dm = context.getSystemService(DisplayManager::class.java)
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            val current = display?.refreshRate?.roundToInt()?.coerceIn(30, 240) ?: 60
            val modes = display?.supportedModes
                ?.map { it.refreshRate.roundToInt() }
                ?.filter { it in 30..240 }
                ?.distinct()
                ?.sorted()
                ?.takeIf { it.isNotEmpty() }
                ?: listOf(current)
            modes to current
        } catch (_: Throwable) {
            listOf(60) to 60
        }
    }

    private fun detectCpuSimd(is64Bit: Boolean): CpuSimdInfo {
        return try {
            val file = File("/proc/cpuinfo")
            if (!file.exists()) return CpuSimdInfo(hasNeon = is64Bit)
            val featuresLine = file.useLines { seq ->
                seq.firstOrNull { it.startsWith("Features", ignoreCase = true) }
            }.orEmpty().lowercase()
            val hasNeon = is64Bit || featuresLine.contains("asimd") || featuresLine.contains("neon")
            val hasFp16 = featuresLine.contains("fphp") || featuresLine.contains("asimdhp")
            val hasCrc = featuresLine.contains("crc32")
            val hasDot = featuresLine.contains("asimddp")
            CpuSimdInfo(hasNeon = hasNeon, hasCrc32 = hasCrc, hasDotProd = hasDot, hasFp16 = hasFp16)
        } catch (_: Throwable) {
            CpuSimdInfo(hasNeon = is64Bit)
        }
    }
}
