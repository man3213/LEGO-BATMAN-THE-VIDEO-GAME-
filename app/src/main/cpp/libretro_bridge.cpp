#include <jni.h>
#include <dlfcn.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <unordered_map>
#include <mutex>
#include <atomic>
#include <cstdarg>
#include <cctype>
#include <cmath>
#include <cstring>
#include <fstream>
#include <algorithm>
#include "libretro.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "RetroBridgePS2", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "RetroBridgePS2", __VA_ARGS__)

namespace {
    // -------------------------------------------------------------------------
    // Low-latency lock-free SPSC stereo PCM ring buffer tuned for PS2 48 kHz
    // Includes gentle dynamic drift correction (linear fractional resampling)
    // + click-free crossfade catch-up so audio stays responsive AND eliminates
    // delay buildup and crackling ("suara gremesek") on ARM64 Android devices.
    // -------------------------------------------------------------------------
    constexpr size_t AUDIO_RING_FRAMES = 32768;         // Power of 2 (~682 ms hard cap @ 48 kHz)
    constexpr size_t AUDIO_RING_MASK = AUDIO_RING_FRAMES - 1;
    constexpr size_t AUDIO_PREBUFFER_FRAMES = 2048;     // ~42.6 ms startup cushion for PS2 frame jitter
    constexpr size_t AUDIO_TARGET_FRAMES = 2880;        // ~60 ms target steady-state latency
    constexpr size_t AUDIO_MAX_LATENCY_FRAMES = 7200;   // ~150 ms high-water catch-up threshold
    constexpr size_t AUDIO_CROSSFADE_FRAMES = 256;      // ~5.3 ms raised-cosine click-free crossfade
    constexpr int32_t AUDIO_FADE_IN_FRAMES = 64;        // ~1.3 ms soft fade-in after underrun silence
    constexpr double AUDIO_PI = 3.14159265358979323846;

    int16_t g_audio_ring[AUDIO_RING_FRAMES * 2];
    std::atomic<size_t> g_ring_write{0};
    std::atomic<size_t> g_ring_read{0};
    std::atomic<bool> g_audio_primed{false};
    std::atomic<bool> g_ring_reset_req{false};
    std::atomic<bool> g_audio_reopen_req{false};
    std::atomic<double> g_audio_sample_rate{48000.0};
    std::atomic<double> g_ratio_base{1.0};              // core_rate / device_rate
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

    // -------------------------------------------------------------------------
    // Dynamic AAudio bindings (API 26+ callback mode; builds cleanly on minSdk 24)
    // -------------------------------------------------------------------------
    struct AAudioStream;
    struct AAudioStreamBuilder;
    constexpr int32_t AAUDIO_OK_VAL = 0;
    constexpr int32_t AAUDIO_ERROR_DISCONNECTED_VAL = -899;
    constexpr int32_t AAUDIO_FORMAT_PCM_I16_VAL = 1;
    constexpr int32_t AAUDIO_SHARING_MODE_SHARED_VAL = 1;
    constexpr int32_t AAUDIO_PERF_NONE_VAL = 10;
    constexpr int32_t AAUDIO_PERF_LOW_LATENCY_VAL = 12;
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

