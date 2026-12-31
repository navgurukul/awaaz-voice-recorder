// Thin JNI bridge to TinyASR for org.navgurukul.awaaz.transcribe.TinyAsr. Text crosses as UTF-8 bytes, not jstring:
// NewStringUTF wants Java's own "modified" UTF-8.
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "tinyasr.h"
#include "tinylid.h"

#define FN(ret, name) JNIEXPORT ret JNICALL Java_org_navgurukul_awaaz_transcribe_TinyAsr_##name
#define P(type, h) ((type *) (intptr_t) (h))

static void fail(JNIEnv *env, const char *why) {
    jclass c = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (c) (*env)->ThrowNew(env, c, why[0] ? why : "TinyASR failed");
}

static jbyteArray bytes(JNIEnv *env, const char *s) {
    if (!s) return NULL;
    jsize n = (jsize) strlen(s);
    jbyteArray a = (*env)->NewByteArray(env, n);
    if (a) (*env)->SetByteArrayRegion(env, a, 0, n, (const jbyte *) s);
    return a;
}

// Moves the calling thread to the phone's fast cores; TinyASR's helper threads follow it. Returns how many there are
// (0: unknown, nothing changed). From tinyasr.h.
FN(jint, nativeFastCores)(JNIEnv *env, jclass cls) {
    int cap[CPU_SETSIZE], n = 0, max = 0, big = 0;
    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (!f) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++) if (max > 0 && cap[i] * 10 >= max * 9) { CPU_SET(i, &set); big++; }
    if (big > 0) sched_setaffinity(0, sizeof set, &set);
    return big;
}

FN(jlong, nativeLoad)(JNIEnv *env, jclass cls, jstring model, jstring vad, jint threads) {
    char err[512] = "";
    const char *m = (*env)->GetStringUTFChars(env, model, NULL), *v = (*env)->GetStringUTFChars(env, vad, NULL);
    tinyasr_models *h = tinyasr_load_file(m, v, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, model, m);
    (*env)->ReleaseStringUTFChars(env, vad, v);
    if (!h) { fail(env, err); return 0; }
    tinyasr_set_threads(h, (uint32_t) threads);
    return (jlong) (intptr_t) h;
}
FN(void, nativeFree)(JNIEnv *env, jclass cls, jlong h) { tinyasr_free(P(tinyasr_models, h)); }

// ---- a finished recording ----
FN(jlong, nativeFileNew)(JNIEnv *env, jclass cls, jlong h, jstring lang) {
    char err[512] = "";
    const char *l = (*env)->GetStringUTFChars(env, lang, NULL);
    tinyasr_file *f = tinyasr_file_new(P(tinyasr_models, h), l, 0, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, lang, l);
    if (!f) fail(env, err);
    return (jlong) (intptr_t) f;
}
FN(void, nativeFilePush)(JNIEnv *env, jclass cls, jlong f, jfloatArray pcm, jint n) {
    jfloat *x = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (!x) return;
    tinyasr_file_push(P(tinyasr_file, f), x, (size_t) n);
    (*env)->ReleaseFloatArrayElements(env, pcm, x, JNI_ABORT);
}
FN(void, nativeFileFinish)(JNIEnv *env, jclass cls, jlong f) { tinyasr_file_finish(P(tinyasr_file, f)); }
FN(jbyteArray, nativeFileNext)(JNIEnv *env, jclass cls, jlong f) { return bytes(env, tinyasr_file_next(P(tinyasr_file, f))); }
FN(jfloat, nativeFilePosition)(JNIEnv *env, jclass cls, jlong f) { return tinyasr_file_position(P(tinyasr_file, f)); }
FN(void, nativeFileFree)(JNIEnv *env, jclass cls, jlong f) { tinyasr_file_free(P(tinyasr_file, f)); }

