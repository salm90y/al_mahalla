#include "almahala_retro_bridge.h"
#include <dlfcn.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <cstring>
#include <cstdarg>
#include <fstream>
#include <string>
#include <vector>
#include <mutex>
#include <atomic>
#include <chrono>
#include <cmath>
#include <sys/stat.h>

#define LOG_TAG "PS1NativeBridge"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static constexpr unsigned RETRO_ENVIRONMENT_SET_ROTATION = 1;
static constexpr unsigned RETRO_ENVIRONMENT_GET_OVERSCAN = 2;
static constexpr unsigned RETRO_ENVIRONMENT_GET_CAN_DUPE = 3;
static constexpr unsigned RETRO_ENVIRONMENT_SET_MESSAGE = 6;
static constexpr unsigned RETRO_ENVIRONMENT_SHUTDOWN = 7;
static constexpr unsigned RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL = 8;
static constexpr unsigned RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY = 9;
static constexpr unsigned RETRO_ENVIRONMENT_SET_PIXEL_FORMAT = 10;
static constexpr unsigned RETRO_ENVIRONMENT_SET_HW_RENDER = 14;
static constexpr unsigned RETRO_ENVIRONMENT_GET_VARIABLE = 15;
static constexpr unsigned RETRO_ENVIRONMENT_SET_VARIABLES = 16;
static constexpr unsigned RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE = 17;
static constexpr unsigned RETRO_ENVIRONMENT_GET_LOG_INTERFACE = 27;
static constexpr unsigned RETRO_ENVIRONMENT_GET_PERF_INTERFACE = 28;
static constexpr unsigned RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY = 31;
static constexpr unsigned RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO = 32;
static constexpr unsigned RETRO_ENVIRONMENT_SET_GEOMETRY = 37;
static constexpr unsigned RETRO_ENVIRONMENT_SET_HW_SHARED_CONTEXT = 44;
static constexpr unsigned RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE = 47;
static constexpr unsigned RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION = 52;
static constexpr unsigned RETRO_ENVIRONMENT_SET_CORE_OPTIONS = 53;
static constexpr unsigned RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL = 54;
static constexpr unsigned RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2 = 67;
static constexpr unsigned RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL = 68;
static constexpr unsigned RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER = 56;
static constexpr unsigned RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE_EXT = 60;

struct retro_variable {
    const char *key;
    const char *value;
};

enum retro_log_level {
    RETRO_LOG_DEBUG = 0,
    RETRO_LOG_INFO,
    RETRO_LOG_WARN,
    RETRO_LOG_ERROR,
    RETRO_LOG_DUMMY = 0x7fffffff
};

typedef void (*retro_log_printf_t)(enum retro_log_level level, const char *fmt, ...);

struct retro_log_callback {
    retro_log_printf_t log;
};

static void *g_core_dl_handle = nullptr;
static ANativeWindow *g_native_window = nullptr;
static std::mutex g_window_mutex;
static std::mutex g_core_mutex;
static unsigned g_last_window_w = 0;
static unsigned g_last_window_h = 0;
static int32_t g_last_window_format = -1;
static std::mutex g_mirror_mutex;
static std::vector<uint16_t> g_mirror_rgb565;
static uint32_t g_mirror_w = 0;
static uint32_t g_mirror_h = 0;
static std::atomic<bool> g_mirror_capture_enabled{false};
static std::atomic<uint64_t> g_mirror_last_capture_ms{0};
static bool g_core_initialized = false;
static bool g_game_loaded = false;
static std::string g_system_directory;
static std::string g_save_directory;
static std::string g_last_error;

static retro_init_t g_retro_init = nullptr;
static retro_deinit_t g_retro_deinit = nullptr;
static retro_get_system_info_t g_retro_get_system_info = nullptr;
static retro_set_controller_port_device_t g_retro_set_controller_port_device = nullptr;
static retro_load_game_t g_retro_load_game = nullptr;
static retro_unload_game_t g_retro_unload_game = nullptr;
static retro_run_t g_retro_run = nullptr;
static retro_serialize_size_t g_retro_serialize_size = nullptr;
static retro_serialize_t g_retro_serialize = nullptr;
static retro_unserialize_t g_retro_unserialize = nullptr;
static enum retro_pixel_format g_pixel_format = RETRO_PIXEL_FORMAT_0RGB1555;
static bool g_is_genesis_core = false;
static std::atomic<int> g_video_quality_mode{0}; // 0=Standard, 1=HD Sharp 2x, 2=Ultra Scale2x / High-Res
static std::atomic<bool> g_core_vars_updated{false};
static std::vector<uint32_t> g_src_rgba_scratch;
static std::atomic<uint16_t> g_p1_input_mask{0};
static std::atomic<uint16_t> g_p2_input_mask{0};
static double g_core_sample_rate = 44100.0;
static double g_resample_phase = 0.0;
static int16_t g_last_l = 0;
static int16_t g_last_r = 0;

// Hardware rendering (OpenGL ES 3.0 / 2.0 via EGL) state for PS2 (Play!), Dreamcast (Flycast), PSP (PPSSPP), N64
static bool g_hw_render_requested = false;
static bool g_hw_context_needs_reset = false;
static retro_hw_render_callback g_hw_render_cb{};
static EGLDisplay g_egl_display = EGL_NO_DISPLAY;
static EGLConfig g_egl_config = nullptr;
static EGLContext g_egl_context = EGL_NO_CONTEXT;
static EGLSurface g_egl_surface = EGL_NO_SURFACE;
static EGLSurface g_egl_pbuffer = EGL_NO_SURFACE;
static ANativeWindow *g_egl_bound_window = nullptr;
static int g_egl_surface_w = 0;
static int g_egl_surface_h = 0;
static std::vector<uint8_t> g_hw_readback_rgba;

static uintptr_t hw_get_current_framebuffer_cb(void) {
    return 0;
}

static retro_proc_address_t hw_get_proc_address_cb(const char *sym) {
    if (!sym) return nullptr;
    return reinterpret_cast<retro_proc_address_t>(eglGetProcAddress(sym));
}

static void hw_destroy_window_surface() {
    if (g_egl_display != EGL_NO_DISPLAY && g_egl_surface != EGL_NO_SURFACE && g_egl_surface != g_egl_pbuffer) {
        if (eglGetCurrentSurface(EGL_DRAW) == g_egl_surface) {
            EGLSurface fallback = (g_egl_pbuffer != EGL_NO_SURFACE) ? g_egl_pbuffer : EGL_NO_SURFACE;
            EGLContext ctx = (fallback != EGL_NO_SURFACE) ? g_egl_context : EGL_NO_CONTEXT;
            eglMakeCurrent(g_egl_display, fallback, fallback, ctx);
        }
        eglDestroySurface(g_egl_display, g_egl_surface);
        g_egl_surface = EGL_NO_SURFACE;
    }
    if (g_egl_bound_window) {
        ANativeWindow_release(g_egl_bound_window);
        g_egl_bound_window = nullptr;
    }
    g_egl_surface_w = 0;
    g_egl_surface_h = 0;
}

