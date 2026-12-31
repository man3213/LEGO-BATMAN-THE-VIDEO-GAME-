#include <jni.h>
#include <dlfcn.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <cmath>
#include <cstdarg>
#include <cstring>
#include <fstream>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>
#include "libretro.h"
#include "vulkan_backend.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "RetroBridgePS2", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "RetroBridgePS2", __VA_ARGS__)

namespace {
    // -------------------------------------------------------------------------
    // 1. Studio-grade lock-free SPSC stereo PCM ring buffer (48 kHz PS2 tuned)
    //    - 65536 frames (~1.36 s @ 48 kHz) power-of-2 ring, zero overrun drops
    //    - 4-point Catmull-Rom cubic Hermite resampling (no aliasing hiss)
    //    - Deadband + ultra-gentle ±0.5% drift control (locked pitch)
    //    - True waveform-to-waveform raised-cosine crossfade on catchup
    //    - Exponential fade-out + linear fade-in on underrun/pause (no pops)
    // -------------------------------------------------------------------------
    constexpr size_t AUDIO_RING_FRAMES = 65536;         // Power of 2 (~1.36 s @ 48 kHz)
    constexpr size_t AUDIO_RING_MASK = AUDIO_RING_FRAMES - 1;
    constexpr size_t AUDIO_PREBUFFER_FRAMES = 2400;     // ~50 ms startup cushion
    constexpr size_t AUDIO_TARGET_FRAMES = 3840;        // ~80 ms rock-solid steady state
    constexpr size_t AUDIO_MAX_LATENCY_FRAMES = 11520;  // ~240 ms before catchup triggers
    constexpr size_t AUDIO_CROSSFADE_FRAMES = 256;      // ~5.3 ms real-waveform crossfade
    constexpr int32_t AUDIO_FADE_IN_FRAMES = 96;        // ~2.0 ms soft ramp after silence
    constexpr double AUDIO_PI = 3.14159265358979323846;

    int16_t g_audio_ring[AUDIO_RING_FRAMES * 2];
    std::atomic<size_t> g_ring_write{0};
    std::atomic<size_t> g_ring_read{0};
    std::atomic<bool> g_audio_primed{false};
    std::atomic<bool> g_ring_reset_req{false};
    std::atomic<bool> g_audio_reopen_req{false};
    std::atomic<double> g_audio_sample_rate{48000.0};
    std::atomic<double> g_ratio_base{1.0};              // core_rate / device_rate
    double g_opened_audio_rate = 0.0;
    double g_resample_phase = 0.0;
    double g_smoothed_step = 1.0;
    int32_t g_fade_in_remaining = 0;
    int16_t g_last_l = 0;
    int16_t g_last_r = 0;

    inline size_t ring_available_read() {
        return g_ring_write.load(std::memory_order_acquire) - g_ring_read.load(std::memory_order_relaxed);
    }

    inline size_t ring_available_write() {
        return AUDIO_RING_FRAMES - (g_ring_write.load(std::memory_order_relaxed) - g_ring_read.load(std::memory_order_acquire));
    }

    inline void ring_reset_hard() {
        g_ring_read.store(0, std::memory_order_relaxed);
        g_ring_write.store(0, std::memory_order_release);
        g_audio_primed.store(false, std::memory_order_release);
        g_ring_reset_req.store(false, std::memory_order_release);
        g_resample_phase = 0.0;
        g_smoothed_step = g_ratio_base.load(std::memory_order_relaxed);
        g_fade_in_remaining = 0;
        g_last_l = 0;
        g_last_r = 0;
    }

    inline void ring_reset() {
        g_audio_primed.store(false, std::memory_order_release);
        g_ring_reset_req.store(true, std::memory_order_release);
    }

    inline void ring_push(const int16_t *frames_data, size_t frames) {
        if (!frames_data || frames == 0) return;
        size_t free_space = ring_available_write();
        if (free_space == 0) return;
        if (frames > free_space) {
            size_t drop = frames - free_space;
            if (drop >= frames) return;
            frames_data += drop * 2;
            frames = free_space;
        }
        size_t w = g_ring_write.load(std::memory_order_relaxed);
        size_t start = w & AUDIO_RING_MASK;
        size_t first = std::min(frames, AUDIO_RING_FRAMES - start);
        std::memcpy(&g_audio_ring[start * 2], frames_data, first * 2 * sizeof(int16_t));
        if (frames > first) {
            std::memcpy(&g_audio_ring[0], frames_data + first * 2, (frames - first) * 2 * sizeof(int16_t));
        }
        g_ring_write.store(w + frames, std::memory_order_release);
    }

    inline double hermite4(double y0, double y1, double y2, double y3, double t) {
        double c0 = y1;
        double c1 = 0.5 * (y2 - y0);
        double c2 = y0 - 2.5 * y1 + 2.0 * y2 - 0.5 * y3;
        double c3 = 0.5 * (y3 - y0) + 1.5 * (y1 - y2);
        return ((c3 * t + c2) * t + c1) * t + c0;
    }

    inline int16_t clamp_pcm(double v) {
        long r = std::lrint(v);
        if (r < -32768L) return -32768;
        if (r > 32767L) return 32767;
        return static_cast<int16_t>(r);
    }

    // -------------------------------------------------------------------------
    // 2. Dynamic AAudio bindings (API 26+ callback mode; builds on minSdk 24)
    // -------------------------------------------------------------------------
    struct AAudioStream;
    struct AAudioStreamBuilder;
    constexpr int32_t AAUDIO_OK_VAL = 0;
    constexpr int32_t AAUDIO_ERROR_DISCONNECTED_VAL = -899;
    constexpr int32_t AAUDIO_FORMAT_PCM_I16_VAL = 1;
    constexpr int32_t AAUDIO_SHARING_MODE_SHARED_VAL = 1;
    constexpr int32_t AAUDIO_PERF_NONE_VAL = 10;
    constexpr int32_t AAUDIO_PERF_LOW_LATENCY_VAL = 12;
    constexpr int32_t AAUDIO_USAGE_GAME_VAL = 14;
    constexpr int32_t AAUDIO_CONTENT_TYPE_MUSIC_VAL = 2;
    constexpr int32_t AAUDIO_CALLBACK_RESULT_CONTINUE_VAL = 0;

    using aaudio_data_cb_t = int32_t (*)(AAudioStream*, void*, void*, int32_t);
    using aaudio_error_cb_t = void (*)(AAudioStream*, void*, int32_t);
    using fn_create_builder = int32_t (*)(AAudioStreamBuilder**);
    using fn_set_i32 = void (*)(AAudioStreamBuilder*, int32_t);
    using fn_set_data_cb = void (*)(AAudioStreamBuilder*, aaudio_data_cb_t, void*);
    using fn_set_error_cb = void (*)(AAudioStreamBuilder*, aaudio_error_cb_t, void*);
    using fn_open_stream = int32_t (*)(AAudioStreamBuilder*, AAudioStream**);
    using fn_delete_builder = int32_t (*)(AAudioStreamBuilder*);
    using fn_start = int32_t (*)(AAudioStream*);
    using fn_close = int32_t (*)(AAudioStream*);
    using fn_get_i32 = int32_t (*)(AAudioStream*);
    using fn_set_stream_i32 = int32_t (*)(AAudioStream*, int32_t);

    std::mutex g_audio_mutex;
    void *g_aaudio_lib = nullptr;
    AAudioStream *g_audio_stream = nullptr;
    fn_create_builder p_aaudio_create = nullptr;
    fn_set_i32 p_aaudio_set_rate = nullptr;
    fn_set_i32 p_aaudio_set_channels = nullptr;
    fn_set_i32 p_aaudio_set_format = nullptr;
    fn_set_i32 p_aaudio_set_sharing = nullptr;
    fn_set_i32 p_aaudio_set_perf = nullptr;
    fn_set_i32 p_aaudio_set_usage = nullptr;
    fn_set_i32 p_aaudio_set_content = nullptr;
    fn_set_i32 p_aaudio_set_capacity = nullptr;
    fn_set_data_cb p_aaudio_set_data_cb = nullptr;
    fn_set_error_cb p_aaudio_set_error_cb = nullptr;
    fn_open_stream p_aaudio_open = nullptr;
    fn_delete_builder p_aaudio_delete_builder = nullptr;
    fn_start p_aaudio_start = nullptr;
    fn_close p_aaudio_close = nullptr;
    fn_get_i32 p_aaudio_get_rate = nullptr;
    fn_get_i32 p_aaudio_get_burst = nullptr;
    fn_set_stream_i32 p_aaudio_set_buf_size = nullptr;

    std::atomic<bool> g_paused{false};

    void aaudio_error_callback(AAudioStream*, void*, int32_t error) {
        if (error == AAUDIO_ERROR_DISCONNECTED_VAL) {
            g_audio_reopen_req.store(true, std::memory_order_release);
        }
    }

