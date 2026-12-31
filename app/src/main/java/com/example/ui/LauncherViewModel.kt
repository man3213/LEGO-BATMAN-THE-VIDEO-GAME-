package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.BiosEntry
import com.example.data.BlendingAccuracyMode
import com.example.data.ColorPreset
import com.example.data.DeviceHardwareProfile
import com.example.data.DeviceTier
import com.example.data.DriverEntry
import com.example.data.EngineStatus
import com.example.data.GamepadDeviceInfo
import com.example.data.GpuFamily
import com.example.data.GraphicsSettings
import com.example.data.HwDownloadMode
import com.example.data.ImportResult
import com.example.data.ImportedGame
import com.example.data.LauncherRepository
import com.example.data.PnachPatchEntry
import com.example.data.PnachPatchManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LauncherUiState(
    val selectedTab: Int = 0,
    val games: List<ImportedGame> = emptyList(),
    val biosList: List<BiosEntry> = emptyList(),
    val patches: List<PnachPatchEntry> = emptyList(),
    val drivers: List<DriverEntry> = emptyList(),
    val engineStatus: EngineStatus = EngineStatus(
        bridgeLoaded = false,
        corePresent = false,
        assetsReady = false,
        biosReady = false,
        coreFileName = "libpcee2_libretro.so / libplay_libretro.so",
        glesVersion = "3.0",
        supportedAbis = "arm64-v8a",
        coreSizeMb = 0f
    ),
    val searchQuery: String = "",
    val importProgress: Int? = null,
    val importLabel: String = "",
    val savesUsageKb: Long = 0L,
    val shaderCacheKb: Long = 0L,
    val connectedPads: List<GamepadDeviceInfo> = emptyList(),
    val statusMessage: String? = null,
    val deviceProfile: DeviceHardwareProfile = DeviceHardwareProfile(
        tier = DeviceTier.BALANCED,
        totalRamGb = 6f,
        cpuCores = 8,
        is64Bit = true,
        glesMajor = 3,
        glesVersion = "3.0",
        socHint = "unknown",
        gpuName = "Mendeteksi GPU...",
        gpuVendor = "",
        gpuFamily = GpuFamily.OTHER,
        recommendedFboWidth = 1280,
        recommendedFboHeight = 896,
        summary = "Mendeteksi spesifikasi perangkat..."
    )
)

