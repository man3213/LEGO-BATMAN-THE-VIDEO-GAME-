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

data class GraphicsSettings(
    val resolution: String = "640x448", // Default 1x PS2 native smooth; upgradeable to 2x HD / 3x FHD
    val frameskip: String = "auto",     // "0", "1", "2", "auto"
    val aspectMode: Int = 0,            // 0=16:9 Widescreen, 1=4:3 PS2 Klasik, 2=Full
    val renderingMode: String = "Buffered rendering",
    val linearFilter: Boolean = true,
    val hardwareTransform: Boolean = true,
    val vertexCache: Boolean = true,
    val fastMemory: Boolean = true,
    val disableSlowEffects: Boolean = true,
    val lazyTextureCaching: Boolean = true,
    val softwareSkinning: Boolean = true,
    val cacheIsoInRam: Boolean = false,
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
    val isSlowStorage: Boolean = false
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
    val usesHleFallback: Boolean = false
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
        private val CORE_PRIORITY_NO_BIOS = listOf(
            "libplay_libretro.so",
            "libpcee2_libretro.so",
            "libpcsx2_libretro.so"
        )
    }

    private object Keys {
        val RESOLUTION = stringPreferencesKey("resolution")
        val FRAMESKIP = stringPreferencesKey("frameskip")
        val ASPECT = intPreferencesKey("aspect")
        val RENDERING_MODE = stringPreferencesKey("rendering_mode")
        val FILTER = booleanPreferencesKey("linear_filter")
        val HW_TRANSFORM = booleanPreferencesKey("hw_transform")
        val VERTEX_CACHE = booleanPreferencesKey("vertex_cache")
        val FAST_MEMORY = booleanPreferencesKey("fast_memory")
        val DISABLE_SLOW_EFFECTS = booleanPreferencesKey("disable_slow_effects")
        val LAZY_TEX_CACHE = booleanPreferencesKey("lazy_tex_cache")
        val SW_SKINNING = booleanPreferencesKey("sw_skinning")
        val CACHE_ISO = booleanPreferencesKey("cache_iso")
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
            resolution = prefs[Keys.RESOLUTION] ?: "640x448",
            frameskip = prefs[Keys.FRAMESKIP] ?: "auto",
            aspectMode = prefs[Keys.ASPECT] ?: 0,
            renderingMode = prefs[Keys.RENDERING_MODE] ?: "Buffered rendering",
            linearFilter = prefs[Keys.FILTER] ?: true,
            hardwareTransform = prefs[Keys.HW_TRANSFORM] ?: true,
            vertexCache = prefs[Keys.VERTEX_CACHE] ?: true,
            fastMemory = prefs[Keys.FAST_MEMORY] ?: true,
            disableSlowEffects = prefs[Keys.DISABLE_SLOW_EFFECTS] ?: true,
            lazyTextureCaching = prefs[Keys.LAZY_TEX_CACHE] ?: true,
            softwareSkinning = prefs[Keys.SW_SKINNING] ?: true,
            cacheIsoInRam = prefs[Keys.CACHE_ISO] ?: false,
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
            p[Keys.RESOLUTION] = s.resolution
            p[Keys.FRAMESKIP] = s.frameskip
            p[Keys.ASPECT] = s.aspectMode
            p[Keys.RENDERING_MODE] = s.renderingMode
            p[Keys.FILTER] = s.linearFilter
            p[Keys.HW_TRANSFORM] = s.hardwareTransform
            p[Keys.VERTEX_CACHE] = s.vertexCache
            p[Keys.FAST_MEMORY] = s.fastMemory
            p[Keys.DISABLE_SLOW_EFFECTS] = s.disableSlowEffects
            p[Keys.LAZY_TEX_CACHE] = s.lazyTextureCaching
            p[Keys.SW_SKINNING] = s.softwareSkinning
            p[Keys.CACHE_ISO] = s.cacheIsoInRam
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
    fun getSavesDir(): File = File(context.filesDir, "saves").apply { mkdirs() }
    fun getStatesDir(): File = File(context.filesDir, "states").apply { mkdirs() }

    fun getSaveStateFile(gameFileName: String): File {
        val safeBase = gameFileName.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(getStatesDir(), "$safeBase.ps2.slot0.state")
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
                    val hasState = getSaveStateFile(file.name).let { it.exists() && it.length() > 0L }
                    ImportedGame(
                        name = file.name,
                        displayTitle = display,
                        extension = file.extension.uppercase(),
                        path = file.absolutePath,
                        sizeBytes = file.length(),
                        lastPlayedMs = lastPlayed,
                        hasSaveState = hasState,
                        isSlowStorage = isSlow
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
        val stateFile = getSaveStateFile(game.name)
        if (stateFile.exists()) stateFile.delete()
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

    fun clearAllSaveStates() {
        getStatesDir().listFiles()?.forEach { if (it.isFile) it.delete() }
    }

    fun detectDeviceProfile(): DeviceHardwareProfile = DeviceProfileDetector.detect(context)

    fun inspectEngineStatus(): EngineStatus {
        val hasBios = hasValidMainBios()
        val coreFile = resolveBestPs2Core(hasBios)
        val resDir = File(getSystemDir(), "pcsx2/resources")
        val assetsReady = (resDir.exists() && resDir.listFiles()?.isNotEmpty() == true) ||
            File(getSystemDir(), "pcsx2/GameIndex.yaml").exists()
        val am = context.getSystemService(ActivityManager::class.java)
        val glesVer = am?.deviceConfigurationInfo?.glEsVersion ?: "3.0"
        val abis = Build.SUPPORTED_ABIS.joinToString(", ")
        val coreName = coreFile?.name ?: "libpcee2_libretro.so / libplay_libretro.so"
        val isHleFallback = coreFile?.name == "libplay_libretro.so"
        return EngineStatus(
            bridgeLoaded = LibretroNative.isBridgeAvailable,
            corePresent = coreFile != null,
            assetsReady = assetsReady,
            biosReady = hasBios,
            coreFileName = coreName,
            glesVersion = glesVer,
            supportedAbis = abis,
            coreSizeMb = if (coreFile != null) coreFile.length() / (1024f * 1024f) else 0f,
            bridgeError = LibretroNative.loadError,
            usesHleFallback = isHleFallback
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
     * Writes an optimized ARM64 baseline PCSX2.ini consumed by PCEE2 (system/pcsx2/inis/PCSX2.ini).
     * Enables MTVU multi-threading, accurate blending (eliminates black alpha boxes on HUD/glows),
     * AutoFlush sprites, and safe OpenGL ES 3.2 rendering without overwriting BIOS/memcard data.
     */
    fun writePs2IniConfig(
        upscaleMultiplier: Int,
        aspectMode: Int,
        linearFilter: Boolean,
        hwTransform: Boolean,
        disableSlowEffects: Boolean,
        isLowTier: Boolean,
        frameskip: String,
        biosFileName: String
    ): Boolean {
        return try {
            val iniDir = File(getSystemDir(), "pcsx2/inis").apply { mkdirs() }
            val iniFile = File(iniDir, "PCSX2.ini")
            val rendererId = if (hwTransform) 12 else 13 // 12 = OpenGL / GLES 3.2, 13 = Software
            val blendLevel = if (isLowTier && disableSlowEffects) 1 else 2 // 1=Basic, 2=Medium (fixes black alpha boxes)
            val cycleRate = if (isLowTier && disableSlowEffects) -1 else 0
            val cycleSkip = if (frameskip == "2") 1 else 0
            val texFilter = if (linearFilter) 1 else 0 // 1 = Bilinear PS2 (avoids sprite seams)
            val aspectStr = when (aspectMode) {
                1 -> "4:3"
                2 -> "Stretch"
                else -> "16:9"
            }
            val biosLine = if (biosFileName.isNotBlank()) "Bios = $biosFileName\n" else ""
            val content = buildString {
                appendLine("[EmuCore]")
                appendLine("EnableFastBoot = true")
                appendLine("EnablePatches = true")
                appendLine("EnableWideScreenPatches = ${aspectMode == 0}")
                appendLine("EnableCheats = false")
                appendLine("EnableThreadPinning = false")
                appendLine()
                appendLine("[EmuCore/CPU/Recompiler]")
                appendLine("EnableEE = true")
                appendLine("EnableIOP = true")
                appendLine("EnableVU0 = true")
                appendLine("EnableVU1 = true")
                appendLine("EnableFastmem = true")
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
                appendLine("UserHacks = true")
                appendLine("UserHacks_AutoFlush = 1")
                appendLine("UserHacks_round_sprite_offset = 1")
                appendLine("UserHacks_HalfPixelOffset = 0")
                appendLine("UserHacks_Disable_Depth_Support = false")
                appendLine("UserHacks_CPU_FB_Conversion = false")
                appendLine("UserHacks_DisablePartialInvalidation = false")
                appendLine("HWDownloadMode = 0")
                appendLine()
                appendLine("[Filenames]")
                append(biosLine)
            }
            iniFile.writeText(content)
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