    int32_t aaudio_data_callback(AAudioStream*, void*, void *audioData, int32_t numFrames) {
        auto *out = static_cast<int16_t*>(audioData);
        if (!out || numFrames <= 0) return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;

        if (g_ring_reset_req.exchange(false, std::memory_order_acq_rel)) {
            g_ring_read.store(g_ring_write.load(std::memory_order_acquire), std::memory_order_release);
            g_audio_primed.store(false, std::memory_order_release);
            g_resample_phase = 0.0;
            g_smoothed_step = g_ratio_base.load(std::memory_order_relaxed);
            g_fade_in_remaining = 0;
            g_last_l = 0;
            g_last_r = 0;
            std::memset(out, 0, static_cast<size_t>(numFrames) * 2 * sizeof(int16_t));
            return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
        }

        if (g_paused.load(std::memory_order_relaxed)) {
            for (int32_t i = 0; i < numFrames; ++i) {
                g_last_l = static_cast<int16_t>((g_last_l * 31) / 32);
                g_last_r = static_cast<int16_t>((g_last_r * 31) / 32);
                out[i * 2] = g_last_l;
                out[i * 2 + 1] = g_last_r;
            }
            g_fade_in_remaining = AUDIO_FADE_IN_FRAMES;
            return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
        }

        size_t avail = ring_available_read();
        if (!g_audio_primed.load(std::memory_order_acquire)) {
            if (avail < AUDIO_PREBUFFER_FRAMES) {
                std::memset(out, 0, static_cast<size_t>(numFrames) * 2 * sizeof(int16_t));
                g_resample_phase = 0.0;
                g_smoothed_step = g_ratio_base.load(std::memory_order_relaxed);
                g_fade_in_remaining = AUDIO_FADE_IN_FRAMES;
                g_last_l = 0;
                g_last_r = 0;
                return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
            }
            g_audio_primed.store(true, std::memory_order_release);
            g_fade_in_remaining = AUDIO_FADE_IN_FRAMES;
        }

        size_t r = g_ring_read.load(std::memory_order_relaxed);
        const size_t old_cursor = r;
        bool did_catchup = false;

        if (avail > AUDIO_MAX_LATENCY_FRAMES) {
            size_t skip = avail - AUDIO_TARGET_FRAMES;
            r += skip;
            avail -= skip;
            g_resample_phase = 0.0;
            g_smoothed_step = g_ratio_base.load(std::memory_order_relaxed);
            did_catchup = true;
        }

        // Ultra-gentle drift control with ±15% deadband keeps pitch locked & crystal clear
        const double base_ratio = g_ratio_base.load(std::memory_order_relaxed);
        double drift = (static_cast<double>(avail) - static_cast<double>(AUDIO_TARGET_FRAMES)) /
                       static_cast<double>(AUDIO_TARGET_FRAMES);
        if (std::fabs(drift) < 0.15) drift = 0.0;
        drift = std::clamp(drift, -1.0, 1.0);
        double target_step = std::clamp(base_ratio * (1.0 + drift * 0.005),
                                        base_ratio * 0.995, base_ratio * 1.005);
        g_smoothed_step = g_smoothed_step * 0.997 + target_step * 0.003;
        const double step = std::clamp(g_smoothed_step, 0.50, 2.00);

        int32_t produced = 0;
        double phase = g_resample_phase;
        size_t read_cursor = r;
        const size_t read_end = r + avail;

        while (produced < numFrames && (read_cursor + 1) < read_end) {
            double l_val, r_val;
            const size_t i1 = (read_cursor & AUDIO_RING_MASK) * 2;
            const size_t i2 = ((read_cursor + 1) & AUDIO_RING_MASK) * 2;

            if (read_cursor > r && (read_cursor + 2) < read_end) {
                const size_t i0 = ((read_cursor - 1) & AUDIO_RING_MASK) * 2;
                const size_t i3 = ((read_cursor + 2) & AUDIO_RING_MASK) * 2;
                l_val = hermite4(g_audio_ring[i0], g_audio_ring[i1], g_audio_ring[i2], g_audio_ring[i3], phase);
                r_val = hermite4(g_audio_ring[i0 + 1], g_audio_ring[i1 + 1], g_audio_ring[i2 + 1], g_audio_ring[i3 + 1], phase);
            } else {
                l_val = static_cast<double>(g_audio_ring[i1]) * (1.0 - phase) +
                        static_cast<double>(g_audio_ring[i2]) * phase;
                r_val = static_cast<double>(g_audio_ring[i1 + 1]) * (1.0 - phase) +
                        static_cast<double>(g_audio_ring[i2 + 1]) * phase;
            }

            int16_t sl = clamp_pcm(l_val);
            int16_t sr = clamp_pcm(r_val);

            if (did_catchup && produced < static_cast<int32_t>(AUDIO_CROSSFADE_FRAMES)) {
                // Crossfade real continuing old waveform -> new waveform (zero DC thump!)
                const size_t old_idx = ((old_cursor + static_cast<size_t>(produced)) & AUDIO_RING_MASK) * 2;
                const double old_l = static_cast<double>(g_audio_ring[old_idx]);
                const double old_r = static_cast<double>(g_audio_ring[old_idx + 1]);
                const double t = static_cast<double>(produced + 1) / static_cast<double>(AUDIO_CROSSFADE_FRAMES);
                const double gain_new = 0.5 * (1.0 - std::cos(AUDIO_PI * t));
                const double gain_old = 1.0 - gain_new;
                sl = clamp_pcm(old_l * gain_old + static_cast<double>(sl) * gain_new);
                sr = clamp_pcm(old_r * gain_old + static_cast<double>(sr) * gain_new);
                g_fade_in_remaining = 0;
            } else if (g_fade_in_remaining > 0) {
                const int32_t done = AUDIO_FADE_IN_FRAMES - g_fade_in_remaining + 1;
                sl = static_cast<int16_t>((static_cast<int32_t>(sl) * done) / AUDIO_FADE_IN_FRAMES);
                sr = static_cast<int16_t>((static_cast<int32_t>(sr) * done) / AUDIO_FADE_IN_FRAMES);
                g_fade_in_remaining--;
            }

            g_last_l = sl;
            g_last_r = sr;
            out[produced * 2] = sl;
            out[produced * 2 + 1] = sr;
            produced++;

            phase += step;
            size_t adv = static_cast<size_t>(phase);
            if (adv > 0) {
                read_cursor += adv;
                phase -= static_cast<double>(adv);
            }
        }

        if (produced < numFrames && read_cursor < read_end) {
            const size_t idx = (read_cursor & AUDIO_RING_MASK) * 2;
            g_last_l = g_audio_ring[idx];
            g_last_r = g_audio_ring[idx + 1];
            out[produced * 2] = g_last_l;
            out[produced * 2 + 1] = g_last_r;
            produced++;
            read_cursor++;
            phase = 0.0;
        }

        g_ring_read.store(read_cursor, std::memory_order_release);
        g_resample_phase = phase;

        if (produced < numFrames) {
            for (int32_t i = produced; i < numFrames; ++i) {
                g_last_l = static_cast<int16_t>((g_last_l * 63) / 64);
                g_last_r = static_cast<int16_t>((g_last_r * 63) / 64);
                out[i * 2] = g_last_l;
                out[i * 2 + 1] = g_last_r;
            }
            if (produced == 0) {
                g_audio_primed.store(false, std::memory_order_release);
                g_resample_phase = 0.0;
                g_fade_in_remaining = AUDIO_FADE_IN_FRAMES;
            }
        }
        return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
    }

    bool load_aaudio_locked() {
        if (g_aaudio_lib) return p_aaudio_create != nullptr;
        g_aaudio_lib = dlopen("libaaudio.so", RTLD_LAZY);
        if (!g_aaudio_lib) return false;
        p_aaudio_create = (fn_create_builder)dlsym(g_aaudio_lib, "AAudio_createStreamBuilder");
        p_aaudio_set_rate = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setSampleRate");
        p_aaudio_set_channels = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setChannelCount");
        p_aaudio_set_format = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setFormat");
        p_aaudio_set_sharing = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setSharingMode");
        p_aaudio_set_perf = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setPerformanceMode");
        p_aaudio_set_usage = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setUsage");
        p_aaudio_set_content = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setContentType");
        p_aaudio_set_capacity = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setBufferCapacityInFrames");
        p_aaudio_set_data_cb = (fn_set_data_cb)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setDataCallback");
        p_aaudio_set_error_cb = (fn_set_error_cb)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setErrorCallback");
        p_aaudio_open = (fn_open_stream)dlsym(g_aaudio_lib, "AAudioStreamBuilder_openStream");
        p_aaudio_delete_builder = (fn_delete_builder)dlsym(g_aaudio_lib, "AAudioStreamBuilder_delete");
        p_aaudio_start = (fn_start)dlsym(g_aaudio_lib, "AAudioStream_requestStart");
        p_aaudio_close = (fn_close)dlsym(g_aaudio_lib, "AAudioStream_close");
        p_aaudio_get_rate = (fn_get_i32)dlsym(g_aaudio_lib, "AAudioStream_getSampleRate");
        p_aaudio_get_burst = (fn_get_i32)dlsym(g_aaudio_lib, "AAudioStream_getFramesPerBurst");
        p_aaudio_set_buf_size = (fn_set_stream_i32)dlsym(g_aaudio_lib, "AAudioStream_setBufferSizeInFrames");
        return p_aaudio_create && p_aaudio_set_rate && p_aaudio_set_channels &&
               p_aaudio_set_format && p_aaudio_set_data_cb && p_aaudio_open &&
               p_aaudio_delete_builder && p_aaudio_start && p_aaudio_close;
    }

    bool open_aaudio_stream_locked(int32_t targetRate, int32_t perfMode) {
        AAudioStreamBuilder *builder = nullptr;
        if (p_aaudio_create(&builder) != AAUDIO_OK_VAL || !builder) return false;
        p_aaudio_set_rate(builder, targetRate);
        p_aaudio_set_channels(builder, 2);
        p_aaudio_set_format(builder, AAUDIO_FORMAT_PCM_I16_VAL);
        if (p_aaudio_set_sharing) p_aaudio_set_sharing(builder, AAUDIO_SHARING_MODE_SHARED_VAL);
        if (p_aaudio_set_perf) p_aaudio_set_perf(builder, perfMode);
        if (p_aaudio_set_usage) p_aaudio_set_usage(builder, AAUDIO_USAGE_GAME_VAL);
        if (p_aaudio_set_content) p_aaudio_set_content(builder, AAUDIO_CONTENT_TYPE_MUSIC_VAL);
        if (p_aaudio_set_capacity) p_aaudio_set_capacity(builder, 16384);
        p_aaudio_set_data_cb(builder, aaudio_data_callback, nullptr);
        if (p_aaudio_set_error_cb) p_aaudio_set_error_cb(builder, aaudio_error_callback, nullptr);

        int32_t res = p_aaudio_open(builder, &g_audio_stream);
        p_aaudio_delete_builder(builder);
        return res == AAUDIO_OK_VAL && g_audio_stream != nullptr;
    }

    void close_audio() {
        std::lock_guard<std::mutex> lock(g_audio_mutex);
        g_audio_reopen_req.store(false, std::memory_order_release);
        if (g_audio_stream && p_aaudio_close) {
            p_aaudio_close(g_audio_stream);
            g_audio_stream = nullptr;
        }
        g_opened_audio_rate = 0.0;
        ring_reset_hard();
    }

    void init_audio(double sampleRate) {
        std::lock_guard<std::mutex> lock(g_audio_mutex);
        const double safeRate = (sampleRate >= 16000.0 && sampleRate <= 96000.0) ? sampleRate : 48000.0;
        g_audio_sample_rate.store(safeRate, std::memory_order_relaxed);
        g_audio_reopen_req.store(false, std::memory_order_release);
        if (g_audio_stream && p_aaudio_close) {
            p_aaudio_close(g_audio_stream);
            g_audio_stream = nullptr;
        }
        ring_reset_hard();
        if (!load_aaudio_locked()) {
            LOGI("AAudio unavailable on this API level; continuing muted");
            return;
        }
        const int32_t targetRate = static_cast<int32_t>(std::lrint(safeRate));
        // LOW_LATENCY first, fall back to NONE for maximum stability across all SoCs
        bool opened = open_aaudio_stream_locked(targetRate, AAUDIO_PERF_LOW_LATENCY_VAL);
        if (!opened) {
            opened = open_aaudio_stream_locked(targetRate, AAUDIO_PERF_NONE_VAL);
        }
        if (opened && g_audio_stream) {
            int32_t burst = p_aaudio_get_burst ? p_aaudio_get_burst(g_audio_stream) : 256;
            if (p_aaudio_set_buf_size && burst > 0) {
                int32_t desired = std::clamp(burst * 4, 2048, 4096);
                p_aaudio_set_buf_size(g_audio_stream, desired);
            }
            int32_t actualRate = p_aaudio_get_rate ? p_aaudio_get_rate(g_audio_stream) : targetRate;
            g_opened_audio_rate = (actualRate > 0) ? static_cast<double>(actualRate) : safeRate;
            double ratio = (g_opened_audio_rate > 0.0) ? (safeRate / g_opened_audio_rate) : 1.0;
            g_ratio_base.store(ratio, std::memory_order_relaxed);
            g_smoothed_step = ratio;
            LOGI("AAudio PS2 stream ready: core=%.1fHz device=%.1fHz burst=%d ratio=%.5f",
                 safeRate, g_opened_audio_rate, burst, ratio);
            p_aaudio_start(g_audio_stream);
        } else {
            LOGE("AAudio openStream failed");
            g_audio_stream = nullptr;
            g_opened_audio_rate = 0.0;
        }
    }

    // -------------------------------------------------------------------------
    // 3. Libretro core function pointers, timing pacer, & graphics state
    // -------------------------------------------------------------------------
    void *g_core_handle = nullptr;
    void (*p_retro_init)(void) = nullptr;
    void (*p_retro_deinit)(void) = nullptr;
    void (*p_retro_reset)(void) = nullptr;
    void (*p_retro_set_environment)(retro_environment_t) = nullptr;
    void (*p_retro_set_video_refresh)(retro_video_refresh_t) = nullptr;
    void (*p_retro_set_audio_sample)(retro_audio_sample_t) = nullptr;
    void (*p_retro_set_audio_sample_batch)(retro_audio_sample_batch_t) = nullptr;
    void (*p_retro_set_input_poll)(retro_input_poll_t) = nullptr;
    void (*p_retro_set_input_state)(retro_input_state_t) = nullptr;
    void (*p_retro_get_system_av_info)(struct retro_system_av_info*) = nullptr;
    bool (*p_retro_load_game)(const struct retro_game_info*) = nullptr;
    void (*p_retro_unload_game)(void) = nullptr;
    void (*p_retro_run)(void) = nullptr;
    size_t (*p_retro_serialize_size)(void) = nullptr;
    bool (*p_retro_serialize)(void*, size_t) = nullptr;
    bool (*p_retro_unserialize)(const void*, size_t) = nullptr;

    std::string g_core_path, g_game_path, g_system_dir, g_save_dir;
    std::string g_last_error;
    std::unordered_map<std::string, std::string> g_requested_vars;
    std::unordered_map<std::string, std::string> g_vars;
    std::unordered_map<std::string, std::vector<std::string>> g_allowed_values;
    std::mutex g_mutex;

    retro_hw_render_callback g_hw_render = {};
    enum retro_pixel_format g_pixel_format = RETRO_PIXEL_FORMAT_0RGB1555;