static void hw_destroy_egl() {
    if (g_hw_render_requested && g_hw_render_cb.context_destroy && g_egl_display != EGL_NO_DISPLAY && g_egl_context != EGL_NO_CONTEXT) {
        EGLSurface tmp = (g_egl_surface != EGL_NO_SURFACE) ? g_egl_surface : g_egl_pbuffer;
        if (tmp != EGL_NO_SURFACE) {
            eglMakeCurrent(g_egl_display, tmp, tmp, g_egl_context);
        }
        g_hw_render_cb.context_destroy();
    }
    if (g_egl_display != EGL_NO_DISPLAY) {
        eglMakeCurrent(g_egl_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (g_egl_surface != EGL_NO_SURFACE && g_egl_surface != g_egl_pbuffer) {
            eglDestroySurface(g_egl_display, g_egl_surface);
        }
        if (g_egl_pbuffer != EGL_NO_SURFACE) {
            eglDestroySurface(g_egl_display, g_egl_pbuffer);
        }
        if (g_egl_context != EGL_NO_CONTEXT) {
            eglDestroyContext(g_egl_display, g_egl_context);
        }
        eglTerminate(g_egl_display);
    }
    if (g_egl_bound_window) {
        ANativeWindow_release(g_egl_bound_window);
        g_egl_bound_window = nullptr;
    }
    g_egl_display = EGL_NO_DISPLAY;
    g_egl_config = nullptr;
    g_egl_context = EGL_NO_CONTEXT;
    g_egl_surface = EGL_NO_SURFACE;
    g_egl_pbuffer = EGL_NO_SURFACE;
    g_egl_surface_w = 0;
    g_egl_surface_h = 0;
    g_hw_context_needs_reset = false;
    g_hw_readback_rgba.clear();
}

static bool hw_ensure_egl_context() {
    if (!g_hw_render_requested) return false;
    if (g_egl_display == EGL_NO_DISPLAY) {
        g_egl_display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if (g_egl_display == EGL_NO_DISPLAY) return false;
        EGLint maj = 0, min = 0;
        if (!eglInitialize(g_egl_display, &maj, &min)) {
            g_egl_display = EGL_NO_DISPLAY;
            return false;
        }
        LOGI("EGL initialized %d.%d for HW core", maj, min);
    }

    if (g_egl_context == EGL_NO_CONTEXT) {
        const bool wantGles3 = (g_hw_render_cb.context_type == RETRO_HW_CONTEXT_OPENGLES3) ||
            (g_hw_render_cb.context_type == RETRO_HW_CONTEXT_OPENGLES_VERSION && g_hw_render_cb.version_major >= 3);
        const EGLint depthBits = g_hw_render_cb.depth ? 24 : 0;
        const EGLint stencilBits = g_hw_render_cb.stencil ? 8 : 0;

        const EGLint attribs3[] = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
            EGL_DEPTH_SIZE, depthBits, EGL_STENCIL_SIZE, stencilBits,
            EGL_NONE
        };
        const EGLint attribs2[] = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
            EGL_DEPTH_SIZE, depthBits > 0 ? 16 : 0, EGL_STENCIL_SIZE, stencilBits,
            EGL_NONE
        };
        const EGLint attribsMin[] = {
            EGL_RENDERABLE_TYPE, wantGles3 ? EGL_OPENGL_ES3_BIT : EGL_OPENGL_ES2_BIT,
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8,
            EGL_DEPTH_SIZE, g_hw_render_cb.depth ? 16 : 0,
            EGL_NONE
        };
        EGLint numConfigs = 0;
        if (wantGles3) eglChooseConfig(g_egl_display, attribs3, &g_egl_config, 1, &numConfigs);
        if (numConfigs < 1) eglChooseConfig(g_egl_display, attribsMin, &g_egl_config, 1, &numConfigs);
        if (numConfigs < 1) eglChooseConfig(g_egl_display, attribs2, &g_egl_config, 1, &numConfigs);
        if (numConfigs < 1) {
            LOGE("No compatible EGLConfig found for HW core");
            return false;
        }

        EGLint ctxClientVer = wantGles3 ? 3 : 2;
        EGLint ctxAttribs[] = { EGL_CONTEXT_CLIENT_VERSION, ctxClientVer, EGL_NONE };
        g_egl_context = eglCreateContext(g_egl_display, g_egl_config, EGL_NO_CONTEXT, ctxAttribs);
        if (g_egl_context == EGL_NO_CONTEXT && ctxClientVer == 3) {
            ctxAttribs[1] = 2;
            g_egl_context = eglCreateContext(g_egl_display, g_egl_config, EGL_NO_CONTEXT, ctxAttribs);
        }
        if (g_egl_context == EGL_NO_CONTEXT) {
            LOGE("eglCreateContext failed: 0x%x", eglGetError());
            return false;
        }

        const EGLint pbAttribs[] = { EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE };
        g_egl_pbuffer = eglCreatePbufferSurface(g_egl_display, g_egl_config, pbAttribs);
    }

    // Bind window surface if g_native_window is attached; recreate only when window pointer changes
    ANativeWindow *targetWin = nullptr;
    {
        std::lock_guard<std::mutex> wLock(g_window_mutex);
        targetWin = g_native_window;
        if (targetWin) ANativeWindow_acquire(targetWin);
    }

    if (targetWin != g_egl_bound_window) {
        hw_destroy_window_surface();
        if (targetWin) {
            EGLint fmt = 0;
            eglGetConfigAttrib(g_egl_display, g_egl_config, EGL_NATIVE_VISUAL_ID, &fmt);
            if (fmt != 0) ANativeWindow_setBuffersGeometry(targetWin, 0, 0, fmt);
            EGLSurface winSurf = eglCreateWindowSurface(g_egl_display, g_egl_config, targetWin, nullptr);
            if (winSurf != EGL_NO_SURFACE) {
                g_egl_surface = winSurf;
                g_egl_bound_window = targetWin; // takes ownership of acquired ref
                eglQuerySurface(g_egl_display, g_egl_surface, EGL_WIDTH, &g_egl_surface_w);
                eglQuerySurface(g_egl_display, g_egl_surface, EGL_HEIGHT, &g_egl_surface_h);
                LOGI("EGL window surface ready (%dx%d)", g_egl_surface_w, g_egl_surface_h);
            } else {
                ANativeWindow_release(targetWin);
                LOGW("eglCreateWindowSurface failed: 0x%x", eglGetError());
            }
        }
    } else if (targetWin) {
        ANativeWindow_release(targetWin);
    }

    EGLSurface activeSurf = (g_egl_surface != EGL_NO_SURFACE) ? g_egl_surface : g_egl_pbuffer;
    if (activeSurf == EGL_NO_SURFACE) return false;

    if (eglGetCurrentContext() != g_egl_context || eglGetCurrentSurface(EGL_DRAW) != activeSurf) {
        if (!eglMakeCurrent(g_egl_display, activeSurf, activeSurf, g_egl_context)) {
            LOGE("eglMakeCurrent failed: 0x%x", eglGetError());
            return false;
        }
    }

    if (g_hw_context_needs_reset) {
        g_hw_context_needs_reset = false;
        if (g_hw_render_cb.context_reset) {
            LOGI("Invoking HW core context_reset()");
            g_hw_render_cb.context_reset();
        }
    }
    return true;
}

static void capture_hw_mirror_frame_if_needed() {
    if (!g_mirror_capture_enabled.load(std::memory_order_relaxed)) return;
    if (g_egl_surface == EGL_NO_SURFACE || g_egl_surface_w <= 0 || g_egl_surface_h <= 0) return;
    const uint64_t nowMs = static_cast<uint64_t>(
        std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now().time_since_epoch()).count());
    uint64_t prevMs = g_mirror_last_capture_ms.load(std::memory_order_relaxed);
    if (nowMs - prevMs < 220) return;
    if (!g_mirror_last_capture_ms.compare_exchange_weak(prevMs, nowMs)) return;

    const int srcW = g_egl_surface_w;
    const int srcH = g_egl_surface_h;
    const size_t needed = static_cast<size_t>(srcW) * static_cast<size_t>(srcH) * 4;
    if (needed > 16 * 1024 * 1024) return;
    g_hw_readback_rgba.resize(needed);
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glReadPixels(0, 0, srcW, srcH, GL_RGBA, GL_UNSIGNED_BYTE, g_hw_readback_rgba.data());

    const unsigned dstW = std::min(static_cast<unsigned>(srcW), 320u);
    const unsigned dstH = std::max(1u, std::min(240u, static_cast<unsigned>((static_cast<uint64_t>(srcH) * dstW) / std::max(1, srcW))));
    std::lock_guard<std::mutex> mLock(g_mirror_mutex);
    g_mirror_rgb565.resize(static_cast<size_t>(dstW) * dstH);
    g_mirror_w = dstW;
    g_mirror_h = dstH;
    for (unsigned y = 0; y < dstH; ++y) {
        const unsigned sy = static_cast<unsigned>(srcH - 1) - ((y * static_cast<unsigned>(srcH)) / dstH);
        const uint8_t *srcRow = g_hw_readback_rgba.data() + static_cast<size_t>(sy) * static_cast<size_t>(srcW) * 4;
        uint16_t *dstRow = g_mirror_rgb565.data() + static_cast<size_t>(y) * dstW;
        for (unsigned x = 0; x < dstW; ++x) {
            const unsigned sx = (x * static_cast<unsigned>(srcW)) / dstW;
            const uint8_t *px = srcRow + sx * 4;
            const uint16_t r = (px[0] >> 3) & 0x1F;
            const uint16_t g = (px[1] >> 2) & 0x3F;
            const uint16_t b = (px[2] >> 3) & 0x1F;
            dstRow[x] = static_cast<uint16_t>((r << 11) | (g << 5) | b);
        }
    }
}

static void set_error(const std::string &message) {
    g_last_error = message;
    LOGE("%s", g_last_error.c_str());
}

static void retro_log_cb(enum retro_log_level level, const char *fmt, ...) {
    va_list args;
    va_start(args, fmt);
    int android_level = ANDROID_LOG_INFO;
    switch (level) {
        case RETRO_LOG_DEBUG: android_level = ANDROID_LOG_DEBUG; break;
        case RETRO_LOG_INFO:  android_level = ANDROID_LOG_INFO;  break;
        case RETRO_LOG_WARN:  android_level = ANDROID_LOG_WARN;  break;
        case RETRO_LOG_ERROR: android_level = ANDROID_LOG_ERROR; break;
        default: android_level = ANDROID_LOG_INFO; break;
    }
    __android_log_vprint(android_level, LOG_TAG, fmt, args);
    va_end(args);
}

