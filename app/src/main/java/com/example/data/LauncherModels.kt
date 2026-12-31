package com.example.data

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.nativebridge.LibretroNative
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

private val Context.dataStore by preferencesDataStore("lego_batman_ps2_prefs")

enum class RenderBackendMode(val label: String, val badge: String) {
    AUTO_VULKAN("Auto (Vulkan → GLES 3.2)", "AUTO VK"),
    FORCE_VULKAN("Paksa Vulkan Zero-Copy", "VULKAN"),
    FORCE_GLES("OpenGL ES 3.2 (Stabil)", "GLES 3.2")
}

enum class BlendingAccuracyMode(val iniValue: Int, val coreValue: String, val label: String) {
    MINIMUM(0, "minimum", "Minimum (Cepat)"),
    BASIC(1, "basic", "Basic (Seimbang)"),
    MEDIUM(2, "medium", "Medium (Anti Kotak Hitam)"),
    HIGH(3, "high", "High (Akurat)")
}

enum class HwDownloadMode(val iniValue: Int, val coreValue: String, val label: String) {
    ACCURATE(0, "accurate", "Accurate (Default)"),
    NO_READBACKS(1, "no_readbacks", "No Readbacks (Cepat)"),
    UNSYNCHRONIZED(2, "unsynchronized", "Unsynchronized (Seimbang)")
}

enum class ColorPreset(
    val label: String,
    val brightness: Float,
    val contrast: Float,
    val gamma: Float,
    val saturation: Float,
    val expandTvRange: Boolean
) {
    PS2_STANDARD("Standar PS2", 0.0f, 1.0f, 1.0f, 1.0f, false),
    VIVID_AMOLED("Vibrant AMOLED", 0.02f, 1.08f, 1.05f, 1.22f, false),
    BRIGHT_GOTHAM("Terang Gotham", 0.07f, 1.06f, 1.18f, 1.06f, true),
    CUSTOM("Kustom", 0.0f, 1.0f, 1.0f, 1.0f, false)
}

data class GraphicsSettings(
    val backendMode: RenderBackendMode = RenderBackendMode.AUTO_VULKAN,
    val resolution: String = "640x448",
    val frameskip: String = "auto",
    val aspectMode: Int = 0,
    val renderingMode: String = "Buffered rendering",
    val blendingAccuracy: BlendingAccuracyMode = BlendingAccuracyMode.MEDIUM,
    val hwDownloadMode: HwDownloadMode = HwDownloadMode.ACCURATE,
    val autoFlush: Boolean = true,
    val halfPixelOffset: Boolean = false,
    val linearFilter: Boolean = true,
    val hardwareTransform: Boolean = true,
    val vertexCache: Boolean = true,
    val fastMemory: Boolean = true,
    val disableSlowEffects: Boolean = true,
    val lazyTextureCaching: Boolean = true,
    val softwareSkinning: Boolean = true,
    val cacheIsoInRam: Boolean = false,
    val enableShaderCache: Boolean = true,
    val syncRefreshRate: Boolean = true,
    val thermalProtection: Boolean = true,
    val allowHleFallback: Boolean = false,
    val colorPreset: ColorPreset = ColorPreset.PS2_STANDARD,
    val brightness: Float = 0.0f,
    val contrast: Float = 1.0f,
    val gamma: Float = 1.0f,
    val saturation: Float = 1.0f,
    val expandTvRange: Boolean = false,
    val swapRedBlue: Boolean = false,
    val showFps: Boolean = true,
    val activeDriverName: String = DEFAULT_DRIVER_NAME,
    val activeBiosName: String = "",
    val showVirtualPad: Boolean = true,
    val padOpacity: Float = 0.72f,
    val padScale: Float = 1.0f,
    val hapticFeedback: Boolean = true
) {
    companion object {
        const val DEFAULT_DRIVER_NAME = "System GPU Driver (Default)"
        internal const val LEGACY_DEFAULT_DRIVER_NAME = "System Mali-G57 (Default)"
    }
}

data class ImportedGame(
    val name: String,
    val displayTitle: String,
    val extension: String,
    val path: String,
    val sizeBytes: Long,
    val lastPlayedMs: Long = 0L,
    val hasSaveState: Boolean = false,
    val isSlowStorage: Boolean = false,
    val regionProfile: GameRegionProfile = GameRegionProfile(
        serial = "SLUS-21785",
        region = GameRegion.NTSC_U,
        title = "LEGO Batman: The Videogame"
    )
) {
    val sizeMb: Long get() = (sizeBytes / (1024L * 1024L)).coerceAtLeast(1L)
}

data class BiosEntry(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val regionHint: String,
    val isMainRom: Boolean
) {
    val sizeMbLabel: String
        get() = if (sizeBytes >= 1024L * 1024L) {
            "%.1f MB".format(sizeBytes / (1024f * 1024f))
        } else {
            "${(sizeBytes / 1024L).coerceAtLeast(1L)} KB"
        }
}

data class DriverEntry(
    val name: String,
    val isBuiltIn: Boolean,
    val sizeBytes: Long = 0L,
    val path: String? = null
)