    std::atomic<uint32_t> g_buttons{0};
    std::atomic<int16_t> g_analog_lx{0};
    std::atomic<int16_t> g_analog_ly{0};
    std::atomic<int16_t> g_analog_rx{0};
    std::atomic<int16_t> g_analog_ry{0};
    std::atomic<bool> g_game_loaded{false};
    std::atomic<bool> g_vars_updated{false};
    std::atomic<bool> g_prefer_vulkan{true};
    std::atomic<bool> g_vulkan_active{false};
    ANativeWindow *g_vk_window = nullptr;
    std::atomic<int> g_aspect_mode{0};
    std::atomic<bool> g_linear_filter{true};
    std::atomic<float> g_color_brightness{0.0f};
    std::atomic<float> g_color_contrast{1.0f};
    std::atomic<float> g_color_gamma{1.0f};
    std::atomic<float> g_color_saturation{1.0f};
    std::atomic<bool> g_color_expand_tv{false};
    std::atomic<bool> g_color_swap_rb{false};
    std::atomic<int> g_fbo_max_w{1280};
    std::atomic<int> g_fbo_max_h{896};
    std::atomic<bool> g_fbo_resize_req{false};
    std::atomic<int> g_fbo_req_w{1280};
    std::atomic<int> g_fbo_req_h{896};

    std::atomic<int> g_screen_w{1280};
    std::atomic<int> g_screen_h{720};
    std::atomic<double> g_core_fps{59.94};
    std::atomic<double> g_target_fps_override{0.0};
    std::atomic<float> g_last_frame_ms{0.0f};
    std::atomic<float> g_core_aspect{0.0f};
    std::chrono::steady_clock::time_point g_next_frame_time{};
    bool g_pacer_initialized = false;

    int g_active_fbo_w = 640, g_active_fbo_h = 448;
    bool g_active_fbo_rgba8 = false, g_active_fbo_d24s8 = false;
    int g_max_gl_dim = 2048;
    bool g_is_gles3 = true;

    GLuint g_fbo = 0, g_fbo_tex = 0, g_fbo_rbo = 0;
    GLuint g_sw_tex = 0;
    int g_sw_tex_w = 0, g_sw_tex_h = 0, g_sw_tex_fmt = -1;
    std::vector<uint16_t> g_sw_conv_buf;
    std::vector<uint8_t> g_sw_row_buf;
    GLuint g_program = 0, g_vbo = 0;
    GLint g_attr_pos = 0, g_attr_uv = 1, g_uni_tex = -1, g_uni_swap_rb = -1;
    GLint g_uni_params0 = -1, g_uni_expand_tv = -1;

    float g_cached_u = -1.f, g_cached_v = -1.f;
    int g_cached_w = -1, g_cached_h = -1, g_cached_aspect = -1;
    float g_cached_core_aspect = -1.f;
    bool g_cached_flip = false;
    GLuint g_cached_tex = 0;
    bool g_cached_filter = true;
    float g_last_u_max = 1.0f, g_last_v_max = 1.0f;
    bool g_last_flip = true;
    bool g_last_swap_rb = false;
    bool g_has_valid_frame = false;

    void reset_core_symbols() {
        p_retro_init = nullptr;
        p_retro_deinit = nullptr;
        p_retro_reset = nullptr;
        p_retro_set_environment = nullptr;
        p_retro_set_video_refresh = nullptr;
        p_retro_set_audio_sample = nullptr;
        p_retro_set_audio_sample_batch = nullptr;
        p_retro_set_input_poll = nullptr;
        p_retro_set_input_state = nullptr;
        p_retro_get_system_av_info = nullptr;
        p_retro_load_game = nullptr;
        p_retro_unload_game = nullptr;
        p_retro_run = nullptr;
        p_retro_serialize_size = nullptr;
        p_retro_serialize = nullptr;
        p_retro_unserialize = nullptr;
    }

    std::string to_lower(std::string s) {
        std::transform(s.begin(), s.end(), s.begin(),
                       [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
        return s;
    }

    std::string trim(const std::string &s) {
        size_t a = s.find_first_not_of(" \t\r\n");
        if (a == std::string::npos) return {};
        size_t b = s.find_last_not_of(" \t\r\n");
        return s.substr(a, b - a + 1);
    }

    bool is_boundary_char(char c) {
        return c == ' ' || c == '\t' || c == '(' || c == ')' || c == '_' || c == '-' || c == ':' || c == '%';
    }

    // Strict option matching: exact first, then word-boundary prefix (never "1" -> "10"),
    // then keep core's own tested default rather than forcing allowed[0]!
    void resolve_variable(const std::string &key,
                          const std::vector<std::string> &allowed,
                          const std::string &coreDefault) {
        if (allowed.empty()) return;
        const std::string fallback = !coreDefault.empty() ? coreDefault : allowed[0];
        auto reqIt = g_requested_vars.find(key);
        if (reqIt == g_requested_vars.end()) {
            g_vars[key] = fallback;
            return;
        }
        const std::string reqLow = to_lower(trim(reqIt->second));
        for (const auto &opt : allowed) {
            if (to_lower(opt) == reqLow) {
                g_vars[key] = opt;
                return;
            }
        }
        if (!reqLow.empty()) {
            for (const auto &opt : allowed) {
                const std::string ol = to_lower(opt);
                if (ol.size() > reqLow.size() && ol.rfind(reqLow, 0) == 0 && is_boundary_char(ol[reqLow.size()])) {
                    LOGI("CoreOpt prefix %s: '%s' -> '%s'", key.c_str(), reqIt->second.c_str(), opt.c_str());
                    g_vars[key] = opt;
                    return;
                }
            }
        }
        LOGI("CoreOpt unmatched %s='%s', preserving core default '%s'",
             key.c_str(), reqIt->second.c_str(), fallback.c_str());
        g_vars[key] = fallback;
    }

    void parse_set_variables(const struct retro_variable *vars) {
        if (!vars) return;
        for (const struct retro_variable *v = vars; v->key != nullptr; ++v) {
            if (!v->value) continue;
            std::string raw(v->value);
            size_t semi = raw.find(';');
            if (semi == std::string::npos) continue;
            std::string optsStr = raw.substr(semi + 1);
            std::vector<std::string> allowed;
            size_t start = 0;
            while (start <= optsStr.size()) {
                size_t pipe = optsStr.find('|', start);
                std::string token = (pipe == std::string::npos)
                    ? optsStr.substr(start)
                    : optsStr.substr(start, pipe - start);
                token = trim(token);
                if (!token.empty()) allowed.push_back(token);
                if (pipe == std::string::npos) break;
                start = pipe + 1;
            }
            if (!allowed.empty()) {
                std::string key(v->key);
                g_allowed_values[key] = allowed;
                resolve_variable(key, allowed, allowed[0]);
                LOGI("CoreOpt %s = '%s'", key.c_str(), g_vars[key].c_str());
            }
        }
        g_vars_updated = true;
    }

    void parse_core_options_v1(const struct retro_core_option_definition *defs) {
        if (!defs) return;
        for (const struct retro_core_option_definition *d = defs; d->key != nullptr; ++d) {
            std::vector<std::string> allowed;
            for (int i = 0; i < RETRO_NUM_CORE_OPTION_VALUES_MAX; ++i) {
                if (!d->values[i].value) break;
                allowed.emplace_back(d->values[i].value);
            }
            if (!allowed.empty()) {
                std::string key(d->key);
                std::string defVal = d->default_value ? std::string(d->default_value) : allowed[0];
                g_allowed_values[key] = allowed;
                resolve_variable(key, allowed, defVal);
                LOGI("CoreOptV1 %s = '%s'", key.c_str(), g_vars[key].c_str());
            }
        }
        g_vars_updated = true;
    }

    void parse_core_options_v2(const struct retro_core_options_v2 *v2) {
        if (!v2 || !v2->definitions) return;
        for (const struct retro_core_option_v2_definition *d = v2->definitions; d->key != nullptr; ++d) {
            std::vector<std::string> allowed;
            for (int i = 0; i < RETRO_NUM_CORE_OPTION_VALUES_MAX; ++i) {
                if (!d->values[i].value) break;
                allowed.emplace_back(d->values[i].value);
            }
            if (!allowed.empty()) {
                std::string key(d->key);
                std::string defVal = d->default_value ? std::string(d->default_value) : allowed[0];
                g_allowed_values[key] = allowed;
                resolve_variable(key, allowed, defVal);
                LOGI("CoreOptV2 %s = '%s'", key.c_str(), g_vars[key].c_str());
            }
        }
        g_vars_updated = true;
    }

    void apply_av_info(const struct retro_system_av_info *av, bool allowAudioReopen) {
        if (!av) return;
        if (av->timing.fps >= 20.0 && av->timing.fps <= 75.0) {
            g_core_fps.store(av->timing.fps, std::memory_order_relaxed);
            g_pacer_initialized = false;
        }
        if (av->geometry.aspect_ratio > 0.2f && av->geometry.aspect_ratio < 5.0f) {
            g_core_aspect.store(av->geometry.aspect_ratio, std::memory_order_relaxed);
        }
        if (av->timing.sample_rate >= 16000.0 && av->timing.sample_rate <= 96000.0) {
            const double newRate = av->timing.sample_rate;
            g_audio_sample_rate.store(newRate, std::memory_order_relaxed);
            if (g_opened_audio_rate > 0.0) {
                const double diff = std::fabs(newRate - g_opened_audio_rate);
                if (allowAudioReopen && diff > 500.0) {
                    g_audio_reopen_req.store(true, std::memory_order_release);
                } else {
                    g_ratio_base.store(newRate / g_opened_audio_rate, std::memory_order_relaxed);
                }
            }
        }
        const int needW = static_cast<int>(std::max(av->geometry.max_width, av->geometry.base_width));
        const int needH = static_cast<int>(std::max(av->geometry.max_height, av->geometry.base_height));
        if (needW > g_active_fbo_w || needH > g_active_fbo_h) {
            const int cappedW = std::clamp(needW, 640, std::min(g_max_gl_dim, 2560));
            const int cappedH = std::clamp(needH, 448, std::min(g_max_gl_dim, 2048));
            if (cappedW > g_active_fbo_w || cappedH > g_active_fbo_h) {
                g_fbo_req_w.store(std::max(cappedW, g_active_fbo_w), std::memory_order_relaxed);
                g_fbo_req_h.store(std::max(cappedH, g_active_fbo_h), std::memory_order_relaxed);
                g_fbo_resize_req.store(true, std::memory_order_release);
            }
        }
    }

    void core_log(enum retro_log_level level, const char *fmt, ...) {
        va_list ap;
        va_start(ap, fmt);
        int prio = (level == RETRO_LOG_ERROR) ? ANDROID_LOG_ERROR
                 : (level == RETRO_LOG_WARN) ? ANDROID_LOG_WARN
                 : ANDROID_LOG_INFO;
        __android_log_vprint(prio, "PS2-Core", fmt, ap);
        va_end(ap);
    }

    uintptr_t get_current_fb() { return static_cast<uintptr_t>(g_fbo); }
    retro_proc_address_t get_proc_addr(const char *sym) {
        return reinterpret_cast<retro_proc_address_t>(eglGetProcAddress(sym));
    }

    void destroy_gl_resources() {
        if (eglGetCurrentContext() != EGL_NO_CONTEXT) {
            if (g_fbo) glDeleteFramebuffers(1, &g_fbo);
            if (g_fbo_rbo) glDeleteRenderbuffers(1, &g_fbo_rbo);
            if (g_fbo_tex) glDeleteTextures(1, &g_fbo_tex);
            if (g_sw_tex) glDeleteTextures(1, &g_sw_tex);
            if (g_vbo) glDeleteBuffers(1, &g_vbo);
            if (g_program) glDeleteProgram(g_program);
        }
        g_fbo = 0;
        g_fbo_rbo = 0;
        g_fbo_tex = 0;
        g_sw_tex = 0;
        g_sw_tex_w = 0;
        g_sw_tex_h = 0;
        g_sw_tex_fmt = -1;
        g_vbo = 0;
        g_program = 0;
        g_cached_tex = 0;
        g_cached_w = -1;
        g_cached_h = -1;
        g_has_valid_frame = false;
    }

    GLuint compile_shader(GLenum type, const char *src) {
        GLuint s = glCreateShader(type);
        if (!s) return 0;
        glShaderSource(s, 1, &src, nullptr);
        glCompileShader(s);
        GLint ok = 0;
        glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
        if (!ok) {
            char log[512] = {};
            glGetShaderInfoLog(s, sizeof(log) - 1, nullptr, log);
            LOGE("Shader compile error: %s", log);
            glDeleteShader(s);
            return 0;
        }
        return s;
    }

    bool allocate_fbo_storage(int w, int h, bool tryDepth24Stencil8, bool useRgba8) {
        if (!g_fbo) glGenFramebuffers(1, &g_fbo);
        if (!g_fbo_tex) glGenTextures(1, &g_fbo_tex);
        if (!g_fbo_rbo) glGenRenderbuffers(1, &g_fbo_rbo);

        const GLint filter = g_linear_filter.load(std::memory_order_relaxed) ? GL_LINEAR : GL_NEAREST;
        const GLint colorInternalFmt = useRgba8 ? GL_RGBA8 : GL_RGBA;
        const GLenum rboFmt = tryDepth24Stencil8 ? GL_DEPTH24_STENCIL8 : GL_DEPTH_COMPONENT16;

        glBindTexture(GL_TEXTURE_2D, g_fbo_tex);
        glTexImage2D(GL_TEXTURE_2D, 0, colorInternalFmt, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

        glBindRenderbuffer(GL_RENDERBUFFER, g_fbo_rbo);
        glRenderbufferStorage(GL_RENDERBUFFER, rboFmt, w, h);

        glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, g_fbo_tex, 0);
        if (tryDepth24Stencil8) {
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, g_fbo_rbo);
        } else {
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, 0);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, g_fbo_rbo);
        }