/*
 * Ultra-fast native frame renderer.
 * Sets the native window buffer geometry directly to the Libretro framebuffer dimensions,
 * allowing Android's hardware GPU (SurfaceFlinger) to handle scaling smoothly at 60 FPS
 * with near-zero CPU overhead.
 */
static void capture_mirror_frame_if_needed(const void *data, unsigned width, unsigned height, size_t pitch) {
    if (!g_mirror_capture_enabled.load(std::memory_order_relaxed)) return;
    const uint64_t nowMs = static_cast<uint64_t>(
        std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now().time_since_epoch()).count());
    uint64_t prevMs = g_mirror_last_capture_ms.load(std::memory_order_relaxed);
    if (nowMs - prevMs < 180) return;
    if (!g_mirror_last_capture_ms.compare_exchange_weak(prevMs, nowMs)) return;

    const unsigned dstW = std::min(width, 320u);
    const unsigned dstH = std::max(1u, std::min(240u, static_cast<unsigned>((static_cast<uint64_t>(height) * dstW) / std::max(1u, width))));
    const auto *src = static_cast<const uint8_t *>(data);

    std::lock_guard<std::mutex> mLock(g_mirror_mutex);
    g_mirror_rgb565.resize(static_cast<size_t>(dstW) * dstH);
    g_mirror_w = dstW;
    g_mirror_h = dstH;

    for (unsigned y = 0; y < dstH; ++y) {
        const unsigned sy = (y * height) / dstH;
        uint16_t *dstRow = g_mirror_rgb565.data() + static_cast<size_t>(y) * dstW;
        if (g_pixel_format == RETRO_PIXEL_FORMAT_RGB565) {
            const auto *srcRow = reinterpret_cast<const uint16_t *>(src + sy * pitch);
            for (unsigned x = 0; x < dstW; ++x) {
                dstRow[x] = srcRow[(x * width) / dstW];
            }
        } else if (g_pixel_format == RETRO_PIXEL_FORMAT_0RGB1555) {
            const auto *srcRow = reinterpret_cast<const uint16_t *>(src + sy * pitch);
            for (unsigned x = 0; x < dstW; ++x) {
                const uint16_t c = srcRow[(x * width) / dstW];
                const uint16_t r = (c >> 10) & 0x1F;
                const uint16_t g = (c >> 5) & 0x1F;
                const uint16_t b_val = c & 0x1F;
                dstRow[x] = static_cast<uint16_t>((r << 11) | (g << 6) | b_val);
            }
        } else {
            const auto *srcRow = reinterpret_cast<const uint32_t *>(src + sy * pitch);
            for (unsigned x = 0; x < dstW; ++x) {
                const uint32_t c = srcRow[(x * width) / dstW];
                const uint16_t r = (c >> 19) & 0x1F;
                const uint16_t g = (c >> 10) & 0x3F;
                const uint16_t b_val = (c >> 3) & 0x1F;
                dstRow[x] = static_cast<uint16_t>((r << 11) | (g << 5) | b_val);
            }
        }
    }
}