data class EngineStatus(
    val bridgeLoaded: Boolean,
    val corePresent: Boolean,
    val assetsReady: Boolean,
    val biosReady: Boolean,
    val coreFileName: String,
    val glesVersion: String,
    val supportedAbis: String,
    val coreSizeMb: Float,
    val bridgeError: String? = null,
    val usesHleFallback: Boolean = false,
    val supportsVulkan: Boolean = false,
    val vulkanVersionLabel: String = "Tidak Didukung",
    val shaderCacheMb: Float = 0f
) {
    val isPlayable: Boolean get() = bridgeLoaded && corePresent
}

data class GamepadDeviceInfo(
    val id: Int,
    val name: String,
    val vendorId: Int,
    val productId: Int
)

data class GamepadLiveState(
    val pressedButtons: Set<String> = emptySet(),
    val analogX: Float = 0f,
    val analogY: Float = 0f,
    val analogRx: Float = 0f,
    val analogRy: Float = 0f,
    val hatX: Float = 0f,
    val hatY: Float = 0f
)

sealed interface ImportResult {
    data class Success(val fileName: String, val sizeBytes: Long, val detail: String = "") : ImportResult
    data class Error(val message: String) : ImportResult
}

class LauncherRepository(private val context: Context) {

    companion object {
        val SUPPORTED_GAME_EXTS = setOf("iso", "chd", "bin", "img", "gz", "cso", "zso")
        private val CORE_PRIORITY_WITH_BIOS = listOf(
            "libpcee2_libretro.so",
            "libpcsx2_libretro.so",
            "libplay_libretro.so"
        )
        const val SAVE_STATE_SLOT_COUNT = 4
        private val CORE_PRIORITY_NO_BIOS = listOf(
            "libplay_libretro.so",
            "libpcee2_libretro.so",
            "libpcsx2_libretro.so"
        )
    }

    private object Keys {
        val BACKEND_MODE = stringPreferencesKey("backend_mode")
        val RESOLUTION = stringPreferencesKey("resolution")
        val FRAMESKIP = stringPreferencesKey("frameskip")
        val ASPECT = intPreferencesKey("aspect")
        val RENDERING_MODE = stringPreferencesKey("rendering_mode")
        val BLENDING_ACCURACY = stringPreferencesKey("blending_accuracy")
        val HW_DOWNLOAD_MODE = stringPreferencesKey("hw_download_mode")
        val AUTO_FLUSH = booleanPreferencesKey("auto_flush")
        val HALF_PIXEL_OFFSET = booleanPreferencesKey("half_pixel_offset")
        val FILTER = booleanPreferencesKey("linear_filter")
        val HW_TRANSFORM = booleanPreferencesKey("hw_transform")
        val VERTEX_CACHE = booleanPreferencesKey("vertex_cache")
        val FAST_MEMORY = booleanPreferencesKey("fast_memory")
        val DISABLE_SLOW_EFFECTS = booleanPreferencesKey("disable_slow_effects")
        val LAZY_TEX_CACHE = booleanPreferencesKey("lazy_tex_cache")
        val SW_SKINNING = booleanPreferencesKey("sw_skinning")
        val CACHE_ISO = booleanPreferencesKey("cache_iso")
        val SHADER_CACHE = booleanPreferencesKey("enable_shader_cache")
        val SYNC_REFRESH = booleanPreferencesKey("sync_refresh_rate")
        val THERMAL_PROT = booleanPreferencesKey("thermal_protection")
        val ALLOW_HLE = booleanPreferencesKey("allow_hle_fallback")
        val COLOR_PRESET = stringPreferencesKey("color_preset")
        val BRIGHTNESS = floatPreferencesKey("color_brightness")
        val CONTRAST = floatPreferencesKey("color_contrast")
        val GAMMA = floatPreferencesKey("color_gamma")
        val SATURATION = floatPreferencesKey("color_saturation")
        val EXPAND_TV = booleanPreferencesKey("color_expand_tv")
        val SWAP_RB = booleanPreferencesKey("color_swap_rb")
        val SHOW_FPS = booleanPreferencesKey("show_fps")
        val DRIVER = stringPreferencesKey("driver_name")
        val BIOS = stringPreferencesKey("ps2_bios_name")
        val VIRTUAL_PAD = booleanPreferencesKey("virtual_pad")
        val PAD_OPACITY = floatPreferencesKey("pad_opacity")
        val PAD_SCALE = floatPreferencesKey("pad_scale")
        val HAPTIC = booleanPreferencesKey("haptic_feedback")
        fun lastPlayedKey(name: String) = longPreferencesKey("last_played_${name.hashCode()}")
    }