class LauncherViewModel(
    private val repo: LauncherRepository,
    private val patchManager: PnachPatchManager
) : ViewModel() {

    val settings: StateFlow<GraphicsSettings> = repo.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GraphicsSettings()
    )

    private val _uiState = MutableStateFlow(LauncherUiState())
    val uiState: StateFlow<LauncherUiState> = _uiState.asStateFlow()

    init {
        refreshAll()
    }

    fun refreshAll() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.ensurePs2SystemAssets() }
            val games = withContext(Dispatchers.IO) { repo.listImportedGames() }
            val biosList = withContext(Dispatchers.IO) { repo.listBiosFiles() }
            val patches = withContext(Dispatchers.IO) { patchManager.listPatches() }
            val drivers = withContext(Dispatchers.IO) { repo.listDrivers() }
            val engine = withContext(Dispatchers.IO) { repo.inspectEngineStatus() }
            val savesKb = withContext(Dispatchers.IO) { repo.getSavesUsageBytes() / 1024L }
            val cacheKb = withContext(Dispatchers.IO) { repo.getShaderCacheUsageBytes() / 1024L }
            val profile = withContext(Dispatchers.IO) { repo.detectDeviceProfile() }
            _uiState.update {
                it.copy(
                    games = games,
                    biosList = biosList,
                    patches = patches,
                    drivers = drivers,
                    engineStatus = engine,
                    savesUsageKb = savesKb,
                    shaderCacheKb = cacheKb,
                    deviceProfile = profile
                )
            }
        }
    }

    fun autoOptimizeForDevice() {
        val profile = _uiState.value.deviceProfile
        val optimized = profile.recommendedSettings(settings.value)
        saveSettings(optimized)
        _uiState.update {
            it.copy(statusMessage = "Auto-optimasi ${profile.tier.badge} diterapkan")
        }
    }

    fun selectTab(index: Int) {
        _uiState.update { it.copy(selectedTab = index) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun updateConnectedPads(pads: List<GamepadDeviceInfo>) {
        _uiState.update { it.copy(connectedPads = pads) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun saveSettings(updated: GraphicsSettings) {
        viewModelScope.launch { repo.saveSettings(updated) }
    }

    fun applyColorPreset(preset: ColorPreset) {
        val updated = settings.value.copy(
            colorPreset = preset,
            brightness = preset.brightness,
            contrast = preset.contrast,
            gamma = preset.gamma,
            saturation = preset.saturation,
            expandTvRange = preset.expandTvRange
        )
        saveSettings(updated)
        _uiState.update { it.copy(statusMessage = "Profil warna ${preset.label} aktif") }
    }

    fun resetColorSettings() {
        val updated = settings.value.copy(
            colorPreset = ColorPreset.PS2_STANDARD,
            brightness = 0.0f,
            contrast = 1.0f,
            gamma = 1.0f,
            saturation = 1.0f,
            expandTvRange = false,
            swapRedBlue = false
        )
        saveSettings(updated)
        _uiState.update { it.copy(statusMessage = "Koreksi warna dikembalikan ke standar PS2") }
    }

    fun applyGraphicsPreset(preset: String) {
        val current = settings.value
        val fastmemSafe = _uiState.value.deviceProfile.fastmemSafe
        val updated = when (preset) {
            "battery" -> current.copy(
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
                cacheIsoInRam = false
            )
            "sharp" -> current.copy(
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
                cacheIsoInRam = false
            )
            else -> current.copy( // balanced (optimal mid-range PS2 profile)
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
                cacheIsoInRam = false
            )
        }
        saveSettings(updated)
        val label = when (preset) {
            "battery" -> "Preset Hemat (1x PS2 Skip FX) diterapkan"
            "sharp" -> "Preset Tajam (2x HD PS2) diterapkan"
            else -> "Preset Optimal Lancar (1x PS2 Auto-FS) diterapkan"
        }
        _uiState.update { it.copy(statusMessage = label) }
    }

    fun importGame(uri: Uri) {
        if (_uiState.value.importProgress != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(importProgress = 0, importLabel = "Memvalidasi & menyalin game PS2...") }
            val result = withContext(Dispatchers.IO) {
                repo.importGameFromUri(uri) { pct ->
                    _uiState.update { it.copy(importProgress = pct) }
                }
            }
            val games = withContext(Dispatchers.IO) { repo.listImportedGames() }
            val msg = when (result) {
                is ImportResult.Success -> "Berhasil menambahkan ${result.fileName}"
                is ImportResult.Error -> result.message
            }
            _uiState.update {
                it.copy(
                    importProgress = null,
                    importLabel = "",
                    games = games,
                    statusMessage = msg
                )
            }
        }
    }

    fun importBios(uri: Uri) {
        if (_uiState.value.importProgress != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(importProgress = 0, importLabel = "Mengimpor BIOS PS2...") }
            val result = withContext(Dispatchers.IO) {
                repo.importBiosFromUri(uri) { pct ->
                    _uiState.update { it.copy(importProgress = pct) }
                }
            }
            val biosList = withContext(Dispatchers.IO) { repo.listBiosFiles() }
            val engine = withContext(Dispatchers.IO) { repo.inspectEngineStatus() }
            val msg = when (result) {
                is ImportResult.Success -> {
                    val isMain = biosList.firstOrNull { it.name == result.fileName }?.isMainRom == true
                    if (isMain) {
                        repo.saveSettings(settings.value.copy(activeBiosName = result.fileName))
                    }
                    val suffix = if (result.detail.isNotBlank()) " (${result.detail})" else ""
                    "BIOS PS2 ditambahkan: ${result.fileName}$suffix"
                }
                is ImportResult.Error -> result.message
            }
            _uiState.update {
                it.copy(
                    importProgress = null,
                    importLabel = "",
                    biosList = biosList,
                    engineStatus = engine,
                    statusMessage = msg
                )
            }
        }
    }

    fun selectBios(name: String) {
        saveSettings(settings.value.copy(activeBiosName = name))
        _uiState.update { it.copy(statusMessage = "BIOS aktif dipilih: $name") }
    }

    fun deleteBios(entry: BiosEntry) {
        viewModelScope.launch {
            val wasActive = settings.value.activeBiosName == entry.name
            withContext(Dispatchers.IO) { repo.deleteBios(entry) }
            val biosList = withContext(Dispatchers.IO) { repo.listBiosFiles() }
            if (wasActive) {
                val nextMain = biosList.firstOrNull { it.isMainRom }?.name.orEmpty()
                repo.saveSettings(settings.value.copy(activeBiosName = nextMain))
            }
            val engine = withContext(Dispatchers.IO) { repo.inspectEngineStatus() }
            _uiState.update {
                it.copy(
                    biosList = biosList,
                    engineStatus = engine,
                    statusMessage = "BIOS ${entry.name} dihapus"
                )
            }
        }
    }

    fun importPatch(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { patchManager.importPatchFromUri(uri) }
            val patches = withContext(Dispatchers.IO) { patchManager.listPatches() }
            val msg = when (result) {
                is ImportResult.Success -> "Patch ditambahkan: ${result.fileName}"
                is ImportResult.Error -> result.message
            }
            _uiState.update { it.copy(patches = patches, statusMessage = msg) }
        }
    }

    fun togglePatch(entry: PnachPatchEntry, enabled: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { patchManager.togglePatch(entry, enabled) }
            val patches = withContext(Dispatchers.IO) { patchManager.listPatches() }
            _uiState.update {
                it.copy(
                    patches = patches,
                    statusMessage = "${entry.displayTitle}: ${if (enabled) "Aktif" else "Nonaktif"}"
                )
            }
        }
    }

    fun deletePatch(entry: PnachPatchEntry) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { patchManager.deletePatch(entry) }
            val patches = withContext(Dispatchers.IO) { patchManager.listPatches() }
            _uiState.update {
                it.copy(
                    patches = patches,
                    statusMessage = "Patch ${entry.displayTitle} dihapus"
                )
            }
        }
    }

    fun migrateGame(game: ImportedGame) {
        if (!game.isSlowStorage || _uiState.value.importProgress != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(importProgress = 0, importLabel = "Memindahkan ke penyimpanan cepat...") }
            val result = withContext(Dispatchers.IO) {
                repo.migrateGameToFastStorage(game) { pct ->
                    _uiState.update { it.copy(importProgress = pct) }
                }
            }
            val games = withContext(Dispatchers.IO) { repo.listImportedGames() }
            val msg = when (result) {
                is ImportResult.Success -> "${game.displayTitle} dipindah ke storage cepat!"
                is ImportResult.Error -> result.message
            }
            _uiState.update {
                it.copy(
                    importProgress = null,
                    importLabel = "",
                    games = games,
                    statusMessage = msg
                )
            }
        }
    }

    fun deleteGame(game: ImportedGame) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.deleteGame(game) }
            val games = withContext(Dispatchers.IO) { repo.listImportedGames() }
            val savesKb = withContext(Dispatchers.IO) { repo.getSavesUsageBytes() / 1024L }
            _uiState.update {
                it.copy(
                    games = games,
                    savesUsageKb = savesKb,
                    statusMessage = "Game ${game.displayTitle} dihapus"
                )
            }
        }
    }

    fun markGamePlayed(fileName: String) {
        viewModelScope.launch {
            repo.markGamePlayed(fileName)
        }
    }

    fun importDriver(uri: Uri) {
        if (_uiState.value.importProgress != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(importProgress = 0, importLabel = "Mengimpor custom driver...") }
            val result = withContext(Dispatchers.IO) {
                repo.importDriverFromUri(uri) { pct ->
                    _uiState.update { it.copy(importProgress = pct) }
                }
            }
            val drivers = withContext(Dispatchers.IO) { repo.listDrivers() }
            val msg = when (result) {
                is ImportResult.Success -> {
                    repo.saveSettings(settings.value.copy(activeDriverName = result.fileName))
                    "Driver diimpor & dipilih: ${result.fileName}"
                }
                is ImportResult.Error -> result.message
            }
            _uiState.update {
                it.copy(
                    importProgress = null,
                    importLabel = "",
                    drivers = drivers,
                    statusMessage = msg
                )
            }
        }
    }

    fun selectDriver(name: String) {
        saveSettings(settings.value.copy(activeDriverName = name))
    }

    fun deleteDriver(driver: DriverEntry) {
        viewModelScope.launch {
            val wasActive = settings.value.activeDriverName == driver.name
            withContext(Dispatchers.IO) { repo.deleteDriver(driver) }
            if (wasActive) {
                repo.saveSettings(settings.value.copy(activeDriverName = GraphicsSettings.DEFAULT_DRIVER_NAME))
            }
            val drivers = withContext(Dispatchers.IO) { repo.listDrivers() }
            _uiState.update {
                it.copy(
                    drivers = drivers,
                    statusMessage = "Driver ${driver.name} dihapus"
                )
            }
        }
    }

    fun clearAllSaveStates() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.clearAllSaveStates() }
            refreshAll()
            _uiState.update { it.copy(statusMessage = "Semua save state telah dibersihkan") }
        }
    }

    fun clearShaderCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.clearShaderCache() }
            val cacheKb = withContext(Dispatchers.IO) { repo.getShaderCacheUsageBytes() / 1024L }
            val engine = withContext(Dispatchers.IO) { repo.inspectEngineStatus() }
            _uiState.update {
                it.copy(
                    shaderCacheKb = cacheKb,
                    engineStatus = engine,
                    statusMessage = "Cache shader PS2 dibersihkan"
                )
            }
        }
    }

    class Factory(
        private val repo: LauncherRepository,
        private val patchManager: PnachPatchManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LauncherViewModel(repo, patchManager) as T
        }
    }
}
