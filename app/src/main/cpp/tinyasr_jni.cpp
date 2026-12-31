/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * JNI shim over Telegram's TinyASR C API (dkaraush/tinyasr, include/tinyasr.h, library
 * version 10, Apache-2.0). The static library is built by tools/build-tinyasr.sh; the
 * prototypes below are that header's, kept here so the shim compiles without vendoring it.
 */

#include <jni.h>

#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

struct tinyasr_models;
struct tinyasr_vad;
struct tinyasr_session;
struct tinyasr_file;
struct TinylidModel;

extern "C" {
uint32_t tinyasr_version(void);
tinyasr_vad *tinyasr_vad_load_file(const char *vad_path, char *err, size_t err_len);
float tinyasr_vad_prob(tinyasr_vad *v, const float *pcm, size_t n);
void tinyasr_vad_reset(tinyasr_vad *v);
void tinyasr_vad_free(tinyasr_vad *v);
tinyasr_models *tinyasr_load_file(const char *asr_path, const char *vad_path,
                                  char *err, size_t err_len);
void tinyasr_free(tinyasr_models *m);
void tinyasr_set_threads(tinyasr_models *m, uint32_t threads);
tinyasr_session *tinyasr_session_new(const tinyasr_models *m, const char *lang,
                                     double (*clock)(void), uint32_t beam, int low_cpu,
                                     char *err, size_t err_len);
void tinyasr_session_set_context(tinyasr_session *s, const char *title,
                                 const char *description, const char *caption, float score);
const char *tinyasr_session_push(tinyasr_session *s, const float *pcm, size_t n);
const char *tinyasr_session_finish(tinyasr_session *s);
void tinyasr_session_free(tinyasr_session *s);
tinyasr_file *tinyasr_file_new(const tinyasr_models *m, const char *lang, uint32_t beam,
                               char *err, size_t err_len);
void tinyasr_file_set_context(tinyasr_file *f, const char *title,
                              const char *description, const char *caption, float score);
void tinyasr_file_push(tinyasr_file *f, const float *pcm, size_t n);
void tinyasr_file_finish(tinyasr_file *f);
const char *tinyasr_file_next(tinyasr_file *f);
void tinyasr_file_free(tinyasr_file *f);

// tinylid (include/tinylid.h), in the same static library: spoken-language identification,
// the step Automatic runs before recognition picks its one language.
TinylidModel *tinylid_load(const uint8_t *model, size_t len);
void tinylid_free(TinylidModel *m);
int32_t tinylid_set_vad(TinylidModel *m, const uint8_t *vad, size_t len);
int32_t tinylid_detect(const TinylidModel *m, const float *audio, size_t n,
                       const char *candidates, char *lang_out, size_t lang_len, float *p_out);
}

namespace {

std::string g_last_error;

jstring to_jstring(JNIEnv *env, const char *text) {
    return env->NewStringUTF(text != nullptr ? text : "");
}

// The library's returned strings are owned by the object and valid only until its next call,
// so every one is copied into a Java string here, immediately.
jstring copy_json(JNIEnv *env, const char *json) { return to_jstring(env, json); }

template <typename T>
T *from_handle(jlong handle) {
    return reinterpret_cast<T *>(static_cast<intptr_t>(handle));
}

template <typename T>
jlong to_handle(T *ptr) {
    return static_cast<jlong>(reinterpret_cast<intptr_t>(ptr));
}

// tinylid takes model bytes, not paths (the library copies them), so its two files are read
// here once at load — a few megabytes, off the audio path.
bool read_file(const char *path, std::vector<uint8_t> *out) {
    FILE *f = std::fopen(path, "rb");
    if (f == nullptr) return false;
    std::fseek(f, 0, SEEK_END);
    long size = std::ftell(f);
    std::fseek(f, 0, SEEK_SET);
    if (size <= 0) {
        std::fclose(f);
        return false;
    }
    out->resize(static_cast<size_t>(size));
    bool ok = std::fread(out->data(), 1, out->size(), f) == out->size();
    std::fclose(f);
    return ok;
}

} // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_version(JNIEnv *, jobject) {
    return static_cast<jint>(tinyasr_version());
}

JNIEXPORT jstring JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_lastError(JNIEnv *env, jobject) {
    return to_jstring(env, g_last_error.c_str());
}