    void *g_aaudio_lib = nullptr;
    AAudioStream *g_audio_stream = nullptr;
    fn_create_builder p_aaudio_create = nullptr;
    fn_set_i32 p_aaudio_set_rate = nullptr;
    fn_set_i32 p_aaudio_set_channels = nullptr;
    fn_set_i32 p_aaudio_set_format = nullptr;
    fn_set_i32 p_aaudio_set_sharing = nullptr;
    fn_set_i32 p_aaudio_set_perf = nullptr;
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
            std::memset(out, 0, (size_t)numFrames * 2 * sizeof(int16_t));
            return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
        }

        if (g_paused.load(std::memory_order_relaxed)) {
            for (int32_t i = 0; i < numFrames; ++i) {
                g_last_l = (int16_t)((g_last_l * 31) / 32);
                g_last_r = (int16_t)((g_last_r * 31) / 32);
                out[i * 2] = g_last_l;
                out[i * 2 + 1] = g_last_r;
            }
            g_fade_in_remaining = AUDIO_FADE_IN_FRAMES;
            return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
        }

        size_t avail = ring_available_read();
        if (!g_audio_primed.load(std::memory_order_acquire)) {
            if (avail < AUDIO_PREBUFFER_FRAMES) {
                std::memset(out, 0, (size_t)numFrames * 2 * sizeof(int16_t));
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
        bool did_catchup = false;
        int16_t fade_l = g_last_l;
        int16_t fade_r = g_last_r;

        if (avail > AUDIO_MAX_LATENCY_FRAMES) {
            size_t skip = avail - AUDIO_TARGET_FRAMES;
            r += skip;
            avail -= skip;
            g_resample_phase = 0.0;
            g_smoothed_step = g_ratio_base.load(std::memory_order_relaxed);
            did_catchup = true;
        }

        // Low-pass smoothed drift control (<= ±1.2% inaudible shift) eliminates pitch jitter & crackles
        double base_ratio = g_ratio_base.load(std::memory_order_relaxed);
        double drift = ((double)avail - (double)AUDIO_TARGET_FRAMES) / (double)AUDIO_TARGET_FRAMES;
        if (drift > 1.0) drift = 1.0;
        if (drift < -1.0) drift = -1.0;
        double target_step = base_ratio * (1.0 + drift * 0.012);
        target_step = std::clamp(target_step, base_ratio * 0.988, base_ratio * 1.012);
        g_smoothed_step = g_smoothed_step * 0.995 + target_step * 0.005;
        double step = std::clamp(g_smoothed_step, 0.90, 1.10);

        int32_t produced = 0;
        double phase = g_resample_phase;
        size_t read_cursor = r;
        const size_t read_end = r + avail;

        while (produced < numFrames && (read_cursor + 1) < read_end) {
            size_t idx0 = (read_cursor & AUDIO_RING_MASK) * 2;
            size_t idx1 = ((read_cursor + 1) & AUDIO_RING_MASK) * 2;
            double frac = phase;
            double l = (double)g_audio_ring[idx0] * (1.0 - frac) + (double)g_audio_ring[idx1] * frac;
            double rr = (double)g_audio_ring[idx0 + 1] * (1.0 - frac) + (double)g_audio_ring[idx1 + 1] * frac;
            int16_t sl = (int16_t)std::clamp((int32_t)l, -32768, 32767);
            int16_t sr = (int16_t)std::clamp((int32_t)rr, -32768, 32767);

            if (did_catchup && produced < (int32_t)AUDIO_CROSSFADE_FRAMES) {
                double t = (double)(produced + 1) / (double)AUDIO_CROSSFADE_FRAMES;
                double gain_new = 0.5 * (1.0 - std::cos(AUDIO_PI * t));
                double gain_old = 1.0 - gain_new;
                sl = (int16_t)std::clamp((int32_t)((double)fade_l * gain_old + (double)sl * gain_new), -32768, 32767);
                sr = (int16_t)std::clamp((int32_t)((double)fade_r * gain_old + (double)sr * gain_new), -32768, 32767);
                g_fade_in_remaining = 0;
            } else if (g_fade_in_remaining > 0) {
                int32_t done = AUDIO_FADE_IN_FRAMES - g_fade_in_remaining + 1;
                sl = (int16_t)((sl * done) / AUDIO_FADE_IN_FRAMES);
                sr = (int16_t)((sr * done) / AUDIO_FADE_IN_FRAMES);
                g_fade_in_remaining--;
            }

            g_last_l = sl;
            g_last_r = sr;
            out[produced * 2] = sl;
            out[produced * 2 + 1] = sr;
            produced++;

            phase += step;
            size_t adv = (size_t)phase;
            if (adv > 0) {
                read_cursor += adv;
                phase -= (double)adv;
            }
        }

        // Consume one final sample if only 1 remained and buffer wasn't full
        if (produced < numFrames && read_cursor < read_end) {
            size_t idx = (read_cursor & AUDIO_RING_MASK) * 2;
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
            // Smooth exponential fade-out eliminates harsh pops/static ("gremesek") on frame drops
            for (int32_t i = produced; i < numFrames; ++i) {
                g_last_l = (int16_t)((g_last_l * 63) / 64);
                g_last_r = (int16_t)((g_last_r * 63) / 64);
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

    void close_audio() {
        g_audio_reopen_req.store(false, std::memory_order_release);
        if (g_audio_stream && p_aaudio_close) {
            p_aaudio_close(g_audio_stream);
            g_audio_stream = nullptr;
        }
        ring_reset_hard();
    }

    bool load_aaudio() {
        if (g_aaudio_lib) return p_aaudio_create != nullptr;
        g_aaudio_lib = dlopen("libaaudio.so", RTLD_LAZY);
        if (!g_aaudio_lib) return false;
        p_aaudio_create = (fn_create_builder)dlsym(g_aaudio_lib, "AAudio_createStreamBuilder");
        p_aaudio_set_rate = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setSampleRate");
        p_aaudio_set_channels = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setChannelCount");
        p_aaudio_set_format = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setFormat");
        p_aaudio_set_sharing = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setSharingMode");
        p_aaudio_set_perf = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setPerformanceMode");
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

    bool open_aaudio_stream(int32_t targetRate, int32_t perfMode) {
        AAudioStreamBuilder *builder = nullptr;
        if (p_aaudio_create(&builder) != AAUDIO_OK_VAL || !builder) return false;
        p_aaudio_set_rate(builder, targetRate);
        p_aaudio_set_channels(builder, 2);
        p_aaudio_set_format(builder, AAUDIO_FORMAT_PCM_I16_VAL);
        if (p_aaudio_set_sharing) p_aaudio_set_sharing(builder, AAUDIO_SHARING_MODE_SHARED_VAL);
        if (p_aaudio_set_perf) p_aaudio_set_perf(builder, perfMode);
        if (p_aaudio_set_capacity) p_aaudio_set_capacity(builder, 12288);
        p_aaudio_set_data_cb(builder, aaudio_data_callback, nullptr);
        if (p_aaudio_set_error_cb) p_aaudio_set_error_cb(builder, aaudio_error_callback, nullptr);

        int32_t res = p_aaudio_open(builder, &g_audio_stream);
        p_aaudio_delete_builder(builder);
        return res == AAUDIO_OK_VAL && g_audio_stream != nullptr;
    }

    void init_audio(double sampleRate) {
        g_audio_sample_rate.store(sampleRate, std::memory_order_relaxed);
        close_audio();
        ring_reset_hard();
        if (!load_aaudio()) {
            LOGI("AAudio unavailable on this API level; continuing muted");
            return;
        }
        int32_t targetRate = (sampleRate >= 16000.0 && sampleRate <= 96000.0) ? (int32_t)sampleRate : 48000;

        // Try LOW_LATENCY first for responsive audio, fall back to NONE for crackle-free stability
        bool opened = open_aaudio_stream(targetRate, AAUDIO_PERF_LOW_LATENCY_VAL);
        if (!opened) {
            opened = open_aaudio_stream(targetRate, AAUDIO_PERF_NONE_VAL);
        }

        if (opened && g_audio_stream) {
            int32_t burst = p_aaudio_get_burst ? p_aaudio_get_burst(g_audio_stream) : 256;
            if (p_aaudio_set_buf_size && burst > 0) {
                int32_t desired = std::clamp(burst * 4, 1536, 3072);
                p_aaudio_set_buf_size(g_audio_stream, desired);
            }
            int32_t actualRate = p_aaudio_get_rate ? p_aaudio_get_rate(g_audio_stream) : targetRate;
            double ratio = (actualRate > 0) ? (sampleRate / (double)actualRate) : 1.0;
            g_ratio_base.store(ratio, std::memory_order_relaxed);
            g_smoothed_step = ratio;
            LOGI("AAudio PS2 stream opened: req=%dHz actual=%dHz burst=%d ratio=%.4f",
                 targetRate, actualRate, burst, ratio);
            p_aaudio_start(g_audio_stream);
        } else {
            LOGE("AAudio openStream failed");
            g_audio_stream = nullptr;
        }
    }

    // -------------------------------------------------------------------------
    // Core function pointers & state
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
    std::unordered_map<std::string, std::string> g_vars;
    std::unordered_map<std::string, std::vector<std::string>> g_allowed_values;
    std::mutex g_mutex;

    retro_hw_render_callback g_hw_render = {};
    enum retro_pixel_format g_pixel_format = RETRO_PIXEL_FORMAT_XRGB8888;

    std::atomic<uint32_t> g_buttons{0};
    std::atomic<int16_t> g_analog_lx{0};
    std::atomic<int16_t> g_analog_ly{0};
    std::atomic<int16_t> g_analog_rx{0};
    std::atomic<int16_t> g_analog_ry{0};
    std::atomic<bool> g_game_loaded{false};
    std::atomic<bool> g_vars_updated{false};
    std::atomic<int> g_aspect_mode{0};
    std::atomic<bool> g_linear_filter{true};
    std::atomic<int> g_fbo_max_w{640};
    std::atomic<int> g_fbo_max_h{448};

    std::atomic<int> g_screen_w{1280};
    std::atomic<int> g_screen_h{720};
    int g_active_fbo_w = 640, g_active_fbo_h = 448;
    bool g_is_gles3 = true;

    GLuint g_fbo = 0, g_fbo_tex = 0, g_fbo_rbo = 0;
    GLuint g_sw_tex = 0;
    int g_sw_tex_w = 0, g_sw_tex_h = 0, g_sw_tex_fmt = -1;
    std::vector<uint16_t> g_sw_conv_buf;
    std::vector<uint8_t> g_sw_row_buf;
    GLuint g_program = 0, g_vbo = 0;
    GLint g_attr_pos = 0, g_attr_uv = 1, g_uni_tex = -1, g_uni_swap_rb = -1;

    float g_cached_u = -1.f, g_cached_v = -1.f;
    int g_cached_w = -1, g_cached_h = -1, g_cached_aspect = -1;
    bool g_cached_flip = false;
    GLuint g_cached_tex = 0;
    bool g_cached_filter = true;
    float g_last_u_max = 1.0f, g_last_v_max = 1.0f;
    bool g_last_flip = true;
    bool g_last_swap_rb = false;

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
        std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return (char)std::tolower(c); });
        return s;
    }

    std::string trim(const std::string &s) {
        size_t a = s.find_first_not_of(" \t\r\n");
        if (a == std::string::npos) return {};
        size_t b = s.find_last_not_of(" \t\r\n");
        return s.substr(a, b - a + 1);
    }

    void resolve_variable_against_allowed(const std::string &key, const std::vector<std::string> &allowed) {
        if (allowed.empty()) return;
        auto it = g_vars.find(key);
        if (it == g_vars.end()) {
            g_vars[key] = allowed[0];
            return;
        }
        std::string reqLow = to_lower(trim(it->second));
        for (const auto &opt : allowed) {
            if (to_lower(opt) == reqLow) {
                it->second = opt;
                return;
            }
        }
        for (const auto &opt : allowed) {
            std::string ol = to_lower(opt);
            if (!reqLow.empty() && ol.rfind(reqLow, 0) == 0) {
                LOGI("CoreVar prefix match %s: '%s' -> '%s'", key.c_str(), it->second.c_str(), opt.c_str());
                it->second = opt;
                return;
            }
        }
        for (const auto &opt : allowed) {
            std::string ol = to_lower(opt);
            if (!reqLow.empty() && ol.find(reqLow) != std::string::npos) {
                LOGI("CoreVar contains match %s: '%s' -> '%s'", key.c_str(), it->second.c_str(), opt.c_str());
                it->second = opt;
                return;
            }
        }
        LOGI("CoreVar unmatched %s='%s', keeping core default '%s'", key.c_str(), it->second.c_str(), allowed[0].c_str());
        it->second = allowed[0];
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
                resolve_variable_against_allowed(key, allowed);
                auto chosen = g_vars.find(key);
                LOGI("CoreOpt %s = '%s'", key.c_str(), chosen != g_vars.end() ? chosen->second.c_str() : "");
            }
        }
        g_vars_updated = true;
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

    uintptr_t get_current_fb() { return (uintptr_t)g_fbo; }
    retro_proc_address_t get_proc_addr(const char *sym) {
        return (retro_proc_address_t)eglGetProcAddress(sym);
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

    bool build_fbo(int w, int h, bool tryDepth24Stencil8, bool useRgba8) {
        if (g_fbo) { glDeleteFramebuffers(1, &g_fbo); g_fbo = 0; }
        if (g_fbo_rbo) { glDeleteRenderbuffers(1, &g_fbo_rbo); g_fbo_rbo = 0; }
        if (g_fbo_tex) { glDeleteTextures(1, &g_fbo_tex); g_fbo_tex = 0; }

        GLint filter = g_linear_filter.load() ? GL_LINEAR : GL_NEAREST;
        GLint colorInternalFmt = useRgba8 ? GL_RGBA8 : GL_RGBA;

        glGenTextures(1, &g_fbo_tex);
        glBindTexture(GL_TEXTURE_2D, g_fbo_tex);
        glTexImage2D(GL_TEXTURE_2D, 0, colorInternalFmt, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

        glGenRenderbuffers(1, &g_fbo_rbo);
        glBindRenderbuffer(GL_RENDERBUFFER, g_fbo_rbo);
        GLenum rboFmt = tryDepth24Stencil8 ? GL_DEPTH24_STENCIL8 : GL_DEPTH_COMPONENT16;
        glRenderbufferStorage(GL_RENDERBUFFER, rboFmt, w, h);

        glGenFramebuffers(1, &g_fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, g_fbo_tex, 0);
        if (tryDepth24Stencil8) {
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, g_fbo_rbo);
        } else {
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, g_fbo_rbo);
        }

        GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        if (status == GL_FRAMEBUFFER_COMPLETE) {
            // Clear uninitialized VRAM so the first frame has zero rainbow/color artifacts
            glDisable(GL_SCISSOR_TEST);
            glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
            glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
            glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT | (tryDepth24Stencil8 ? GL_STENCIL_BUFFER_BIT : 0));
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glBindRenderbuffer(GL_RENDERBUFFER, 0);
            glBindTexture(GL_TEXTURE_2D, 0);
            g_active_fbo_w = w;
            g_active_fbo_h = h;
            g_cached_filter = g_linear_filter.load();
            LOGI("PS2 FBO ready: %dx%d (rgba8=%d depth24s8=%d)", w, h, useRgba8 ? 1 : 0, tryDepth24Stencil8 ? 1 : 0);
            return true;
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glBindRenderbuffer(GL_RENDERBUFFER, 0);
        glBindTexture(GL_TEXTURE_2D, 0);
        return false;
    }

    bool setup_gl_resources() {
        destroy_gl_resources();

        const char *verStr = reinterpret_cast<const char*>(glGetString(GL_VERSION));
        g_is_gles3 = (verStr && std::string(verStr).find("ES 3") != std::string::npos);
        LOGI("GL version: %s (GLES3=%d)", verStr ? verStr : "unknown", g_is_gles3 ? 1 : 0);

        const char *vsSrc =
            "attribute vec2 aPos;\n"
            "attribute vec2 aUv;\n"
            "varying vec2 vUv;\n"
            "void main() { gl_Position = vec4(aPos, 0.0, 1.0); vUv = aUv; }\n";
        const char *fsSrc =
            "precision mediump float;\n"
            "varying vec2 vUv;\n"
            "uniform sampler2D uTex;\n"
            "uniform float uSwapRB;\n"
            "void main() {\n"
            "  vec4 c = texture2D(uTex, vUv);\n"
            "  vec3 col = (uSwapRB > 0.5) ? c.bgr : c.rgb;\n"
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
        glGenBuffers(1, &g_vbo);

        int reqW = g_fbo_max_w.load();
        int reqH = g_fbo_max_h.load();
        bool fboOk = (g_is_gles3 && build_fbo(reqW, reqH, true, true))
                  || build_fbo(reqW, reqH, g_is_gles3, false)
                  || build_fbo(reqW, reqH, false, false)
                  || (g_is_gles3 && build_fbo(1280, 896, true, true))
                  || build_fbo(1280, 896, false, false)
                  || build_fbo(640, 448, false, false);
        if (!fboOk) {
            g_last_error = "GPU tidak mendukung framebuffer yang dibutuhkan untuk PS2.";
            destroy_gl_resources();
            return false;
        }

        GLint filter = g_linear_filter.load() ? GL_LINEAR : GL_NEAREST;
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
                if (data) *(bool*)data = true;
                return true;
            case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
            case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY:
                if (data) *(const char**)data = g_system_dir.c_str();
                return true;
            case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
                if (data) *(const char**)data = g_save_dir.c_str();
                return true;
            case RETRO_ENVIRONMENT_GET_LIBRETRO_PATH:
                if (data) *(const char**)data = g_core_path.c_str();
                return true;
            case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
                if (data) g_pixel_format = *(enum retro_pixel_format*)data;
                return true;
            case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
                if (data) ((struct retro_log_callback*)data)->log = core_log;
                return true;
            case RETRO_ENVIRONMENT_GET_LANGUAGE:
                if (data) *(unsigned*)data = RETRO_LANGUAGE_ENGLISH;
                return true;
            case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
                if (data) *(unsigned*)data = 0; // Uses legacy retro_variable for clean smart matching
                return true;
            case RETRO_ENVIRONMENT_SET_VARIABLES:
                parse_set_variables(static_cast<const struct retro_variable*>(data));
                return true;
            case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
                if (data) *(bool*)data = g_vars_updated.exchange(false);
                return true;
            case RETRO_ENVIRONMENT_GET_VARIABLE: {
                auto *var = (struct retro_variable*)data;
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
                    *(unsigned*)data = g_is_gles3 ? RETRO_HW_CONTEXT_OPENGLES3 : RETRO_HW_CONTEXT_OPENGLES2;
                    return true;
                }
                return false;
            case RETRO_ENVIRONMENT_SET_HW_RENDER: {
                auto *cb = (struct retro_hw_render_callback*)data;
                if (!cb) return false;
                if (cb->context_type == RETRO_HW_CONTEXT_VULKAN) return false;
                if (!g_is_gles3 && cb->context_type == RETRO_HW_CONTEXT_OPENGLES3) return false;
                cb->get_current_framebuffer = get_current_fb;
                cb->get_proc_address = get_proc_addr;
                g_hw_render = *cb;
                return true;
            }
            case RETRO_ENVIRONMENT_SET_MESSAGE: {
                auto *msg = (const struct retro_message*)data;
                if (msg && msg->msg) LOGI("Core: %s", msg->msg);
                return true;
            }
            case RETRO_ENVIRONMENT_SHUTDOWN:
                g_game_loaded = false;
                return true;
            case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
            case RETRO_ENVIRONMENT_SET_GEOMETRY:
            case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO:
            case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
            case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
            case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL:
                return true;
            default:
                return false;
        }
    }

    void draw_textured_quad(GLuint tex, float uMax, float vMax, bool flipY, bool swapRB) {
        int sw = g_screen_w.load(std::memory_order_relaxed);
        int sh = g_screen_h.load(std::memory_order_relaxed);
        if (sw <= 0 || sh <= 0 || !g_program || !g_vbo) return;

        // Snapshot HW-core GL state so our presentation pass never corrupts colors, blending, or meshes
        GLint prevFbo = 0;
        GLint prevProgram = 0;
        GLint prevActiveTex = GL_TEXTURE0;
        GLint prevTex = 0;
        GLint prevArrayBuf = 0;
        GLint prevVao = 0;
        GLint prevViewport[4] = {0, 0, sw, sh};
        GLboolean prevColorMask[4] = {GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE};

        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &prevFbo);
        glGetIntegerv(GL_CURRENT_PROGRAM, &prevProgram);
        glGetIntegerv(GL_ACTIVE_TEXTURE, &prevActiveTex);
        glActiveTexture(GL_TEXTURE0);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &prevTex);
        glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &prevArrayBuf);
        if (g_is_gles3) glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &prevVao);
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

        if (g_is_gles3) glBindVertexArray(0);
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

        int mode = g_aspect_mode.load(std::memory_order_relaxed);
        bool lin = g_linear_filter.load(std::memory_order_relaxed);

        float targetAspect = (mode == 1) ? (4.0f / 3.0f)
                           : (mode == 2) ? ((float)sw / (float)sh)
                           : (16.0f / 9.0f);
        float screenAspect = (float)sw / (float)sh;
        float sx = 1.0f, sy = 1.0f;
        if (screenAspect > targetAspect) sx = targetAspect / screenAspect;
        else sy = screenAspect / targetAspect;

        // Skip full-screen TBDR clear when the presented quad fills the entire viewport
        if (sx < 0.999f || sy < 0.999f) {
            glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
            glClear(GL_COLOR_BUFFER_BIT);
        }

        glUseProgram(g_program);
        glBindTexture(GL_TEXTURE_2D, tex);
        if (tex != g_cached_tex || lin != g_cached_filter) {
            GLint filter = lin ? GL_LINEAR : GL_NEAREST;
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
            g_cached_tex = tex;
            g_cached_filter = lin;
        }
        if (g_uni_tex >= 0) glUniform1i(g_uni_tex, 0);
        if (g_uni_swap_rb >= 0) glUniform1f(g_uni_swap_rb, swapRB ? 1.0f : 0.0f);

        glBindBuffer(GL_ARRAY_BUFFER, g_vbo);
        if (sw != g_cached_w || sh != g_cached_h ||
            mode != g_cached_aspect || flipY != g_cached_flip ||
            std::fabs(uMax - g_cached_u) > 0.0001f || std::fabs(vMax - g_cached_v) > 0.0001f) {
            float v0 = flipY ? vMax : 0.0f;
            float v1 = flipY ? 0.0f : vMax;
            float verts[] = {
                -sx, -sy, 0.0f, v0,
                 sx, -sy, uMax, v0,
                -sx,  sy, 0.0f, v1,
                 sx,  sy, uMax, v1
            };
            glBufferData(GL_ARRAY_BUFFER, sizeof(verts), verts, GL_STATIC_DRAW);
            g_cached_w = sw;
            g_cached_h = sh;
            g_cached_aspect = mode;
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

        // Restore HW-core GL state cleanly
        glBindBuffer(GL_ARRAY_BUFFER, (GLuint)prevArrayBuf);
        if (g_is_gles3) glBindVertexArray((GLuint)prevVao);
        glBindTexture(GL_TEXTURE_2D, (GLuint)prevTex);
        glActiveTexture((GLenum)prevActiveTex);
        glUseProgram((GLuint)prevProgram);
        glBindFramebuffer(GL_FRAMEBUFFER, (GLuint)prevFbo);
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
    }

    void video_cb(const void *data, unsigned width, unsigned height, size_t pitch) {
        if (!data) {
            // Libretro frame duplication: redraw last valid frame to prevent black flicker on GLSurfaceView
            if (g_cached_tex != 0) {
                draw_textured_quad(g_cached_tex, g_last_u_max, g_last_v_max, g_last_flip, g_last_swap_rb);
            }
            return;
        }
        if (width == 0 || height == 0) return;
        if (data == RETRO_HW_FRAME_BUFFER_VALID) {
            float uMax = (float)width / (float)g_active_fbo_w;
            float vMax = (float)height / (float)g_active_fbo_h;
            if (uMax > 1.0f) uMax = 1.0f;
            if (vMax > 1.0f) vMax = 1.0f;
            draw_textured_quad(g_fbo_tex, uMax, vMax, !g_hw_render.bottom_left_origin, false);
        } else {
            const bool isXrgb = (g_pixel_format == RETRO_PIXEL_FORMAT_XRGB8888);
            const bool is1555 = (g_pixel_format == RETRO_PIXEL_FORMAT_0RGB1555);
            const size_t bpp = isXrgb ? 4 : 2;
            const int fmtId = isXrgb ? 1 : 0;
            const size_t rowBytes = (size_t)width * bpp;
            const size_t srcPitch = (pitch > 0) ? pitch : rowBytes;

            const void *uploadPtr = data;
            size_t uploadRowLength = 0;

            if (is1555) {
                const size_t totalPx = (size_t)width * (size_t)height;
                if (g_sw_conv_buf.size() < totalPx) g_sw_conv_buf.resize(totalPx);
                const uint8_t *srcBytes = static_cast<const uint8_t*>(data);
                for (unsigned y = 0; y < height; ++y) {
                    const uint16_t *src = reinterpret_cast<const uint16_t*>(srcBytes + (size_t)y * srcPitch);
                    uint16_t *dst = g_sw_conv_buf.data() + (size_t)y * width;
                    for (unsigned x = 0; x < width; ++x) {
                        uint16_t p = src[x];
                        uint16_t r5 = (p >> 10) & 0x1Fu;
                        uint16_t g5 = (p >> 5) & 0x1Fu;
                        uint16_t b5 = p & 0x1Fu;
                        dst[x] = (uint16_t)((r5 << 11) | (g5 << 6) | ((g5 >> 4) << 5) | b5);
                    }
                }
                uploadPtr = g_sw_conv_buf.data();
                uploadRowLength = 0;
            } else if (g_is_gles3 && srcPitch > rowBytes) {
                uploadRowLength = srcPitch / bpp;
            } else if (!g_is_gles3 && srcPitch > rowBytes) {
                const size_t totalBytes = rowBytes * (size_t)height;
                if (g_sw_row_buf.size() < totalBytes) g_sw_row_buf.resize(totalBytes);
                const uint8_t *srcBytes = static_cast<const uint8_t*>(data);
                for (unsigned y = 0; y < height; ++y) {
                    std::memcpy(g_sw_row_buf.data() + (size_t)y * rowBytes, srcBytes + (size_t)y * srcPitch, rowBytes);
                }
                uploadPtr = g_sw_row_buf.data();
                uploadRowLength = 0;
            }

            GLint prevActiveTex = GL_TEXTURE0;
            glGetIntegerv(GL_ACTIVE_TEXTURE, &prevActiveTex);
            glActiveTexture(GL_TEXTURE0);
            GLint prevTex = 0;
            glGetIntegerv(GL_TEXTURE_BINDING_2D, &prevTex);

            GLint prevPbo = 0;
            GLint prevSkipPx = 0, prevSkipRows = 0, prevRowLen = 0;
            if (g_is_gles3) {
                glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING, &prevPbo);
                if (prevPbo != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
                glGetIntegerv(GL_UNPACK_SKIP_PIXELS, &prevSkipPx);
                glGetIntegerv(GL_UNPACK_SKIP_ROWS, &prevSkipRows);
                glGetIntegerv(GL_UNPACK_ROW_LENGTH, &prevRowLen);
                if (prevSkipPx != 0) glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
                if (prevSkipRows != 0) glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
                glPixelStorei(GL_UNPACK_ROW_LENGTH, (GLint)uploadRowLength);
            }

            glBindTexture(GL_TEXTURE_2D, g_sw_tex);
            glPixelStorei(GL_UNPACK_ALIGNMENT, isXrgb ? 4 : 2);
            const bool sameAlloc = (g_sw_tex_w == (int)width && g_sw_tex_h == (int)height && g_sw_tex_fmt == fmtId);
            if (sameAlloc) {
                if (isXrgb) {
                    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, uploadPtr);
                } else {
                    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, uploadPtr);
                }
            } else {
                if (isXrgb) {
                    glTexImage2D(GL_TEXTURE_2D, 0, g_is_gles3 ? GL_RGBA8 : GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, uploadPtr);
                } else {
                    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB, width, height, 0, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, uploadPtr);
                }
                g_sw_tex_w = (int)width;
                g_sw_tex_h = (int)height;
                g_sw_tex_fmt = fmtId;
            }

            if (g_is_gles3) {
                glPixelStorei(GL_UNPACK_ROW_LENGTH, prevRowLen);
                if (prevSkipPx != 0) glPixelStorei(GL_UNPACK_SKIP_PIXELS, prevSkipPx);
                if (prevSkipRows != 0) glPixelStorei(GL_UNPACK_SKIP_ROWS, prevSkipRows);
                if (prevPbo != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, (GLuint)prevPbo);
            }
            glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
            glBindTexture(GL_TEXTURE_2D, (GLuint)prevTex);
            glActiveTexture((GLenum)prevActiveTex);

            draw_textured_quad(g_sw_tex, 1.0f, 1.0f, true, isXrgb);
        }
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

    void shutdown_locked() {
        g_game_loaded = false;
        g_paused = false;
        close_audio();
        if (g_hw_render.context_destroy && eglGetCurrentContext() != EGL_NO_CONTEXT) {
            g_hw_render.context_destroy();
        }
        if (p_retro_unload_game) p_retro_unload_game();
        if (p_retro_deinit) p_retro_deinit();
        destroy_gl_resources();
        if (g_core_handle) {
            dlclose(g_core_handle);
            g_core_handle = nullptr;
        }
        reset_core_symbols();
        g_allowed_values.clear();
        std::vector<uint16_t>().swap(g_sw_conv_buf);
        std::vector<uint8_t>().swap(g_sw_row_buf);
        g_hw_render = {};
        g_buttons = 0;
        g_analog_lx = 0;
        g_analog_ly = 0;
        g_analog_rx = 0;
        g_analog_ry = 0;
        g_last_swap_rb = false;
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
    g_last_error.clear();
    g_vars.clear();
    g_allowed_values.clear();
    g_vars_updated = false;
    g_paused = false;
    g_buttons = 0;
    g_analog_lx = 0;
    g_analog_ly = 0;
    g_analog_rx = 0;
    g_analog_ry = 0;
    g_sw_tex_w = 0;
    g_sw_tex_h = 0;
    g_sw_tex_fmt = -1;
}

