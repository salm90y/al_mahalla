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
#include <algorithm>
#include <cstdlib>
#include <csignal>
#include <fcntl.h>
#include <unistd.h>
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
static void set_error(const std::string &message);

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
static bool g_is_psp_core = false;
static std::atomic<bool> g_is_nds_core{false};
static std::atomic<bool> g_is_play_ps2_core{false};
static std::atomic<bool> g_core_fatal_error{false};
static std::atomic<bool> g_core_init_exception{false};
static std::atomic<unsigned> g_play_frames_since_reset{0};
static char g_boot_trace_path_buf[512] = {0};
static char g_last_trace_stage[128] = "idle";
static std::atomic<bool> g_crash_handlers_installed{false};
static struct sigaction g_prev_sigabrt{};
static struct sigaction g_prev_sigbus{};

static void ps2_trace_write_raw(const char *msg, bool truncate = false) {
    if (g_boot_trace_path_buf[0] == '\0' || !msg) return;
    const int flags = O_WRONLY | O_CREAT | (truncate ? O_TRUNC : O_APPEND);
    const int fd = open(g_boot_trace_path_buf, flags, 0600);
    if (fd >= 0) {
        size_t len = 0;
        while (msg[len] != '\0' && len < 512) ++len;
        if (len > 0) (void)write(fd, msg, len);
        (void)write(fd, "\n", 1);
        close(fd);
    }
}

static void ps2_trace_stage(const char *stage, bool truncate = false) {
    if (stage) {
        size_t i = 0;
        while (stage[i] != '\0' && i < sizeof(g_last_trace_stage) - 1) {
            g_last_trace_stage[i] = stage[i];
            ++i;
        }
        g_last_trace_stage[i] = '\0';
    }
    if (g_is_play_ps2_core.load(std::memory_order_relaxed) || truncate) {
        ps2_trace_write_raw(stage, truncate);
    }
}

static void ps2_crash_signal_handler(int sig, siginfo_t *info, void *uctx) {
    if (g_is_play_ps2_core.load(std::memory_order_relaxed) && g_boot_trace_path_buf[0] != '\0') {
        const int fd = open(g_boot_trace_path_buf, O_WRONLY | O_CREAT | O_APPEND, 0600);
        if (fd >= 0) {
            const char *sigName = (sig == SIGABRT) ? "CRASH_SIGNAL=SIGABRT" :
                                  (sig == SIGBUS)  ? "CRASH_SIGNAL=SIGBUS"  : "CRASH_SIGNAL=OTHER";
            size_t slen = 0;
            while (sigName[slen] != '\0') ++slen;
            (void)write(fd, sigName, slen);
            (void)write(fd, " LAST_STAGE=", 12);
            size_t tlen = 0;
            while (g_last_trace_stage[tlen] != '\0' && tlen < sizeof(g_last_trace_stage)) ++tlen;
            (void)write(fd, g_last_trace_stage, tlen);
            (void)write(fd, "\n", 1);
            close(fd);
        }
    }
    const struct sigaction &prev = (sig == SIGABRT) ? g_prev_sigabrt : g_prev_sigbus;
    if (prev.sa_flags & SA_SIGINFO) {
        if (prev.sa_sigaction) { prev.sa_sigaction(sig, info, uctx); return; }
    } else if (prev.sa_handler != SIG_DFL && prev.sa_handler != SIG_IGN && prev.sa_handler != nullptr) {
        prev.sa_handler(sig);
        return;
    }
    signal(sig, SIG_DFL);
    raise(sig);
}

static void ps2_install_crash_handlers_once() {
    bool expected = false;
    if (!g_crash_handlers_installed.compare_exchange_strong(expected, true)) return;
    struct sigaction sa{};
    sa.sa_sigaction = ps2_crash_signal_handler;
    sa.sa_flags = SA_SIGINFO;
    sigemptyset(&sa.sa_mask);
    // Intentionally leave SIGSEGV untouched because Play! CEeExecutor installs its own SIGSEGV handler
    sigaction(SIGABRT, &sa, &g_prev_sigabrt);
    sigaction(SIGBUS, &sa, &g_prev_sigbus);
}
static void *g_gles3_dl_handle = nullptr;
static float g_core_aspect_ratio = 0.0f;
static unsigned g_hw_expected_w = 0;
static unsigned g_hw_expected_h = 0;
static std::atomic<int> g_video_quality_mode{0}; // 0=Standard, 1=HD Sharp 2x, 2=Ultra Scale2x / High-Res
static std::atomic<int> g_psp_res_scale{0}; // 0=follow video quality, 1..4 = explicit 1x..4x PSP res
static std::atomic<int> g_psp_frameskip{0}; // 0..3
static std::atomic<int> g_psp_aniso{4}; // 0, 2, 4, 8, 16
static std::atomic<int> g_psp_tex_scale{1}; // 1=off, 2=2x, 3=3x
static std::atomic<bool> g_fill_screen_mode{false}; // true = edge-to-edge zero black bars in fullscreen landscape
static std::atomic<bool> g_core_vars_updated{false};
static std::vector<uint32_t> g_src_rgba_scratch;

static int resolve_effective_psp_scale() {
    const int explicitScale = g_psp_res_scale.load(std::memory_order_relaxed);
    if (explicitScale >= 1 && explicitScale <= 4) return explicitScale;
    const int qm = g_video_quality_mode.load(std::memory_order_relaxed);
    return (qm >= 2) ? 3 : ((qm == 1) ? 2 : 1);
}

static int resolve_effective_play_scale() {
    // Keep Play! PS2 at native 1x in Standard & HD to avoid 4x VRAM/GPU stalls & ANR on heavy games like PES 2010
    const int qm = g_video_quality_mode.load(std::memory_order_relaxed);
    return (qm >= 2) ? 2 : 1;
}

static const char *psp_resolution_str(int scale) {
    switch (scale) {
        case 4: return "1920x1088";
        case 3: return "1440x816";
        case 2: return "960x544";
        default: return "480x272";
    }
}

static const char *psp_frameskip_str(int fs) {
    switch (fs) {
        case 3: return "3";
        case 2: return "2";
        case 1: return "1";
        default: return "0";
    }
}

static const char *psp_aniso_str(int aniso) {
    switch (aniso) {
        case 16: return "16";
        case 8: return "8";
        case 4: return "4";
        case 2: return "2";
        default: return "off";
    }
}

static const char *psp_tex_scale_str(int texScale) {
    switch (texScale) {
        case 3: return "3";
        case 2: return "2";
        default: return "off";
    }
}
static std::atomic<uint16_t> g_p1_input_mask{0};
static std::atomic<uint16_t> g_p2_input_mask{0};
// Nintendo DS touchscreen / stylus pointer (libretro normalized range: -32767..+32767)
static std::atomic<int16_t> g_pointer_x{0};
static std::atomic<int16_t> g_pointer_y{0};
static std::atomic<bool> g_pointer_pressed{false};
// Rendered viewport bounds for exact touch coordinate conversion (HW vs SW surface)
static std::atomic<bool> g_last_render_is_hw{false};
static std::atomic<int> g_last_hw_surf_w{0};
static std::atomic<int> g_last_hw_surf_h{0};
static std::atomic<int> g_last_hw_dst_x{0};
static std::atomic<int> g_last_hw_dst_y{0};
static std::atomic<int> g_last_hw_dst_w{0};
static std::atomic<int> g_last_hw_dst_h{0};
// Nintendo DS live runtime configuration (melonDS + DeSmuME)
// Layout: 0=Top/Bottom, 1=Left/Right, 2=Hybrid Top, 3=Hybrid Bottom, 4=Top Only, 5=Bottom Only, 6=Bottom/Top, 7=Right/Left
static std::atomic<int> g_nds_layout_mode{0};
static std::atomic<int> g_nds_screen_gap{0};
static std::atomic<int> g_nds_console_mode{0}; // 0=DS, 1=DSi
static std::atomic<bool> g_nds_mic_blow{false};
static std::atomic<bool> g_nds_lid_closed{false};
static std::atomic<bool> g_nds_has_external_bios{false};

static const char *melonds_layout_str(int mode) {
    switch (mode) {
        case 1: return "Left/Right";
        case 2: return "Hybrid Top";
        case 3: return "Hybrid Bottom";
        case 4: return "Top Only";
        case 5: return "Bottom Only";
        case 6: return "Bottom/Top";
        case 7: return "Right/Left";
        default: return "Top/Bottom";
    }
}

static const char *desmume_layout_str(int mode) {
    switch (mode) {
        case 1: return "left/right";
        case 2: return "hybrid/top";
        case 3: return "hybrid/bottom";
        case 4: return "top only";
        case 5: return "bottom only";
        case 6: return "bottom/top";
        case 7: return "right/left";
        default: return "top/bottom";
    }
}

static const char *nds_gap_str(int gap) {
    if (gap >= 90) return "90";
    if (gap >= 64) return "64";
    if (gap >= 32) return "32";
    if (gap >= 16) return "16";
    return "0";
}

static double g_core_sample_rate = 44100.0;
static std::atomic<double> g_core_fps{60.0};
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
static int g_egl_context_version = 3;
static GLuint g_hw_fbo = 0;
static GLuint g_hw_fbo_tex = 0;
static GLuint g_hw_depth_rb = 0;
static GLuint g_hw_stencil_rb = 0;
static unsigned g_hw_fbo_w = 0;
static unsigned g_hw_fbo_h = 0;
static GLuint g_blit_prog = 0;
static GLuint g_blit_vbo = 0;
static GLuint g_blit_vao = 0;
static GLint g_blit_tex_loc = -1;
static std::vector<uint8_t> g_hw_readback_rgba;

