package com.example

import android.content.Intent
import android.hardware.input.InputManager
import android.os.Build
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.outlined.Gamepad
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.GamepadDeviceInfo
import com.example.data.GamepadLiveState
import com.example.data.ImportedGame
import com.example.data.LauncherRepository
import com.example.data.PnachPatchManager
import com.example.ui.DriversTab
import com.example.ui.GamepadTab
import com.example.ui.GamesTab
import com.example.ui.GraphicsTab
import com.example.ui.LauncherViewModel
import com.example.ui.StatusPill
import com.example.ui.theme.GothamGold
import com.example.ui.theme.GothamGoldBorder
import com.example.ui.theme.GothamGoldContainer
import com.example.ui.theme.GothamMidnight
import com.example.ui.theme.GothamNavy
import com.example.ui.theme.GothamSurface
import com.example.ui.theme.GothamSurfaceElevated
import com.example.ui.theme.GothamTextMuted
import com.example.ui.theme.GothamTextSecondary
import com.example.ui.theme.LegoBatmanPs2Theme
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs

class MainActivity : ComponentActivity() {

    private val repo by lazy { LauncherRepository(applicationContext) }
    private val patchManager by lazy { PnachPatchManager(applicationContext) }
    private val viewModel: LauncherViewModel by viewModels { LauncherViewModel.Factory(repo, patchManager) }

    private val _livePadState = MutableStateFlow(GamepadLiveState())
    val livePadState: StateFlow<GamepadLiveState> = _livePadState.asStateFlow()
    private var analogL2Down = false
    private var analogR2Down = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            LegoBatmanPs2Theme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                val settings by viewModel.settings.collectAsStateWithLifecycle()
                val padState by livePadState.collectAsStateWithLifecycle()