        const GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        if (status == GL_FRAMEBUFFER_COMPLETE) {
            glDisable(GL_SCISSOR_TEST);
            glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
            glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
            glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT | (tryDepth24Stencil8 ? GL_STENCIL_BUFFER_BIT : 0));
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glBindRenderbuffer(GL_RENDERBUFFER, 0);
            glBindTexture(GL_TEXTURE_2D, 0);
            g_active_fbo_w = w;
            g_active_fbo_h = h;
            g_active_fbo_rgba8 = useRgba8;
            g_active_fbo_d24s8 = tryDepth24Stencil8;
            g_cached_filter = g_linear_filter.load(std::memory_order_relaxed);
            g_cached_w = -1; // Force UV recompute
            LOGI("PS2 FBO ready: %dx%d (rgba8=%d depth24s8=%d)", w, h, useRgba8 ? 1 : 0, tryDepth24Stencil8 ? 1 : 0);
            return true;
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glBindRenderbuffer(GL_RENDERBUFFER, 0);
        glBindTexture(GL_TEXTURE_2D, 0);
        return false;
    }

    bool ensure_fbo_size(int w, int h) {
        const int maxCap = std::min(g_max_gl_dim, 2560);
        const int safeW = std::clamp(w, 640, maxCap);
        const int safeH = std::clamp(h, 448, std::min(g_max_gl_dim, 2048));
        if (g_fbo && safeW <= g_active_fbo_w && safeH <= g_active_fbo_h) {
            return true;
        }
        return (g_is_gles3 && allocate_fbo_storage(safeW, safeH, true, true))
            || allocate_fbo_storage(safeW, safeH, g_is_gles3, false)
            || allocate_fbo_storage(safeW, safeH, false, false)
            || (g_is_gles3 && allocate_fbo_storage(1280, 896, true, true))
            || allocate_fbo_storage(1280, 896, false, false)
            || allocate_fbo_storage(640, 512, false, false)
            || allocate_fbo_storage(640, 448, false, false);
    }

    bool setup_gl_resources() {
        destroy_gl_resources();

        const char *verStr = reinterpret_cast<const char*>(glGetString(GL_VERSION));
        g_is_gles3 = (verStr && std::string(verStr).find("ES 3") != std::string::npos);

        GLint maxTex = 2048, maxRbo = 2048;
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, &maxTex);
        glGetIntegerv(GL_MAX_RENDERBUFFER_SIZE, &maxRbo);
        g_max_gl_dim = std::max(1024, std::min(maxTex, maxRbo));
        LOGI("GL version: %s (GLES3=%d maxDim=%d)", verStr ? verStr : "unknown", g_is_gles3 ? 1 : 0, g_max_gl_dim);

        const char *vsSrc =
            "attribute vec2 aPos;\n"
            "attribute vec2 aUv;\n"
            "varying vec2 vUv;\n"
            "void main() { gl_Position = vec4(aPos, 0.0, 1.0); vUv = aUv; }\n";
        const char *fsSrc =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\n"
            "precision highp float;\n"
            "#else\n"
            "precision mediump float;\n"
            "#endif\n"
            "varying vec2 vUv;\n"
            "uniform sampler2D uTex;\n"
            "uniform float uSwapRB;\n"
            "uniform float uExpandTv;\n"
            "uniform vec4 uColorParams;\n"
            "void main() {\n"
            "  vec3 col = texture2D(uTex, vUv).rgb;\n"
            "  if (uSwapRB > 0.5) col = col.bgr;\n"
            "  if (uExpandTv > 0.5) col = clamp((col - vec3(16.0/255.0)) * (255.0/219.0), 0.0, 1.0);\n"
            "  col = clamp((col - 0.5) * uColorParams.y + 0.5 + uColorParams.x, 0.0, 1.0);\n"
            "  col = pow(max(col, vec3(0.0)), vec3(1.0 / max(uColorParams.z, 0.25)));\n"
            "  float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));\n"
            "  col = clamp(mix(vec3(luma), col, uColorParams.w), 0.0, 1.0);\n"
            "  gl_FragColor = vec4(col, 1.0);\n"
            "}\n";

        GLuint vs = compile_shader(GL_VERTEX_SHADER, vsSrc);
        GLuint fs = compile_shader(GL_FRAGMENT_SHADER, fsSrc);
        if (!vs || !fs) {
            if (vs) glDeleteShader(vs);
            if (fs) glDeleteShader(fs);
            g_last_error = "Shader OpenGL gagal dikompilasi di GPU ini.";
            return false;
        }

        g_program = glCreateProgram();
        glAttachShader(g_program, vs);
        glAttachShader(g_program, fs);
        glBindAttribLocation(g_program, 0, "aPos");
        glBindAttribLocation(g_program, 1, "aUv");
        glLinkProgram(g_program);
        glDeleteShader(vs);
        glDeleteShader(fs);

        GLint linked = 0;
        glGetProgramiv(g_program, GL_LINK_STATUS, &linked);
        if (!linked) {
            g_last_error = "Program shader OpenGL gagal di-link.";
            destroy_gl_resources();
            return false;
        }
        g_attr_pos = 0;
        g_attr_uv = 1;
        g_uni_tex = glGetUniformLocation(g_program, "uTex");
        g_uni_swap_rb = glGetUniformLocation(g_program, "uSwapRB");
        g_uni_expand_tv = glGetUniformLocation(g_program, "uExpandTv");
        g_uni_params0 = glGetUniformLocation(g_program, "uColorParams");
        glGenBuffers(1, &g_vbo);

        if (!ensure_fbo_size(g_fbo_max_w.load(), g_fbo_max_h.load())) {
            g_last_error = "GPU tidak mendukung framebuffer yang dibutuhkan untuk PS2.";
            destroy_gl_resources();
            return false;
        }

        const GLint filter = g_linear_filter.load(std::memory_order_relaxed) ? GL_LINEAR : GL_NEAREST;
        glGenTextures(1, &g_sw_tex);
        glBindTexture(GL_TEXTURE_2D, g_sw_tex);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glBindTexture(GL_TEXTURE_2D, 0);
        return true;
    }

    bool env_cb(unsigned cmd, void *data) {
        switch (cmd) {
            case RETRO_ENVIRONMENT_GET_CAN_DUPE:
                if (data) *static_cast<bool*>(data) = true;
                return true;
            case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
            case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY:
                if (data) *static_cast<const char**>(data) = g_system_dir.c_str();
                return true;
            case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
                if (data) *static_cast<const char**>(data) = g_save_dir.c_str();
                return true;
            case RETRO_ENVIRONMENT_GET_LIBRETRO_PATH:
                if (data) *static_cast<const char**>(data) = g_core_path.c_str();
                return true;
            case RETRO_ENVIRONMENT_GET_USERNAME:
                if (data) *static_cast<const char**>(data) = "Player";
                return true;
            case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE:
                if (data) *static_cast<int*>(data) = 3; // bit0=video, bit1=audio
                return true;
            case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:
                return true;
            case RETRO_ENVIRONMENT_GET_FASTFORWARDING:
                if (data) *static_cast<bool*>(data) = false;
                return true;
            case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
                if (data) g_pixel_format = *static_cast<enum retro_pixel_format*>(data);
                return true;
            case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
                if (data) static_cast<struct retro_log_callback*>(data)->log = core_log;
                return true;
            case RETRO_ENVIRONMENT_GET_LANGUAGE:
                if (data) *static_cast<unsigned*>(data) = RETRO_LANGUAGE_ENGLISH;
                return true;
            case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
                if (data) *static_cast<unsigned*>(data) = 2; // Enable Core Options V2 for modern PCEE2/PCSX2
                return true;
            case RETRO_ENVIRONMENT_SET_VARIABLES:
                parse_set_variables(static_cast<const struct retro_variable*>(data));
                return true;
            case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
                parse_core_options_v1(static_cast<const struct retro_core_option_definition*>(data));
                return true;
            case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL: {
                auto *intl = static_cast<const struct retro_core_options_intl*>(data);
                if (intl && intl->us) parse_core_options_v1(intl->us);
                return true;
            }
            case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
                parse_core_options_v2(static_cast<const struct retro_core_options_v2*>(data));
                return true;
            case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL: {
                auto *intl = static_cast<const struct retro_core_options_v2_intl*>(data);
                if (intl && intl->us) parse_core_options_v2(intl->us);
                return true;
            }
            case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY:
            case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_UPDATE_DISPLAY_CALLBACK:
                return true;
            case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
                if (data) *static_cast<bool*>(data) = g_vars_updated.exchange(false);
                return true;
            case RETRO_ENVIRONMENT_GET_VARIABLE: {
                auto *var = static_cast<struct retro_variable*>(data);
                if (!var || !var->key) return false;
                auto it = g_vars.find(var->key);
                if (it != g_vars.end()) {
                    var->value = it->second.c_str();
                    return true;
                }
                return false;
            }
            case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER:
                if (data) {
                    if (g_prefer_vulkan.load(std::memory_order_relaxed) && retrovk::is_vulkan_loader_available()) {
                        *static_cast<unsigned*>(data) = RETRO_HW_CONTEXT_VULKAN;
                    } else {
                        *static_cast<unsigned*>(data) = g_is_gles3 ? RETRO_HW_CONTEXT_OPENGLES3 : RETRO_HW_CONTEXT_OPENGLES2;
                    }
                    return true;
                }
                return false;
            case RETRO_ENVIRONMENT_SET_HW_RENDER_CONTEXT_NEGOTIATION_INTERFACE: {
                auto *neg = static_cast<const struct retro_hw_render_context_negotiation_interface*>(data);
                if (g_prefer_vulkan.load(std::memory_order_relaxed)) {
                    retrovk::set_negotiation_interface(neg);
                    return true;
                }
                return false;
            }
            case RETRO_ENVIRONMENT_GET_HW_RENDER_INTERFACE: {
                if (data && g_vulkan_active.load(std::memory_order_relaxed)) {
                    auto *vkIface = retrovk::get_render_interface();
                    if (vkIface) {
                        *static_cast<const struct retro_hw_render_interface**>(data) =
                            reinterpret_cast<const struct retro_hw_render_interface*>(vkIface);
                        return true;
                    }
                }
                return false;
            }
            case RETRO_ENVIRONMENT_SET_HW_RENDER: {
                auto *cb = static_cast<struct retro_hw_render_callback*>(data);
                if (!cb) return false;
                if (cb->context_type == RETRO_HW_CONTEXT_VULKAN) {
                    if (!g_prefer_vulkan.load(std::memory_order_relaxed) || !retrovk::is_vulkan_loader_available()) {
                        return false;
                    }
                    cb->get_current_framebuffer = nullptr;
                    cb->get_proc_address = nullptr;
                    g_hw_render = *cb;
                    LOGI("HW render negotiated: VULKAN ver=%u.%u", cb->version_major, cb->version_minor);
                    return true;
                }
                if (!g_is_gles3 && cb->context_type == RETRO_HW_CONTEXT_OPENGLES3) return false;
                cb->get_current_framebuffer = get_current_fb;
                cb->get_proc_address = get_proc_addr;
                g_hw_render = *cb;
                LOGI("HW render negotiated: type=%u ver=%u.%u depth=%d stencil=%d bottomLeft=%d",
                     static_cast<unsigned>(cb->context_type),
                     cb->version_major, cb->version_minor,
                     cb->depth ? 1 : 0, cb->stencil ? 1 : 0, cb->bottom_left_origin ? 1 : 0);
                return true;
            }
            case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO:
                apply_av_info(static_cast<const struct retro_system_av_info*>(data), true);
                return true;
            case RETRO_ENVIRONMENT_SET_GEOMETRY: {
                auto *geo = static_cast<const struct retro_game_geometry*>(data);
                if (geo) {
                    if (geo->aspect_ratio > 0.2f && geo->aspect_ratio < 5.0f) {
                        g_core_aspect.store(geo->aspect_ratio, std::memory_order_relaxed);
                    }
                    const int needW = static_cast<int>(std::max(geo->max_width, geo->base_width));
                    const int needH = static_cast<int>(std::max(geo->max_height, geo->base_height));
                    if (needW > g_active_fbo_w || needH > g_active_fbo_h) {
                        g_fbo_req_w.store(std::max(needW, g_active_fbo_w), std::memory_order_relaxed);
                        g_fbo_req_h.store(std::max(needH, g_active_fbo_h), std::memory_order_relaxed);
                        g_fbo_resize_req.store(true, std::memory_order_release);
                    }
                }
                return true;
            }
            case RETRO_ENVIRONMENT_SET_MESSAGE: {
                auto *msg = static_cast<const struct retro_message*>(data);
                if (msg && msg->msg) LOGI("Core: %s", msg->msg);
                return true;
            }
            case RETRO_ENVIRONMENT_SHUTDOWN:
                g_game_loaded = false;
                return true;
            case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
            case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
                return true;
            default:
                return false;
        }
    }

    // Complete GLES2/GLES3 state-isolated presentation quad with Clear-Before-Draw (Mali/Adreno TBDR optimal)
    void draw_textured_quad(GLuint tex, float uMax, float vMax, bool flipY, bool swapRB) {
        const int sw = g_screen_w.load(std::memory_order_relaxed);
        const int sh = g_screen_h.load(std::memory_order_relaxed);
        if (sw <= 0 || sh <= 0 || !g_program || !g_vbo || !tex) return;

        GLint prevDrawFbo = 0, prevReadFbo = 0;
        GLint prevProgram = 0;
        GLint prevActiveTex = GL_TEXTURE0;
        GLint prevTex = 0;
        GLint prevSampler = 0;
        GLint prevArrayBuf = 0;
        GLint prevVao = 0;
        GLint prevDiv0 = 0, prevDiv1 = 0;
        GLint prevViewport[4] = {0, 0, sw, sh};
        GLboolean prevColorMask[4] = {GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE};

        if (g_is_gles3) {
            glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &prevDrawFbo);
            glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &prevReadFbo);
        } else {
            glGetIntegerv(GL_FRAMEBUFFER_BINDING, &prevDrawFbo);
        }
        glGetIntegerv(GL_CURRENT_PROGRAM, &prevProgram);
        glGetIntegerv(GL_ACTIVE_TEXTURE, &prevActiveTex);
        glActiveTexture(GL_TEXTURE0);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &prevTex);
        if (g_is_gles3) {
            glGetIntegerv(GL_SAMPLER_BINDING, &prevSampler);
            glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &prevVao);
        }
        glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &prevArrayBuf);
        glGetIntegerv(GL_VIEWPORT, prevViewport);
        glGetBooleanv(GL_COLOR_WRITEMASK, prevColorMask);

        const GLboolean prevBlend = glIsEnabled(GL_BLEND);
        const GLboolean prevCull = glIsEnabled(GL_CULL_FACE);
        const GLboolean prevDepth = glIsEnabled(GL_DEPTH_TEST);
        const GLboolean prevScissor = glIsEnabled(GL_SCISSOR_TEST);
        const GLboolean prevStencil = glIsEnabled(GL_STENCIL_TEST);
        const GLboolean prevDither = glIsEnabled(GL_DITHER);
        const GLboolean prevPolyOffset = glIsEnabled(GL_POLYGON_OFFSET_FILL);
        const GLboolean prevAlphaToCov = glIsEnabled(GL_SAMPLE_ALPHA_TO_COVERAGE);
        const GLboolean prevSampleCov = glIsEnabled(GL_SAMPLE_COVERAGE);
        const GLboolean prevRastDiscard = g_is_gles3 ? glIsEnabled(GL_RASTERIZER_DISCARD) : GL_FALSE;

        if (g_is_gles3) {
            glBindVertexArray(0);
            glGetVertexAttribiv(g_attr_pos, GL_VERTEX_ATTRIB_ARRAY_DIVISOR, &prevDiv0);
            glGetVertexAttribiv(g_attr_uv, GL_VERTEX_ATTRIB_ARRAY_DIVISOR, &prevDiv1);
            if (prevDiv0 != 0) glVertexAttribDivisor(g_attr_pos, 0);
            if (prevDiv1 != 0) glVertexAttribDivisor(g_attr_uv, 0);
            if (prevSampler != 0) glBindSampler(0, 0);
            if (prevRastDiscard) glDisable(GL_RASTERIZER_DISCARD);
        }

        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, sw, sh);
        glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
        if (prevBlend) glDisable(GL_BLEND);
        if (prevCull) glDisable(GL_CULL_FACE);
        if (prevDepth) glDisable(GL_DEPTH_TEST);
        if (prevScissor) glDisable(GL_SCISSOR_TEST);
        if (prevStencil) glDisable(GL_STENCIL_TEST);
        if (prevDither) glDisable(GL_DITHER);
        if (prevPolyOffset) glDisable(GL_POLYGON_OFFSET_FILL);
        if (prevAlphaToCov) glDisable(GL_SAMPLE_ALPHA_TO_COVERAGE);
        if (prevSampleCov) glDisable(GL_SAMPLE_COVERAGE);

        // Always clear on TBDR GPUs (Mali/Adreno) so driver avoids loading previous frame from RAM
        glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT);

        const int mode = g_aspect_mode.load(std::memory_order_relaxed);
        const bool lin = g_linear_filter.load(std::memory_order_relaxed);
        const float coreAsp = g_core_aspect.load(std::memory_order_relaxed);

        const float targetAspect = (mode == 1) ? (4.0f / 3.0f)
                                 : (mode == 2) ? (static_cast<float>(sw) / static_cast<float>(sh))
                                 : (coreAsp > 1.5f ? coreAsp : (16.0f / 9.0f));
        const float screenAspect = static_cast<float>(sw) / static_cast<float>(sh);
        float sx = 1.0f, sy = 1.0f;
        if (screenAspect > targetAspect) sx = targetAspect / screenAspect;
        else sy = screenAspect / targetAspect;

        glUseProgram(g_program);
        glBindTexture(GL_TEXTURE_2D, tex);
        const GLint filter = lin ? GL_LINEAR : GL_NEAREST;
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        g_cached_tex = tex;
        g_cached_filter = lin;
        if (g_uni_tex >= 0) glUniform1i(g_uni_tex, 0);
        const bool finalSwapRB = swapRB != g_color_swap_rb.load(std::memory_order_relaxed);
        if (g_uni_swap_rb >= 0) glUniform1f(g_uni_swap_rb, finalSwapRB ? 1.0f : 0.0f);
        if (g_uni_expand_tv >= 0) {
            glUniform1f(g_uni_expand_tv, g_color_expand_tv.load(std::memory_order_relaxed) ? 1.0f : 0.0f);
        }
        if (g_uni_params0 >= 0) {
            glUniform4f(g_uni_params0,
                        g_color_brightness.load(std::memory_order_relaxed),
                        g_color_contrast.load(std::memory_order_relaxed),
                        g_color_gamma.load(std::memory_order_relaxed),
                        g_color_saturation.load(std::memory_order_relaxed));
        }

        glBindBuffer(GL_ARRAY_BUFFER, g_vbo);
        if (sw != g_cached_w || sh != g_cached_h ||
            mode != g_cached_aspect || flipY != g_cached_flip ||
            std::fabs(coreAsp - g_cached_core_aspect) > 0.001f ||
            std::fabs(uMax - g_cached_u) > 0.0001f || std::fabs(vMax - g_cached_v) > 0.0001f) {
            const float v0 = flipY ? vMax : 0.0f;
            const float v1 = flipY ? 0.0f : vMax;
            const float verts[] = {
                -sx, -sy, 0.0f, v0,
                 sx, -sy, uMax, v0,
                -sx,  sy, 0.0f, v1,
                 sx,  sy, uMax, v1
            };
            glBufferData(GL_ARRAY_BUFFER, sizeof(verts), verts, GL_STATIC_DRAW);
            g_cached_w = sw;
            g_cached_h = sh;
            g_cached_aspect = mode;
            g_cached_core_aspect = coreAsp;
            g_cached_flip = flipY;
            g_cached_u = uMax;
            g_cached_v = vMax;
        }

        glEnableVertexAttribArray(g_attr_pos);
        glVertexAttribPointer(g_attr_pos, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), (void*)0);
        glEnableVertexAttribArray(g_attr_uv);
        glVertexAttribPointer(g_attr_uv, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), (void*)(2 * sizeof(float)));
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glDisableVertexAttribArray(g_attr_pos);
        glDisableVertexAttribArray(g_attr_uv);

        g_last_u_max = uMax;
        g_last_v_max = vMax;
        g_last_flip = flipY;
        g_last_swap_rb = swapRB;
        g_has_valid_frame = true;

        // Restore complete HW-core GL state cleanly
        if (g_is_gles3) {
            if (prevDiv0 != 0) glVertexAttribDivisor(g_attr_pos, static_cast<GLuint>(prevDiv0));
            if (prevDiv1 != 0) glVertexAttribDivisor(g_attr_uv, static_cast<GLuint>(prevDiv1));
            glBindVertexArray(static_cast<GLuint>(prevVao));
            if (prevSampler != 0) glBindSampler(0, static_cast<GLuint>(prevSampler));
            if (prevRastDiscard) glEnable(GL_RASTERIZER_DISCARD);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, static_cast<GLuint>(prevDrawFbo));
            glBindFramebuffer(GL_READ_FRAMEBUFFER, static_cast<GLuint>(prevReadFbo));
        } else {
            glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(prevDrawFbo));
        }
        glBindBuffer(GL_ARRAY_BUFFER, static_cast<GLuint>(prevArrayBuf));
        glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(prevTex));
        glActiveTexture(static_cast<GLenum>(prevActiveTex));
        glUseProgram(static_cast<GLuint>(prevProgram));
        glViewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3]);
        glColorMask(prevColorMask[0], prevColorMask[1], prevColorMask[2], prevColorMask[3]);
        if (prevBlend) glEnable(GL_BLEND);
        if (prevCull) glEnable(GL_CULL_FACE);
        if (prevDepth) glEnable(GL_DEPTH_TEST);
        if (prevScissor) glEnable(GL_SCISSOR_TEST);
        if (prevStencil) glEnable(GL_STENCIL_TEST);
        if (prevDither) glEnable(GL_DITHER);
        if (prevPolyOffset) glEnable(GL_POLYGON_OFFSET_FILL);
        if (prevAlphaToCov) glEnable(GL_SAMPLE_ALPHA_TO_COVERAGE);
        if (prevSampleCov) glEnable(GL_SAMPLE_COVERAGE);
    }

    void video_cb(const void *data, unsigned width, unsigned height, size_t pitch) {
        if (!data) {
            if (g_has_valid_frame && g_cached_tex != 0) {
                draw_textured_quad(g_cached_tex, g_last_u_max, g_last_v_max, g_last_flip, g_last_swap_rb);
            }
            return;
        }
        if (width == 0 || height == 0) return;

        if (data == RETRO_HW_FRAME_BUFFER_VALID) {
            if (g_vulkan_active.load(std::memory_order_relaxed)) {
                retrovk::ColorParams cp;
                cp.brightness = g_color_brightness.load(std::memory_order_relaxed);
                cp.contrast = g_color_contrast.load(std::memory_order_relaxed);
                cp.gamma = g_color_gamma.load(std::memory_order_relaxed);
                cp.saturation = g_color_saturation.load(std::memory_order_relaxed);
                cp.expandTvRange = g_color_expand_tv.load(std::memory_order_relaxed);
                cp.swapRedBlue = g_color_swap_rb.load(std::memory_order_relaxed);
                retrovk::present_frame(
                    width, height,
                    g_aspect_mode.load(std::memory_order_relaxed),
                    g_core_aspect.load(std::memory_order_relaxed),
                    g_linear_filter.load(std::memory_order_relaxed),
                    g_hw_render.bottom_left_origin,
                    cp);
                return;
            }
            float uMax = static_cast<float>(width) / static_cast<float>(g_active_fbo_w);
            float vMax = static_cast<float>(height) / static_cast<float>(g_active_fbo_h);
            if (uMax > 1.0f) uMax = 1.0f;
            if (vMax > 1.0f) vMax = 1.0f;
            // Remember larger frames so next frame grows FBO if core exceeded initial size
            if (static_cast<int>(width) > g_active_fbo_w || static_cast<int>(height) > g_active_fbo_h) {
                g_fbo_req_w.store(std::max(static_cast<int>(width), g_active_fbo_w), std::memory_order_relaxed);
                g_fbo_req_h.store(std::max(static_cast<int>(height), g_active_fbo_h), std::memory_order_relaxed);
                g_fbo_resize_req.store(true, std::memory_order_release);
            }
            draw_textured_quad(g_fbo_tex, uMax, vMax, !g_hw_render.bottom_left_origin, false);
            return;
        }
        if (g_vulkan_active.load(std::memory_order_relaxed)) {
            return;
        }

        // Software / readback framebuffer upload path
        const bool isXrgb = (g_pixel_format == RETRO_PIXEL_FORMAT_XRGB8888);
        const bool is1555 = (g_pixel_format == RETRO_PIXEL_FORMAT_0RGB1555);
        const size_t bpp = isXrgb ? 4 : 2;
        const int fmtId = isXrgb ? 1 : 0;
        const size_t rowBytes = static_cast<size_t>(width) * bpp;
        const size_t srcPitch = (pitch >= rowBytes) ? pitch : rowBytes;

        const void *uploadPtr = data;
        size_t uploadRowLength = 0;

        if (is1555) {
            const size_t totalPx = static_cast<size_t>(width) * static_cast<size_t>(height);
            if (g_sw_conv_buf.size() < totalPx) g_sw_conv_buf.resize(totalPx);
            const auto *srcBytes = static_cast<const uint8_t*>(data);
            for (unsigned y = 0; y < height; ++y) {
                const auto *src = reinterpret_cast<const uint16_t*>(srcBytes + static_cast<size_t>(y) * srcPitch);
                uint16_t *dst = g_sw_conv_buf.data() + static_cast<size_t>(y) * width;
                for (unsigned x = 0; x < width; ++x) {
                    uint16_t p = src[x];
                    uint16_t r5 = (p >> 10) & 0x1Fu;
                    uint16_t g5 = (p >> 5) & 0x1Fu;
                    uint16_t b5 = p & 0x1Fu;
                    dst[x] = static_cast<uint16_t>((r5 << 11) | (g5 << 6) | ((g5 >> 4) << 5) | b5);
                }
            }
            uploadPtr = g_sw_conv_buf.data();
            uploadRowLength = 0;
        } else if (g_is_gles3 && srcPitch > rowBytes && (srcPitch % bpp == 0)) {
            uploadRowLength = srcPitch / bpp;
        } else if (srcPitch > rowBytes) {
            // Safe row pack when on GLES2 OR when pitch is not a multiple of bpp
            const size_t totalBytes = rowBytes * static_cast<size_t>(height);
            if (g_sw_row_buf.size() < totalBytes) g_sw_row_buf.resize(totalBytes);
            const auto *srcBytes = static_cast<const uint8_t*>(data);
            for (unsigned y = 0; y < height; ++y) {
                std::memcpy(g_sw_row_buf.data() + static_cast<size_t>(y) * rowBytes,
                            srcBytes + static_cast<size_t>(y) * srcPitch, rowBytes);
            }
            uploadPtr = g_sw_row_buf.data();
            uploadRowLength = 0;
        }

        GLint prevActiveTex = GL_TEXTURE0;
        glGetIntegerv(GL_ACTIVE_TEXTURE, &prevActiveTex);
        glActiveTexture(GL_TEXTURE0);
        GLint prevTex = 0;
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &prevTex);
        GLint prevAlign = 4;
        glGetIntegerv(GL_UNPACK_ALIGNMENT, &prevAlign);

        GLint prevPbo = 0, prevSkipPx = 0, prevSkipRows = 0, prevRowLen = 0;
        if (g_is_gles3) {
            glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING, &prevPbo);
            if (prevPbo != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            glGetIntegerv(GL_UNPACK_SKIP_PIXELS, &prevSkipPx);
            glGetIntegerv(GL_UNPACK_SKIP_ROWS, &prevSkipRows);
            glGetIntegerv(GL_UNPACK_ROW_LENGTH, &prevRowLen);
            if (prevSkipPx != 0) glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
            if (prevSkipRows != 0) glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
            glPixelStorei(GL_UNPACK_ROW_LENGTH, static_cast<GLint>(uploadRowLength));
        }

        glBindTexture(GL_TEXTURE_2D, g_sw_tex);
        glPixelStorei(GL_UNPACK_ALIGNMENT, isXrgb ? 4 : 2);
        const bool sameAlloc = (g_sw_tex_w == static_cast<int>(width) &&
                                g_sw_tex_h == static_cast<int>(height) &&
                                g_sw_tex_fmt == fmtId);
        if (sameAlloc) {
            if (isXrgb) {
                glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, uploadPtr);
            } else {
                glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, uploadPtr);
            }
        } else {
            const GLint filter = g_linear_filter.load(std::memory_order_relaxed) ? GL_LINEAR : GL_NEAREST;
            if (isXrgb) {
                glTexImage2D(GL_TEXTURE_2D, 0, g_is_gles3 ? GL_RGBA8 : GL_RGBA, width, height, 0,
                             GL_RGBA, GL_UNSIGNED_BYTE, uploadPtr);
            } else {
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB, width, height, 0,
                             GL_RGB, GL_UNSIGNED_SHORT_5_6_5, uploadPtr);
            }
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            g_sw_tex_w = static_cast<int>(width);
            g_sw_tex_h = static_cast<int>(height);
            g_sw_tex_fmt = fmtId;
        }

        if (g_is_gles3) {
            glPixelStorei(GL_UNPACK_ROW_LENGTH, prevRowLen);
            if (prevSkipPx != 0) glPixelStorei(GL_UNPACK_SKIP_PIXELS, prevSkipPx);
            if (prevSkipRows != 0) glPixelStorei(GL_UNPACK_SKIP_ROWS, prevSkipRows);
            if (prevPbo != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, static_cast<GLuint>(prevPbo));
        }
        glPixelStorei(GL_UNPACK_ALIGNMENT, prevAlign);
        glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(prevTex));
        glActiveTexture(static_cast<GLenum>(prevActiveTex));

        draw_textured_quad(g_sw_tex, 1.0f, 1.0f, true, isXrgb);
    }

    void audio_sample_cb(int16_t left, int16_t right) {
        if (g_paused.load(std::memory_order_relaxed)) return;
        int16_t buf[2] = {left, right};
        ring_push(buf, 1);
    }

    size_t audio_batch_cb(const int16_t *data, size_t frames) {
        if (!data || frames == 0 || g_paused.load(std::memory_order_relaxed)) return frames;
        ring_push(data, frames);
        return frames;
    }

    void input_poll_cb() {}

    int16_t input_state_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
        if (port != 0) return 0;
        if (device == RETRO_DEVICE_JOYPAD) {
            if (id == RETRO_DEVICE_ID_JOYPAD_MASK) {
                return static_cast<int16_t>(g_buttons.load(std::memory_order_relaxed) & 0xFFFFu);
            }
            return (g_buttons.load(std::memory_order_relaxed) & (1u << id)) ? 1 : 0;
        }
        if (device == RETRO_DEVICE_ANALOG) {
            if (index == RETRO_DEVICE_INDEX_ANALOG_LEFT) {
                return (id == RETRO_DEVICE_ID_ANALOG_X)
                    ? g_analog_lx.load(std::memory_order_relaxed)
                    : g_analog_ly.load(std::memory_order_relaxed);
            }
            if (index == RETRO_DEVICE_INDEX_ANALOG_RIGHT) {
                return (id == RETRO_DEVICE_ID_ANALOG_X)
                    ? g_analog_rx.load(std::memory_order_relaxed)
                    : g_analog_ry.load(std::memory_order_relaxed);
            }
        }
        return 0;
    }

    std::string jstring_to_std(JNIEnv *env, jstring s) {
        if (!s) return {};
        const char *c = env->GetStringUTFChars(s, nullptr);
        if (!c) return {};
        std::string out(c);
        env->ReleaseStringUTFChars(s, c);
        return out;
    }

    void shutdown_locked(bool clearConfig = true) {
        g_game_loaded = false;
        g_paused = false;
        g_pacer_initialized = false;
        g_fbo_resize_req = false;
        close_audio();
        const bool wasVk = g_vulkan_active.exchange(false);
        if (g_hw_render.context_destroy && (wasVk || eglGetCurrentContext() != EGL_NO_CONTEXT)) {
            g_hw_render.context_destroy();
        }
        if (p_retro_unload_game) p_retro_unload_game();
        if (p_retro_deinit) p_retro_deinit();
        if (wasVk || retrovk::is_ready()) {
            retrovk::destroy_context(!clearConfig);
        }
        retrovk::clear_negotiation_interface();
        if (g_vk_window) {
            ANativeWindow_release(g_vk_window);
            g_vk_window = nullptr;
        }
        destroy_gl_resources();
        if (g_core_handle) {
            dlclose(g_core_handle);
            g_core_handle = nullptr;
        }
        reset_core_symbols();
        g_allowed_values.clear();
        g_vars.clear();
        if (clearConfig) {
            g_requested_vars.clear();
        }
        std::vector<uint16_t>().swap(g_sw_conv_buf);
        std::vector<uint8_t>().swap(g_sw_row_buf);
        g_hw_render = {};
        g_buttons = 0;
        g_analog_lx = 0;
        g_analog_ly = 0;
        g_analog_rx = 0;
        g_analog_ry = 0;
        g_last_swap_rb = false;
        g_core_aspect = 0.0f;
        g_core_fps = 59.94;
        g_last_frame_ms = 0.0f;
    }

    bool load_core_and_symbols(const char *errPrefix) {
        g_core_handle = dlopen(g_core_path.c_str(), RTLD_LAZY);
        if (!g_core_handle) {
            g_last_error = std::string(errPrefix) + (dlerror() ? dlerror() : "unknown");
            LOGE("%s", g_last_error.c_str());
            return false;
        }
        p_retro_init = (void(*)())dlsym(g_core_handle, "retro_init");
        p_retro_deinit = (void(*)())dlsym(g_core_handle, "retro_deinit");
        p_retro_reset = (void(*)())dlsym(g_core_handle, "retro_reset");
        p_retro_set_environment = (void(*)(retro_environment_t))dlsym(g_core_handle, "retro_set_environment");
        p_retro_set_video_refresh = (void(*)(retro_video_refresh_t))dlsym(g_core_handle, "retro_set_video_refresh");
        p_retro_set_audio_sample = (void(*)(retro_audio_sample_t))dlsym(g_core_handle, "retro_set_audio_sample");
        p_retro_set_audio_sample_batch = (void(*)(retro_audio_sample_batch_t))dlsym(g_core_handle, "retro_set_audio_sample_batch");
        p_retro_set_input_poll = (void(*)(retro_input_poll_t))dlsym(g_core_handle, "retro_set_input_poll");
        p_retro_set_input_state = (void(*)(retro_input_state_t))dlsym(g_core_handle, "retro_set_input_state");
        p_retro_get_system_av_info = (void(*)(struct retro_system_av_info*))dlsym(g_core_handle, "retro_get_system_av_info");
        p_retro_load_game = (bool(*)(const struct retro_game_info*))dlsym(g_core_handle, "retro_load_game");
        p_retro_unload_game = (void(*)())dlsym(g_core_handle, "retro_unload_game");
        p_retro_run = (void(*)())dlsym(g_core_handle, "retro_run");
        p_retro_serialize_size = (size_t(*)())dlsym(g_core_handle, "retro_serialize_size");
        p_retro_serialize = (bool(*)(void*, size_t))dlsym(g_core_handle, "retro_serialize");
        p_retro_unserialize = (bool(*)(const void*, size_t))dlsym(g_core_handle, "retro_unserialize");

        if (!p_retro_init || !p_retro_set_environment || !p_retro_set_video_refresh ||
            !p_retro_set_audio_sample || !p_retro_set_audio_sample_batch ||
            !p_retro_set_input_poll || !p_retro_set_input_state ||
            !p_retro_load_game || !p_retro_run) {
            g_last_error = "Simbol Libretro tidak lengkap di core PS2.";
            LOGE("%s", g_last_error.c_str());
            return false;
        }
        return true;
    }

    double get_effective_target_fps() {
        const double overrideFps = g_target_fps_override.load(std::memory_order_relaxed);
        const double raw = (overrideFps >= 24.0 && overrideFps <= 60.0)
            ? overrideFps
            : g_core_fps.load(std::memory_order_relaxed);
        return std::clamp(raw, 24.0, 60.0);
    }
}

