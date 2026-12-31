// Thin JNI bridge to RNNoise for org.navgurukul.awaaz.audio.RnNoise.
#include <jni.h>
#include <stdint.h>
#include "rnnoise.h"

JNIEXPORT jlong JNICALL
Java_org_navgurukul_awaaz_audio_RnNoise_nativeCreate(JNIEnv *env, jclass cls) {
    return (jlong) (intptr_t) rnnoise_create(NULL);
}

JNIEXPORT void JNICALL
Java_org_navgurukul_awaaz_audio_RnNoise_nativeDestroy(JNIEnv *env, jclass cls, jlong st) {
    if (st) rnnoise_destroy((DenoiseState *) (intptr_t) st);
}

// Denoises one 480-sample frame in place (samples in 16-bit scale). Returns the voice probability 0..1.
JNIEXPORT jfloat JNICALL
Java_org_navgurukul_awaaz_audio_RnNoise_nativeProcess(JNIEnv *env, jclass cls, jlong st, jfloatArray frame) {
    jfloat *f = (*env)->GetFloatArrayElements(env, frame, NULL);
    float vad = rnnoise_process_frame((DenoiseState *) (intptr_t) st, f, f);
    (*env)->ReleaseFloatArrayElements(env, frame, f, 0);
    return vad;
}