    val settingsFlow: Flow<GraphicsSettings> = context.dataStore.data.map { prefs ->
        GraphicsSettings(
            backendMode = prefs[Keys.BACKEND_MODE]?.let { v ->
                RenderBackendMode.entries.firstOrNull { it.name == v }
            } ?: RenderBackendMode.AUTO_VULKAN,
            resolution = prefs[Keys.RESOLUTION] ?: "640x448",
            frameskip = prefs[Keys.FRAMESKIP] ?: "auto",
            aspectMode = prefs[Keys.ASPECT] ?: 0,
            renderingMode = prefs[Keys.RENDERING_MODE] ?: "Buffered rendering",
            blendingAccuracy = prefs[Keys.BLENDING_ACCURACY]?.let { v ->
                BlendingAccuracyMode.entries.firstOrNull { it.name == v }
            } ?: BlendingAccuracyMode.MEDIUM,
            hwDownloadMode = prefs[Keys.HW_DOWNLOAD_MODE]?.let { v ->
                HwDownloadMode.entries.firstOrNull { it.name == v }
            } ?: HwDownloadMode.ACCURATE,
            autoFlush = prefs[Keys.AUTO_FLUSH] ?: true,
            halfPixelOffset = prefs[Keys.HALF_PIXEL_OFFSET] ?: false,
            linearFilter = prefs[Keys.FILTER] ?: true,
            hardwareTransform = prefs[Keys.HW_TRANSFORM] ?: true,
            vertexCache = prefs[Keys.VERTEX_CACHE] ?: true,
            fastMemory = prefs[Keys.FAST_MEMORY] ?: true,
            disableSlowEffects = prefs[Keys.DISABLE_SLOW_EFFECTS] ?: true,
            lazyTextureCaching = prefs[Keys.LAZY_TEX_CACHE] ?: true,
            softwareSkinning = prefs[Keys.SW_SKINNING] ?: true,
            cacheIsoInRam = prefs[Keys.CACHE_ISO] ?: false,
            enableShaderCache = prefs[Keys.SHADER_CACHE] ?: true,
            syncRefreshRate = prefs[Keys.SYNC_REFRESH] ?: true,
            thermalProtection = prefs[Keys.THERMAL_PROT] ?: true,
            allowHleFallback = prefs[Keys.ALLOW_HLE] ?: false,
            colorPreset = prefs[Keys.COLOR_PRESET]?.let { v ->
                ColorPreset.entries.firstOrNull { it.name == v }
            } ?: ColorPreset.PS2_STANDARD,
            brightness = prefs[Keys.BRIGHTNESS] ?: 0.0f,
            contrast = prefs[Keys.CONTRAST] ?: 1.0f,
            gamma = prefs[Keys.GAMMA] ?: 1.0f,
            saturation = prefs[Keys.SATURATION] ?: 1.0f,
            expandTvRange = prefs[Keys.EXPAND_TV] ?: false,
            swapRedBlue = prefs[Keys.SWAP_RB] ?: false,
            showFps = prefs[Keys.SHOW_FPS] ?: true,
            activeDriverName = prefs[Keys.DRIVER]?.takeIf {
                it.isNotBlank() && it != GraphicsSettings.LEGACY_DEFAULT_DRIVER_NAME
            } ?: GraphicsSettings.DEFAULT_DRIVER_NAME,
            activeBiosName = prefs[Keys.BIOS] ?: "",
            showVirtualPad = prefs[Keys.VIRTUAL_PAD] ?: true,
            padOpacity = prefs[Keys.PAD_OPACITY] ?: 0.72f,
            padScale = prefs[Keys.PAD_SCALE] ?: 1.0f,
            hapticFeedback = prefs[Keys.HAPTIC] ?: true
        )
    }

    suspend fun saveSettings(s: GraphicsSettings) {
        context.dataStore.edit { p ->
            p[Keys.BACKEND_MODE] = s.backendMode.name
            p[Keys.RESOLUTION] = s.resolution
            p[Keys.FRAMESKIP] = s.frameskip
            p[Keys.ASPECT] = s.aspectMode
            p[Keys.RENDERING_MODE] = s.renderingMode
            p[Keys.BLENDING_ACCURACY] = s.blendingAccuracy.name
            p[Keys.HW_DOWNLOAD_MODE] = s.hwDownloadMode.name
            p[Keys.AUTO_FLUSH] = s.autoFlush
            p[Keys.HALF_PIXEL_OFFSET] = s.halfPixelOffset
            p[Keys.FILTER] = s.linearFilter
            p[Keys.HW_TRANSFORM] = s.hardwareTransform
            p[Keys.VERTEX_CACHE] = s.vertexCache
            p[Keys.FAST_MEMORY] = s.fastMemory
            p[Keys.DISABLE_SLOW_EFFECTS] = s.disableSlowEffects
            p[Keys.LAZY_TEX_CACHE] = s.lazyTextureCaching
            p[Keys.SW_SKINNING] = s.softwareSkinning
            p[Keys.CACHE_ISO] = s.cacheIsoInRam
            p[Keys.SHADER_CACHE] = s.enableShaderCache
            p[Keys.SYNC_REFRESH] = s.syncRefreshRate
            p[Keys.THERMAL_PROT] = s.thermalProtection
            p[Keys.ALLOW_HLE] = s.allowHleFallback
            p[Keys.COLOR_PRESET] = s.colorPreset.name
            p[Keys.BRIGHTNESS] = s.brightness
            p[Keys.CONTRAST] = s.contrast
            p[Keys.GAMMA] = s.gamma
            p[Keys.SATURATION] = s.saturation
            p[Keys.EXPAND_TV] = s.expandTvRange
            p[Keys.SWAP_RB] = s.swapRedBlue
            p[Keys.SHOW_FPS] = s.showFps
            p[Keys.DRIVER] = s.activeDriverName
            p[Keys.BIOS] = s.activeBiosName
            p[Keys.VIRTUAL_PAD] = s.showVirtualPad
            p[Keys.PAD_OPACITY] = s.padOpacity
            p[Keys.PAD_SCALE] = s.padScale
            p[Keys.HAPTIC] = s.hapticFeedback
        }
    }