                LauncherScreen(
                    viewModel = viewModel,
                    uiState = uiState,
                    settings = settings,
                    livePadState = padState
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshAll()
        viewModel.updateConnectedPads(scanGamepads())
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val label = keyLabel(keyCode)
        if (label != null && viewModel.uiState.value.selectedTab == 3) {
            _livePadState.update { it.copy(pressedButtons = it.pressedButtons + label) }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val label = keyLabel(keyCode)
        if (label != null && viewModel.uiState.value.selectedTab == 3) {
            _livePadState.update { it.copy(pressedButtons = it.pressedButtons - label) }
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (viewModel.uiState.value.selectedTab == 3 &&
            (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK &&
            event.action == MotionEvent.ACTION_MOVE
        ) {
            val lx = deadzone(event.getAxisValue(MotionEvent.AXIS_X))
            val ly = deadzone(event.getAxisValue(MotionEvent.AXIS_Y))
            val rx = deadzone(
                event.getAxisValue(MotionEvent.AXIS_Z).takeIf { abs(it) > 0.01f }
                    ?: event.getAxisValue(MotionEvent.AXIS_RX)
            )
            val ry = deadzone(
                event.getAxisValue(MotionEvent.AXIS_RZ).takeIf { abs(it) > 0.01f }
                    ?: event.getAxisValue(MotionEvent.AXIS_RY)
            )
            val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val lTrig = event.getAxisValue(MotionEvent.AXIS_LTRIGGER)
                .coerceAtLeast(event.getAxisValue(MotionEvent.AXIS_BRAKE))
            val rTrig = event.getAxisValue(MotionEvent.AXIS_RTRIGGER)
                .coerceAtLeast(event.getAxisValue(MotionEvent.AXIS_GAS))
            val l2Now = lTrig > 0.35f
            val r2Now = rTrig > 0.35f
            val l2Changed = l2Now != analogL2Down
            val r2Changed = r2Now != analogR2Down
            analogL2Down = l2Now
            analogR2Down = r2Now
            _livePadState.update { state ->
                val updatedButtons = if (l2Changed || r2Changed) {
                    state.pressedButtons.toMutableSet().apply {
                        if (l2Changed) { if (l2Now) add("L2") else remove("L2") }
                        if (r2Changed) { if (r2Now) add("R2") else remove("R2") }
                    }
                } else {
                    state.pressedButtons
                }
                state.copy(
                    pressedButtons = updatedButtons,
                    analogX = lx,
                    analogY = ly,
                    analogRx = rx,
                    analogRy = ry,
                    hatX = hx,
                    hatY = hy
                )
            }
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    private fun deadzone(v: Float): Float = if (abs(v) < 0.12f) 0f else v.coerceIn(-1f, 1f)

    private fun keyLabel(keyCode: Int): String? = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> "A / Cross"
        KeyEvent.KEYCODE_BUTTON_B -> "B / Circle"
        KeyEvent.KEYCODE_BUTTON_X -> "X / Square"
        KeyEvent.KEYCODE_BUTTON_Y -> "Y / Triangle"
        KeyEvent.KEYCODE_BUTTON_L1 -> "L1"
        KeyEvent.KEYCODE_BUTTON_R1 -> "R1"
        KeyEvent.KEYCODE_BUTTON_L2 -> "L2"
        KeyEvent.KEYCODE_BUTTON_R2 -> "R2"
        KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3"
        KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3"
        KeyEvent.KEYCODE_BUTTON_SELECT -> "SELECT"
        KeyEvent.KEYCODE_BUTTON_START -> "START"
        KeyEvent.KEYCODE_BUTTON_MODE -> "MODE"
        KeyEvent.KEYCODE_DPAD_UP -> "UP"
        KeyEvent.KEYCODE_DPAD_DOWN -> "DOWN"
        KeyEvent.KEYCODE_DPAD_LEFT -> "LEFT"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "RIGHT"
        else -> null
    }
}

private data class NavTab(
    val title: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

@Composable
private fun LauncherScreen(
    viewModel: LauncherViewModel,
    uiState: com.example.ui.LauncherUiState,
    settings: com.example.data.GraphicsSettings,
    livePadState: GamepadLiveState
) {
    val ctx = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessage()
        }
    }

    DisposableEffect(ctx) {
        val im = ctx.getSystemService(InputManager::class.java)
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id: Int) {
                viewModel.updateConnectedPads(scanGamepads())
            }

            override fun onInputDeviceRemoved(id: Int) {
                viewModel.updateConnectedPads(scanGamepads())
            }

            override fun onInputDeviceChanged(id: Int) {
                viewModel.updateConnectedPads(scanGamepads())
            }
        }
        im?.registerInputDeviceListener(listener, null)
        onDispose { im?.unregisterInputDeviceListener(listener) }
    }

    val gamePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importGame(uri)
    }