static void retro_video_refresh_cb(const void *data, unsigned width, unsigned height, size_t pitch) {
    if (!data || !width || !height) return;

    // Hardware-accelerated OpenGL ES frame presentation (Play! PS2, Flycast Dreamcast, PPSSPP PSP, Mupen64Plus)
    if (data == RETRO_HW_FRAME_BUFFER_VALID) {
        if (g_egl_display != EGL_NO_DISPLAY && g_egl_surface != EGL_NO_SURFACE) {
            capture_hw_mirror_frame_if_needed();
            eglSwapBuffers(g_egl_display, g_egl_surface);
        }
        return;
    }

    // Always update live mirror buffer when enabled (works even on FLAG_SECURE or detached surface)
    capture_mirror_frame_if_needed(data, width, height, pitch);

    std::lock_guard<std::mutex> lock(g_window_mutex);
    if (!g_native_window) return;

    const int qualityMode = g_video_quality_mode.load(std::memory_order_relaxed);
    const bool useSoftwareUpscale2x = (qualityMode >= 1) && (width <= 512 && height <= 400);
    const unsigned outW = useSoftwareUpscale2x ? (width * 2u) : width;
    const unsigned outH = useSoftwareUpscale2x ? (height * 2u) : height;

    const int32_t desiredFormat = useSoftwareUpscale2x
        ? WINDOW_FORMAT_RGBA_8888
        : ((g_pixel_format == RETRO_PIXEL_FORMAT_RGB565) ? WINDOW_FORMAT_RGB_565 : WINDOW_FORMAT_RGBA_8888);
    if (g_last_window_w != outW || g_last_window_h != outH || g_last_window_format != desiredFormat) {
        int32_t res = ANativeWindow_setBuffersGeometry(g_native_window, static_cast<int32_t>(outW), static_cast<int32_t>(outH), desiredFormat);
        int32_t appliedFormat = desiredFormat;
        if (res != 0 && desiredFormat == WINDOW_FORMAT_RGB_565) {
            res = ANativeWindow_setBuffersGeometry(g_native_window, static_cast<int32_t>(outW), static_cast<int32_t>(outH), WINDOW_FORMAT_RGBA_8888);
            appliedFormat = WINDOW_FORMAT_RGBA_8888;
        }
        if (res == 0) {
            g_last_window_w = outW;
            g_last_window_h = outH;
            g_last_window_format = appliedFormat;
        }
    }

    ANativeWindow_Buffer b;
    if (ANativeWindow_lock(g_native_window, &b, nullptr) != 0) {
        g_last_window_w = 0;
        g_last_window_h = 0;
        g_last_window_format = -1;
        return;
    }
    if (!b.bits || b.width <= 0 || b.height <= 0 || b.stride <= 0) {
        ANativeWindow_unlockAndPost(g_native_window);
        return;
    }

    // Fast software upscaler for Sega, PS1, SNES, NES, GBA, Arcade, NDS when qualityMode >= 1
    if (useSoftwareUpscale2x && b.format == WINDOW_FORMAT_RGBA_8888 &&
        static_cast<unsigned>(b.width) >= outW && static_cast<unsigned>(b.height) >= outH) {
        const size_t srcCount = static_cast<size_t>(width) * static_cast<size_t>(height);
        g_src_rgba_scratch.resize(srcCount);
        const auto *srcBytes = static_cast<const uint8_t *>(data);
        for (unsigned y = 0; y < height; ++y) {
            uint32_t *dstS = g_src_rgba_scratch.data() + static_cast<size_t>(y) * width;
            if (g_pixel_format == RETRO_PIXEL_FORMAT_RGB565) {
                const auto *srcRow = reinterpret_cast<const uint16_t *>(srcBytes + y * pitch);
                for (unsigned x = 0; x < width; ++x) {
                    const uint16_t c = srcRow[x];
                    uint32_t r = (c >> 11) & 0x1F;
                    uint32_t g = (c >> 5) & 0x3F;
                    uint32_t bv = c & 0x1F;
                    r = (r << 3) | (r >> 2);
                    g = (g << 2) | (g >> 4);
                    bv = (bv << 3) | (bv >> 2);
                    dstS[x] = 0xFF000000u | (bv << 16) | (g << 8) | r;
                }
            } else if (g_pixel_format == RETRO_PIXEL_FORMAT_0RGB1555) {
                const auto *srcRow = reinterpret_cast<const uint16_t *>(srcBytes + y * pitch);
                for (unsigned x = 0; x < width; ++x) {
                    const uint16_t c = srcRow[x];
                    uint32_t r = (c >> 10) & 0x1F;
                    uint32_t g = (c >> 5) & 0x1F;
                    uint32_t bv = c & 0x1F;
                    r = (r << 3) | (r >> 2);
                    g = (g << 3) | (g >> 2);
                    bv = (bv << 3) | (bv >> 2);
                    dstS[x] = 0xFF000000u | (bv << 16) | (g << 8) | r;
                }
            } else {
                const auto *srcRow = reinterpret_cast<const uint32_t *>(srcBytes + y * pitch);
                for (unsigned x = 0; x < width; ++x) {
                    const uint32_t c = srcRow[x];
                    const uint32_t r = (c >> 16) & 0xFF;
                    const uint32_t g = (c >> 8) & 0xFF;
                    const uint32_t bv = c & 0xFF;
                    dstS[x] = 0xFF000000u | (bv << 16) | (g << 8) | r;
                }
            }
        }

        auto *dst = static_cast<uint32_t *>(b.bits);
        const size_t dstStride = static_cast<size_t>(b.stride);
        const uint32_t *sp = g_src_rgba_scratch.data();

        auto blend50 = [](uint32_t a, uint32_t c) -> uint32_t {
            return 0xFF000000u | ((((a & 0x00FEFEFEu) + (c & 0x00FEFEFEu)) >> 1));
        };
        auto sharpenPx = [](uint32_t e, uint32_t bpx, uint32_t dpx, uint32_t fpx, uint32_t hpx) -> uint32_t {
            int er = static_cast<int>(e & 0xFF);
            int eg = static_cast<int>((e >> 8) & 0xFF);
            int eb = static_cast<int>((e >> 16) & 0xFF);
            int nr = (static_cast<int>(bpx & 0xFF) + static_cast<int>(dpx & 0xFF) + static_cast<int>(fpx & 0xFF) + static_cast<int>(hpx & 0xFF)) >> 2;
            int ng = (static_cast<int>((bpx >> 8) & 0xFF) + static_cast<int>((dpx >> 8) & 0xFF) + static_cast<int>((fpx >> 8) & 0xFF) + static_cast<int>((hpx >> 8) & 0xFF)) >> 2;
            int nb = (static_cast<int>((bpx >> 16) & 0xFF) + static_cast<int>((dpx >> 16) & 0xFF) + static_cast<int>((fpx >> 16) & 0xFF) + static_cast<int>((hpx >> 16) & 0xFF)) >> 2;
            int rr = er + ((er - nr) / 3);
            int rg = eg + ((eg - ng) / 3);
            int rb = eb + ((eb - nb) / 3);
            if (rr < 0) rr = 0; else if (rr > 255) rr = 255;
            if (rg < 0) rg = 0; else if (rg > 255) rg = 255;
            if (rb < 0) rb = 0; else if (rb > 255) rb = 255;
            return 0xFF000000u | (static_cast<uint32_t>(rb) << 16) | (static_cast<uint32_t>(rg) << 8) | static_cast<uint32_t>(rr);
        };

        for (unsigned y = 0; y < height; ++y) {
            const unsigned ym1 = (y > 0) ? (y - 1) : 0;
            const unsigned yp1 = (y + 1 < height) ? (y + 1) : (height - 1);
            const uint32_t *rowM = sp + static_cast<size_t>(y) * width;
            const uint32_t *rowU = sp + static_cast<size_t>(ym1) * width;
            const uint32_t *rowD = sp + static_cast<size_t>(yp1) * width;
            uint32_t *dst0 = dst + static_cast<size_t>(y * 2u) * dstStride;
            uint32_t *dst1 = dst0 + dstStride;

            for (unsigned x = 0; x < width; ++x) {
                const unsigned xm1 = (x > 0) ? (x - 1) : 0;
                const unsigned xp1 = (x + 1 < width) ? (x + 1) : (width - 1);
                const uint32_t E = rowM[x];
                const uint32_t B = rowU[x];
                const uint32_t D = rowM[xm1];
                const uint32_t F = rowM[xp1];
                const uint32_t H = rowD[x];
                const unsigned ox = x * 2u;

                if (qualityMode == 2) {
                    // Scale2x (AdvMAME2x) smooth edge-preserving pixel doubling
                    uint32_t e0 = E, e1 = E, e2 = E, e3 = E;
                    if (B != H && D != F) {
                        if (D == B) e0 = D;
                        if (B == F) e1 = F;
                        if (D == H) e2 = D;
                        if (H == F) e3 = F;
                    } else {
                        // Subtle anti-jag blend only when colors differ very closely
                        if (D == B && B != H) e0 = blend50(E, D);
                        if (B == F && B != H) e1 = blend50(E, F);
                    }
                    dst0[ox] = e0;
                    dst0[ox + 1] = e1;
                    dst1[ox] = e2;
                    dst1[ox + 1] = e3;
                } else {
                    // Mode 1: HD Crisp 2x with gentle edge sharpening
                    const uint32_t s = sharpenPx(E, B, D, F, H);
                    dst0[ox] = s;
                    dst0[ox + 1] = s;
                    dst1[ox] = s;
                    dst1[ox + 1] = s;
                }
            }
        }
        ANativeWindow_unlockAndPost(g_native_window);
        return;
    }

    const unsigned renderW = std::min(width, static_cast<unsigned>(b.width));
    const unsigned renderH = std::min(height, static_cast<unsigned>(b.height));
    const size_t dstStride = static_cast<size_t>(b.stride);

    if (b.format == WINDOW_FORMAT_RGB_565) {
        auto *dst = static_cast<uint16_t *>(b.bits);
        const auto *src = static_cast<const uint8_t *>(data);

        if (g_pixel_format == RETRO_PIXEL_FORMAT_RGB565) {
            for (unsigned y = 0; y < renderH; ++y) {
                const auto *srcRow = reinterpret_cast<const uint16_t *>(src + y * pitch);
                auto *dstRow = dst + y * dstStride;
                memcpy(dstRow, srcRow, renderW * sizeof(uint16_t));
            }
        } else if (g_pixel_format == RETRO_PIXEL_FORMAT_0RGB1555) {
            for (unsigned y = 0; y < renderH; ++y) {
                const auto *srcRow = reinterpret_cast<const uint16_t *>(src + y * pitch);
                auto *dstRow = dst + y * dstStride;
                for (unsigned x = 0; x < renderW; ++x) {
                    const uint16_t c = srcRow[x];
                    const uint16_t r = (c >> 10) & 0x1F;
                    const uint16_t g = (c >> 5) & 0x1F;
                    const uint16_t b_val = c & 0x1F;
                    dstRow[x] = static_cast<uint16_t>((r << 11) | (g << 6) | b_val);
                }
            }
        } else if (g_pixel_format == RETRO_PIXEL_FORMAT_XRGB8888) {
            for (unsigned y = 0; y < renderH; ++y) {
                const auto *srcRow = reinterpret_cast<const uint32_t *>(src + y * pitch);
                auto *dstRow = dst + y * dstStride;
                for (unsigned x = 0; x < renderW; ++x) {
                    const uint32_t c = srcRow[x];
                    const uint16_t r = (c >> 19) & 0x1F;
                    const uint16_t g = (c >> 10) & 0x3F;
                    const uint16_t b_val = (c >> 3) & 0x1F;
                    dstRow[x] = static_cast<uint16_t>((r << 11) | (g << 5) | b_val);
                }
            }
        }
    } else {
        // Standard 32-bit RGBA_8888 buffer
        auto *dst = static_cast<uint32_t *>(b.bits);
        const auto *src = static_cast<const uint8_t *>(data);

        if (g_pixel_format == RETRO_PIXEL_FORMAT_RGB565) {
            for (unsigned y = 0; y < renderH; ++y) {
                const auto *srcRow = reinterpret_cast<const uint16_t *>(src + y * pitch);
                auto *dstRow = dst + y * dstStride;
                for (unsigned x = 0; x < renderW; ++x) {
                    const uint16_t c = srcRow[x];
                    uint32_t r = (c >> 11) & 0x1F;
                    uint32_t g = (c >> 5) & 0x3F;
                    uint32_t b_val = c & 0x1F;
                    r = (r << 3) | (r >> 2);
                    g = (g << 2) | (g >> 4);
                    b_val = (b_val << 3) | (b_val >> 2);
                    dstRow[x] = 0xFF000000 | (b_val << 16) | (g << 8) | r;
                }
            }
        } else if (g_pixel_format == RETRO_PIXEL_FORMAT_0RGB1555) {
            for (unsigned y = 0; y < renderH; ++y) {
                const auto *srcRow = reinterpret_cast<const uint16_t *>(src + y * pitch);
                auto *dstRow = dst + y * dstStride;
                for (unsigned x = 0; x < renderW; ++x) {
                    const uint16_t c = srcRow[x];
                    uint32_t r = (c >> 10) & 0x1F;
                    uint32_t g = (c >> 5) & 0x1F;
                    uint32_t b_val = c & 0x1F;
                    r = (r << 3) | (r >> 2);
                    g = (g << 3) | (g >> 2);
                    b_val = (b_val << 3) | (b_val >> 2);
                    dstRow[x] = 0xFF000000 | (b_val << 16) | (g << 8) | r;
                }
            }
        } else if (g_pixel_format == RETRO_PIXEL_FORMAT_XRGB8888) {
            for (unsigned y = 0; y < renderH; ++y) {
                const auto *srcRow = reinterpret_cast<const uint32_t *>(src + y * pitch);
                auto *dstRow = dst + y * dstStride;
                for (unsigned x = 0; x < renderW; ++x) {
                    const uint32_t c = srcRow[x];
                    const uint32_t r = (c >> 16) & 0xFF;
                    const uint32_t g = (c >> 8) & 0xFF;
                    const uint32_t b_val = c & 0xFF;
                    dstRow[x] = 0xFF000000 | (b_val << 16) | (g << 8) | r;
                }
            }
        }
    }

    ANativeWindow_unlockAndPost(g_native_window);
}

// Low-latency ring buffer: 44100 Hz stereo = 88200 samples/sec.
// Hard capacity ~278ms (24576 samples), soft latency trim ~150ms (13230 samples) to eliminate drift/lag.
static constexpr size_t AUDIO_RING_CAPACITY = 24576;
static constexpr size_t AUDIO_MAX_BACKLOG = 13230; // ~150ms stereo
static int16_t g_audio_ring[AUDIO_RING_CAPACITY];
static size_t g_audio_write_idx = 0;
static size_t g_audio_read_idx = 0;
static size_t g_audio_available = 0;
static std::mutex g_audio_mutex;
static std::atomic<float> g_audio_volume{1.0f};
static std::atomic<bool> g_audio_muted{false};