static void update_core_geometry(const retro_game_geometry *geom) {
    if (!geom) return;
    if (g_is_psp_core) {
        g_core_aspect_ratio = 480.0f / 272.0f;
    } else if (geom->aspect_ratio > 0.1f && geom->aspect_ratio < 5.0f) {
        g_core_aspect_ratio = geom->aspect_ratio;
    } else if (geom->base_width > 0 && geom->base_height > 0 && g_core_aspect_ratio <= 0.1f) {
        g_core_aspect_ratio = static_cast<float>(geom->base_width) / static_cast<float>(geom->base_height);
    }
    if (geom->max_width > g_hw_expected_w) g_hw_expected_w = geom->max_width;
    if (geom->max_height > g_hw_expected_h) g_hw_expected_h = geom->max_height;
    if (geom->base_width > g_hw_expected_w) g_hw_expected_w = geom->base_width;
    if (geom->base_height > g_hw_expected_h) g_hw_expected_h = geom->base_height;
}

static void hw_destroy_fbo() {
    if (g_hw_fbo != 0) {
        glDeleteFramebuffers(1, &g_hw_fbo);
        g_hw_fbo = 0;
    }
    if (g_hw_fbo_tex != 0) {
        glDeleteTextures(1, &g_hw_fbo_tex);
        g_hw_fbo_tex = 0;
    }
    if (g_hw_depth_rb != 0) {
        glDeleteRenderbuffers(1, &g_hw_depth_rb);
        g_hw_depth_rb = 0;
    }
    if (g_hw_stencil_rb != 0) {
        glDeleteRenderbuffers(1, &g_hw_stencil_rb);
        g_hw_stencil_rb = 0;
    }
    g_hw_fbo_w = 0;
    g_hw_fbo_h = 0;
}

static void hw_destroy_blit_resources() {
    if (g_blit_vao != 0 && g_egl_context_version >= 3) {
        glDeleteVertexArrays(1, &g_blit_vao);
    }
    g_blit_vao = 0;
    if (g_blit_vbo != 0) {
        glDeleteBuffers(1, &g_blit_vbo);
        g_blit_vbo = 0;
    }
    if (g_blit_prog != 0) {
        glDeleteProgram(g_blit_prog);
        g_blit_prog = 0;
    }
    g_blit_tex_loc = -1;
}

static GLuint hw_compile_shader(GLenum type, const char *src) {
    GLuint sh = glCreateShader(type);
    if (sh == 0) return 0;
    glShaderSource(sh, 1, &src, nullptr);
    glCompileShader(sh);
    GLint ok = GL_FALSE;
    glGetShaderiv(sh, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char logBuf[512] = {};
        glGetShaderInfoLog(sh, sizeof(logBuf), nullptr, logBuf);
        LOGE("HW blit shader compile error: %s", logBuf);
        glDeleteShader(sh);
        return 0;
    }
    return sh;
}

static bool hw_ensure_blit_resources() {
    if (g_blit_prog != 0 && g_blit_vbo != 0) {
        return true;
    }
    hw_destroy_blit_resources();

    static const char *kVertSrc =
        "attribute vec2 aPos;\n"
        "attribute vec2 aUv;\n"
        "varying vec2 vUv;\n"
        "void main() {\n"
        "  vUv = aUv;\n"
        "  gl_Position = vec4(aPos, 0.0, 1.0);\n"
        "}\n";
    static const char *kFragSrc =
        "precision mediump float;\n"
        "varying vec2 vUv;\n"
        "uniform sampler2D uTex;\n"
        "void main() {\n"
        "  vec4 c = texture2D(uTex, vUv);\n"
        "  gl_FragColor = vec4(c.rgb, 1.0);\n"
        "}\n";

    GLuint vs = hw_compile_shader(GL_VERTEX_SHADER, kVertSrc);
    GLuint fs = hw_compile_shader(GL_FRAGMENT_SHADER, kFragSrc);
    if (vs == 0 || fs == 0) {
        if (vs) glDeleteShader(vs);
        if (fs) glDeleteShader(fs);
        return false;
    }

    GLuint prog = glCreateProgram();
    glAttachShader(prog, vs);
    glAttachShader(prog, fs);
    glBindAttribLocation(prog, 0, "aPos");
    glBindAttribLocation(prog, 1, "aUv");
    glLinkProgram(prog);
    glDeleteShader(vs);
    glDeleteShader(fs);

    GLint linked = GL_FALSE;
    glGetProgramiv(prog, GL_LINK_STATUS, &linked);
    if (!linked) {
        char logBuf[512] = {};
        glGetProgramInfoLog(prog, sizeof(logBuf), nullptr, logBuf);
        LOGE("HW blit program link error: %s", logBuf);
        glDeleteProgram(prog);
        return false;
    }

    g_blit_prog = prog;
    g_blit_tex_loc = glGetUniformLocation(g_blit_prog, "uTex");

    GLint prevArrBuf = 0;
    glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &prevArrBuf);
    glGenBuffers(1, &g_blit_vbo);
    glBindBuffer(GL_ARRAY_BUFFER, g_blit_vbo);
    const float initVerts[16] = {
        -1.f, -1.f, 0.f, 0.f,
         1.f, -1.f, 1.f, 0.f,
        -1.f,  1.f, 0.f, 1.f,
         1.f,  1.f, 1.f, 1.f
    };
    glBufferData(GL_ARRAY_BUFFER, sizeof(initVerts), initVerts, GL_DYNAMIC_DRAW);

    if (g_egl_context_version >= 3) {
        GLint prevVao = 0;
        glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &prevVao);
        glGenVertexArrays(1, &g_blit_vao);
        glBindVertexArray(g_blit_vao);
        glBindBuffer(GL_ARRAY_BUFFER, g_blit_vbo);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), reinterpret_cast<const void *>(0));
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), reinterpret_cast<const void *>(2 * sizeof(float)));
        glBindVertexArray(static_cast<GLuint>(prevVao));
    }
    glBindBuffer(GL_ARRAY_BUFFER, static_cast<GLuint>(prevArrBuf));
    LOGI("HW universal blit shader ready (GLES %d.0)", g_egl_context_version);
    return true;
}

static void hw_compute_desired_fbo_size(unsigned reqW, unsigned reqH, unsigned &outW, unsigned &outH) {
    unsigned targetW = std::max({ reqW, g_hw_expected_w, g_hw_fbo_w, 640u });
    unsigned targetH = std::max({ reqH, g_hw_expected_h, g_hw_fbo_h, 480u });
    if (g_is_psp_core) {
        const int qm = g_video_quality_mode.load(std::memory_order_relaxed);
        const unsigned pspW = (qm >= 2) ? 1440u : ((qm == 1) ? 960u : 480u);
        const unsigned pspH = (qm >= 2) ? 816u : ((qm == 1) ? 544u : 272u);
        targetW = std::max(targetW, pspW);
        targetH = std::max(targetH, pspH);
    } else if (g_is_play_ps2_core.load(std::memory_order_relaxed)) {
        const unsigned playScale = static_cast<unsigned>(resolve_effective_play_scale());
        targetW = std::max(targetW, 640u * playScale);
        targetH = std::max(targetH, 512u * playScale); // Fits both NTSC 640x448 and PAL 640x512 (PES 2010)
    }
    GLint maxTex = 2048;
    GLint maxRb = 2048;
    glGetIntegerv(GL_MAX_TEXTURE_SIZE, &maxTex);
    glGetIntegerv(GL_MAX_RENDERBUFFER_SIZE, &maxRb);
    const unsigned cap = static_cast<unsigned>(std::max(1024, std::min({ maxTex, maxRb, 2560 })));
    outW = std::min(targetW, cap);
    outH = std::min(targetH, cap);
}