extern "C" {

#define RETRO_JNI(ret, name) JNIEXPORT ret JNICALL Java_com_example_nativebridge_LibretroNative_##name

RETRO_JNI(void, configure)(
        JNIEnv *env, jobject, jstring corePath, jstring gamePath, jstring sysDir, jstring saveDir,
        jint aspectMode, jboolean linearFilter) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_core_path = jstring_to_std(env, corePath);
    g_game_path = jstring_to_std(env, gamePath);
    g_system_dir = jstring_to_std(env, sysDir);
    g_save_dir = jstring_to_std(env, saveDir);
    g_aspect_mode = aspectMode;
    g_linear_filter = linearFilter;
    g_pixel_format = RETRO_PIXEL_FORMAT_0RGB1555;
    g_last_error.clear();
    g_requested_vars.clear();
    g_vars.clear();
    g_allowed_values.clear();
    g_vars_updated = false;
    g_paused = false;
    g_pacer_initialized = false;
    g_fbo_resize_req = false;
    g_core_aspect = 0.0f;
    g_core_fps = 59.94;
    g_buttons = 0;
    g_analog_lx = 0;
    g_analog_ly = 0;
    g_analog_rx = 0;
    g_analog_ry = 0;
    g_sw_tex_w = 0;
    g_sw_tex_h = 0;
    g_sw_tex_fmt = -1;
    g_has_valid_frame = false;
}