static inline void push_stereo_sample_locked(int16_t l, int16_t r, float vol) {
    int32_t vl = static_cast<int32_t>(l * vol);
    int32_t vr = static_cast<int32_t>(r * vol);
    if (vl > 32767) vl = 32767; else if (vl < -32768) vl = -32768;
    if (vr > 32767) vr = 32767; else if (vr < -32768) vr = -32768;

    g_audio_ring[g_audio_write_idx] = static_cast<int16_t>(vl);
    g_audio_write_idx = (g_audio_write_idx + 1) % AUDIO_RING_CAPACITY;
    g_audio_ring[g_audio_write_idx] = static_cast<int16_t>(vr);
    g_audio_write_idx = (g_audio_write_idx + 1) % AUDIO_RING_CAPACITY;

    if (g_audio_available + 2 <= AUDIO_RING_CAPACITY) {
        g_audio_available += 2;
    } else {
        g_audio_read_idx = (g_audio_read_idx + 2) % AUDIO_RING_CAPACITY;
    }
}

static size_t retro_audio_sample_batch_cb(const int16_t *data, size_t frames) {
    if (!data || frames == 0) return frames;
    const float vol = g_audio_volume.load(std::memory_order_relaxed);
    if (g_audio_muted.load(std::memory_order_relaxed) || vol <= 0.001f) return frames;

    std::lock_guard<std::mutex> lock(g_audio_mutex);
    const double srcRate = g_core_sample_rate;
    if (std::abs(srcRate - 44100.0) <= 150.0) {
        for (size_t i = 0; i < frames; ++i) {
            push_stereo_sample_locked(data[i * 2], data[i * 2 + 1], vol);
        }
    } else {
        // Fast linear resampling to 44100 Hz stereo for SNES/Genesis/GBA/etc.
        const double step = srcRate / 44100.0;
        double phase = g_resample_phase;
        while (phase < static_cast<double>(frames)) {
            const int idx0 = static_cast<int>(phase);
            const double frac = phase - static_cast<double>(idx0);
            int16_t l0 = (idx0 == 0) ? g_last_l : data[(idx0 - 1) * 2];
            int16_t r0 = (idx0 == 0) ? g_last_r : data[(idx0 - 1) * 2 + 1];
            int16_t l1 = data[idx0 * 2];
            int16_t r1 = data[idx0 * 2 + 1];
            int16_t ol = static_cast<int16_t>(l0 + (l1 - l0) * frac);
            int16_t or_ = static_cast<int16_t>(r0 + (r1 - r0) * frac);
            push_stereo_sample_locked(ol, or_, vol);
            phase += step;
        }
        g_resample_phase = phase - static_cast<double>(frames);
        g_last_l = data[(frames - 1) * 2];
        g_last_r = data[(frames - 1) * 2 + 1];
    }

    // Prevent drifting audio delay: trim oldest samples if backlog exceeds ~150ms
    if (g_audio_available > AUDIO_MAX_BACKLOG) {
        size_t drop = g_audio_available - (AUDIO_MAX_BACKLOG / 2);
        drop &= ~static_cast<size_t>(1); // preserve L/R stereo alignment
        g_audio_read_idx = (g_audio_read_idx + drop) % AUDIO_RING_CAPACITY;
        g_audio_available -= drop;
    }
    return frames;
}

static void retro_audio_sample_cb(int16_t left, int16_t right) {
    int16_t stereo[2] = { left, right };
    retro_audio_sample_batch_cb(stereo, 1);
}
static void retro_input_poll_cb(void) {}

static int16_t retro_input_state_cb(unsigned port, unsigned device, unsigned, unsigned id) {
    if ((device & 0xFF) != RETRO_DEVICE_JOYPAD) return 0;
    const uint16_t m = port == 0
        ? g_p1_input_mask.load(std::memory_order_relaxed)
        : g_p2_input_mask.load(std::memory_order_relaxed);
    switch (id) {
        case RETRO_DEVICE_ID_JOYPAD_B: return (m & (1 << 0)) ? 1 : 0; // Cross
        case RETRO_DEVICE_ID_JOYPAD_A: return (m & (1 << 1)) ? 1 : 0; // Circle
        case RETRO_DEVICE_ID_JOYPAD_Y: return (m & (1 << 2)) ? 1 : 0; // Square
        case RETRO_DEVICE_ID_JOYPAD_X: return (m & (1 << 3)) ? 1 : 0; // Triangle
        case RETRO_DEVICE_ID_JOYPAD_L: return (m & (1 << 4)) ? 1 : 0; // L1
        case RETRO_DEVICE_ID_JOYPAD_R: return (m & (1 << 5)) ? 1 : 0; // R1
        case RETRO_DEVICE_ID_JOYPAD_L2: return (m & (1 << 6)) ? 1 : 0; // L2
        case RETRO_DEVICE_ID_JOYPAD_R2: return (m & (1 << 7)) ? 1 : 0; // R2
        case RETRO_DEVICE_ID_JOYPAD_SELECT: return (m & (1 << 8)) ? 1 : 0;
        case RETRO_DEVICE_ID_JOYPAD_START: return (m & (1 << 9)) ? 1 : 0;
        case RETRO_DEVICE_ID_JOYPAD_UP: return (m & (1 << 12)) ? 1 : 0;
        case RETRO_DEVICE_ID_JOYPAD_DOWN: return (m & (1 << 13)) ? 1 : 0;
        case RETRO_DEVICE_ID_JOYPAD_LEFT: return (m & (1 << 14)) ? 1 : 0;
        case RETRO_DEVICE_ID_JOYPAD_RIGHT: return (m & (1 << 15)) ? 1 : 0;
        default: return 0;
    }
}