    val biosPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importBios(uri)
    }

    val patchPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importPatch(uri)
    }

    val driverPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importDriver(uri)
    }

    var pendingLaunchWithoutBios by remember { mutableStateOf<ImportedGame?>(null) }

    fun launchGame(game: ImportedGame) {
        viewModel.markGamePlayed(game.name)
        val intent = Intent(ctx, EmulationActivity::class.java).apply {
            putExtra(EmulationActivity.EXTRA_GAME_PATH, game.path)
            putExtra(EmulationActivity.EXTRA_GAME_NAME, game.name)
            putExtra(EmulationActivity.EXTRA_GAME_TITLE, game.displayTitle)
            putExtra(EmulationActivity.EXTRA_BACKEND_MODE, settings.backendMode.name)
            putExtra(EmulationActivity.EXTRA_RESOLUTION, settings.resolution)
            putExtra(EmulationActivity.EXTRA_FRAMESKIP, settings.frameskip)
            putExtra(EmulationActivity.EXTRA_ASPECT_MODE, settings.aspectMode)
            putExtra(EmulationActivity.EXTRA_RENDERING_MODE, settings.renderingMode)
            putExtra(EmulationActivity.EXTRA_BLENDING_ACCURACY, settings.blendingAccuracy.name)
            putExtra(EmulationActivity.EXTRA_HW_DOWNLOAD_MODE, settings.hwDownloadMode.name)
            putExtra(EmulationActivity.EXTRA_AUTO_FLUSH, settings.autoFlush)
            putExtra(EmulationActivity.EXTRA_HALF_PIXEL_OFFSET, settings.halfPixelOffset)
            putExtra(EmulationActivity.EXTRA_LINEAR_FILTER, settings.linearFilter)
            putExtra(EmulationActivity.EXTRA_HW_TRANSFORM, settings.hardwareTransform)
            putExtra(EmulationActivity.EXTRA_VERTEX_CACHE, settings.vertexCache)
            putExtra(EmulationActivity.EXTRA_FAST_MEMORY, settings.fastMemory)
            putExtra(EmulationActivity.EXTRA_DISABLE_SLOW_EFFECTS, settings.disableSlowEffects)
            putExtra(EmulationActivity.EXTRA_LAZY_TEX_CACHE, settings.lazyTextureCaching)
            putExtra(EmulationActivity.EXTRA_SW_SKINNING, settings.softwareSkinning)
            putExtra(EmulationActivity.EXTRA_CACHE_ISO, settings.cacheIsoInRam)
            putExtra(EmulationActivity.EXTRA_ENABLE_SHADER_CACHE, settings.enableShaderCache)
            putExtra(EmulationActivity.EXTRA_SYNC_REFRESH_RATE, settings.syncRefreshRate)
            putExtra(EmulationActivity.EXTRA_THERMAL_PROTECTION, settings.thermalProtection)
            putExtra(EmulationActivity.EXTRA_ALLOW_HLE_FALLBACK, settings.allowHleFallback)
            putExtra(EmulationActivity.EXTRA_BRIGHTNESS, settings.brightness)
            putExtra(EmulationActivity.EXTRA_CONTRAST, settings.contrast)
            putExtra(EmulationActivity.EXTRA_GAMMA, settings.gamma)
            putExtra(EmulationActivity.EXTRA_SATURATION, settings.saturation)
            putExtra(EmulationActivity.EXTRA_EXPAND_TV_RANGE, settings.expandTvRange)
            putExtra(EmulationActivity.EXTRA_SWAP_RB, settings.swapRedBlue)
            putExtra(EmulationActivity.EXTRA_REGION_SERIAL, game.regionProfile.serial)
            putExtra(EmulationActivity.EXTRA_REGION_VSYNC_HZ, game.regionProfile.region.targetVsyncHz)
            putExtra(EmulationActivity.EXTRA_DEVICE_TIER, uiState.deviceProfile.tier.name)
            putExtra(EmulationActivity.EXTRA_ACTIVE_BIOS, settings.activeBiosName)
            putExtra(EmulationActivity.EXTRA_SHOW_FPS, settings.showFps)
            putExtra(EmulationActivity.EXTRA_VIRTUAL_PAD, settings.showVirtualPad)
            putExtra(EmulationActivity.EXTRA_PAD_OPACITY, settings.padOpacity)
            putExtra(EmulationActivity.EXTRA_PAD_SCALE, settings.padScale)
            putExtra(EmulationActivity.EXTRA_HAPTIC, settings.hapticFeedback)
        }
        ctx.startActivity(intent)
    }

    val tabs = listOf(
        NavTab(stringResource(R.string.tab_games), Icons.Rounded.SportsEsports, Icons.Outlined.SportsEsports, "nav_games"),
        NavTab(stringResource(R.string.tab_graphics), Icons.Rounded.Tune, Icons.Outlined.Tune, "nav_graphics"),
        NavTab(stringResource(R.string.tab_drivers), Icons.Rounded.Memory, Icons.Outlined.Memory, "nav_drivers"),
        NavTab(stringResource(R.string.tab_gamepad), Icons.Rounded.Gamepad, Icons.Outlined.Gamepad, "nav_gamepad")
    )

    Box(modifier = Modifier.fillMaxSize()) {
        // Gotham Night Background Art
        Image(
            painter = painterResource(R.drawable.img_bg_launcher),
            contentDescription = stringResource(R.string.cd_background),
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0.0f to GothamMidnight.copy(alpha = 0.90f),
                            0.30f to GothamNavy.copy(alpha = 0.78f),
                            0.75f to GothamMidnight.copy(alpha = 0.86f),
                            1.0f to GothamMidnight.copy(alpha = 0.95f)
                        )
                    )
                )
        )

        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
            ) {
                // Horizontal/Landscape-optimized Navigation Rail preserving exact Gotham Night styling
                NavigationRail(
                    containerColor = GothamMidnight.copy(alpha = 0.92f),
                    contentColor = GothamGold,
                    modifier = Modifier
                        .fillMaxHeight()
                        .border(width = 1.dp, color = GothamGoldBorder.copy(alpha = 0.35f)),
                    header = {
                        Spacer(Modifier.height(6.dp))
                        Image(
                            painter = painterResource(R.drawable.ic_app_logo),
                            contentDescription = stringResource(R.string.cd_app_logo),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.2.dp, GothamGold.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                ) {
                    Spacer(Modifier.weight(1f))
                    tabs.forEachIndexed { index, tab ->
                        val selected = uiState.selectedTab == index
                        NavigationRailItem(
                            selected = selected,
                            onClick = { viewModel.selectTab(index) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = tab.title
                                )
                            },
                            label = {
                                Text(
                                    text = tab.title,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = GothamGold,
                                selectedTextColor = GothamGold,
                                indicatorColor = GothamGoldContainer,
                                unselectedIconColor = GothamTextMuted,
                                unselectedTextColor = GothamTextMuted
                            ),
                            modifier = Modifier.testTag(tab.testTag)
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }

                // Main Content Area
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    LauncherHeader(
                        connectedPadName = uiState.connectedPads.firstOrNull()?.name,
                        gameCount = uiState.games.size,
                        biosReady = uiState.engineStatus.biosReady
                    )

                    Spacer(Modifier.height(10.dp))

                    AnimatedContent(
                        targetState = uiState.selectedTab,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "tab_content",
                        modifier = Modifier.weight(1f)
                    ) { tab ->
                        when (tab) {
                            0 -> GamesTab(
                                uiState = uiState,
                                activeBiosName = settings.activeBiosName,
                                onAddGame = { gamePicker.launch(arrayOf("*/*")) },
                                onAddBios = { biosPicker.launch(arrayOf("*/*")) },
                                onSelectBios = viewModel::selectBios,
                                onDeleteBios = viewModel::deleteBios,
                                onImportPatch = { patchPicker.launch(arrayOf("*/*")) },
                                onTogglePatch = viewModel::togglePatch,
                                onDeletePatch = viewModel::deletePatch,
                                onSearchChange = viewModel::updateSearchQuery,
                                onPlay = { game ->
                                    if (!uiState.engineStatus.biosReady && !settings.allowHleFallback) {
                                        pendingLaunchWithoutBios = game
                                    } else {
                                        launchGame(game)
                                    }
                                },
                                onDelete = viewModel::deleteGame,
                                onMigrateGame = viewModel::migrateGame,
                                onPreviewPad = {
                                    val intent = Intent(ctx, EmulationActivity::class.java).apply {
                                        putExtra(EmulationActivity.EXTRA_PREVIEW_MODE, true)
                                        putExtra(EmulationActivity.EXTRA_GAME_TITLE, "Mode Uji Kontrol PS2")
                                        putExtra(EmulationActivity.EXTRA_SHOW_FPS, settings.showFps)
                                        putExtra(EmulationActivity.EXTRA_VIRTUAL_PAD, true)
                                        putExtra(EmulationActivity.EXTRA_PAD_OPACITY, settings.padOpacity)
                                        putExtra(EmulationActivity.EXTRA_PAD_SCALE, settings.padScale)
                                        putExtra(EmulationActivity.EXTRA_HAPTIC, settings.hapticFeedback)
                                    }
                                    ctx.startActivity(intent)
                                }
                            )
                            1 -> GraphicsTab(
                                settings = settings,
                                deviceProfile = uiState.deviceProfile,
                                savesUsageKb = uiState.savesUsageKb,
                                shaderCacheKb = uiState.shaderCacheKb,
                                onSave = viewModel::saveSettings,
                                onApplyPreset = viewModel::applyGraphicsPreset,
                                onApplyColorPreset = viewModel::applyColorPreset,
                                onResetColor = viewModel::resetColorSettings,
                                onAutoOptimize = viewModel::autoOptimizeForDevice,
                                onClearSaveStates = viewModel::clearAllSaveStates,
                                onClearShaderCache = viewModel::clearShaderCache
                            )
                            2 -> DriversTab(
                                uiState = uiState,
                                activeDriver = settings.activeDriverName,
                                onImportDriver = { driverPicker.launch(arrayOf("*/*")) },
                                onSelectDriver = viewModel::selectDriver,
                                onDeleteDriver = viewModel::deleteDriver
                            )
                            3 -> GamepadTab(
                                connectedPads = uiState.connectedPads,
                                liveState = livePadState,
                                settings = settings,
                                onSave = viewModel::saveSettings
                            )
                        }
                    }
                }
            }
        }

        pendingLaunchWithoutBios?.let { game ->
            AlertDialog(
                onDismissRequest = { pendingLaunchWithoutBios = null },
                containerColor = GothamSurfaceElevated,
                title = {
                    Text(
                        text = "BIOS PS2 Belum Terpasang",
                        color = GothamGold,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = "Tanpa dump BIOS PS2 asli (.bin ~4 MB), core PCEE2 tidak bisa berjalan sehingga aplikasi terpaksa memakai cadangan PLAY! HLE yang rentan bug warna & FPS rendah di LEGO Batman. Pasang BIOS PS2 milikmu untuk hasil optimal.",
                        style = MaterialTheme.typography.bodySmall,
                        color = GothamTextSecondary
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            pendingLaunchWithoutBios = null
                            biosPicker.launch(arrayOf("*/*"))
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = GothamGold,
                            contentColor = GothamNavy
                        ),
                        modifier = Modifier.testTag("bios_gate_add_button")
                    ) {
                        Text("Tambah BIOS PS2")
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = {
                            pendingLaunchWithoutBios = null
                            launchGame(game)
                        },
                        modifier = Modifier.testTag("bios_gate_hle_button")
                    ) {
                        Text("Tetap Uji via PLAY! HLE", color = StatusWarning)
                    }
                }
            )
        }
    }
}