    suspend fun markGamePlayed(fileName: String) {
        context.dataStore.edit { p ->
            p[Keys.lastPlayedKey(fileName)] = System.currentTimeMillis()
        }
    }

    // Internal filesDir bypasses Android 11+ MediaProvider FUSE overhead for fast PS2 ISO reads
    fun getGamesDir(): File = File(context.filesDir, "games").apply { mkdirs() }
    private fun getLegacyExternalGamesDir(): File? = context.getExternalFilesDir(null)?.let { File(it, "games") }
    fun getDriversDir(): File = File(context.filesDir, "drivers").apply { mkdirs() }
    fun getSystemDir(): File = File(context.filesDir, "system").apply { mkdirs() }
    fun getPs2BiosDir(): File = File(getSystemDir(), "pcsx2/bios").apply { mkdirs() }
    fun getShaderCacheDir(): File = File(getSystemDir(), "pcsx2/cache").apply { mkdirs() }
    fun getPatchesDir(): File = File(getSystemDir(), "pcsx2/patches").apply { mkdirs() }
    fun getGameSettingsDir(): File = File(getSystemDir(), "pcsx2/gamesettings").apply { mkdirs() }
    fun getSavesDir(): File = File(context.filesDir, "saves").apply { mkdirs() }
    fun getStatesDir(): File = File(context.filesDir, "states").apply { mkdirs() }

    data class SaveStateSlotInfo(
        val slot: Int,
        val stateFile: File,
        val thumbFile: File,
        val exists: Boolean,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
        val hasThumb: Boolean
    )

    fun getSaveStateFile(gameFileName: String, slot: Int = 0): File {
        val clamped = slot.coerceIn(0, SAVE_STATE_SLOT_COUNT - 1)
        val safeBase = gameFileName.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(getStatesDir(), "$safeBase.ps2.slot$clamped.state")
    }

    fun getSaveStateThumbFile(gameFileName: String, slot: Int = 0): File {
        val clamped = slot.coerceIn(0, SAVE_STATE_SLOT_COUNT - 1)
        val safeBase = gameFileName.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(getStatesDir(), "$safeBase.ps2.slot$clamped.png")
    }

    fun listSaveStateSlots(gameFileName: String): List<SaveStateSlotInfo> {
        return (0 until SAVE_STATE_SLOT_COUNT).map { slot ->
            val sf = getSaveStateFile(gameFileName, slot)
            val tf = getSaveStateThumbFile(gameFileName, slot)
            val exists = sf.exists() && sf.length() > 0L
            SaveStateSlotInfo(
                slot = slot,
                stateFile = sf,
                thumbFile = tf,
                exists = exists,
                sizeBytes = if (exists) sf.length() else 0L,
                lastModifiedMs = if (exists) sf.lastModified() else 0L,
                hasThumb = exists && tf.exists() && tf.length() > 0L
            )
        }
    }

    fun deleteSaveStateSlot(gameFileName: String, slot: Int): Boolean {
        val sf = getSaveStateFile(gameFileName, slot)
        val tf = getSaveStateThumbFile(gameFileName, slot)
        var ok = true
        if (sf.exists()) ok = sf.delete() && ok
        if (tf.exists()) tf.delete()
        return ok
    }

    fun resolveBestPs2Core(hasBios: Boolean): File? {
        val libDir = File(context.applicationInfo.nativeLibraryDir)
        val candidates = if (hasBios) CORE_PRIORITY_WITH_BIOS else CORE_PRIORITY_NO_BIOS
        for (name in candidates) {
            val f = File(libDir, name)
            if (f.exists() && f.length() > 0L) return f
        }
        return null
    }