static bool retro_environment_cb(unsigned cmd, void *data) {
    if (!data && cmd != RETRO_ENVIRONMENT_SHUTDOWN) return false;
    switch (cmd) {
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
            if (g_system_directory.empty()) return false;
            *static_cast<const char **>(data) = g_system_directory.c_str();
            return true;
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
            if (g_save_directory.empty()) return false;
            *static_cast<const char **>(data) = g_save_directory.c_str();
            return true;
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
            g_pixel_format = *static_cast<enum retro_pixel_format *>(data);
            return g_pixel_format == RETRO_PIXEL_FORMAT_RGB565 ||
                   g_pixel_format == RETRO_PIXEL_FORMAT_0RGB1555 ||
                   g_pixel_format == RETRO_PIXEL_FORMAT_XRGB8888;
        case RETRO_ENVIRONMENT_GET_CAN_DUPE:
            *static_cast<bool *>(data) = true;
            return true;
        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: {
            auto *cb = static_cast<retro_log_callback *>(data);
            cb->log = retro_log_cb;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            auto *var = static_cast<retro_variable *>(data);
            if (!var || !var->key) return false;
            if (strcmp(var->key, "pcsx_rearmed_async_cd") == 0) {
                var->value = "sync";
                return true;
            }
            if (strcmp(var->key, "pcsx_rearmed_frameskip") == 0) {
                var->value = "0";
                return true;
            }
            if (strcmp(var->key, "pcsx_rearmed_dithering") == 0) {
                var->value = (g_video_quality_mode.load(std::memory_order_relaxed) >= 1) ? "disabled" : "enabled";
                return true;
            }
            if (strcmp(var->key, "pcsx_rearmed_neon_enhancement_enable") == 0) {
                var->value = (g_video_quality_mode.load(std::memory_order_relaxed) >= 1) ? "enabled" : "disabled";
                return true;
            }
            if (strcmp(var->key, "pcsx_rearmed_neon_enhancement_no_main") == 0) {
                var->value = (g_video_quality_mode.load(std::memory_order_relaxed) >= 2) ? "enabled" : "disabled";
                return true;
            }
            if (strcmp(var->key, "pcsx_rearmed_region") == 0) {
                var->value = "auto";
                return true;
            }
            if (strcmp(var->key, "pcsx_rearmed_spu_interpolation") == 0) {
                var->value = "simple";
                return true;
            }
            if (strcmp(var->key, "pcsx_rearmed_spu_reverb") == 0) {
                var->value = "disabled";
                return true;
            }
            if (strcmp(var->key, "pcsx_rearmed_spu_thread") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "pcsx_rearmed_pad1type") == 0 || strcmp(var->key, "pcsx_rearmed_pad2type") == 0) {
                var->value = "standard";
                return true;
            }
            if (strcmp(var->key, "pcsx_rearmed_multitap1") == 0 || strcmp(var->key, "pcsx_rearmed_multitap2") == 0) {
                var->value = "disabled";
                return true;
            }
            if (strcmp(var->key, "pcsx_rearmed_psxclock") == 0) {
                var->value = "57";
                return true;
            }
            // Genesis Plus GX options (supports Mega Drive / Genesis / 8MB+ Hacks / SMS / GG / Sega CD)
            if (strcmp(var->key, "genesis_plus_gx_system_hw") == 0) {
                var->value = "auto";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_region_detect") == 0) {
                var->value = "auto";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_bios") == 0) {
                struct stat bst{};
                const std::string mdBios = g_system_directory + "/bios_MD.bin";
                var->value = (!g_system_directory.empty() && stat(mdBios.c_str(), &bst) == 0 && bst.st_size >= 256)
                    ? "enabled"
                    : "disabled";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_addr_error") == 0) {
                // Disabled for maximum compatibility with Genesis ROM hacks (e.g. UMK3 + Tracks hacks)
                var->value = "disabled";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_no_sprite_limit") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_sound_output") == 0) {
                var->value = "stereo";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_audio_filter") == 0) {
                var->value = "disabled";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_ym2413") == 0) {
                var->value = "auto";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_overscan") == 0) {
                var->value = "disabled";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_frameskip") == 0) {
                var->value = "disabled";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_blargg_ntsc_filter") == 0) {
                var->value = "disabled";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_lcd_filter") == 0) {
                var->value = "disabled";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_render") == 0) {
                var->value = "single field";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_overclock") == 0) {
                var->value = "100";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_gun_cursor") == 0) {
                var->value = "disabled";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_cd_latency") == 0) {
                var->value = "disabled";
                return true;
            }
            if (strcmp(var->key, "genesis_plus_gx_aspect_ratio") == 0) {
                var->value = "auto";
                return true;
            }
            // Play! PS2 options (HLE BIOS-free PS2)
            if (strcmp(var->key, "play_res_multi") == 0) {
                const int qm = g_video_quality_mode.load(std::memory_order_relaxed);
                var->value = (qm >= 2) ? "3" : ((qm == 1) ? "2" : "1");
                return true;
            }
            if (strcmp(var->key, "play_bilinear_filtering") == 0) {
                var->value = (g_video_quality_mode.load(std::memory_order_relaxed) >= 1) ? "enabled" : "disabled";
                return true;
            }
            if (strcmp(var->key, "play_presentation_mode") == 0) {
                var->value = "fit";
                return true;
            }
            // FinalBurn Neo (Arcade) options
            if (strcmp(var->key, "fbneo-diagnostic-input") == 0) {
                var->value = "Hold Start";
                return true;
            }
            if (strcmp(var->key, "fbneo-neogeo-mode") == 0) {
                var->value = "UNIBIOS";
                return true;
            }
            if (strcmp(var->key, "fbneo-cpu-speed-adjust") == 0) {
                var->value = "100%";
                return true;
            }
            if (strcmp(var->key, "fbneo-samplerate") == 0) {
                var->value = "44100";
                return true;
            }
            if (strcmp(var->key, "fbneo-allow-depth-32") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "fbneo-allow-patched-romsets") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "fbneo-frameskip-type") == 0) {
                var->value = "disabled";
                return true;
            }
            if (strcmp(var->key, "fbneo-fm-interpolation") == 0 || strcmp(var->key, "fbneo-sample-interpolation") == 0) {
                var->value = "4-point 3rd order";
                return true;
            }
            // melonDS (Nintendo DS) options
            if (strcmp(var->key, "melonds_console_mode") == 0) {
                var->value = "DS";
                return true;
            }
            if (strcmp(var->key, "melonds_boot_directly") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "melonds_screen_layout") == 0) {
                var->value = "Top/Bottom";
                return true;
            }
            if (strcmp(var->key, "melonds_screen_gap") == 0) {
                var->value = "0";
                return true;
            }
            if (strcmp(var->key, "melonds_threaded_renderer") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "melonds_jit_enable") == 0 || strcmp(var->key, "melonds_jit_fast_memory") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "melonds_audio_bitrate") == 0) {
                var->value = "10-bit";
                return true;
            }
            if (strcmp(var->key, "melonds_audio_interpolation") == 0) {
                var->value = "Linear";
                return true;
            }
            if (strcmp(var->key, "melonds_use_fw_settings") == 0) {
                var->value = "disabled";
                return true;
            }
            // Flycast (Dreamcast / Naomi / Atomiswave) options
            if (strcmp(var->key, "reicast_hle_bios") == 0 || strcmp(var->key, "reicast_threaded_rendering") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "reicast_boot_to_bios") == 0 || strcmp(var->key, "reicast_synchronous_rendering") == 0) {
                var->value = "disabled";
                return true;
            }
            if (strcmp(var->key, "reicast_internal_resolution") == 0) {
                const int qm = g_video_quality_mode.load(std::memory_order_relaxed);
                var->value = (qm >= 2) ? "1920x1440" : ((qm == 1) ? "1280x960" : "640x480");
                return true;
            }
            if (strcmp(var->key, "reicast_auto_skip_frame") == 0) {
                var->value = "some";
                return true;
            }
            if (strcmp(var->key, "reicast_mipmapping") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "reicast_anisotropic_filtering") == 0) {
                const int qm = g_video_quality_mode.load(std::memory_order_relaxed);
                var->value = (qm >= 2) ? "8" : ((qm == 1) ? "4" : "off");
                return true;
            }
            if (strcmp(var->key, "reicast_alpha_sorting") == 0) {
                var->value = "per-strip (fast, least accurate)";
                return true;
            }
            if (strcmp(var->key, "reicast_cable_type") == 0) {
                var->value = "TV (RGB)";
                return true;
            }
            // PPSSPP (PSP) options
            if (strcmp(var->key, "ppsspp_rendering_mode") == 0) {
                var->value = "buffered";
                return true;
            }
            if (strcmp(var->key, "ppsspp_internal_resolution") == 0) {
                const int qm = g_video_quality_mode.load(std::memory_order_relaxed);
                var->value = (qm >= 2) ? "1440x816" : ((qm == 1) ? "960x544" : "480x272");
                return true;
            }
            if (strcmp(var->key, "ppsspp_auto_frameskip") == 0 || strcmp(var->key, "ppsspp_fast_memory") == 0 || strcmp(var->key, "ppsspp_separate_io_thread") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "ppsspp_cpu_core") == 0) {
                var->value = "JIT";
                return true;
            }
            if (strcmp(var->key, "ppsspp_frameskip") == 0) {
                var->value = "0";
                return true;
            }
            var->value = nullptr;
            return false;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: {
            const bool dirty = g_core_vars_updated.exchange(false, std::memory_order_acq_rel);
            *static_cast<bool *>(data) = dirty;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE:
        case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE_EXT:
            *static_cast<int *>(data) = 1 | 2; // Enable both Video & Audio
            return true;
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
            *static_cast<unsigned *>(data) = 0;
            return true;
        case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: {
            const auto *av = static_cast<const retro_system_av_info *>(data);
            if (av && av->timing.sample_rate >= 8000.0 && av->timing.sample_rate <= 96000.0) {
                std::lock_guard<std::mutex> lock(g_audio_mutex);
                g_core_sample_rate = av->timing.sample_rate;
                g_resample_phase = 0.0;
                LOGI("Core AV info updated: sample_rate=%.1f fps=%.2f", av->timing.sample_rate, av->timing.fps);
            }
            return true;
        }
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL:
        case RETRO_ENVIRONMENT_SET_GEOMETRY:
        case RETRO_ENVIRONMENT_SET_VARIABLES:
        case RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL:
        case RETRO_ENVIRONMENT_GET_OVERSCAN:
        case RETRO_ENVIRONMENT_SET_HW_SHARED_CONTEXT:
            return true;
        case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER:
            *static_cast<unsigned *>(data) = RETRO_HW_CONTEXT_OPENGLES3;
            return true;
        case RETRO_ENVIRONMENT_SET_HW_RENDER: {
            auto *hw = static_cast<retro_hw_render_callback *>(data);
            if (!hw) return false;
            const bool supported = (hw->context_type == RETRO_HW_CONTEXT_OPENGLES2) ||
                                   (hw->context_type == RETRO_HW_CONTEXT_OPENGLES3) ||
                                   (hw->context_type == RETRO_HW_CONTEXT_OPENGLES_VERSION);
            if (!supported) {
                LOGW("Unsupported HW render context requested: %d", static_cast<int>(hw->context_type));
                return false;
            }
            g_hw_render_cb = *hw;
            hw->get_current_framebuffer = hw_get_current_framebuffer_cb;
            hw->get_proc_address = hw_get_proc_address_cb;
            g_hw_render_requested = true;
            g_hw_context_needs_reset = true;
            LOGI("HW render enabled: type=%d depth=%d stencil=%d ver=%u.%u",
                 static_cast<int>(hw->context_type), hw->depth ? 1 : 0, hw->stencil ? 1 : 0,
                 hw->version_major, hw->version_minor);
            return true;
        }
        default:
            return false;
    }
}