RETRO_JNI(void, setMaxFboSize)(JNIEnv*, jobject, jint width, jint height) {
    const int safeW = std::clamp(static_cast<int>(width), 640, 2560);
    const int safeH = std::clamp(static_cast<int>(height), 512, 2048);
    g_fbo_max_w = safeW;
    g_fbo_max_h = safeH;
}

RETRO_JNI(void, updateDisplayOptions)(JNIEnv*, jobject, jint aspectMode, jboolean linearFilter) {
    g_aspect_mode = aspectMode;
    g_linear_filter = linearFilter;
}

RETRO_JNI(void, setCoreVar)(JNIEnv *env, jobject, jstring key, jstring value) {
    std::lock_guard<std::mutex> lock(g_mutex);
    std::string k = jstring_to_std(env, key);
    std::string v = jstring_to_std(env, value);
    if (!k.empty()) {
        g_requested_vars[k] = v;
        auto it = g_allowed_values.find(k);
        if (it != g_allowed_values.end()) {
            resolve_variable(k, it->second, "");
        } else {
            g_vars[k] = v;
        }
        g_vars_updated = true;
    }
}

RETRO_JNI(void, setPreferredBackend)(JNIEnv*, jobject, jboolean preferVulkan) {
    g_prefer_vulkan.store(preferVulkan, std::memory_order_relaxed);
}