JNIEXPORT jlong JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_vadLoad(
    JNIEnv *env, jobject, jstring vad_path) {
    const char *vad = env->GetStringUTFChars(vad_path, nullptr);
    char err[512] = {};
    tinyasr_vad *handle = tinyasr_vad_load_file(vad, err, sizeof(err));
    env->ReleaseStringUTFChars(vad_path, vad);
    if (handle == nullptr) g_last_error = err[0] != '\0' ? err : "TinyASR VAD load failed";
    return to_handle(handle);
}

JNIEXPORT jfloat JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_vadProb(
    JNIEnv *env, jobject, jlong vad, jfloatArray pcm) {
    jsize count = env->GetArrayLength(pcm);
    jfloat *samples = env->GetFloatArrayElements(pcm, nullptr);
    float prob = tinyasr_vad_prob(from_handle<tinyasr_vad>(vad), samples,
                                  static_cast<size_t>(count));
    env->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
    return prob;
}

JNIEXPORT void JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_vadReset(
    JNIEnv *, jobject, jlong vad) {
    tinyasr_vad_reset(from_handle<tinyasr_vad>(vad));
}

JNIEXPORT void JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_vadFree(
    JNIEnv *, jobject, jlong vad) {
    tinyasr_vad_free(from_handle<tinyasr_vad>(vad));
}

JNIEXPORT jlong JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_load(
    JNIEnv *env, jobject, jstring asr_path, jstring vad_path) {
    const char *asr = env->GetStringUTFChars(asr_path, nullptr);
    const char *vad = env->GetStringUTFChars(vad_path, nullptr);
    char err[512] = {};
    tinyasr_models *models = tinyasr_load_file(asr, vad, err, sizeof(err));
    env->ReleaseStringUTFChars(asr_path, asr);
    env->ReleaseStringUTFChars(vad_path, vad);
    if (models == nullptr) g_last_error = err[0] != '\0' ? err : "TinyASR load failed";
    return to_handle(models);
}

JNIEXPORT void JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_free(JNIEnv *, jobject, jlong models) {
    tinyasr_free(from_handle<tinyasr_models>(models));
}

JNIEXPORT void JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_setThreads(
    JNIEnv *, jobject, jlong models, jint threads) {
    tinyasr_set_threads(from_handle<tinyasr_models>(models),
                        static_cast<uint32_t>(threads < 0 ? 0 : threads));
}

JNIEXPORT jlong JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_sessionNew(
    JNIEnv *env, jobject, jlong models, jstring lang, jint beam) {
    const char *code = env->GetStringUTFChars(lang, nullptr);
    char err[512] = {};
    // beam 0 = the library default (4); streaming text itself is always greedy.
    tinyasr_session *session = tinyasr_session_new(
        from_handle<tinyasr_models>(models), code, nullptr,
        static_cast<uint32_t>(beam < 0 ? 0 : beam), 0, err, sizeof(err));
    env->ReleaseStringUTFChars(lang, code);
    if (session == nullptr) g_last_error = err[0] != '\0' ? err : "TinyASR session failed";
    return to_handle(session);
}

JNIEXPORT jstring JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_sessionPush(
    JNIEnv *env, jobject, jlong session, jfloatArray pcm) {
    jsize count = env->GetArrayLength(pcm);
    jfloat *samples = env->GetFloatArrayElements(pcm, nullptr);
    const char *json = tinyasr_session_push(
        from_handle<tinyasr_session>(session), samples, static_cast<size_t>(count));
    jstring out = copy_json(env, json);
    env->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
    return out;
}

JNIEXPORT jstring JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_sessionFinish(
    JNIEnv *env, jobject, jlong session) {
    return copy_json(env, tinyasr_session_finish(from_handle<tinyasr_session>(session)));
}

JNIEXPORT void JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_sessionFree(
    JNIEnv *, jobject, jlong session) {
    tinyasr_session_free(from_handle<tinyasr_session>(session));
}

JNIEXPORT jlong JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_fileNew(
    JNIEnv *env, jobject, jlong models, jstring lang, jint beam) {
    const char *code = env->GetStringUTFChars(lang, nullptr);
    char err[512] = {};
    tinyasr_file *file = tinyasr_file_new(
        from_handle<tinyasr_models>(models), code,
        static_cast<uint32_t>(beam < 0 ? 0 : beam), err, sizeof(err));
    env->ReleaseStringUTFChars(lang, code);
    if (file == nullptr) g_last_error = err[0] != '\0' ? err : "TinyASR file pass failed";
    return to_handle(file);
}