    fun listBiosFiles(): List<BiosEntry> {
        return getPs2BiosDir().listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in Ps2BiosValidator.SUPPORTED_EXTENSIONS }
            ?.sortedWith(compareByDescending<File> { it.length() }.thenBy { it.name.lowercase() })
            ?.map { file ->
                val check = Ps2BiosValidator.validateFile(file, file.name)
                val region = if (check is Ps2BiosCheck.Valid) check.regionHint else "PS2 BIOS"
                val isMain = if (check is Ps2BiosCheck.Valid) check.isMainRom else file.length() >= 512L * 1024L
                BiosEntry(
                    name = file.name,
                    path = file.absolutePath,
                    sizeBytes = file.length(),
                    regionHint = region,
                    isMainRom = isMain
                )
            }
            ?: emptyList()
    }

    fun hasValidMainBios(): Boolean {
        return listBiosFiles().any { it.isMainRom }
    }

    fun deleteBios(entry: BiosEntry): Boolean {
        return File(entry.path).delete()
    }

    fun importBiosFromUri(uri: Uri, onProgress: (Int) -> Unit = {}): ImportResult {
        val rawName = sanitizeFileName(getFileName(uri))
        val ext = rawName.substringAfterLast('.', "").lowercase()
        if (ext !in Ps2BiosValidator.SUPPORTED_EXTENSIONS) {
            return ImportResult.Error("Format BIOS .$ext tidak didukung. Pilih file BIOS PS2 (.bin / .rom / .nvm / .mec).")
        }
        val destDir = getPs2BiosDir()
        var tempFile: File? = null
        return try {
            val uniqueName = resolveUniqueFileName(destDir, rawName)
            val part = File(destDir, "$uniqueName.part")
            tempFile = part
            val finalFile = File(destDir, uniqueName)
            val total = try {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            } catch (_: Exception) {
                -1L
            }
            val input = context.contentResolver.openInputStream(uri)
                ?: return ImportResult.Error("Tidak dapat membuka file BIOS yang dipilih.")
            var copied = 0L
            input.use { ins ->
                BufferedOutputStream(FileOutputStream(part), 256 * 1024).use { outs ->
                    val buf = ByteArray(256 * 1024)
                    var lastReport = -1
                    while (true) {
                        val read = ins.read(buf)
                        if (read <= 0) break
                        outs.write(buf, 0, read)
                        copied += read
                        if (total > 0) {
                            val pct = ((copied * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastReport) {
                                lastReport = pct
                                onProgress(pct)
                            }
                        }
                    }
                    outs.flush()
                }
            }
            if (copied <= 0L) {
                part.delete()
                return ImportResult.Error("File BIOS yang dipilih kosong (0 byte).")
            }
            val check = Ps2BiosValidator.validateFile(part, rawName)
            if (check is Ps2BiosCheck.Rejected) {
                part.delete()
                return ImportResult.Error(check.reason)
            }
            if (!part.renameTo(finalFile)) {
                part.copyTo(finalFile, overwrite = true)
                part.delete()
            }
            tempFile = null
            onProgress(100)
            val region = (check as? Ps2BiosCheck.Valid)?.regionHint ?: "PS2 BIOS"
            ImportResult.Success(finalFile.name, finalFile.length(), detail = region)
        } catch (e: Exception) {
            tempFile?.delete()
            ImportResult.Error("Gagal mengimpor BIOS PS2: ${e.localizedMessage ?: "error"}")
        }
    }

    suspend fun listImportedGames(): List<ImportedGame> {
        val prefs = context.dataStore.data.first()
        val fastDir = getGamesDir()
        val legacyDir = getLegacyExternalGamesDir()
        val allDirs = buildList {
            add(fastDir to false)
            if (legacyDir != null && legacyDir.exists() && legacyDir.absolutePath != fastDir.absolutePath) {
                add(legacyDir to true)
            }
        }
        return allDirs.flatMap { (dir, isSlow) ->
            dir.listFiles()
                ?.filter { file ->
                    file.isFile &&
                        file.extension.lowercase() in SUPPORTED_GAME_EXTS &&
                        LegoBatmanValidator.isLegoBatmanFile(file, file.name)
                }
                ?.map { file ->
                    val rawBase = file.nameWithoutExtension
                        .replace('_', ' ')
                        .replace('.', ' ')
                        .trim()
                    val display = if (rawBase.isNotEmpty()) rawBase else file.name
                    val lastPlayed = prefs[Keys.lastPlayedKey(file.name)] ?: 0L
                    val hasState = (0 until SAVE_STATE_SLOT_COUNT).any { slot ->
                        getSaveStateFile(file.name, slot).let { it.exists() && it.length() > 0L }
                    }
                    val regionProfile = Ps2RegionDetector.detectFromNameAndFile(file.name, file.absolutePath)
                    ImportedGame(
                        name = file.name,
                        displayTitle = display,
                        extension = file.extension.uppercase(),
                        path = file.absolutePath,
                        sizeBytes = file.length(),
                        lastPlayedMs = lastPlayed,
                        hasSaveState = hasState,
                        isSlowStorage = isSlow,
                        regionProfile = regionProfile
                    )
                }
                ?: emptyList()
        }.sortedWith(compareByDescending<ImportedGame> { it.lastPlayedMs }.thenBy { it.displayTitle.lowercase() })
    }

    fun migrateGameToFastStorage(game: ImportedGame, onProgress: (Int) -> Unit): ImportResult {
        if (!game.isSlowStorage) return ImportResult.Success(game.name, game.sizeBytes)
        val src = File(game.path)
        if (!src.exists()) return ImportResult.Error("File game tidak ditemukan.")
        val check = LegoBatmanValidator.validateFile(src, game.name)
        if (check is LegoBatmanCheck.Rejected) {
            return ImportResult.Error(check.reason)
        }
        return try {
            val destDir = getGamesDir()
            val uniqueName = resolveUniqueFileName(destDir, src.name)
            val tempFile = File(destDir, "$uniqueName.part")
            val finalFile = File(destDir, uniqueName)
            val total = src.length().coerceAtLeast(1L)
            var copied = 0L
            src.inputStream().use { ins ->
                BufferedOutputStream(FileOutputStream(tempFile), 1024 * 1024).use { outs ->
                    val buf = ByteArray(1024 * 1024)
                    var lastReport = -1
                    while (true) {
                        val read = ins.read(buf)
                        if (read <= 0) break
                        outs.write(buf, 0, read)
                        copied += read
                        val pct = ((copied * 100L) / total).toInt().coerceIn(0, 100)
                        if (pct != lastReport) {
                            lastReport = pct
                            onProgress(pct)
                        }
                    }
                    outs.flush()
                }
            }
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }
            src.delete()
            onProgress(100)
            ImportResult.Success(finalFile.name, finalFile.length())
        } catch (e: Exception) {
            ImportResult.Error("Gagal memindahkan file: ${e.localizedMessage ?: "error"}")
        }
    }

    fun listDrivers(): List<DriverEntry> {
        val builtIn = DriverEntry(
            name = GraphicsSettings.DEFAULT_DRIVER_NAME,
            isBuiltIn = true
        )
        val custom = getDriversDir().listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in setOf("zip", "adpkg") }
            ?.sortedBy { it.name.lowercase() }
            ?.map {
                DriverEntry(
                    name = it.name,
                    isBuiltIn = false,
                    sizeBytes = it.length(),
                    path = it.absolutePath
                )
            }
            ?: emptyList()
        return listOf(builtIn) + custom
    }

    fun deleteGame(game: ImportedGame): Boolean {
        (0 until SAVE_STATE_SLOT_COUNT).forEach { slot ->
            deleteSaveStateSlot(game.name, slot)
        }
        return File(game.path).delete()
    }

    fun deleteDriver(driver: DriverEntry): Boolean {
        if (driver.isBuiltIn || driver.path == null) return false
        return File(driver.path).delete()
    }

    fun getSavesUsageBytes(): Long {
        val saves = getSavesDir().walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val states = getStatesDir().walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return saves + states
    }

    fun getShaderCacheUsageBytes(): Long {
        return getShaderCacheDir().walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun clearShaderCache() {
        getShaderCacheDir().walkBottomUp().forEach { if (it.isFile) it.delete() }
    }

    fun clearAllSaveStates() {
        getStatesDir().listFiles()?.forEach { if (it.isFile) it.delete() }
    }

    fun detectDeviceProfile(): DeviceHardwareProfile = DeviceProfileDetector.detect(context)

    fun inspectEngineStatus(): EngineStatus {
        val hasBios = hasValidMainBios()
        val coreFile = resolveBestPs2Core(hasBios)
        val resDir = File(getSystemDir(), "pcsx2/resources")
        val assetsReady = (resDir.exists() && resDir.listFiles()?.isNotEmpty() == true) ||
            File(getSystemDir(), "pcsx2/GameIndex.yaml").exists() ||
            File(getSystemDir(), "pcsx2/resources/GameIndex.yaml").exists()
        val profile = detectDeviceProfile()
        val abis = Build.SUPPORTED_ABIS.joinToString(", ")
        val coreName = coreFile?.name ?: "libpcee2_libretro.so / libplay_libretro.so"
        val isHleFallback = coreFile?.name == "libplay_libretro.so"
        val cacheMb = getShaderCacheUsageBytes() / (1024f * 1024f)
        return EngineStatus(
            bridgeLoaded = LibretroNative.isBridgeAvailable,
            corePresent = coreFile != null,
            assetsReady = assetsReady,
            biosReady = hasBios,
            coreFileName = coreName,
            glesVersion = profile.glesVersion,
            supportedAbis = abis,
            coreSizeMb = if (coreFile != null) coreFile.length() / (1024f * 1024f) else 0f,
            bridgeError = LibretroNative.loadError,
            usesHleFallback = isHleFallback,
            supportsVulkan = profile.supportsVulkan11,
            vulkanVersionLabel = profile.vulkanVersionLabel,
            shaderCacheMb = cacheMb
        )
    }

    fun getFileName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && idx >= 0) {
                val n = c.getString(idx)
                if (!n.isNullOrBlank()) return n
            }
        }
        return "lego_batman_ps2_${System.currentTimeMillis()}.iso"
    }

    fun importGameFromUri(uri: Uri, onProgress: (Int) -> Unit): ImportResult {
        val rawName = sanitizeFileName(getFileName(uri))
        val ext = rawName.substringAfterLast('.', "").lowercase()
        if (ext !in SUPPORTED_GAME_EXTS) {
            return ImportResult.Error("Diblokir: Format .$ext tidak didukung. Pilih LEGO Batman PS2 (.iso / .chd / .bin).")
        }
        // Fast zero-copy pre-flight header check when SAF provider supports seeking
        val preCheck = tryPreFlightCheck(uri, rawName)
        if (preCheck is LegoBatmanCheck.Rejected && (preCheck.detectedId != null || preCheck.detectedTitle != null)) {
            return ImportResult.Error(preCheck.reason)
        }
        return copyUriToDir(uri, getGamesDir(), rawName, onProgress, validateLegoBatman = true)
    }

    private fun tryPreFlightCheck(uri: Uri, rawName: String): LegoBatmanCheck {
        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.startOffset == 0L && afd.length > 64L) {
                    FileInputStream(afd.fileDescriptor).use { fis ->
                        LegoBatmanValidator.validateChannel(fis.channel, afd.length, rawName)
                    }
                } else {
                    LegoBatmanCheck.Unknown
                }
            } ?: LegoBatmanCheck.Unknown
        } catch (_: Exception) {
            LegoBatmanCheck.Unknown
        }
    }

    fun importDriverFromUri(uri: Uri, onProgress: (Int) -> Unit = {}): ImportResult {
        val rawName = sanitizeFileName(getFileName(uri))
        val ext = rawName.substringAfterLast('.', "").lowercase()
        if (ext !in setOf("zip", "adpkg")) {
            return ImportResult.Error("Format driver .$ext tidak didukung. Pilih file .zip atau .adpkg.")
        }
        return copyUriToDir(uri, getDriversDir(), rawName, onProgress, validateLegoBatman = false)
    }

    private fun copyUriToDir(
        uri: Uri,
        destDir: File,
        fileName: String,
        onProgress: (Int) -> Unit,
        validateLegoBatman: Boolean
    ): ImportResult {
        var tempFile: File? = null
        return try {
            val uniqueName = resolveUniqueFileName(destDir, fileName)
            val part = File(destDir, "$uniqueName.part")
            tempFile = part
            val finalFile = File(destDir, uniqueName)
            val total = try {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            } catch (_: Exception) {
                -1L
            }
            val input = context.contentResolver.openInputStream(uri)
                ?: return ImportResult.Error("Tidak dapat membuka file yang dipilih.")
            var copied = 0L
            input.use { ins ->
                BufferedOutputStream(FileOutputStream(part), 1024 * 1024).use { outs ->
                    val buf = ByteArray(1024 * 1024)
                    var lastReport = -1
                    while (true) {
                        val read = ins.read(buf)
                        if (read <= 0) break
                        outs.write(buf, 0, read)
                        copied += read
                        if (total > 0) {
                            val pct = ((copied * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastReport) {
                                lastReport = pct
                                onProgress(pct)
                            }
                        }
                    }
                    outs.flush()
                }
            }
            if (copied <= 0L) {
                part.delete()
                return ImportResult.Error("File yang dipilih kosong (0 byte).")
            }
            if (validateLegoBatman) {
                val check = LegoBatmanValidator.validateFile(part, fileName)
                if (check !is LegoBatmanCheck.Valid) {
                    part.delete()
                    val reason = (check as? LegoBatmanCheck.Rejected)?.reason
                        ?: "Diblokir: Port ini khusus LEGO Batman: The Videogame PS2 (SLUS-21785 / SLES-55135 / SLPS-25908)."
                    return ImportResult.Error(reason)
                }
            }
            if (!part.renameTo(finalFile)) {
                part.copyTo(finalFile, overwrite = true)
                part.delete()
            }
            tempFile = null
            onProgress(100)
            ImportResult.Success(finalFile.name, finalFile.length())
        } catch (e: Exception) {
            tempFile?.delete()
            ImportResult.Error("Gagal menyalin file: ${e.localizedMessage ?: "error tidak diketahui"}")
        }
    }

    private fun sanitizeFileName(name: String): String {
        return name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "file_${System.currentTimeMillis()}" }
    }

    private fun resolveUniqueFileName(dir: File, fileName: String): String {
        var candidate = fileName
        if (!File(dir, candidate).exists()) return candidate
        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        var idx = 1
        while (File(dir, candidate).exists()) {
            candidate = if (ext.isNotEmpty()) "${base}_$idx.$ext" else "${base}_$idx"
            idx++
        }
        return candidate
    }

    fun ensurePs2SystemAssets(): Boolean {
        val destRoot = File(getSystemDir(), "pcsx2")
        File(destRoot, "bios").mkdirs()
        File(destRoot, "inis").mkdirs()
        File(destRoot, "memcards").mkdirs()
        File(destRoot, "cache").mkdirs()
        File(destRoot, "patches").mkdirs()
        File(destRoot, "gamesettings").mkdirs()
        val resourcesDir = File(destRoot, "resources")
        if (resourcesDir.exists() && resourcesDir.listFiles()?.isNotEmpty() == true) return true
        return try {
            val topEntries = context.assets.list("system/pcsx2") ?: return false
            if (topEntries.isEmpty()) return false
            copyAssetFolder("system/pcsx2", destRoot)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Writes an optimized ARM64 PCSX2.ini consumed by PCEE2 (system/pcsx2/inis/PCSX2.ini)
     * plus a per-region gamesettings/<SERIAL>.ini override tuned for LEGO Batman PS2.
     * Renderer IDs match upstream PCSX2: 14 = Vulkan, 12 = OpenGL/GLES, 13 = Software.
     */
    fun writePs2IniConfig(
        useVulkan: Boolean,
        upscaleMultiplier: Int,
        aspectMode: Int,
        linearFilter: Boolean,
        hwTransform: Boolean,
        disableSlowEffects: Boolean,
        isLowTier: Boolean,
        frameskip: String,
        biosFileName: String,
        blendingAccuracy: BlendingAccuracyMode = BlendingAccuracyMode.MEDIUM,
        hwDownloadMode: HwDownloadMode = HwDownloadMode.ACCURATE,
        autoFlush: Boolean = true,
        halfPixelOffset: Boolean = false,
        fastMemory: Boolean = true,
        enableShaderCache: Boolean = true,
        enablePatches: Boolean = true,
        regionSerial: String? = null
    ): Boolean {
        return try {
            val iniDir = File(getSystemDir(), "pcsx2/inis").apply { mkdirs() }
            val iniFile = File(iniDir, "PCSX2.ini")
            val cacheDir = getShaderCacheDir()
            val patchesDir = getPatchesDir()
            val biosDir = getPs2BiosDir()
            val memcardsDir = File(getSystemDir(), "pcsx2/memcards").apply { mkdirs() }

            val rendererId = when {
                !hwTransform -> 13 // Software
                useVulkan -> 14    // Vulkan zero-copy
                else -> 12         // OpenGL ES 3.2
            }
            val blendLevel = if (isLowTier && disableSlowEffects && blendingAccuracy.iniValue > 1) {
                1
            } else {
                blendingAccuracy.iniValue
            }
            val cycleRate = if (isLowTier && disableSlowEffects) -1 else 0
            val cycleSkip = if (frameskip == "2") 1 else 0
            val texFilter = if (linearFilter) 1 else 0
            val aspectStr = when (aspectMode) {
                1 -> "4:3"
                2 -> "Stretch"
                else -> "16:9"
            }
            val biosLine = if (biosFileName.isNotBlank()) "Bios = $biosFileName\n" else ""
            val content = buildString {
                appendLine("[EmuCore]")
                appendLine("EnableFastBoot = true")
                appendLine("EnablePatches = $enablePatches")
                appendLine("EnableWideScreenPatches = ${aspectMode == 0}")
                appendLine("EnableCheats = false")
                appendLine("EnableThreadPinning = false")
                appendLine()
                appendLine("[Folders]")
                appendLine("Bios = ${biosDir.absolutePath}")
                appendLine("MemoryCards = ${memcardsDir.absolutePath}")
                appendLine("Patches = ${patchesDir.absolutePath}")
                appendLine("Cache = ${cacheDir.absolutePath}")
                appendLine()
                appendLine("[EmuCore/CPU/Recompiler]")
                appendLine("EnableEE = true")
                appendLine("EnableIOP = true")
                appendLine("EnableVU0 = true")
                appendLine("EnableVU1 = true")
                appendLine("EnableFastmem = $fastMemory")
                appendLine("PauseOnTLBMiss = false")
                appendLine()
                appendLine("[EmuCore/Speedhacks]")
                appendLine("EECycleRate = $cycleRate")
                appendLine("EECycleSkip = $cycleSkip")
                appendLine("fastCDVD = true")
                appendLine("IntcStat = true")
                appendLine("WaitLoop = true")
                appendLine("vuFlagHack = true")
                appendLine("vuThread = true")
                appendLine()
                appendLine("[EmuCore/GS]")
                appendLine("Renderer = $rendererId")
                appendLine("upscale_multiplier = ${upscaleMultiplier.coerceIn(1, 3)}")
                appendLine("AspectRatio = $aspectStr")
                appendLine("accurate_blending_unit = $blendLevel")
                appendLine("accurate_date = 1")
                appendLine("filter = $texFilter")
                appendLine("mipmap = 1")
                appendLine("trilinear_filtering = 0")
                appendLine("anisotropy = 0")
                appendLine("fxaa = false")
                appendLine("linear_present_mode = 1")
                appendLine("pcrtc_antiblur = true")
                appendLine("deinterlace_mode = 0")
                appendLine("disable_interlace_offset = true")
                appendLine("DisableShaderCache = ${!enableShaderCache}")
                appendLine("UserHacks = true")
                appendLine("UserHacks_AutoFlush = ${if (autoFlush) 1 else 0}")
                appendLine("UserHacks_round_sprite_offset = 1")
                appendLine("UserHacks_HalfPixelOffset = ${if (halfPixelOffset) 1 else 0}")
                appendLine("UserHacks_Disable_Depth_Support = false")
                appendLine("UserHacks_CPU_FB_Conversion = false")
                appendLine("UserHacks_DisablePartialInvalidation = false")
                appendLine("HWDownloadMode = ${hwDownloadMode.iniValue}")
                appendLine()
                appendLine("[Filenames]")
                append(biosLine)
            }
            iniFile.writeText(content)

            if (!regionSerial.isNullOrBlank() &&
                (regionSerial.startsWith("SLUS") || regionSerial.startsWith("SLES") || regionSerial.startsWith("SLPS"))
            ) {
                val gsDir = getGameSettingsDir()
                val overrideFile = File(gsDir, "$regionSerial.ini")
                overrideFile.writeText(
                    buildString {
                        appendLine("[EmuCore/GS]")
                        appendLine("Renderer = $rendererId")
                        appendLine("accurate_blending_unit = $blendLevel")
                        appendLine("accurate_date = 1")
                        appendLine("UserHacks = true")
                        appendLine("UserHacks_AutoFlush = ${if (autoFlush) 1 else 0}")
                        appendLine("UserHacks_round_sprite_offset = 1")
                        appendLine("UserHacks_HalfPixelOffset = ${if (halfPixelOffset) 1 else 0}")
                        appendLine("HWDownloadMode = ${hwDownloadMode.iniValue}")
                        appendLine("DisableShaderCache = ${!enableShaderCache}")
                        appendLine("pcrtc_antiblur = true")
                        appendLine("disable_interlace_offset = true")
                    }
                )
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun copyAssetFolder(assetPath: String, destDir: File) {
        val list = context.assets.list(assetPath) ?: return
        if (list.isEmpty()) {
            destDir.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                FileOutputStream(destDir).use { output -> input.copyTo(output) }
            }
        } else {
            destDir.mkdirs()
            for (child in list) {
                copyAssetFolder("$assetPath/$child", File(destDir, child))
            }
        }
    }
}