RETRO_JNI(void, setTargetFpsOverride)(JNIEnv*, jobject, jdouble targetHz) {
    g_target_fps_override.store(targetHz, std::memory_order_relaxed);
    g_pacer_initialized = false;
}

RETRO_JNI(void, updateColorOptions)(
        JNIEnv*, jobject, jfloat brightness, jfloat contrast, jfloat gamma,
        jfloat saturation, jboolean expandTvRange, jboolean swapRedBlue) {
    g_color_brightness.store(std::clamp(brightness, -0.35f, 0.35f), std::memory_order_relaxed);
    g_color_contrast.store(std::clamp(contrast, 0.50f, 1.60f), std::memory_order_relaxed);
    g_color_gamma.store(std::clamp(gamma, 0.65f, 1.60f), std::memory_order_relaxed);
    g_color_saturation.store(std::clamp(saturation, 0.0f, 1.80f), std::memory_order_relaxed);
    g_color_expand_tv.store(expandTvRange, std::memory_order_relaxed);
    g_color_swap_rb.store(swapRedBlue, std::memory_order_relaxed);
}

RETRO_JNI(jboolean, isVulkanLoaderAvailable)(JNIEnv*, jobject) {
    return retrovk::is_vulkan_loader_available() ? JNI_TRUE : JNI_FALSE;
}

RETRO_JNI(jstring, getActiveBackendName)(JNIEnv *env, jobject) {
    const char *name = g_vulkan_active.load(std::memory_order_relaxed)
        ? "VK"
        : (g_is_gles3 ? "GL3" : "GL2");
    return env->NewStringUTF(name);
}

RETRO_JNI(jfloat, getFrameTimeMs)(JNIEnv*, jobject) {
    return g_last_frame_ms.load(std::memory_order_relaxed);
}

RETRO_JNI(jint, getAudioBufferMs)(JNIEnv*, jobject) {
    const double rate = g_audio_sample_rate.load(std::memory_order_relaxed);
    const size_t avail = ring_available_read();
    return (rate > 1000.0) ? static_cast<jint>((static_cast<double>(avail) * 1000.0) / rate) : 0;
}

RETRO_JNI(jstring, getLastError)(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return env->NewStringUTF(g_last_error.c_str());
}

RETRO_JNI(jboolean, onSurfaceCreated)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);

    // Handle EGL context loss cleanly without re-dlopening the core or losing progress
    if (g_game_loaded.load() && g_core_handle != nullptr) {
        LOGI("EGL surface recreated for active PS2 session; rebuilding GL resources");
        if (!setup_gl_resources()) return JNI_FALSE;
        if (g_hw_render.context_reset) {
            glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
            g_hw_render.context_reset();
        }
        g_pacer_initialized = false;
        return JNI_TRUE;
    }

    if (g_core_path.empty() || g_game_path.empty()) {
        g_last_error = "Path core PS2 atau file game kosong.";
        return JNI_FALSE;
    }

    if (!setup_gl_resources()) {
        return JNI_FALSE;
    }

    g_core_handle = dlopen(g_core_path.c_str(), RTLD_LAZY);
    if (!g_core_handle) {
        g_last_error = std::string("dlopen core PS2 gagal: ") + (dlerror() ? dlerror() : "unknown");
        LOGE("%s", g_last_error.c_str());
        destroy_gl_resources();
        return JNI_FALSE;
    }

    p_retro_init = (void(*)())dlsym(g_core_handle, "retro_init");
    p_retro_deinit = (void(*)())dlsym(g_core_handle, "retro_deinit");
    p_retro_reset = (void(*)())dlsym(g_core_handle, "retro_reset");
    p_retro_set_environment = (void(*)(retro_environment_t))dlsym(g_core_handle, "retro_set_environment");
    p_retro_set_video_refresh = (void(*)(retro_video_refresh_t))dlsym(g_core_handle, "retro_set_video_refresh");
    p_retro_set_audio_sample = (void(*)(retro_audio_sample_t))dlsym(g_core_handle, "retro_set_audio_sample");
    p_retro_set_audio_sample_batch = (void(*)(retro_audio_sample_batch_t))dlsym(g_core_handle, "retro_set_audio_sample_batch");
    p_retro_set_input_poll = (void(*)(retro_input_poll_t))dlsym(g_core_handle, "retro_set_input_poll");
    p_retro_set_input_state = (void(*)(retro_input_state_t))dlsym(g_core_handle, "retro_set_input_state");
    p_retro_get_system_av_info = (void(*)(struct retro_system_av_info*))dlsym(g_core_handle, "retro_get_system_av_info");
    p_retro_load_game = (bool(*)(const struct retro_game_info*))dlsym(g_core_handle, "retro_load_game");
    p_retro_unload_game = (void(*)())dlsym(g_core_handle, "retro_unload_game");
    p_retro_run = (void(*)())dlsym(g_core_handle, "retro_run");
    p_retro_serialize_size = (size_t(*)())dlsym(g_core_handle, "retro_serialize_size");
    p_retro_serialize = (bool(*)(void*, size_t))dlsym(g_core_handle, "retro_serialize");
    p_retro_unserialize = (bool(*)(const void*, size_t))dlsym(g_core_handle, "retro_unserialize");

    if (!p_retro_init || !p_retro_set_environment || !p_retro_set_video_refresh ||
        !p_retro_set_audio_sample || !p_retro_set_audio_sample_batch ||
        !p_retro_set_input_poll || !p_retro_set_input_state ||
        !p_retro_load_game || !p_retro_run) {
        g_last_error = "Simbol Libretro tidak lengkap di core PS2.";
        LOGE("%s", g_last_error.c_str());
        shutdown_locked(false);
        return JNI_FALSE;
    }

    p_retro_set_environment(env_cb);
    p_retro_set_video_refresh(video_cb);
    p_retro_set_audio_sample(audio_sample_cb);
    p_retro_set_audio_sample_batch(audio_batch_cb);
    p_retro_set_input_poll(input_poll_cb);
    p_retro_set_input_state(input_state_cb);

    p_retro_init();

    struct retro_game_info info = {};
    info.path = g_game_path.c_str();
    if (!p_retro_load_game(&info)) {
        g_last_error = "Gagal memuat game PS2 (pastikan BIOS PS2 valid jika memakai PCEE2/PCSX2): " + g_game_path;
        LOGE("%s", g_last_error.c_str());
        shutdown_locked(false);
        return JNI_FALSE;
    }

    double sampleRate = 48000.0;
    if (p_retro_get_system_av_info) {
        struct retro_system_av_info av = {};
        p_retro_get_system_av_info(&av);
        if (av.timing.sample_rate >= 16000.0 && av.timing.sample_rate <= 96000.0) {
            sampleRate = av.timing.sample_rate;
        }
        apply_av_info(&av, false);
        LOGI("PS2 AV info: base=%ux%u max=%ux%u aspect=%.3f @ %.2f FPS, audio=%.1f Hz",
             av.geometry.base_width, av.geometry.base_height,
             av.geometry.max_width, av.geometry.max_height,
             av.geometry.aspect_ratio, av.timing.fps, sampleRate);
    }

    // Guarantee FBO covers the core's reported max_width x max_height before context_reset()
    if (g_fbo_resize_req.exchange(false, std::memory_order_acq_rel)) {
        ensure_fbo_size(g_fbo_req_w.load(std::memory_order_relaxed),
                        g_fbo_req_h.load(std::memory_order_relaxed));
    }

    init_audio(sampleRate);

    if (g_hw_render.context_reset) {
        glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
        g_hw_render.context_reset();
    }
    g_pacer_initialized = false;
    g_game_loaded = true;
    return JNI_TRUE;
}