static void ensure_directory(const std::string &p) {
    if (!p.empty()) mkdir(p.c_str(), 0700);
}

extern "C" {

JNIEXPORT jboolean JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetDirectories(
        JNIEnv *env, jobject, jstring system_path, jstring save_path) {
    if (!system_path || !save_path) { set_error("system/save path is null"); return JNI_FALSE; }
    const char *s = env->GetStringUTFChars(system_path, nullptr);
    const char *v = env->GetStringUTFChars(save_path, nullptr);
    if (!s || !v) {
        if (s) env->ReleaseStringUTFChars(system_path, s);
        if (v) env->ReleaseStringUTFChars(save_path, v);
        set_error("could not read system/save path");
        return JNI_FALSE;
    }
    g_system_directory = s;
    g_save_directory = v;
    env->ReleaseStringUTFChars(system_path, s);
    env->ReleaseStringUTFChars(save_path, v);
    ensure_directory(g_system_directory);
    ensure_directory(g_save_directory);
    LOGI("system=%s saves=%s", g_system_directory.c_str(), g_save_directory.c_str());
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeLoadCore(
        JNIEnv *env, jobject, jstring core_path) {
    std::lock_guard<std::mutex> coreLock(g_core_mutex);
    if (!core_path) { set_error("core path is null"); return JNI_FALSE; }
    if (g_core_dl_handle) return g_core_initialized ? JNI_TRUE : JNI_FALSE;

    const char *p = env->GetStringUTFChars(core_path, nullptr);
    if (!p) { set_error("could not read core path"); return JNI_FALSE; }
    const std::string cp(p);
    env->ReleaseStringUTFChars(core_path, p);

    struct stat st{};
    if (stat(cp.c_str(), &st) != 0 || st.st_size <= 0) {
        set_error("core file is missing or empty: " + cp);
        return JNI_FALSE;
    }

    dlerror();
    g_core_dl_handle = dlopen(cp.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!g_core_dl_handle) {
        const char *err = dlerror();
        set_error(std::string("dlopen failed: ") + (err ? err : "unknown linker error"));
        return JNI_FALSE;
    }

    g_retro_init = (retro_init_t)dlsym(g_core_dl_handle, "retro_init");
    g_retro_deinit = (retro_deinit_t)dlsym(g_core_dl_handle, "retro_deinit");
    g_retro_get_system_info = (retro_get_system_info_t)dlsym(g_core_dl_handle, "retro_get_system_info");
    g_retro_set_controller_port_device = (retro_set_controller_port_device_t)dlsym(g_core_dl_handle, "retro_set_controller_port_device");
    auto g_get_av_info = (void (*)(struct retro_system_av_info *))dlsym(g_core_dl_handle, "retro_get_system_av_info");
    g_retro_load_game = (retro_load_game_t)dlsym(g_core_dl_handle, "retro_load_game");
    g_retro_unload_game = (retro_unload_game_t)dlsym(g_core_dl_handle, "retro_unload_game");
    g_retro_run = (retro_run_t)dlsym(g_core_dl_handle, "retro_run");
    g_retro_serialize_size = (retro_serialize_size_t)dlsym(g_core_dl_handle, "retro_serialize_size");
    g_retro_serialize = (retro_serialize_t)dlsym(g_core_dl_handle, "retro_serialize");
    g_retro_unserialize = (retro_unserialize_t)dlsym(g_core_dl_handle, "retro_unserialize");
    auto se = (retro_set_environment_t)dlsym(g_core_dl_handle, "retro_set_environment");
    auto sv = (retro_set_video_refresh_t)dlsym(g_core_dl_handle, "retro_set_video_refresh");
    auto sa = (retro_set_audio_sample_t)dlsym(g_core_dl_handle, "retro_set_audio_sample");
    auto sb = (retro_set_audio_sample_batch_t)dlsym(g_core_dl_handle, "retro_set_audio_sample_batch");
    auto si = (retro_set_input_state_t)dlsym(g_core_dl_handle, "retro_set_input_state");
    auto sp = (retro_set_input_poll_t)dlsym(g_core_dl_handle, "retro_set_input_poll");

    if (!g_retro_init || !g_retro_deinit || !g_retro_load_game || !g_retro_unload_game ||
        !g_retro_run || !se || !sv || !si || !sp) {
        set_error("core is incompatible: required Libretro symbols are missing");
        dlclose(g_core_dl_handle);
        g_core_dl_handle = nullptr;
        return JNI_FALSE;
    }

    se(retro_environment_cb);
    sv(retro_video_refresh_cb);
    if (sa) sa(retro_audio_sample_cb);
    if (sb) sb(retro_audio_sample_batch_cb);
    si(retro_input_state_cb);
    sp(retro_input_poll_cb);
    g_retro_init();
    g_core_initialized = true;
    g_is_genesis_core = (cp.find("genesis_plus_gx") != std::string::npos);
    g_hw_render_requested = false;
    g_hw_context_needs_reset = false;
    g_hw_render_cb = retro_hw_render_callback{};
    g_pixel_format = RETRO_PIXEL_FORMAT_0RGB1555;
    g_core_sample_rate = 44100.0;
    g_resample_phase = 0.0;
    g_last_l = 0;
    g_last_r = 0;
    {
        std::lock_guard<std::mutex> mLock(g_mirror_mutex);
        g_mirror_rgb565.clear();
        g_mirror_w = 0;
        g_mirror_h = 0;
    }
    g_last_error.clear();
    LOGI("Core initialized: %s (genesis=%d)", cp.c_str(), g_is_genesis_core ? 1 : 0);
    (void)g_get_av_info;
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeLoadGame(
        JNIEnv *env, jobject, jstring game_path) {
    std::lock_guard<std::mutex> coreLock(g_core_mutex);
    if (!g_core_initialized || !g_retro_load_game || !game_path) {
        set_error("Emulator core is not initialized");
        return JNI_FALSE;
    }
    const char *p = env->GetStringUTFChars(game_path, nullptr);
    if (!p) { set_error("could not read game path"); return JNI_FALSE; }
    const std::string gp(p);
    env->ReleaseStringUTFChars(game_path, p);

    struct stat st{};
    if (stat(gp.c_str(), &st) != 0 || st.st_size <= 0) {
        set_error("game image is missing or empty: " + gp);
        return JNI_FALSE;
    }

    retro_system_info sys_info{};
    bool need_fullpath = true;
    if (g_retro_get_system_info) {
        g_retro_get_system_info(&sys_info);
        need_fullpath = sys_info.need_fullpath;
    }

    std::vector<uint8_t> rom_buffer;
    retro_game_info info{};
    info.path = gp.c_str();
    if (!need_fullpath && st.st_size > 0 && st.st_size <= 128 * 1024 * 1024LL) {
        std::ifstream ifs(gp, std::ios::binary);
        if (ifs) {
            rom_buffer.resize(static_cast<size_t>(st.st_size));
            ifs.read(reinterpret_cast<char *>(rom_buffer.data()), static_cast<std::streamsize>(st.st_size));
            if (ifs) {
                info.data = rom_buffer.data();
                info.size = rom_buffer.size();
            } else {
                rom_buffer.clear();
            }
        }
    }

    const bool ok = g_retro_load_game(&info);
    g_game_loaded = ok;
    if (!ok) {
        set_error("Libretro rejected the game image: " + gp);
        return JNI_FALSE;
    }
    if (g_core_dl_handle) {
        auto get_av_info = (void (*)(struct retro_system_av_info *))dlsym(g_core_dl_handle, "retro_get_system_av_info");
        if (get_av_info) {
            retro_system_av_info av{};
            get_av_info(&av);
            if (av.timing.sample_rate >= 8000.0 && av.timing.sample_rate <= 96000.0) {
                std::lock_guard<std::mutex> aLock(g_audio_mutex);
                g_core_sample_rate = av.timing.sample_rate;
                g_resample_phase = 0.0;
                LOGI("Loaded game AV info: sample_rate=%.1f fps=%.2f", av.timing.sample_rate, av.timing.fps);
            }
        }
    }
    if (g_retro_set_controller_port_device) {
        // Use 6-button Mega Drive pad subclass for Genesis Plus GX (needed for UMK3 / fighting games)
        const unsigned padDevice = g_is_genesis_core ? ((2U << 8) | RETRO_DEVICE_JOYPAD) : RETRO_DEVICE_JOYPAD;
        g_retro_set_controller_port_device(0, padDevice);
        g_retro_set_controller_port_device(1, padDevice);
    }
    {
        std::lock_guard<std::mutex> aLock(g_audio_mutex);
        g_audio_write_idx = 0;
        g_audio_read_idx = 0;
        g_audio_available = 0;
    }
    g_last_error.clear();
    LOGI("Game loaded: %s (%lld bytes, need_fullpath=%d)", gp.c_str(), static_cast<long long>(st.st_size), need_fullpath ? 1 : 0);
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeGetLastError(JNIEnv *env, jobject) {
    return env->NewStringUTF(g_last_error.c_str());
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeRunFrame(JNIEnv*, jobject, jint p1, jint p2) {
    std::lock_guard<std::mutex> coreLock(g_core_mutex);
    if (!g_core_initialized || !g_game_loaded || !g_retro_run) return;
    if (g_hw_render_requested && !hw_ensure_egl_context()) {
        return;
    }
    g_p1_input_mask.store(static_cast<uint16_t>(p1), std::memory_order_relaxed);
    g_p2_input_mask.store(static_cast<uint16_t>(p2), std::memory_order_relaxed);
    g_retro_run();
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeUnloadGame(JNIEnv*, jobject) {
    {
        std::lock_guard<std::mutex> coreLock(g_core_mutex);
        hw_destroy_egl();
        if (g_game_loaded && g_retro_unload_game) g_retro_unload_game();
        if (g_core_initialized && g_retro_deinit) g_retro_deinit();
        g_game_loaded = false;
        g_core_initialized = false;
        g_is_genesis_core = false;
        g_hw_render_requested = false;
        g_hw_context_needs_reset = false;
        g_hw_render_cb = retro_hw_render_callback{};
        g_pixel_format = RETRO_PIXEL_FORMAT_0RGB1555;
        g_src_rgba_scratch.clear();
        if (g_core_dl_handle) dlclose(g_core_dl_handle);
        g_core_dl_handle = nullptr;
        g_retro_init = nullptr;
        g_retro_deinit = nullptr;
        g_retro_get_system_info = nullptr;
        g_retro_set_controller_port_device = nullptr;
        g_retro_load_game = nullptr;
        g_retro_unload_game = nullptr;
        g_retro_run = nullptr;
        g_retro_serialize_size = nullptr;
        g_retro_serialize = nullptr;
        g_retro_unserialize = nullptr;
    }

    {
        std::lock_guard<std::mutex> mLock(g_mirror_mutex);
        g_mirror_rgb565.clear();
        g_mirror_w = 0;
        g_mirror_h = 0;
    }

    // Do NOT release g_native_window during game unload/switch — the GameSurfaceView stays alive!
    // Just reset cached geometry so the next game reconfigures buffer format/dimensions cleanly.
    std::lock_guard<std::mutex> lock(g_window_mutex);
    g_last_window_w = 0;
    g_last_window_h = 0;
    g_last_window_format = -1;
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetSurface(JNIEnv *env, jobject, jobject surface) {
    std::lock_guard<std::mutex> lock(g_window_mutex);
    if (g_native_window) {
        ANativeWindow_release(g_native_window);
        g_native_window = nullptr;
    }
    g_last_window_w = 0;
    g_last_window_h = 0;
    g_last_window_format = -1;
    if (surface) {
        g_native_window = ANativeWindow_fromSurface(env, surface);
    }
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetInput(JNIEnv*, jobject, jint p1, jint p2) {
    g_p1_input_mask.store(static_cast<uint16_t>(p1), std::memory_order_relaxed);
    g_p2_input_mask.store(static_cast<uint16_t>(p2), std::memory_order_relaxed);
}

JNIEXPORT jbyteArray JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSaveState(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> coreLock(g_core_mutex);
    if (!g_core_initialized || !g_game_loaded || !g_retro_serialize_size || !g_retro_serialize) return nullptr;
    const size_t size = g_retro_serialize_size();
    if (size == 0) return nullptr;
    std::vector<uint8_t> bytes(size);
    if (!g_retro_serialize(bytes.data(), size)) return nullptr;
    jbyteArray result = env->NewByteArray(static_cast<jsize>(size));
    if (result) env->SetByteArrayRegion(result, 0, static_cast<jsize>(size), reinterpret_cast<const jbyte *>(bytes.data()));
    return result;
}

JNIEXPORT jboolean JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeLoadState(JNIEnv *env, jobject, jbyteArray state) {
    std::lock_guard<std::mutex> coreLock(g_core_mutex);
    if (!g_core_initialized || !g_game_loaded || !g_retro_unserialize || !state) return JNI_FALSE;
    const jsize size = env->GetArrayLength(state);
    if (size <= 0) return JNI_FALSE;
    std::vector<uint8_t> bytes(static_cast<size_t>(size));
    env->GetByteArrayRegion(state, 0, size, reinterpret_cast<jbyte *>(bytes.data()));
    const bool ok = g_retro_unserialize(bytes.data(), static_cast<size_t>(size));
    if (ok) {
        std::lock_guard<std::mutex> aLock(g_audio_mutex);
        g_audio_write_idx = 0;
        g_audio_read_idx = 0;
        g_audio_available = 0;
    }
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetAudioVolume(JNIEnv *, jobject, jfloat volume) {
    if (volume < 0.0f) volume = 0.0f;
    if (volume > 1.0f) volume = 1.0f;
    g_audio_volume.store(volume, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetAudioMute(JNIEnv *, jobject, jboolean muted) {
    g_audio_muted.store(muted == JNI_TRUE, std::memory_order_relaxed);
}

JNIEXPORT jint JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeReadAudio(JNIEnv *env, jobject, jshortArray out_buffer, jint max_samples) {
    if (!out_buffer || max_samples <= 0) return 0;

    std::lock_guard<std::mutex> lock(g_audio_mutex);
    if (g_audio_available == 0) return 0;

    size_t count = std::min(static_cast<size_t>(max_samples), g_audio_available);
    count &= ~static_cast<size_t>(1); // always return even stereo sample pairs
    if (count == 0) return 0;
    jshort *dst = env->GetShortArrayElements(out_buffer, nullptr);
    if (!dst) return 0;

    for (size_t i = 0; i < count; ++i) {
        dst[i] = g_audio_ring[g_audio_read_idx];
        g_audio_read_idx = (g_audio_read_idx + 1) % AUDIO_RING_CAPACITY;
    }
    g_audio_available -= count;

    env->ReleaseShortArrayElements(out_buffer, dst, 0);
    return static_cast<jint>(count);
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeResetAudio(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_audio_mutex);
    g_audio_write_idx = 0;
    g_audio_read_idx = 0;
    g_audio_available = 0;
    g_resample_phase = 0.0;
    g_last_l = 0;
    g_last_r = 0;
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeResetGame(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_core_mutex);
    if (!g_game_loaded || !g_core_dl_handle) return;
    auto fn_reset = (retro_reset_t)dlsym(g_core_dl_handle, "retro_reset");
    if (fn_reset) {
        fn_reset();
    }
    std::lock_guard<std::mutex> aLock(g_audio_mutex);
    g_audio_write_idx = 0;
    g_audio_read_idx = 0;
    g_audio_available = 0;
    g_resample_phase = 0.0;
    g_last_l = 0;
    g_last_r = 0;
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetMirrorCaptureEnabled(JNIEnv *, jobject, jboolean enabled) {
    const bool en = (enabled == JNI_TRUE);
    g_mirror_capture_enabled.store(en, std::memory_order_relaxed);
    if (!en) {
        std::lock_guard<std::mutex> mLock(g_mirror_mutex);
        g_mirror_rgb565.clear();
        g_mirror_w = 0;
        g_mirror_h = 0;
    }
}

JNIEXPORT jbyteArray JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeGrabMirrorFrameRgb565(JNIEnv *env, jobject, jintArray out_dims) {
    if (!out_dims || env->GetArrayLength(out_dims) < 2) return nullptr;
    std::lock_guard<std::mutex> mLock(g_mirror_mutex);
    if (g_mirror_rgb565.empty() || g_mirror_w == 0 || g_mirror_h == 0) return nullptr;
    jint dims[2] = { static_cast<jint>(g_mirror_w), static_cast<jint>(g_mirror_h) };
    env->SetIntArrayRegion(out_dims, 0, 2, dims);
    const jsize byteCount = static_cast<jsize>(g_mirror_rgb565.size() * sizeof(uint16_t));
    jbyteArray arr = env->NewByteArray(byteCount);
    if (!arr) return nullptr;
    env->SetByteArrayRegion(arr, 0, byteCount, reinterpret_cast<const jbyte *>(g_mirror_rgb565.data()));
    return arr;
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetVideoQuality(JNIEnv *, jobject, jint quality_mode) {
    int qm = quality_mode;
    if (qm < 0) qm = 0;
    if (qm > 2) qm = 2;
    const int prev = g_video_quality_mode.exchange(qm, std::memory_order_acq_rel);
    if (prev != qm) {
        g_core_vars_updated.store(true, std::memory_order_release);
        std::lock_guard<std::mutex> lock(g_window_mutex);
        g_last_window_w = 0;
        g_last_window_h = 0;
        g_last_window_format = -1;
        LOGI("Video quality updated: %d (0=Standard, 1=HD Sharp 2x, 2=Ultra Scale2x/High-Res)", qm);
    }
}

} // extern "C"