static bool hw_ensure_fbo(unsigned reqW, unsigned reqH) {
    unsigned targetW = 0, targetH = 0;
    hw_compute_desired_fbo_size(reqW, reqH, targetW, targetH);
    if (g_hw_fbo != 0 && glIsFramebuffer(g_hw_fbo) && g_hw_fbo_w >= targetW && g_hw_fbo_h >= targetH) {
        return true;
    }

    GLint prevFbo = 0, prevTex = 0, prevRb = 0;
    glGetIntegerv(GL_FRAMEBUFFER_BINDING, &prevFbo);
    glGetIntegerv(GL_TEXTURE_BINDING_2D, &prevTex);
    glGetIntegerv(GL_RENDERBUFFER_BINDING, &prevRb);

    hw_destroy_fbo();

    glGenTextures(1, &g_hw_fbo_tex);
    glBindTexture(GL_TEXTURE_2D, g_hw_fbo_tex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    // Use unsized GL_RGBA for maximum compatibility across both GLES 2.0 and GLES 3.0 drivers
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, static_cast<GLsizei>(targetW), static_cast<GLsizei>(targetH), 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);

    glGenFramebuffers(1, &g_hw_fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, g_hw_fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, g_hw_fbo_tex, 0);

    if (g_hw_render_cb.depth || g_hw_render_cb.stencil) {
        glGenRenderbuffers(1, &g_hw_depth_rb);
        glBindRenderbuffer(GL_RENDERBUFFER, g_hw_depth_rb);
        if (g_hw_render_cb.stencil && g_egl_context_version >= 3) {
            glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, static_cast<GLsizei>(targetW), static_cast<GLsizei>(targetH));
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, g_hw_depth_rb);
        } else {
            const GLenum depthFmt = (g_egl_context_version >= 3) ? GL_DEPTH_COMPONENT24 : GL_DEPTH_COMPONENT16;
            glRenderbufferStorage(GL_RENDERBUFFER, depthFmt, static_cast<GLsizei>(targetW), static_cast<GLsizei>(targetH));
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, g_hw_depth_rb);
        }
    }

    GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (status != GL_FRAMEBUFFER_COMPLETE && g_hw_depth_rb != 0) {
        LOGW("HW FBO incomplete (0x%x) — retrying with DEPTH_COMPONENT16", status);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, 0);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, 0);
        glBindRenderbuffer(GL_RENDERBUFFER, g_hw_depth_rb);
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT16, static_cast<GLsizei>(targetW), static_cast<GLsizei>(targetH));
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, g_hw_depth_rb);
        status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    }

    if (status != GL_FRAMEBUFFER_COMPLETE) {
        LOGE("HW FBO creation failed: 0x%x (%ux%u)", status, targetW, targetH);
        hw_destroy_fbo();
        glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(prevFbo));
        glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(prevTex));
        glBindRenderbuffer(GL_RENDERBUFFER, static_cast<GLuint>(prevRb));
        return false;
    }

    g_hw_fbo_w = targetW;
    g_hw_fbo_h = targetH;

    // Clear new FBO cleanly to black
    const GLboolean prevScissor = glIsEnabled(GL_SCISSOR_TEST);
    GLboolean prevMask[4] = { GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE };
    glGetBooleanv(GL_COLOR_WRITEMASK, prevMask);
    GLfloat prevClear[4] = { 0.f, 0.f, 0.f, 1.f };
    glGetFloatv(GL_COLOR_CLEAR_VALUE, prevClear);
    glDisable(GL_SCISSOR_TEST);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT | ((g_hw_render_cb.depth || g_hw_render_cb.stencil) ? GL_DEPTH_BUFFER_BIT : 0));
    glClearColor(prevClear[0], prevClear[1], prevClear[2], prevClear[3]);
    glColorMask(prevMask[0], prevMask[1], prevMask[2], prevMask[3]);
    if (prevScissor) glEnable(GL_SCISSOR_TEST);

    glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(prevFbo));
    glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(prevTex));
    glBindRenderbuffer(GL_RENDERBUFFER, static_cast<GLuint>(prevRb));
    LOGI("HW offscreen FBO ready: %ux%u (id=%u)", g_hw_fbo_w, g_hw_fbo_h, g_hw_fbo);
    return true;
}

static uintptr_t hw_get_current_framebuffer_cb(void) {
    return (g_blit_prog != 0 && g_blit_vbo != 0) ? static_cast<uintptr_t>(g_hw_fbo) : 0;
}