@Composable
private fun LauncherHeader(
    connectedPadName: String?,
    gameCount: Int,
    biosReady: Boolean
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(GothamSurface.copy(alpha = 0.86f))
            .border(1.dp, GothamGoldBorder, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleMedium,
                color = GothamGold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "PS2 → ARM64 • ${Build.MODEL} (${Build.HARDWARE})",
                style = MaterialTheme.typography.labelSmall,
                color = GothamTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusPill(
                label = "$gameCount Game",
                color = GothamGold
            )
            StatusPill(
                label = if (biosReady) "BIOS OK" else "No BIOS",
                color = if (biosReady) StatusSuccess else StatusWarning
            )
            StatusPill(
                label = if (connectedPadName != null) "Pad Aktif" else "Touch",
                color = if (connectedPadName != null) StatusSuccess else GothamTextMuted
            )
        }
    }
}

private fun scanGamepads(): List<GamepadDeviceInfo> = buildList {
    for (id in InputDevice.getDeviceIds()) {
        val dev = InputDevice.getDevice(id) ?: continue
        val sources = dev.sources
        val isPad = (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        if (isPad && !dev.isVirtual) {
            add(
                GamepadDeviceInfo(
                    id = dev.id,
                    name = dev.name ?: "Bluetooth Gamepad",
                    vendorId = dev.vendorId,
                    productId = dev.productId
                )
            )
        }
    }
}