RETRO_JNI(void, setMaxFboSize)(JNIEnv*, jobject, jint width, jint height) {
    int safeW = (width < 640) ? 640 : (width > 1920 ? 1920 : width);
    int safeH = (height < 448) ? 448 : (height > 1536 ? 1536 : height);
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
        g_vars[k] = v;
        auto it = g_allowed_values.find(k);
        if (it != g_allowed_values.end()) {
            resolve_variable_against_allowed(k, it->second);
        }
        g_vars_updated = true;
    }
}

RETRO_JNI(jstring, getLastError)(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return env->NewStringUTF(g_last_error.c_str());
}

RETRO_JNI(jboolean, onSurfaceCreated)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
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
        shutdown_locked();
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
        shutdown_locked();
        return JNI_FALSE;
    }

    double sampleRate = 48000.0;
    if (p_retro_get_system_av_info) {
        struct retro_system_av_info av = {};
        p_retro_get_system_av_info(&av);
        if (av.timing.sample_rate > 8000.0) sampleRate = av.timing.sample_rate;
        LOGI("PS2 AV info: %ux%u @ %.2f FPS, audio %.1f Hz",
             av.geometry.base_width, av.geometry.base_height,
             av.timing.fps, sampleRate);
    }
    init_audio(sampleRate);

    if (g_hw_render.context_reset) {
        g_hw_render.context_reset();
    }
    g_game_loaded = true;
    return JNI_TRUE;
}

