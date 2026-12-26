package com.example.nativebridge

/**
 * Safe JNI bridge wrapper for the native C++ Libretro PS2 host (libretrobridge.so).
 * Supports PCEE2 / LRPS2 / PCSX2 (with PS2 BIOS) and Play! (HLE ARM64) cores.
 * Gracefully degrades when running builds compiled without NDK / PS2 cores.
 */
object LibretroNative {
    // Standard Libretro RetroPad / DualShock 2 button IDs (matching libretro.h order)
    const val BTN_CROSS = 0       // RETRO_DEVICE_ID_JOYPAD_B
    const val BTN_SQUARE = 1      // RETRO_DEVICE_ID_JOYPAD_Y
    const val BTN_SELECT = 2      // RETRO_DEVICE_ID_JOYPAD_SELECT
    const val BTN_START = 3       // RETRO_DEVICE_ID_JOYPAD_START
    const val BTN_UP = 4          // RETRO_DEVICE_ID_JOYPAD_UP
    const val BTN_DOWN = 5        // RETRO_DEVICE_ID_JOYPAD_DOWN
    const val BTN_LEFT = 6        // RETRO_DEVICE_ID_JOYPAD_LEFT
    const val BTN_RIGHT = 7       // RETRO_DEVICE_ID_JOYPAD_RIGHT
    const val BTN_CIRCLE = 8      // RETRO_DEVICE_ID_JOYPAD_A
    const val BTN_TRIANGLE = 9    // RETRO_DEVICE_ID_JOYPAD_X
    const val BTN_L = 10          // RETRO_DEVICE_ID_JOYPAD_L (L1)
    const val BTN_R = 11          // RETRO_DEVICE_ID_JOYPAD_R (R1)
    const val BTN_L2 = 12         // RETRO_DEVICE_ID_JOYPAD_L2
    const val BTN_R2 = 13         // RETRO_DEVICE_ID_JOYPAD_R2
    const val BTN_L3 = 14         // RETRO_DEVICE_ID_JOYPAD_L3
    const val BTN_R3 = 15         // RETRO_DEVICE_ID_JOYPAD_R3

    val isBridgeAvailable: Boolean
    val loadError: String?

    init {
        var loaded = false
        var error: String? = null
        try {
            System.loadLibrary("retrobridge")
            loaded = true
        } catch (t: UnsatisfiedLinkError) {
            error = t.message ?: "libretrobridge.so tidak ditemukan"
        }
        isBridgeAvailable = loaded
        loadError = error
    }

    external fun configure(
        corePath: String,
        gamePath: String,
        systemDir: String,
        saveDir: String,
        aspectMode: Int,
        linearFilter: Boolean
    )

    external fun setMaxFboSize(width: Int, height: Int)
    external fun updateDisplayOptions(aspectMode: Int, linearFilter: Boolean)
    external fun setCoreVar(key: String, value: String)
    external fun getLastError(): String
    external fun onSurfaceCreated(): Boolean
    external fun onSurfaceChanged(width: Int, height: Int)
    external fun onDrawFrame(): Boolean
    external fun setPaused(paused: Boolean)
    external fun resetGame()
    external fun saveState(statePath: String): Boolean
    external fun loadState(statePath: String): Boolean
    external fun setButton(id: Int, pressed: Boolean)
    external fun setAnalog(x: Int, y: Int)
    external fun setRightAnalog(x: Int, y: Int)
    external fun shutdown()
}