RETRO_JNI(void, onSurfaceChanged)(JNIEnv*, jobject, jint w, jint h) {
    g_screen_w.store(w, std::memory_order_relaxed);
    g_screen_h.store(h, std::memory_order_relaxed);
}

// Returns JNI_TRUE when a real PS2 frame was emulated; JNI_FALSE when paced/skipped (e.g. 90/120 Hz screen)
RETRO_JNI(jboolean, onDrawFrame)(JNIEnv*, jobject) {
    if (!g_game_loaded.load(std::memory_order_relaxed) || !p_retro_run || g_paused.load(std::memory_order_relaxed)) {
        return JNI_FALSE;
    }
    std::unique_lock<std::mutex> lock(g_mutex, std::try_to_lock);
    if (!lock.owns_lock()) return JNI_FALSE;
    if (!g_game_loaded.load(std::memory_order_relaxed) || !p_retro_run || g_paused.load(std::memory_order_relaxed)) {
        return JNI_FALSE;
    }

    // Exact monotonic frame pacer locked to PS2 native region timing (59.94 NTSC / 50.00 PAL)
    using clock = std::chrono::steady_clock;
    const double fps = get_effective_target_fps();
    const auto framePeriod = std::chrono::duration_cast<clock::duration>(
        std::chrono::duration<double>(1.0 / fps));
    const auto now = clock::now();

    if (!g_pacer_initialized) {
        g_next_frame_time = now + framePeriod;
        g_pacer_initialized = true;
    } else if (now + std::chrono::milliseconds(1) < g_next_frame_time) {
        if (g_has_valid_frame && g_cached_tex != 0) {
            draw_textured_quad(g_cached_tex, g_last_u_max, g_last_v_max, g_last_flip, g_last_swap_rb);
        }
        return JNI_FALSE;
    } else {
        g_next_frame_time += framePeriod;
        if (now > g_next_frame_time + framePeriod * 2) {
            g_next_frame_time = now + framePeriod;
        }
    }

    if (g_audio_reopen_req.exchange(false, std::memory_order_acq_rel)) {
        init_audio(g_audio_sample_rate.load(std::memory_order_relaxed));
    }

    if (g_fbo_resize_req.exchange(false, std::memory_order_acq_rel)) {
        ensure_fbo_size(g_fbo_req_w.load(std::memory_order_relaxed),
                        g_fbo_req_h.load(std::memory_order_relaxed));
    }

    const auto t0 = clock::now();
    glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
    p_retro_run();
    const float ms = std::chrono::duration<float, std::milli>(clock::now() - t0).count();
    g_last_frame_ms.store(ms, std::memory_order_relaxed);
    return JNI_TRUE;
}

RETRO_JNI(jboolean, onVulkanSurfaceCreated)(JNIEnv *env, jobject, jobject surfaceObj, jint width, jint height) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!surfaceObj) {
        g_last_error = "Android Surface Vulkan tidak valid.";
        return JNI_FALSE;
    }
    if (!g_prefer_vulkan.load(std::memory_order_relaxed) || !retrovk::is_vulkan_loader_available()) {
        g_last_error = "Driver Vulkan tidak tersedia di perangkat ini.";
        return JNI_FALSE;
    }

    ANativeWindow *win = ANativeWindow_fromSurface(env, surfaceObj);
    if (!win) {
        g_last_error = "Gagal memperoleh ANativeWindow untuk Vulkan.";
        return JNI_FALSE;
    }

    // Resume after backgrounding while keeping core loaded
    if (g_game_loaded.load() && g_core_handle != nullptr && g_vulkan_active.load()) {
        if (g_vk_window) ANativeWindow_release(g_vk_window);
        g_vk_window = win;
        g_screen_w.store(width, std::memory_order_relaxed);
        g_screen_h.store(height, std::memory_order_relaxed);
        std::string err;
        if (!retrovk::init_context(g_vk_window, width, height, err)) {
            g_last_error = err;
            return JNI_FALSE;
        }
        if (g_hw_render.context_reset) g_hw_render.context_reset();
        g_pacer_initialized = false;
        return JNI_TRUE;
    }

    // Keep requested core options so Vulkan startup & fallback to GLES retain full PCSX2/Play! config
    shutdown_locked(false);
    g_vk_window = win;
    g_screen_w.store(width, std::memory_order_relaxed);
    g_screen_h.store(height, std::memory_order_relaxed);

    if (g_core_path.empty() || g_game_path.empty()) {
        g_last_error = "Path core PS2 atau file game kosong.";
        shutdown_locked(false);
        return JNI_FALSE;
    }

    if (!load_core_and_symbols("dlopen core PS2 gagal: ")) {
        shutdown_locked(false);
        return JNI_FALSE;
    }

    p_retro_set_environment(env_cb);
    p_retro_set_video_refresh(video_cb);
    p_retro_set_audio_sample(audio_sample_cb);
    p_retro_set_audio_sample_batch(audio_batch_cb);
    p_retro_set_input_poll(input_poll_cb);
    p_retro_set_input_state(input_state_cb);

    p_retro_init();

    struct retro_game_info info = {};
    info.path = g_game_path.c_str();
    if (!p_retro_load_game(&info)) {
        g_last_error = "Gagal memuat game PS2 pada mode Vulkan (periksa BIOS PS2).";
        shutdown_locked(false);
        return JNI_FALSE;
    }

    if (g_hw_render.context_type != RETRO_HW_CONTEXT_VULKAN) {
        g_last_error = "Core PS2 tidak memilih konteks Vulkan; beralih ke OpenGL ES 3.2.";
        shutdown_locked(false);
        return JNI_FALSE;
    }

    std::string vkErr;
    if (!retrovk::init_context(g_vk_window, width, height, vkErr)) {
        g_last_error = vkErr;
        shutdown_locked(false);
        return JNI_FALSE;
    }
    g_vulkan_active.store(true, std::memory_order_release);

    double sampleRate = 48000.0;
    if (p_retro_get_system_av_info) {
        struct retro_system_av_info av = {};
        p_retro_get_system_av_info(&av);
        if (av.timing.sample_rate >= 16000.0 && av.timing.sample_rate <= 96000.0) {
            sampleRate = av.timing.sample_rate;
        }
        apply_av_info(&av, false);
    }
    init_audio(sampleRate);

    if (g_hw_render.context_reset) {
        g_hw_render.context_reset();
    }
    g_pacer_initialized = false;
    g_game_loaded = true;
    LOGI("Vulkan zero-copy PS2 session started successfully");
    return JNI_TRUE;
}

RETRO_JNI(void, onVulkanSurfaceChanged)(JNIEnv *env, jobject, jobject surfaceObj, jint width, jint height) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_screen_w.store(width, std::memory_order_relaxed);
    g_screen_h.store(height, std::memory_order_relaxed);
    if (surfaceObj && g_vulkan_active.load()) {
        ANativeWindow *newWin = ANativeWindow_fromSurface(env, surfaceObj);
        if (newWin) {
            // ANativeWindow_fromSurface always increments refcount, even for the same underlying surface.
            if (g_vk_window) {
                ANativeWindow_release(g_vk_window);
            }
            g_vk_window = newWin;
            retrovk::resize_swapchain(g_vk_window, width, height);
        }
    }
}

RETRO_JNI(jboolean, onVulkanDrawFrame)(JNIEnv*, jobject) {
    if (!g_game_loaded.load(std::memory_order_relaxed) || !g_vulkan_active.load(std::memory_order_relaxed) ||
        !p_retro_run || g_paused.load(std::memory_order_relaxed)) {
        return JNI_FALSE;
    }
    std::unique_lock<std::mutex> lock(g_mutex, std::try_to_lock);
    if (!lock.owns_lock()) return JNI_FALSE;

    using clock = std::chrono::steady_clock;
    const double fps = get_effective_target_fps();
    const auto framePeriod = std::chrono::duration_cast<clock::duration>(
        std::chrono::duration<double>(1.0 / fps));
    const auto now = clock::now();

    if (!g_pacer_initialized) {
        g_next_frame_time = now + framePeriod;
        g_pacer_initialized = true;
    } else if (now + std::chrono::milliseconds(1) < g_next_frame_time) {
        return JNI_FALSE;
    } else {
        g_next_frame_time += framePeriod;
        if (now > g_next_frame_time + framePeriod * 2) {
            g_next_frame_time = now + framePeriod;
        }
    }

    if (g_audio_reopen_req.exchange(false, std::memory_order_acq_rel)) {
        init_audio(g_audio_sample_rate.load(std::memory_order_relaxed));
    }

    const auto t0 = clock::now();
    retrovk::begin_frame();
    p_retro_run();
    const float ms = std::chrono::duration<float, std::milli>(clock::now() - t0).count();
    g_last_frame_ms.store(ms, std::memory_order_relaxed);
    return JNI_TRUE;
}

RETRO_JNI(void, onVulkanSurfaceDestroyed)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_vulkan_active.load()) {
        if (g_hw_render.context_destroy) g_hw_render.context_destroy();
        retrovk::destroy_context(true);
    }
    if (g_vk_window) {
        ANativeWindow_release(g_vk_window);
        g_vk_window = nullptr;
    }
}

RETRO_JNI(void, setPaused)(JNIEnv*, jobject, jboolean paused) {
    g_paused.store(paused, std::memory_order_relaxed);
    if (!paused) {
        g_pacer_initialized = false;
        g_audio_primed.store(false, std::memory_order_release);
    }
}

RETRO_JNI(void, resetGame)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_game_loaded.load() && p_retro_reset) {
        g_pacer_initialized = false;
        ring_reset();
        p_retro_reset();
    }
}

RETRO_JNI(jboolean, saveState)(JNIEnv *env, jobject, jstring statePath) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_game_loaded.load() || !p_retro_serialize_size || !p_retro_serialize) return JNI_FALSE;
    size_t sz = p_retro_serialize_size();
    if (sz == 0) return JNI_FALSE;
    std::vector<uint8_t> buf(sz);
    if (!p_retro_serialize(buf.data(), sz)) return JNI_FALSE;
    std::string path = jstring_to_std(env, statePath);
    std::ofstream out(path, std::ios::binary | std::ios::trunc);
    if (!out.is_open()) return JNI_FALSE;
    out.write(reinterpret_cast<const char*>(buf.data()), static_cast<std::streamsize>(sz));
    return out.good() ? JNI_TRUE : JNI_FALSE;
}

RETRO_JNI(jboolean, loadState)(JNIEnv *env, jobject, jstring statePath) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_game_loaded.load() || !p_retro_unserialize) return JNI_FALSE;
    std::string path = jstring_to_std(env, statePath);
    std::ifstream in(path, std::ios::binary | std::ios::ate);
    if (!in.is_open()) return JNI_FALSE;
    std::streamsize sz = in.tellg();
    if (sz <= 0) return JNI_FALSE;
    in.seekg(0, std::ios::beg);
    std::vector<uint8_t> buf(static_cast<size_t>(sz));
    if (!in.read(reinterpret_cast<char*>(buf.data()), sz)) return JNI_FALSE;
    g_pacer_initialized = false;
    ring_reset();
    return p_retro_unserialize(buf.data(), static_cast<size_t>(sz)) ? JNI_TRUE : JNI_FALSE;
}

RETRO_JNI(void, setButton)(JNIEnv*, jobject, jint id, jboolean pressed) {
    if (id < 0 || id >= 32) return;
    uint32_t cur = g_buttons.load(std::memory_order_relaxed);
    while (!g_buttons.compare_exchange_weak(
        cur, pressed ? (cur | (1u << id)) : (cur & ~(1u << id)),
        std::memory_order_relaxed, std::memory_order_relaxed)) {}
}

RETRO_JNI(void, setAnalog)(JNIEnv*, jobject, jint x, jint y) {
    g_analog_lx.store(static_cast<int16_t>(x), std::memory_order_relaxed);
    g_analog_ly.store(static_cast<int16_t>(y), std::memory_order_relaxed);
}

RETRO_JNI(void, setRightAnalog)(JNIEnv*, jobject, jint x, jint y) {
    g_analog_rx.store(static_cast<int16_t>(x), std::memory_order_relaxed);
    g_analog_ry.store(static_cast<int16_t>(y), std::memory_order_relaxed);
}

RETRO_JNI(void, shutdown)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    shutdown_locked();
}

}