RETRO_JNI(void, onSurfaceChanged)(JNIEnv*, jobject, jint w, jint h) {
    g_screen_w.store(w, std::memory_order_relaxed);
    g_screen_h.store(h, std::memory_order_relaxed);
}

RETRO_JNI(void, onDrawFrame)(JNIEnv*, jobject) {
    if (!g_game_loaded.load(std::memory_order_relaxed) || !p_retro_run || g_paused.load(std::memory_order_relaxed)) {
        return;
    }
    std::unique_lock<std::mutex> lock(g_mutex, std::try_to_lock);
    if (!lock.owns_lock()) return;
    if (!g_game_loaded.load(std::memory_order_relaxed) || !p_retro_run || g_paused.load(std::memory_order_relaxed)) {
        return;
    }
    if (g_audio_reopen_req.exchange(false, std::memory_order_acq_rel)) {
        init_audio(g_audio_sample_rate.load(std::memory_order_relaxed));
    }
    glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
    p_retro_run();
}

RETRO_JNI(void, setPaused)(JNIEnv*, jobject, jboolean paused) {
    g_paused.store(paused, std::memory_order_relaxed);
    if (!paused) {
        g_audio_primed.store(false, std::memory_order_release);
    }
}

RETRO_JNI(void, resetGame)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_game_loaded.load() && p_retro_reset) {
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
    out.write(reinterpret_cast<const char*>(buf.data()), (std::streamsize)sz);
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
    std::vector<uint8_t> buf((size_t)sz);
    if (!in.read(reinterpret_cast<char*>(buf.data()), sz)) return JNI_FALSE;
    ring_reset();
    return p_retro_unserialize(buf.data(), (size_t)sz) ? JNI_TRUE : JNI_FALSE;
}

RETRO_JNI(void, setButton)(JNIEnv*, jobject, jint id, jboolean pressed) {
    if (id < 0 || id >= 32) return;
    uint32_t cur = g_buttons.load(std::memory_order_relaxed);
    while (!g_buttons.compare_exchange_weak(
        cur, pressed ? (cur | (1u << id)) : (cur & ~(1u << id)),
        std::memory_order_relaxed, std::memory_order_relaxed)) {}
}

RETRO_JNI(void, setAnalog)(JNIEnv*, jobject, jint x, jint y) {
    g_analog_lx.store((int16_t)x, std::memory_order_relaxed);
    g_analog_ly.store((int16_t)y, std::memory_order_relaxed);
}

RETRO_JNI(void, setRightAnalog)(JNIEnv*, jobject, jint x, jint y) {
    g_analog_rx.store((int16_t)x, std::memory_order_relaxed);
    g_analog_ry.store((int16_t)y, std::memory_order_relaxed);
}

RETRO_JNI(void, shutdown)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    shutdown_locked();
}

}
