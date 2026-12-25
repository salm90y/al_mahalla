#ifndef ALMAHALA_RETRO_BRIDGE_H
#define ALMAHALA_RETRO_BRIDGE_H

#include <jni.h>
#include "libretro.h"

#ifdef __cplusplus
extern "C" {
#endif

JNIEXPORT jboolean JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetDirectories(JNIEnv *env, jobject thiz, jstring system_path, jstring save_path);
JNIEXPORT jboolean JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeLoadCore(JNIEnv *env, jobject thiz, jstring core_path);
JNIEXPORT jboolean JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeLoadGame(JNIEnv *env, jobject thiz, jstring game_path);
JNIEXPORT jstring JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeGetLastError(JNIEnv *env, jobject thiz);
JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeRunFrame(JNIEnv *env, jobject thiz, jint p1_mask, jint p2_mask);
JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeUnloadGame(JNIEnv *env, jobject thiz);
JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeResetGame(JNIEnv *env, jobject thiz);
JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetSurface(JNIEnv *env, jobject thiz, jobject surface);
JNIEXPORT jbyteArray JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSaveState(JNIEnv *env, jobject thiz);
JNIEXPORT jboolean JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeLoadState(JNIEnv *env, jobject thiz, jbyteArray state_bytes);

// Audio Engine Functions
JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetAudioVolume(JNIEnv *env, jobject thiz, jfloat volume);
JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetAudioMute(JNIEnv *env, jobject thiz, jboolean muted);
JNIEXPORT jint JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeReadAudio(JNIEnv *env, jobject thiz, jshortArray out_buffer, jint max_samples);
JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeResetAudio(JNIEnv *env, jobject thiz);

// Direct Framebuffer Mirror (immune to FLAG_SECURE / PixelCopy black frames)
JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetMirrorCaptureEnabled(JNIEnv *env, jobject thiz, jboolean enabled);
JNIEXPORT jbyteArray JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeGrabMirrorFrameRgb565(JNIEnv *env, jobject thiz, jintArray out_dims);

// Video Quality / Upscaling (0 = Standard, 1 = HD Sharp 2x, 2 = Ultra Scale2x / High-Res)
JNIEXPORT void JNICALL Java_com_almahala_netplay_core_NativeCoreBridge_nativeSetVideoQuality(JNIEnv *env, jobject thiz, jint quality_mode);

#ifdef __cplusplus
}
#endif

#endif