JNIEXPORT void JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_filePush(
    JNIEnv *env, jobject, jlong file, jfloatArray pcm) {
    jsize count = env->GetArrayLength(pcm);
    jfloat *samples = env->GetFloatArrayElements(pcm, nullptr);
    tinyasr_file_push(from_handle<tinyasr_file>(file), samples, static_cast<size_t>(count));
    env->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_fileFinish(
    JNIEnv *, jobject, jlong file) {
    tinyasr_file_finish(from_handle<tinyasr_file>(file));
}

JNIEXPORT jstring JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_fileNext(
    JNIEnv *env, jobject, jlong file) {
    const char *json = tinyasr_file_next(from_handle<tinyasr_file>(file));
    if (json == nullptr) return nullptr;
    return copy_json(env, json);
}

JNIEXPORT void JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_fileFree(
    JNIEnv *, jobject, jlong file) {
    tinyasr_file_free(from_handle<tinyasr_file>(file));
}

JNIEXPORT void JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_sessionSetContext(
    JNIEnv *env, jobject, jlong session, jstring title, jstring description, jfloat score) {
    const char *t = title != nullptr ? env->GetStringUTFChars(title, nullptr) : nullptr;
    const char *d = description != nullptr ? env->GetStringUTFChars(description, nullptr) : nullptr;
    tinyasr_session_set_context(from_handle<tinyasr_session>(session), t, d, nullptr, score);
    if (t != nullptr) env->ReleaseStringUTFChars(title, t);
    if (d != nullptr) env->ReleaseStringUTFChars(description, d);
}

JNIEXPORT void JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_fileSetContext(
    JNIEnv *env, jobject, jlong file, jstring title, jstring description, jfloat score) {
    const char *t = title != nullptr ? env->GetStringUTFChars(title, nullptr) : nullptr;
    const char *d = description != nullptr ? env->GetStringUTFChars(description, nullptr) : nullptr;
    tinyasr_file_set_context(from_handle<tinyasr_file>(file), t, d, nullptr, score);
    if (t != nullptr) env->ReleaseStringUTFChars(title, t);
    if (d != nullptr) env->ReleaseStringUTFChars(description, d);
}

JNIEXPORT jlong JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_lidLoad(
    JNIEnv *env, jobject, jstring lid_path, jstring vad_path) {
    const char *lid = env->GetStringUTFChars(lid_path, nullptr);
    const char *vad = env->GetStringUTFChars(vad_path, nullptr);
    std::vector<uint8_t> lid_bytes;
    std::vector<uint8_t> vad_bytes;
    TinylidModel *model = nullptr;
    if (read_file(lid, &lid_bytes) && read_file(vad, &vad_bytes)) {
        model = tinylid_load(lid_bytes.data(), lid_bytes.size());
        // The VAD is what lets detection hear speech instead of the room around it; without
        // it the answer is not worth having, so a bad VAD fails the load like a bad model.
        if (model != nullptr &&
            tinylid_set_vad(model, vad_bytes.data(), vad_bytes.size()) != 0) {
            tinylid_free(model);
            model = nullptr;
        }
    }
    env->ReleaseStringUTFChars(lid_path, lid);
    env->ReleaseStringUTFChars(vad_path, vad);
    if (model == nullptr) g_last_error = "tinylid model could not load";
    return to_handle(model);
}

JNIEXPORT jstring JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_lidDetect(
    JNIEnv *env, jobject, jlong lid, jfloatArray pcm, jstring candidates) {
    const char *codes = env->GetStringUTFChars(candidates, nullptr);
    jsize count = env->GetArrayLength(pcm);
    jfloat *samples = env->GetFloatArrayElements(pcm, nullptr);
    char lang[32] = {};
    float p = 0.0f;
    int32_t found = tinylid_detect(from_handle<TinylidModel>(lid), samples,
                                   static_cast<size_t>(count), codes, lang, sizeof(lang), &p);
    env->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
    env->ReleaseStringUTFChars(candidates, codes);
    if (found != 1 || lang[0] == '\0') return nullptr;
    char out[64];
    std::snprintf(out, sizeof(out), "%s %f", lang, static_cast<double>(p));
    return to_jstring(env, out);
}

JNIEXPORT void JNICALL
Java_dev_patrickgold_florisboard_dictate_provider_TinyAsrNative_lidFree(
    JNIEnv *, jobject, jlong lid) {
    tinylid_free(from_handle<TinylidModel>(lid));
}

} // extern "C"