// ---- live voice typing ----
FN(jlong, nativeLiveNew)(JNIEnv *env, jclass cls, jlong h, jstring lang) {
    char err[512] = "";
    const char *l = (*env)->GetStringUTFChars(env, lang, NULL);
    tinyasr_session *s = tinyasr_session_new(P(tinyasr_models, h), l, NULL, 1, 0, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, lang, l);
    if (!s) fail(env, err);
    return (jlong) (intptr_t) s;
}
FN(jbyteArray, nativeLivePush)(JNIEnv *env, jclass cls, jlong s, jfloatArray pcm, jint n) {
    jfloat *x = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (!x) return NULL;
    const char *r = tinyasr_session_push(P(tinyasr_session, s), x, (size_t) n);
    (*env)->ReleaseFloatArrayElements(env, pcm, x, JNI_ABORT);
    return bytes(env, r);
}
FN(jbyteArray, nativeLiveFinish)(JNIEnv *env, jclass cls, jlong s) { return bytes(env, tinyasr_session_finish(P(tinyasr_session, s))); }
FN(void, nativeLiveFree)(JNIEnv *env, jclass cls, jlong s) { tinyasr_session_free(P(tinyasr_session, s)); }

// ---- which language is spoken ----
FN(jlong, nativeEarLoad)(JNIEnv *env, jclass cls, jbyteArray model, jbyteArray vad) {
    jsize n = (*env)->GetArrayLength(env, model), vn = (*env)->GetArrayLength(env, vad);
    jbyte *b = (*env)->GetByteArrayElements(env, model, NULL), *v = (*env)->GetByteArrayElements(env, vad, NULL);
    TinylidModel *m = b && v ? tinylid_load((const uint8_t *) b, (size_t) n) : NULL;
    if (m && tinylid_set_vad(m, (const uint8_t *) v, (size_t) vn) != 0) { tinylid_free(m); m = NULL; }
    if (b) (*env)->ReleaseByteArrayElements(env, model, b, JNI_ABORT);
    if (v) (*env)->ReleaseByteArrayElements(env, vad, v, JNI_ABORT);
    if (!m) fail(env, "language model could not be read");
    return (jlong) (intptr_t) m;
}
FN(void, nativeEarFree)(JNIEnv *env, jclass cls, jlong m) { tinylid_free(P(TinylidModel, m)); }
FN(jbyteArray, nativeEarLanguages)(JNIEnv *env, jclass cls, jlong m) {
    char out[4096] = "";
    size_t k = 0;
    for (uint32_t i = 0, n = tinylid_num_languages(P(TinylidModel, m)); i < n; i++)
        k += (size_t) snprintf(out + k, k < sizeof out ? sizeof out - k : 0, i ? ",%s" : "%s", tinylid_language(P(TinylidModel, m), i));
    return bytes(env, out);
}
// Only the speech in the audio: music, noise and silence left out.
FN(jfloatArray, nativeEarSpeech)(JNIEnv *env, jclass cls, jlong m, jfloatArray pcm, jint n) {
    float *out = malloc(sizeof(float) * (size_t) (n > 0 ? n : 1));
    jfloat *x = (*env)->GetFloatArrayElements(env, pcm, NULL);
    int64_t k = out && x ? tinylid_speech(P(TinylidModel, m), x, (size_t) n, out) : 0;
    if (x) (*env)->ReleaseFloatArrayElements(env, pcm, x, JNI_ABORT);
    if (k < 0) k = 0;
    jfloatArray a = (*env)->NewFloatArray(env, (jsize) k);
    if (a && k) (*env)->SetFloatArrayRegion(env, a, 0, (jsize) k, out);
    free(out);
    return a;
}
// How likely each language is, counting only the ones in `langs` (a near relative's share goes to its closest one).
FN(jfloatArray, nativeEarPredict)(JNIEnv *env, jclass cls, jlong m, jfloatArray pcm, jint n, jstring langs) {
    jsize k = (jsize) tinylid_num_languages(P(TinylidModel, m));
    float *p = calloc((size_t) k + 1, sizeof(float));
    jfloat *x = (*env)->GetFloatArrayElements(env, pcm, NULL);
    const char *l = (*env)->GetStringUTFChars(env, langs, NULL);
    int ok = p && x && l && tinylid_predict(P(TinylidModel, m), x, (size_t) n, 16000, 1, p) == 0
        && tinylid_restrict(P(TinylidModel, m), p, l, p) == 0;
    if (l) (*env)->ReleaseStringUTFChars(env, langs, l);
    if (x) (*env)->ReleaseFloatArrayElements(env, pcm, x, JNI_ABORT);
    jfloatArray a = ok ? (*env)->NewFloatArray(env, k) : NULL;
    if (a) (*env)->SetFloatArrayRegion(env, a, 0, k, p);
    free(p);
    return a;
}
