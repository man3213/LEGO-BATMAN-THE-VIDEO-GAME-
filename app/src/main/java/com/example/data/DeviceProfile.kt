package com.example.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build

enum class DeviceTier(val label: String, val badge: String) {
    LOW(
        label = "Ringan (Di Bawah Advan X1)",
        badge = "LOW • 1x PS2"
    ),
    BALANCED(
        label = "Seimbang (Setara Advan X1 / Helio G100)",
        badge = "MID • 1x-2x PS2"
    ),
    HIGH(
        label = "Performa Tinggi (Di Atas Advan X1)",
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
    val recommendedFboWidth: Int,
    val recommendedFboHeight: Int,
    val summary: String
) {
    fun recommendedSettings(current: GraphicsSettings = GraphicsSettings()): GraphicsSettings {
        return when (tier) {
            DeviceTier.LOW -> current.copy(
                resolution = "640x448",
                frameskip = "auto",
                renderingMode = "Skip buffer effects",
                linearFilter = false,
                hardwareTransform = true,
                vertexCache = true,
                fastMemory = true,
                disableSlowEffects = true,
                lazyTextureCaching = true,
                softwareSkinning = true,
                cacheIsoInRam = false,
                showFps = true
            )
            DeviceTier.BALANCED -> current.copy(
                resolution = "640x448", // 1x native PS2 gives optimal speed & zero audio crackle on Helio G100 / Mali-G57
                frameskip = "auto",
                renderingMode = "Buffered rendering",
                linearFilter = true,
                hardwareTransform = true,
                vertexCache = true,
                fastMemory = true,
                disableSlowEffects = true,
                lazyTextureCaching = true,
                softwareSkinning = true,
                cacheIsoInRam = false, // PS2 ISOs are 2-4 GB; keep off RAM cache on 6-8 GB devices
                showFps = true
            )
            DeviceTier.HIGH -> current.copy(
                resolution = "1280x896",
                frameskip = "0",
                renderingMode = "Buffered rendering",
                linearFilter = true,
                hardwareTransform = true,
                vertexCache = true,
                fastMemory = true,
                disableSlowEffects = false,
                lazyTextureCaching = true,
                softwareSkinning = true,
                cacheIsoInRam = false,
                showFps = true
            )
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
        val lowerSoc = socHint.lowercase()

        val looksFlagship = ramGb >= 9.5f ||
            lowerSoc.contains("sm8") ||
            lowerSoc.contains("sm7475") ||
            lowerSoc.contains("sm7550") ||
            lowerSoc.contains("mt69") ||
            lowerSoc.contains("mt689") ||
            lowerSoc.contains("dimensity 8") ||
            lowerSoc.contains("dimensity 9") ||
            lowerSoc.contains("tensor")

        val looksLowEnd = !is64Bit ||
            glesMajor < 3 ||
            ramGb <= 4.3f ||
            cores <= 4 ||
            lowerSoc.contains("mt6761") ||
            lowerSoc.contains("mt6762") ||
            lowerSoc.contains("mt6765") ||
            lowerSoc.contains("t606") ||
            lowerSoc.contains("t612") ||
            lowerSoc.contains("sc9863")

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

        val summary = when (tier) {
            DeviceTier.LOW -> "Mode PS2 ringan aktif: 1x (640x448), Auto Frameskip, Skip FX & buffer audio anti-gremesek."
            DeviceTier.BALANCED -> "Mode cepat ARM64 (Advan X1 / Helio G100): 1x PS2 Native, Auto Frameskip, Audio 48kHz Low-Latency & Skip FX berat."
            DeviceTier.HIGH -> "Mode performa tinggi ARM64: 2x–3x HD PS2, tekstur bilinear halus & audio 48kHz responsif."
        }

        return DeviceHardwareProfile(
            tier = tier,
            totalRamGb = ramGb,
            cpuCores = cores,
            is64Bit = is64Bit,
            glesMajor = glesMajor,
            glesVersion = glesStr,
            socHint = socHint,
            recommendedFboWidth = fboW,
            recommendedFboHeight = fboH,
            summary = summary
        )
    }
}