static retro_proc_address_t hw_get_proc_address_cb(const char *sym) {
    if (!sym || !sym[0]) return nullptr;
    __eglMustCastToProperFunctionPointerType proc = eglGetProcAddress(sym);
    if (proc) return reinterpret_cast<retro_proc_address_t>(proc);
    if (!g_gles3_dl_handle) {
        g_gles3_dl_handle = dlopen("libGLESv3.so", RTLD_LAZY | RTLD_LOCAL);
    }
    if (g_gles3_dl_handle) {
        void *ds = dlsym(g_gles3_dl_handle, sym);
        if (ds) return reinterpret_cast<retro_proc_address_t>(ds);
    }
    void *fallback = dlsym(RTLD_DEFAULT, sym);
    return reinterpret_cast<retro_proc_address_t>(fallback);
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
    if (g_egl_display != EGL_NO_DISPLAY && g_egl_context != EGL_NO_CONTEXT) {
        EGLSurface tmp = (g_egl_surface != EGL_NO_SURFACE) ? g_egl_surface : g_egl_pbuffer;
        const bool madeCurrent = (tmp != EGL_NO_SURFACE) &&
            (eglGetCurrentContext() == g_egl_context || eglMakeCurrent(g_egl_display, tmp, tmp, g_egl_context));
        if (madeCurrent) {
            if (g_hw_render_requested && g_hw_render_cb.context_destroy) {
                g_hw_render_cb.context_destroy();
            }
            hw_destroy_blit_resources();
            hw_destroy_fbo();
        } else {
            LOGW("hw_destroy_egl: eglMakeCurrent failed (0x%x); skipping GL teardown on unowned thread", eglGetError());
        }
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
    g_egl_context_version = 3;
    g_hw_fbo = 0;
    g_hw_fbo_tex = 0;
    g_hw_depth_rb = 0;
    g_hw_stencil_rb = 0;
    g_hw_fbo_w = 0;
    g_hw_fbo_h = 0;
    g_blit_prog = 0;
    g_blit_vbo = 0;
    g_blit_vao = 0;
    g_blit_tex_loc = -1;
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

        const bool isPlayPs2 = g_is_play_ps2_core.load(std::memory_order_relaxed);
        EGLint ctxClientVer = wantGles3 ? 3 : 2;
        EGLint ctxAttribs[] = { EGL_CONTEXT_CLIENT_VERSION, ctxClientVer, EGL_NONE };
        g_egl_context = eglCreateContext(g_egl_display, g_egl_config, EGL_NO_CONTEXT, ctxAttribs);
        if (g_egl_context == EGL_NO_CONTEXT && ctxClientVer == 3 && !isPlayPs2) {
            ctxAttribs[1] = 2;
            g_egl_context = eglCreateContext(g_egl_display, g_egl_config, EGL_NO_CONTEXT, ctxAttribs);
        }
        if (g_egl_context == EGL_NO_CONTEXT) {
            if (isPlayPs2 && ctxClientVer == 3) {
                set_error("محاكي PS2 (Play!) يتطلب دعم OpenGL ES 3.0 على هذا الجهاز");
            }
            LOGE("eglCreateContext failed: 0x%x (wantVer=%d play=%d)", eglGetError(), ctxClientVer, isPlayPs2 ? 1 : 0);
            return false;
        }
        g_egl_context_version = ctxAttribs[1];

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

    if (g_egl_surface != EGL_NO_SURFACE) {
        eglQuerySurface(g_egl_display, g_egl_surface, EGL_WIDTH, &g_egl_surface_w);
        eglQuerySurface(g_egl_display, g_egl_surface, EGL_HEIGHT, &g_egl_surface_h);
    }

    // Ensure universal blit shader & offscreen FBO are ready (falls back cleanly to FB 0 if either fails)
    const bool blitReady = hw_ensure_blit_resources();
    const bool fboReady = blitReady && hw_ensure_fbo(g_hw_expected_w, g_hw_expected_h);

    if (g_hw_context_needs_reset) {
        g_hw_context_needs_reset = false;
        g_play_frames_since_reset.store(0, std::memory_order_relaxed);
        if (g_hw_render_cb.context_reset) {
            LOGI("Invoking HW core context_reset() (GLES %d.0, fbo=%u)", g_egl_context_version, fboReady ? g_hw_fbo : 0u);
            ps2_trace_stage("STAGE=context_reset_START");
            try {
                g_hw_render_cb.context_reset();
                ps2_trace_stage("STAGE=context_reset_OK");
            } catch (...) {
                ps2_trace_stage("STAGE=context_reset_THREW");
                g_core_fatal_error.store(true, std::memory_order_release);
                set_error("فشل تهيئة رسوميات PS2 (OpenGL ES 3.0) داخل النواة — قد يكون معالج الرسوميات في هذا الهاتف غير متوافق مع Play!");
                return false;
            }
        }
    }
    glBindFramebuffer(GL_FRAMEBUFFER, fboReady ? g_hw_fbo : 0);
    return true;
}

static void capture_hw_mirror_frame_if_needed(unsigned frameW, unsigned frameH) {
    if (!g_mirror_capture_enabled.load(std::memory_order_relaxed)) return;
    if (g_hw_fbo == 0 || frameW == 0 || frameH == 0) return;
    const bool isPlayPs2 = g_is_play_ps2_core.load(std::memory_order_relaxed);
    if (isPlayPs2 && g_play_frames_since_reset.load(std::memory_order_relaxed) < 15u) return;
    const uint64_t nowMs = static_cast<uint64_t>(
        std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now().time_since_epoch()).count());
    const uint64_t minIntervalMs = isPlayPs2 ? 750ULL : 220ULL;
    uint64_t prevMs = g_mirror_last_capture_ms.load(std::memory_order_relaxed);
    if (nowMs - prevMs < minIntervalMs) return;
    if (!g_mirror_last_capture_ms.compare_exchange_weak(prevMs, nowMs)) return;

    const int srcW = static_cast<int>(std::min(frameW, g_hw_fbo_w));
    const int srcH = static_cast<int>(std::min(frameH, g_hw_fbo_h));
    if (srcW <= 0 || srcH <= 0) return;
    const size_t needed = static_cast<size_t>(srcW) * static_cast<size_t>(srcH) * 4;
    if (needed > 16 * 1024 * 1024) return;
    g_hw_readback_rgba.resize(needed);

    GLint prevFbo = 0, prevReadFbo = 0, prevDrawFbo = 0, prevPackAlign = 4;
    if (g_egl_context_version >= 3) {
        glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &prevReadFbo);
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &prevDrawFbo);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, g_hw_fbo);
    } else {
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &prevFbo);
        glBindFramebuffer(GL_FRAMEBUFFER, g_hw_fbo);
    }
    glGetIntegerv(GL_PACK_ALIGNMENT, &prevPackAlign);
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glReadPixels(0, 0, srcW, srcH, GL_RGBA, GL_UNSIGNED_BYTE, g_hw_readback_rgba.data());
    glPixelStorei(GL_PACK_ALIGNMENT, prevPackAlign);
    if (g_egl_context_version >= 3) {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, static_cast<GLuint>(prevReadFbo));
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, static_cast<GLuint>(prevDrawFbo));
    } else {
        glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(prevFbo));
    }

    const unsigned dstW = std::min(static_cast<unsigned>(srcW), 320u);
    const unsigned dstH = std::max(1u, std::min(240u, static_cast<unsigned>((static_cast<uint64_t>(srcH) * dstW) / std::max(1, srcW))));
    std::lock_guard<std::mutex> mLock(g_mirror_mutex);
    g_mirror_rgb565.resize(static_cast<size_t>(dstW) * dstH);
    g_mirror_w = dstW;
    g_mirror_h = dstH;
    const bool flipY = g_hw_render_cb.bottom_left_origin;
    for (unsigned y = 0; y < dstH; ++y) {
        const unsigned rawY = (y * static_cast<unsigned>(srcH)) / dstH;
        const unsigned sy = flipY ? (static_cast<unsigned>(srcH - 1) - rawY) : rawY;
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

static void hw_blit_fbo_to_window_surface(unsigned frameW, unsigned frameH) {
    if (g_egl_display == EGL_NO_DISPLAY || g_egl_surface == EGL_NO_SURFACE) return;

    // Fallback: if offscreen FBO / shader isn't active, core drew straight to FB 0 — just present it
    if (g_hw_fbo == 0 || g_hw_fbo_tex == 0 || g_blit_prog == 0 || g_blit_vbo == 0) {
        eglSwapBuffers(g_egl_display, g_egl_surface);
        return;
    }

    int surfW = 0, surfH = 0;
    eglQuerySurface(g_egl_display, g_egl_surface, EGL_WIDTH, &surfW);
    eglQuerySurface(g_egl_display, g_egl_surface, EGL_HEIGHT, &surfH);
    if (surfW <= 0 || surfH <= 0) return;
    g_egl_surface_w = surfW;
    g_egl_surface_h = surfH;

    // Grow FBO on the next frame if core suddenly bumped its render dimensions
    if (frameW > g_hw_expected_w) g_hw_expected_w = frameW;
    if (frameH > g_hw_expected_h) g_hw_expected_h = frameH;

    const int srcW = static_cast<int>(std::min(frameW, g_hw_fbo_w));
    const int srcH = static_cast<int>(std::min(frameH, g_hw_fbo_h));
    if (srcW <= 0 || srcH <= 0) return;

    capture_hw_mirror_frame_if_needed(static_cast<unsigned>(srcW), static_cast<unsigned>(srcH));

    // Exact aspect-ratio fit inside the real-time EGL window surface (zero cropping at ANY resolution!)
    float targetAspect = g_core_aspect_ratio;
    if (targetAspect <= 0.1f || targetAspect > 4.0f) {
        targetAspect = g_is_psp_core
            ? (480.0f / 272.0f)
            : (static_cast<float>(srcW) / static_cast<float>(std::max(1, srcH)));
    }
    const float surfAspect = static_cast<float>(surfW) / static_cast<float>(std::max(1, surfH));
    int dstW = surfW;
    int dstH = surfH;
    int dstX = 0;
    int dstY = 0;
    if (!g_fill_screen_mode.load(std::memory_order_relaxed)) {
        if (surfAspect > targetAspect) {
            dstH = surfH;
            dstW = std::max(1, std::min(surfW, static_cast<int>(std::lround(static_cast<double>(surfH) * targetAspect))));
        } else {
            dstW = surfW;
            dstH = std::max(1, std::min(surfH, static_cast<int>(std::lround(static_cast<double>(surfW) / targetAspect))));
        }
        dstX = (surfW - dstW) / 2;
        dstY = (surfH - dstH) / 2;
    }
    g_last_render_is_hw.store(true, std::memory_order_relaxed);
    g_last_hw_surf_w.store(surfW, std::memory_order_relaxed);
    g_last_hw_surf_h.store(surfH, std::memory_order_relaxed);
    g_last_hw_dst_x.store(dstX, std::memory_order_relaxed);
    g_last_hw_dst_y.store(dstY, std::memory_order_relaxed);
    g_last_hw_dst_w.store(dstW, std::memory_order_relaxed);
    g_last_hw_dst_h.store(dstH, std::memory_order_relaxed);

    // Save core GL state completely (preserves separate GL_READ/DRAW_FRAMEBUFFER on GLES 3.0 for Play! glBlitFramebuffer)
    GLint prevFbo = 0, prevReadFbo = 0, prevDrawFbo = 0, prevProg = 0, prevActiveTex = GL_TEXTURE0, prevTex0 = 0, prevArrBuf = 0, prevVao = 0;
    GLint prevViewport[4] = { 0, 0, surfW, surfH };
    if (g_egl_context_version >= 3) {
        glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &prevReadFbo);
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &prevDrawFbo);
        glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &prevVao);
    } else {
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &prevFbo);
    }
    glGetIntegerv(GL_CURRENT_PROGRAM, &prevProg);
    glGetIntegerv(GL_VIEWPORT, prevViewport);
    glGetIntegerv(GL_ACTIVE_TEXTURE, &prevActiveTex);
    glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &prevArrBuf);
    const GLboolean prevScissor = glIsEnabled(GL_SCISSOR_TEST);
    const GLboolean prevDepth = glIsEnabled(GL_DEPTH_TEST);
    const GLboolean prevStencil = glIsEnabled(GL_STENCIL_TEST);
    const GLboolean prevBlend = glIsEnabled(GL_BLEND);
    const GLboolean prevCull = glIsEnabled(GL_CULL_FACE);
    const GLboolean prevDither = glIsEnabled(GL_DITHER);
    GLboolean prevMask[4] = { GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE };
    glGetBooleanv(GL_COLOR_WRITEMASK, prevMask);
    GLfloat prevClear[4] = { 0.f, 0.f, 0.f, 1.f };
    glGetFloatv(GL_COLOR_CLEAR_VALUE, prevClear);

    // Draw universal textured quad from g_hw_fbo_tex -> screen framebuffer 0
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_STENCIL_TEST);
    glDisable(GL_BLEND);
    glDisable(GL_CULL_FACE);
    glDisable(GL_DITHER);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);

    glViewport(0, 0, surfW, surfH);
    glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);

    glViewport(dstX, dstY, dstW, dstH);
    glUseProgram(g_blit_prog);
    glActiveTexture(GL_TEXTURE0);
    glGetIntegerv(GL_TEXTURE_BINDING_2D, &prevTex0);
    glBindTexture(GL_TEXTURE_2D, g_hw_fbo_tex);
    if (g_blit_tex_loc >= 0) glUniform1i(g_blit_tex_loc, 0);

    const float uMax = std::clamp(static_cast<float>(srcW) / static_cast<float>(g_hw_fbo_w), 0.0f, 1.0f);
    const float vMax = std::clamp(static_cast<float>(srcH) / static_cast<float>(g_hw_fbo_h), 0.0f, 1.0f);
    const float vBottom = g_hw_render_cb.bottom_left_origin ? 0.0f : vMax;
    const float vTop = g_hw_render_cb.bottom_left_origin ? vMax : 0.0f;
    const float verts[16] = {
        -1.f, -1.f, 0.0f, vBottom,
         1.f, -1.f, uMax, vBottom,
        -1.f,  1.f, 0.0f, vTop,
         1.f,  1.f, uMax, vTop
    };

    if (g_egl_context_version >= 3 && g_blit_vao != 0) {
        glBindVertexArray(g_blit_vao);
        glBindBuffer(GL_ARRAY_BUFFER, g_blit_vbo);
        glBufferSubData(GL_ARRAY_BUFFER, 0, sizeof(verts), verts);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glBindVertexArray(static_cast<GLuint>(prevVao));
    } else {
        GLint prevEn0 = 0, prevEn1 = 0;
        glGetVertexAttribiv(0, GL_VERTEX_ATTRIB_ARRAY_ENABLED, &prevEn0);
        glGetVertexAttribiv(1, GL_VERTEX_ATTRIB_ARRAY_ENABLED, &prevEn1);
        glBindBuffer(GL_ARRAY_BUFFER, g_blit_vbo);
        glBufferSubData(GL_ARRAY_BUFFER, 0, sizeof(verts), verts);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), reinterpret_cast<const void *>(0));
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), reinterpret_cast<const void *>(2 * sizeof(float)));
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        if (!prevEn0) glDisableVertexAttribArray(0);
        if (!prevEn1) glDisableVertexAttribArray(1);
    }

    // Restore core GL state completely
    glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(prevTex0));
    glActiveTexture(static_cast<GLenum>(prevActiveTex));
    glBindBuffer(GL_ARRAY_BUFFER, static_cast<GLuint>(prevArrBuf));
    glUseProgram(static_cast<GLuint>(prevProg));
    glViewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3]);
    glClearColor(prevClear[0], prevClear[1], prevClear[2], prevClear[3]);
    glColorMask(prevMask[0], prevMask[1], prevMask[2], prevMask[3]);
    if (prevScissor) glEnable(GL_SCISSOR_TEST);
    if (prevDepth) glEnable(GL_DEPTH_TEST);
    if (prevStencil) glEnable(GL_STENCIL_TEST);
    if (prevBlend) glEnable(GL_BLEND);
    if (prevCull) glEnable(GL_CULL_FACE);
    if (prevDither) glEnable(GL_DITHER);
    if (g_egl_context_version >= 3) {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, static_cast<GLuint>(prevReadFbo));
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, static_cast<GLuint>(prevDrawFbo));
    } else {
        glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(prevFbo));
    }

    eglSwapBuffers(g_egl_display, g_egl_surface);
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
        hw_blit_fbo_to_window_surface(width, height);
        return;
    }

    // Always update live mirror buffer when enabled (works even on FLAG_SECURE or detached surface)
    capture_mirror_frame_if_needed(data, width, height, pitch);

    std::lock_guard<std::mutex> lock(g_window_mutex);
    if (!g_native_window) return;

    const int qualityMode = g_video_quality_mode.load(std::memory_order_relaxed);
    const bool useSoftwareUpscale2x = (qualityMode >= 1) && (width <= 640 && height <= 480);
    const bool useInPlaceEnhance = (qualityMode >= 1) && !useSoftwareUpscale2x;
    const unsigned outW = useSoftwareUpscale2x ? (width * 2u) : width;
    const unsigned outH = useSoftwareUpscale2x ? (height * 2u) : height;

    const int32_t desiredFormat = (useSoftwareUpscale2x || useInPlaceEnhance)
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
    g_last_render_is_hw.store(false, std::memory_order_relaxed);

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

    // Smart HD / Ultra Image Upscaling Engine for ALL software cores (Sega, PS1, SNES, NES, GBA, Arcade, NDS)
    if ((useSoftwareUpscale2x || useInPlaceEnhance) && b.format == WINDOW_FORMAT_RGBA_8888 &&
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

        auto clamp255 = [](int v) -> uint32_t {
            return static_cast<uint32_t>(v < 0 ? 0 : (v > 255 ? 255 : v));
        };
        auto cdist = [](uint32_t a, uint32_t c) -> int {
            int dr = static_cast<int>(a & 0xFF) - static_cast<int>(c & 0xFF);
            int dg = static_cast<int>((a >> 8) & 0xFF) - static_cast<int>((c >> 8) & 0xFF);
            int db = static_cast<int>((a >> 16) & 0xFF) - static_cast<int>((c >> 16) & 0xFF);
            if (dr < 0) dr = -dr;
            if (dg < 0) dg = -dg;
            if (db < 0) db = -db;
            return dr + dg + db;
        };
        auto mix2 = [](uint32_t a, uint32_t c, int wA, int wC) -> uint32_t {
            const int denom = wA + wC;
            const uint32_t r = (static_cast<int>(a & 0xFF) * wA + static_cast<int>(c & 0xFF) * wC + (denom >> 1)) / denom;
            const uint32_t g = (static_cast<int>((a >> 8) & 0xFF) * wA + static_cast<int>((c >> 8) & 0xFF) * wC + (denom >> 1)) / denom;
            const uint32_t bv = (static_cast<int>((a >> 16) & 0xFF) * wA + static_cast<int>((c >> 16) & 0xFF) * wC + (denom >> 1)) / denom;
            return 0xFF000000u | (bv << 16) | (g << 8) | r;
        };
        auto mix4 = [](uint32_t a, uint32_t c, uint32_t d, uint32_t e, int wa, int wc, int wd, int we) -> uint32_t {
            const int denom = wa + wc + wd + we;
            const uint32_t r = (static_cast<int>(a & 0xFF) * wa + static_cast<int>(c & 0xFF) * wc +
                                static_cast<int>(d & 0xFF) * wd + static_cast<int>(e & 0xFF) * we + (denom >> 1)) / denom;
            const uint32_t g = (static_cast<int>((a >> 8) & 0xFF) * wa + static_cast<int>((c >> 8) & 0xFF) * wc +
                                static_cast<int>((d >> 8) & 0xFF) * wd + static_cast<int>((e >> 8) & 0xFF) * we + (denom >> 1)) / denom;
            const uint32_t bv = (static_cast<int>((a >> 16) & 0xFF) * wa + static_cast<int>((c >> 16) & 0xFF) * wc +
                                 static_cast<int>((d >> 16) & 0xFF) * wd + static_cast<int>((e >> 16) & 0xFF) * we + (denom >> 1)) / denom;
            return 0xFF000000u | (bv << 16) | (g << 8) | r;
        };
        // Contrast-Adaptive Sharpen + subtle vibrance/clarity pop (fixed-point integer math for 60fps!)
        auto casVibrance = [&](uint32_t e, uint32_t bpx, uint32_t dpx, uint32_t fpx, uint32_t hpx,
                               int sharpNum256, int satNum256, int contrastNum256) -> uint32_t {
            int er = static_cast<int>(e & 0xFF);
            int eg = static_cast<int>((e >> 8) & 0xFF);
            int eb = static_cast<int>((e >> 16) & 0xFF);
            int nr = (static_cast<int>(bpx & 0xFF) + static_cast<int>(dpx & 0xFF) +
                      static_cast<int>(fpx & 0xFF) + static_cast<int>(hpx & 0xFF)) >> 2;
            int ng = (static_cast<int>((bpx >> 8) & 0xFF) + static_cast<int>((dpx >> 8) & 0xFF) +
                      static_cast<int>((fpx >> 8) & 0xFF) + static_cast<int>((hpx >> 8) & 0xFF)) >> 2;
            int nb = (static_cast<int>((bpx >> 16) & 0xFF) + static_cast<int>((dpx >> 16) & 0xFF) +
                      static_cast<int>((fpx >> 16) & 0xFF) + static_cast<int>((hpx >> 16) & 0xFF)) >> 2;

            // Adaptive weight avoids haloing on extreme high-contrast edges
            int rr = er + (((er - nr) * sharpNum256) >> 8);
            int rg = eg + (((eg - ng) * sharpNum256) >> 8);
            int rb = eb + (((eb - nb) * sharpNum256) >> 8);

            // Subtle contrast around mid-gray (128)
            rr = 128 + (((rr - 128) * contrastNum256) >> 8);
            rg = 128 + (((rg - 128) * contrastNum256) >> 8);
            rb = 128 + (((rb - 128) * contrastNum256) >> 8);

            // Subtle saturation/vibrance boost using fast luma approximation
            int luma = (rr * 77 + rg * 150 + rb * 29) >> 8;
            rr = luma + (((rr - luma) * satNum256) >> 8);
            rg = luma + (((rg - luma) * satNum256) >> 8);
            rb = luma + (((rb - luma) * satNum256) >> 8);

            return 0xFF000000u | (clamp255(rb) << 16) | (clamp255(rg) << 8) | clamp255(rr);
        };

        const int sharpW = (qualityMode >= 2) ? 168 : 118;     // ~0.66 / ~0.46 CAS
        const int satW = (qualityMode >= 2) ? 292 : 276;       // +14% / +8% vibrance
        const int contrastW = (qualityMode >= 2) ? 272 : 266;  // +6% / +4% contrast

        if (useInPlaceEnhance) {
            for (unsigned y = 0; y < height; ++y) {
                const unsigned ym1 = (y > 0) ? (y - 1) : 0;
                const unsigned yp1 = (y + 1 < height) ? (y + 1) : (height - 1);
                const uint32_t *rowM = sp + static_cast<size_t>(y) * width;
                const uint32_t *rowU = sp + static_cast<size_t>(ym1) * width;
                const uint32_t *rowD = sp + static_cast<size_t>(yp1) * width;
                uint32_t *dstRow = dst + static_cast<size_t>(y) * dstStride;
                for (unsigned x = 0; x < width; ++x) {
                    const unsigned xm1 = (x > 0) ? (x - 1) : 0;
                    const unsigned xp1 = (x + 1 < width) ? (x + 1) : (width - 1);
                    dstRow[x] = casVibrance(rowM[x], rowU[x], rowM[xm1], rowM[xp1], rowD[x], sharpW, satW, contrastW);
                }
            }
            ANativeWindow_unlockAndPost(g_native_window);
            return;
        }

        const int fuzzyThreshold = 68; // Perceptual RGB Manhattan threshold for Sega/PS1 shaded sprites & 3D textures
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
                const uint32_t A = rowU[xm1];
                const uint32_t B = rowU[x];
                const uint32_t C = rowU[xp1];
                const uint32_t D = rowM[xm1];
                uint32_t E = rowM[x];
                const uint32_t F = rowM[xp1];
                const uint32_t G = rowD[xm1];
                const uint32_t H = rowD[x];
                const uint32_t I = rowD[xp1];
                const unsigned ox = x * 2u;

                if (qualityMode == 2) {
                    // Ultra HD+ 2x: Anti-dither checkerboard smoothing + perceptual fuzzy Scale2x + CAS + vibrance
                    const int dfDiff = cdist(D, F);
                    const int edDiff = cdist(E, D);
                    if (dfDiff < 26 && edDiff > 22 && edDiff < 145) {
                        // Gently melt Sega Genesis / PS1 checkerboard dithering patterns
                        E = mix2(E, mix2(D, F, 1, 1), 3, 2);
                    }
                    const uint32_t ec = casVibrance(E, B, D, F, H, sharpW, satW, contrastW);
                    uint32_t e0 = ec, e1 = ec, e2 = ec, e3 = ec;

                    const bool bhDiff = cdist(B, H) > fuzzyThreshold / 2;
                    const bool dfAreDiff = dfDiff > fuzzyThreshold / 2;
                    if (bhDiff && dfAreDiff) {
                        if (cdist(D, B) <= fuzzyThreshold) e0 = mix2(ec, casVibrance(mix2(D, B, 1, 1), B, D, F, H, 80, satW, contrastW), 1, 3);
                        else e0 = mix4(ec, D, B, A, 5, 2, 2, 1);

                        if (cdist(B, F) <= fuzzyThreshold) e1 = mix2(ec, casVibrance(mix2(B, F, 1, 1), B, D, F, H, 80, satW, contrastW), 1, 3);
                        else e1 = mix4(ec, F, B, C, 5, 2, 2, 1);

                        if (cdist(D, H) <= fuzzyThreshold) e2 = mix2(ec, casVibrance(mix2(D, H, 1, 1), B, D, F, H, 80, satW, contrastW), 1, 3);
                        else e2 = mix4(ec, D, H, G, 5, 2, 2, 1);

                        if (cdist(H, F) <= fuzzyThreshold) e3 = mix2(ec, casVibrance(mix2(H, F, 1, 1), B, D, F, H, 80, satW, contrastW), 1, 3);
                        else e3 = mix4(ec, F, H, I, 5, 2, 2, 1);
                    } else {
                        e0 = mix4(ec, D, B, A, 6, 1, 1, 1);
                        e1 = mix4(ec, F, B, C, 6, 1, 1, 1);
                        e2 = mix4(ec, D, H, G, 6, 1, 1, 1);
                        e3 = mix4(ec, F, H, I, 6, 1, 1, 1);
                    }
                    dst0[ox] = e0;
                    dst0[ox + 1] = e1;
                    dst1[ox] = e2;
                    dst1[ox + 1] = e3;
                } else {
                    // Mode 1: HD Crisp 2x — true 2x bilinear edge-aware sub-pixels + CAS sharpening + vibrance
                    const uint32_t ec = casVibrance(E, B, D, F, H, sharpW, satW, contrastW);
                    dst0[ox] = mix4(ec, D, B, A, 9, 3, 3, 1);
                    dst0[ox + 1] = mix4(ec, F, B, C, 9, 3, 3, 1);
                    dst1[ox] = mix4(ec, D, H, G, 9, 3, 3, 1);
                    dst1[ox + 1] = mix4(ec, F, H, I, 9, 3, 3, 1);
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

static int16_t retro_input_state_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
    const unsigned baseDevice = (device & 0xFF);
    if (baseDevice == RETRO_DEVICE_POINTER) {
        if (port != 0 || index != 0) return 0;
        const bool pressed = g_pointer_pressed.load(std::memory_order_relaxed);
        switch (id) {
            case RETRO_DEVICE_ID_POINTER_X: return g_pointer_x.load(std::memory_order_relaxed);
            case RETRO_DEVICE_ID_POINTER_Y: return g_pointer_y.load(std::memory_order_relaxed);
            case RETRO_DEVICE_ID_POINTER_PRESSED: return pressed ? 1 : 0;
            case RETRO_DEVICE_ID_POINTER_COUNT: return pressed ? 1 : 0;
            default: return 0;
        }
    }
    if (baseDevice != RETRO_DEVICE_JOYPAD) return 0;
    const uint16_t m = port == 0
        ? g_p1_input_mask.load(std::memory_order_relaxed)
        : g_p2_input_mask.load(std::memory_order_relaxed);
    const bool isNds = (port == 0) && g_is_nds_core.load(std::memory_order_relaxed);
    switch (id) {
        case RETRO_DEVICE_ID_JOYPAD_B: return (m & (1 << 0)) ? 1 : 0; // Cross / NDS B
        case RETRO_DEVICE_ID_JOYPAD_A: return (m & (1 << 1)) ? 1 : 0; // Circle / NDS A
        case RETRO_DEVICE_ID_JOYPAD_Y: return (m & (1 << 2)) ? 1 : 0; // Square / NDS Y
        case RETRO_DEVICE_ID_JOYPAD_X: return (m & (1 << 3)) ? 1 : 0; // Triangle / NDS X
        case RETRO_DEVICE_ID_JOYPAD_L: return (m & (1 << 4)) ? 1 : 0; // L1 / NDS L
        case RETRO_DEVICE_ID_JOYPAD_R: return (m & (1 << 5)) ? 1 : 0; // R1 / NDS R
        case RETRO_DEVICE_ID_JOYPAD_L2: return (m & (1 << 6)) ? 1 : 0; // L2
        case RETRO_DEVICE_ID_JOYPAD_R2: return ((m & (1 << 7)) || (isNds && g_nds_lid_closed.load(std::memory_order_relaxed))) ? 1 : 0; // R2 / NDS Close Lid
        case RETRO_DEVICE_ID_JOYPAD_SELECT: return (m & (1 << 8)) ? 1 : 0;
        case RETRO_DEVICE_ID_JOYPAD_START: return (m & (1 << 9)) ? 1 : 0;
        case RETRO_DEVICE_ID_JOYPAD_L3: return ((m & (1 << 10)) || (isNds && g_nds_mic_blow.load(std::memory_order_relaxed))) ? 1 : 0; // L3 / NDS Mic Blow
        case RETRO_DEVICE_ID_JOYPAD_R3: return (m & (1 << 11)) ? 1 : 0; // R3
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
            if (strcmp(var->key, "pcsx_rearmed_neon_interlace_enable") == 0) {
                var->value = (g_video_quality_mode.load(std::memory_order_relaxed) >= 1) ? "disabled" : "enabled";
                return true;
            }
            if (strcmp(var->key, "duckstation_GPU.ResolutionScale") == 0 ||
                strcmp(var->key, "swanstation_GPU_ResolutionScale") == 0) {
                const int qm = g_video_quality_mode.load(std::memory_order_relaxed);
                var->value = (qm >= 2) ? "3" : ((qm == 1) ? "2" : "1");
                return true;
            }
            if (strcmp(var->key, "swanstation_GPU_TrueColor") == 0 ||
                strcmp(var->key, "swanstation_GPU_DisableInterlacing") == 0) {
                var->value = (g_video_quality_mode.load(std::memory_order_relaxed) >= 1) ? "true" : "false";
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
            // Play! PS2 options (exact values verified inside play_libretro_android.so: 1x|2x|4x|8x, false|true, Fit Screen|Fill Screen|Original Size)
            if (strcmp(var->key, "play_res_multi") == 0) {
                var->value = (resolve_effective_play_scale() >= 2) ? "2x" : "1x";
                return true;
            }
            if (strcmp(var->key, "play_bilinear_filtering") == 0) {
                var->value = (g_video_quality_mode.load(std::memory_order_relaxed) >= 1) ? "true" : "false";
                return true;
            }
            if (strcmp(var->key, "play_presentation_mode") == 0) {
                var->value = "Fit Screen";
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
            // melonDS (Nintendo DS / DSi) verified core options
            if (strcmp(var->key, "melonds_console_mode") == 0) {
                var->value = (g_nds_console_mode.load(std::memory_order_relaxed) == 1) ? "DSi" : "DS";
                return true;
            }
            if (strcmp(var->key, "melonds_boot_directly") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "melonds_dsi_sdcard") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "melonds_touch_mode") == 0) {
                var->value = "Touch";
                return true;
            }
            if (strcmp(var->key, "melonds_swapscreen_mode") == 0) {
                var->value = "Toggle";
                return true;
            }
            if (strcmp(var->key, "melonds_screen_layout") == 0) {
                var->value = melonds_layout_str(g_nds_layout_mode.load(std::memory_order_relaxed));
                return true;
            }
            if (strcmp(var->key, "melonds_hybrid_small_screen") == 0) {
                var->value = "Duplicate";
                return true;
            }
            if (strcmp(var->key, "melonds_screen_gap") == 0) {
                var->value = nds_gap_str(g_nds_screen_gap.load(std::memory_order_relaxed));
                return true;
            }
            if (strcmp(var->key, "melonds_mic_input") == 0) {
                var->value = g_nds_mic_blow.load(std::memory_order_relaxed) ? "Blow Noise" : "None";
                return true;
            }
            if (strcmp(var->key, "melonds_threaded_renderer") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "melonds_jit_enable") == 0 ||
                strcmp(var->key, "melonds_jit_fast_memory") == 0 ||
                strcmp(var->key, "melonds_jit_branch_optimisations") == 0 ||
                strcmp(var->key, "melonds_jit_literal_optimisations") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "melonds_jit_block_size") == 0) {
                var->value = "32";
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
            if (strcmp(var->key, "melonds_language") == 0) {
                var->value = "English";
                return true;
            }
            if (strcmp(var->key, "melonds_use_fw_settings") == 0 ||
                strcmp(var->key, "melonds_randomize_mac_address") == 0) {
                var->value = "disabled";
                return true;
            }
            // DeSmuME (Nintendo DS fallback) options
            if (strcmp(var->key, "desmume_pointer_type") == 0) {
                var->value = "touch";
                return true;
            }
            if (strcmp(var->key, "desmume_screens_layout") == 0) {
                var->value = desmume_layout_str(g_nds_layout_mode.load(std::memory_order_relaxed));
                return true;
            }
            if (strcmp(var->key, "desmume_screens_gap") == 0) {
                var->value = nds_gap_str(g_nds_screen_gap.load(std::memory_order_relaxed));
                return true;
            }
            if (strcmp(var->key, "desmume_firmware_language") == 0) {
                var->value = "English";
                return true;
            }
            if (strcmp(var->key, "desmume_use_external_bios") == 0) {
                var->value = g_nds_has_external_bios.load(std::memory_order_relaxed) ? "enabled" : "disabled";
                return true;
            }
            if (strcmp(var->key, "desmume_cpu_mode") == 0) {
                var->value = "jit";
                return true;
            }
            if (strcmp(var->key, "desmume_num_cores") == 0) {
                var->value = "2";
                return true;
            }
            if (strcmp(var->key, "desmume_internal_resolution") == 0) {
                const int qm = g_video_quality_mode.load(std::memory_order_relaxed);
                var->value = (qm >= 2) ? "512x384" : "256x192";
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
            // PPSSPP (PSP) options — exact 1.0x pacing & user-configurable HD options from Games Room Settings
            if (strcmp(var->key, "ppsspp_rendering_mode") == 0) {
                var->value = "buffered";
                return true;
            }
            if (strcmp(var->key, "ppsspp_internal_resolution") == 0) {
                var->value = psp_resolution_str(resolve_effective_psp_scale());
                return true;
            }
            if (strcmp(var->key, "ppsspp_texture_anisotropic_filtering") == 0) {
                var->value = psp_aniso_str(g_psp_aniso.load(std::memory_order_relaxed));
                return true;
            }
            if (strcmp(var->key, "ppsspp_texture_scaling_level") == 0) {
                var->value = psp_tex_scale_str(g_psp_tex_scale.load(std::memory_order_relaxed));
                return true;
            }
            if (strcmp(var->key, "ppsspp_texture_scaling_type") == 0) {
                var->value = "xbrz";
                return true;
            }
            if (strcmp(var->key, "ppsspp_texture_filtering") == 0) {
                var->value = "auto";
                return true;
            }
            if (strcmp(var->key, "ppsspp_fast_memory") == 0 ||
                strcmp(var->key, "ppsspp_separate_io_thread") == 0 ||
                strcmp(var->key, "ppsspp_ignore_bad_memory_access") == 0 ||
                strcmp(var->key, "ppsspp_software_skinning") == 0 ||
                strcmp(var->key, "ppsspp_lazy_texture_caching") == 0 ||
                strcmp(var->key, "ppsspp_retain_changed_textures") == 0 ||
                strcmp(var->key, "ppsspp_vertex_cache") == 0) {
                var->value = "enabled";
                return true;
            }
            if (strcmp(var->key, "ppsspp_auto_frameskip") == 0 ||
                strcmp(var->key, "ppsspp_force_max_fps") == 0 ||
                strcmp(var->key, "ppsspp_frame_duplication") == 0 ||
                strcmp(var->key, "ppsspp_speed_hack") == 0) {
                var->value = "disabled";
                return true;
            }
            if (strcmp(var->key, "ppsspp_locked_cpu_speed") == 0) {
                var->value = "off";
                return true;
            }
            if (strcmp(var->key, "ppsspp_cpu_core") == 0) {
                var->value = "JIT";
                return true;
            }
            if (strcmp(var->key, "ppsspp_frameskip") == 0) {
                var->value = psp_frameskip_str(g_psp_frameskip.load(std::memory_order_relaxed));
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
            if (av) {
                update_core_geometry(&av->geometry);
                if (av->timing.fps >= 20.0 && av->timing.fps <= 65.0) {
                    g_core_fps.store(av->timing.fps, std::memory_order_relaxed);
                }
                if (av->timing.sample_rate >= 8000.0 && av->timing.sample_rate <= 96000.0) {
                    std::lock_guard<std::mutex> lock(g_audio_mutex);
                    g_core_sample_rate = av->timing.sample_rate;
                    g_resample_phase = 0.0;
                    LOGI("Core AV info updated: sample_rate=%.1f fps=%.2f", av->timing.sample_rate, av->timing.fps);
                }
            }
            return true;
        }
        case RETRO_ENVIRONMENT_SET_GEOMETRY: {
            const auto *geom = static_cast<const retro_game_geometry *>(data);
            update_core_geometry(geom);
            return true;
        }
        case RETRO_ENVIRONMENT_SET_MESSAGE: {
            struct retro_message { const char *msg; unsigned frames; };
            const auto *m = static_cast<const retro_message *>(data);
            if (m && m->msg) LOGI("Core message: %s", m->msg);
            return true;
        }
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL:
        case RETRO_ENVIRONMENT_SET_VARIABLES:
        case RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL:
        case RETRO_ENVIRONMENT_GET_OVERSCAN:
            return true;
        case RETRO_ENVIRONMENT_SET_HW_SHARED_CONTEXT:
            // Do not promise a shared background GL context to Play! PS2 since we bind a single EGL context on AlMahala-EmuLoop
            return !g_is_play_ps2_core.load(std::memory_order_relaxed);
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
    const std::string tracePath = g_save_directory + "/ps2_boot_trace.txt";
    if (tracePath.size() < sizeof(g_boot_trace_path_buf)) {
        memcpy(g_boot_trace_path_buf, tracePath.c_str(), tracePath.size() + 1);
    }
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

    const bool isPlayCore = (cp.find("play_libretro") != std::string::npos);
    const bool isNdsCore = (cp.find("melonds") != std::string::npos || cp.find("desmume") != std::string::npos);
    g_is_genesis_core = (cp.find("genesis_plus_gx") != std::string::npos);
    g_is_psp_core = (cp.find("ppsspp") != std::string::npos);
    g_is_nds_core.store(isNdsCore, std::memory_order_release);
    g_is_play_ps2_core.store(isPlayCore, std::memory_order_release);
    g_pointer_pressed.store(false, std::memory_order_relaxed);
    g_nds_mic_blow.store(false, std::memory_order_relaxed);
    g_nds_lid_closed.store(false, std::memory_order_relaxed);
    if (isNdsCore && !g_system_directory.empty()) {
        struct stat stBios{};
        const std::string p1 = g_system_directory + "/bios7.bin";
        const std::string p2 = g_system_directory + "/melonDS/bios7.bin";
        g_nds_has_external_bios.store(stat(p1.c_str(), &stBios) == 0 || stat(p2.c_str(), &stBios) == 0, std::memory_order_relaxed);
    } else {
        g_nds_has_external_bios.store(false, std::memory_order_relaxed);
    }
    g_core_fatal_error.store(false, std::memory_order_release);
    g_core_init_exception.store(false, std::memory_order_release);
    g_play_frames_since_reset.store(0, std::memory_order_relaxed);
    if (isPlayCore) {
        ps2_install_crash_handlers_once();
        ps2_trace_stage("STAGE=dlopen_OK", false);
    }

    se(retro_environment_cb);
    sv(retro_video_refresh_cb);
    if (sa) sa(retro_audio_sample_cb);
    if (sb) sb(retro_audio_sample_batch_cb);
    si(retro_input_state_cb);
    sp(retro_input_poll_cb);

    // CRITICAL FIX for Play! PS2 (verified directly in play_libretro_android.so @ 0x207f38):
    // Play! ignores RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY and calls getenv("EXTERNAL_STORAGE")
    // directly -> SetFilesDirPath() -> EnsurePathExists("/sdcard/Play Data Files"), which throws
    // uncaught std::runtime_error (SIGABRT) under Android 10-15 Scoped Storage!
    bool restoredExtStorage = false;
    bool hadPrevExtStorage = false;
    std::string prevExtStorage;
    if (isPlayCore && !g_save_directory.empty()) {
        ensure_directory(g_save_directory);
        ensure_directory(g_save_directory + "/Play Data Files");
        ensure_directory(g_save_directory + "/Play Data Files/bios");
        const char *orig = getenv("EXTERNAL_STORAGE");
        if (orig) {
            hadPrevExtStorage = true;
            prevExtStorage = orig;
        }
        setenv("EXTERNAL_STORAGE", g_save_directory.c_str(), 1);
        restoredExtStorage = true;
        ps2_trace_stage("STAGE=EXTERNAL_STORAGE_REDIRECTED");
        LOGI("Play! PS2 EXTERNAL_STORAGE redirected to writable dir: %s", g_save_directory.c_str());
    }

    bool initOk = true;
    ps2_trace_stage("STAGE=retro_init_START");
    try {
        g_retro_init();
        ps2_trace_stage("STAGE=retro_init_OK");
    } catch (...) {
        initOk = false;
        ps2_trace_stage("STAGE=retro_init_THREW");
    }

    if (restoredExtStorage) {
        if (hadPrevExtStorage) setenv("EXTERNAL_STORAGE", prevExtStorage.c_str(), 1);
        else unsetenv("EXTERNAL_STORAGE");
    }

    if (!initOk) {
        g_is_play_ps2_core.store(false, std::memory_order_release);
        g_is_nds_core.store(false, std::memory_order_release);
        g_core_init_exception.store(true, std::memory_order_release);
        g_is_genesis_core = false;
        g_is_psp_core = false;
        set_error("فشل تهيئة نواة PS2 (Play!) بسبب استثناء داخلي — قد يكون الهاتف غير متوافق مع ذاكرة/نظام Play! (جرّب مشغل AetherSX2/NetherSX2)");
        dlclose(g_core_dl_handle);
        g_core_dl_handle = nullptr;
        return JNI_FALSE;
    }

    g_core_initialized = true;
    g_core_aspect_ratio = g_is_psp_core ? (480.0f / 272.0f) : 0.0f;
    if (g_is_psp_core) {
        const unsigned pScale = static_cast<unsigned>(resolve_effective_psp_scale());
        g_hw_expected_w = 480u * pScale;
        g_hw_expected_h = 272u * pScale;
    } else if (isPlayCore) {
        const unsigned playScale = static_cast<unsigned>(resolve_effective_play_scale());
        g_hw_expected_w = 640u * playScale;
        g_hw_expected_h = 512u * playScale;
    } else {
        g_hw_expected_w = 0u;
        g_hw_expected_h = 0u;
    }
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
    LOGI("Core initialized: %s (genesis=%d psp=%d play_ps2=%d)", cp.c_str(), g_is_genesis_core ? 1 : 0, g_is_psp_core ? 1 : 0, isPlayCore ? 1 : 0);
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

    bool ok = false;
    bool threw = false;
    ps2_trace_stage("STAGE=retro_load_game_START");
    try {
        ok = g_retro_load_game(&info);
    } catch (...) {
        threw = true;
        ok = false;
    }
    g_game_loaded = ok;
    if (!ok) {
        if (threw) {
            ps2_trace_stage("STAGE=retro_load_game_THREW");
            set_error("تعذر فتح ملف اللعبة داخل النواة — قد يكون الملف تالفاً أو ناقصاً أو غير متوافق مع محاكي PS2 (Play!)");
        } else {
            ps2_trace_stage("STAGE=retro_load_game_REJECTED");
            set_error("رفض محاكي PS2 ملف اللعبة (تأكد من أنه ISO/CHD/CSOv1 سليم): " + gp);
        }
        return JNI_FALSE;
    }
    ps2_trace_stage("STAGE=retro_load_game_OK");
    g_core_fatal_error.store(false, std::memory_order_release);
    if (g_core_dl_handle) {
        auto get_av_info = (void (*)(struct retro_system_av_info *))dlsym(g_core_dl_handle, "retro_get_system_av_info");
        if (get_av_info) {
            retro_system_av_info av{};
            get_av_info(&av);
            update_core_geometry(&av.geometry);
            if (av.timing.fps >= 20.0 && av.timing.fps <= 65.0) {
                g_core_fps.store(av.timing.fps, std::memory_order_relaxed);
            }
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
    if (g_core_fatal_error.load(std::memory_order_acquire)) return;
    if (g_hw_render_requested && !hw_ensure_egl_context()) {
        return;
    }
    g_p1_input_mask.store(static_cast<uint16_t>(p1), std::memory_order_relaxed);
    g_p2_input_mask.store(static_cast<uint16_t>(p2), std::memory_order_relaxed);
    const bool isPlayNow = g_is_play_ps2_core.load(std::memory_order_relaxed);
    const unsigned playFrameNum = isPlayNow ? g_play_frames_since_reset.load(std::memory_order_relaxed) : 99u;
    if (isPlayNow && playFrameNum < 3u) {
        ps2_trace_stage(playFrameNum == 0u ? "STAGE=retro_run_frame1_START" :
                        playFrameNum == 1u ? "STAGE=retro_run_frame2_START" :
                                             "STAGE=retro_run_frame3_START");
    }
    try {
        g_retro_run();
    } catch (...) {
        if (isPlayNow) ps2_trace_stage("STAGE=retro_run_THREW");
        g_core_fatal_error.store(true, std::memory_order_release);
        set_error("توقف محاكي PS2 (Play!) بسبب خطأ أثناء تشغيل اللعبة — تأكد من سلامة ISO أو استخدم مشغل AetherSX2/NetherSX2");
        return;
    }
    if (isPlayNow) {
        if (playFrameNum < 3u) {
            ps2_trace_stage(playFrameNum == 0u ? "STAGE=retro_run_frame1_OK" :
                            playFrameNum == 1u ? "STAGE=retro_run_frame2_OK" :
                                                 "STAGE=retro_run_frame3_COMPLETE");
        }
        g_play_frames_since_reset.fetch_add(1, std::memory_order_relaxed);
    }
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
        g_is_psp_core = false;
        g_is_nds_core.store(false, std::memory_order_release);
        g_is_play_ps2_core.store(false, std::memory_order_release);
        g_pointer_pressed.store(false, std::memory_order_relaxed);
        g_nds_mic_blow.store(false, std::memory_order_relaxed);
        g_nds_lid_closed.store(false, std::memory_order_relaxed);
        g_core_fatal_error.store(false, std::memory_order_release);
        g_play_frames_since_reset.store(0, std::memory_order_relaxed);
        g_core_fps.store(60.0, std::memory_order_relaxed);
        g_core_aspect_ratio = 0.0f;
        g_hw_expected_w = 0;
        g_hw_expected_h = 0;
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
    // Play! PS2 savestates are huge (40-64MB+) and invoke GL FlushMailBox off the EGL thread -> instant freeze/SIGSEGV
    if (g_is_play_ps2_core.load(std::memory_order_acquire)) return nullptr;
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
    if (g_is_play_ps2_core.load(std::memory_order_acquire)) return JNI_FALSE;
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
    g_video_quality_mode.store(qm, std::memory_order_release);
    if (g_is_psp_core) {
        const unsigned pScale = static_cast<unsigned>(resolve_effective_psp_scale());
        g_hw_expected_w = 480u * pScale;
        g_hw_expected_h = 272u * pScale;
    } else if (g_is_play_ps2_core.load(std::memory_order_relaxed)) {
        const unsigned playScale = static_cast<unsigned>(resolve_effective_play_scale());
        g_hw_expected_w = 640u * playScale;
        g_hw_expected_h = 512u * playScale;
    }
    g_core_vars_updated.store(true, std::memory_order_release);
    std::lock_guard<std::mutex> lock(g_window_mutex);
    g_last_window_w = 0;
    g_last_window_h = 0;
    g_last_window_format = -1;
    LOGI("Video quality updated: %d (0=Standard, 1=HD Sharp 2x, 2=Ultra HD+ 2x)", qm);
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetPspOptions(
        JNIEnv *, jobject, jint res_scale, jint frame_skip, jint aniso, jint tex_scale) {
    const int rs = (res_scale >= 1 && res_scale <= 4) ? res_scale : 0;
    const int fs = (frame_skip < 0) ? 0 : (frame_skip > 3 ? 3 : frame_skip);
    const int af = (aniso == 2 || aniso == 4 || aniso == 8 || aniso == 16) ? aniso : 0;
    const int ts = (tex_scale == 2 || tex_scale == 3) ? tex_scale : 1;
    g_psp_res_scale.store(rs, std::memory_order_release);
    g_psp_frameskip.store(fs, std::memory_order_release);
    g_psp_aniso.store(af, std::memory_order_release);
    g_psp_tex_scale.store(ts, std::memory_order_release);
    if (g_is_psp_core) {
        const unsigned pScale = static_cast<unsigned>(resolve_effective_psp_scale());
        g_hw_expected_w = 480u * pScale;
        g_hw_expected_h = 272u * pScale;
    }
    g_core_vars_updated.store(true, std::memory_order_release);
    LOGI("PSP options updated: resScale=%d frameSkip=%d aniso=%d texScale=%d", rs, fs, af, ts);
}

JNIEXPORT jdouble JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeGetCoreFps(JNIEnv *, jobject) {
    const double fps = g_core_fps.load(std::memory_order_relaxed);
    if (fps >= 20.0 && fps <= 65.0) return fps;
    return g_is_psp_core ? 59.94 : 60.0;
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetFillScreenMode(JNIEnv *, jobject, jboolean fill) {
    g_fill_screen_mode.store(fill == JNI_TRUE, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetPointer(
        JNIEnv *, jobject, jfloat norm_x, jfloat norm_y, jboolean pressed) {
    if (pressed != JNI_TRUE) {
        g_pointer_pressed.store(false, std::memory_order_relaxed);
        return;
    }
    float nx = norm_x;
    float ny = norm_y;
    if (g_last_render_is_hw.load(std::memory_order_relaxed)) {
        const int sw = g_last_hw_surf_w.load(std::memory_order_relaxed);
        const int sh = g_last_hw_surf_h.load(std::memory_order_relaxed);
        const int dx = g_last_hw_dst_x.load(std::memory_order_relaxed);
        const int dy = g_last_hw_dst_y.load(std::memory_order_relaxed);
        const int dw = g_last_hw_dst_w.load(std::memory_order_relaxed);
        const int dh = g_last_hw_dst_h.load(std::memory_order_relaxed);
        if (sw > 0 && sh > 0 && dw > 0 && dh > 0) {
            const float px = nx * static_cast<float>(sw);
            // Android touch Y is top-down; GL viewport dstY is bottom-up
            const float pyBottomUp = (1.0f - ny) * static_cast<float>(sh);
            nx = (px - static_cast<float>(dx)) / static_cast<float>(dw);
            ny = 1.0f - ((pyBottomUp - static_cast<float>(dy)) / static_cast<float>(dh));
        }
    }
    if (nx < 0.0f) nx = 0.0f;
    if (nx > 1.0f) nx = 1.0f;
    if (ny < 0.0f) ny = 0.0f;
    if (ny > 1.0f) ny = 1.0f;
    const int16_t lx = static_cast<int16_t>(std::lround((nx * 2.0f - 1.0f) * 32767.0f));
    const int16_t ly = static_cast<int16_t>(std::lround((ny * 2.0f - 1.0f) * 32767.0f));
    g_pointer_x.store(lx, std::memory_order_relaxed);
    g_pointer_y.store(ly, std::memory_order_relaxed);
    g_pointer_pressed.store(true, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetNdsOptions(
        JNIEnv *, jobject, jint layout_mode, jint screen_gap, jint console_mode, jboolean mic_blow, jboolean lid_closed) {
    int lm = layout_mode;
    if (lm < 0) lm = 0;
    if (lm > 7) lm = 7;
    int sg = screen_gap;
    if (sg < 0) sg = 0;
    if (sg > 90) sg = 90;
    const int cm = (console_mode == 1) ? 1 : 0;
    g_nds_layout_mode.store(lm, std::memory_order_release);
    g_nds_screen_gap.store(sg, std::memory_order_release);
    g_nds_console_mode.store(cm, std::memory_order_release);
    g_nds_mic_blow.store(mic_blow == JNI_TRUE, std::memory_order_release);
    g_nds_lid_closed.store(lid_closed == JNI_TRUE, std::memory_order_release);
    g_core_vars_updated.store(true, std::memory_order_release);
}

JNIEXPORT jboolean JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeIsNdsCore(JNIEnv *, jobject) {
    return g_is_nds_core.load(std::memory_order_relaxed) ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"

