// JNI bridge for TinyASR (on-phone captions). A recognition returns the JSON arrays tinyasr_file_next gives, one per line:
//   [{"text":"Hello,","start":0.52,"end":0.9,"join":true}, ...]
// The first line is "L<language code the model used>".
#include <jni.h>
#include <algorithm>
#include <atomic>
#include <string>
#include <vector>
#include "tinyasr.h"

namespace {

struct Handle {
    tinyasr_models *models = nullptr;
    std::atomic<bool> abort{false};
};

struct Progress {
    JNIEnv *env;
    jobject listener;
    jmethodID method;
};

}  // namespace

// Loads the model (.tzf, ungzipped) and Silero VAD (.onnx). Returns 0 and fills [error] (one element) on failure.
extern "C" JNIEXPORT jlong JNICALL
Java_dev_itedit_core_whisper_TinyAsrEngine_nativeInit(JNIEnv *env, jclass, jstring asr, jstring vad, jobjectArray error) {
    const char *a = env->GetStringUTFChars(asr, nullptr);
    const char *v = env->GetStringUTFChars(vad, nullptr);
    char err[512] = {0};
    tinyasr_models *m = tinyasr_load_file(a, v, err, sizeof err);
    env->ReleaseStringUTFChars(asr, a);
    env->ReleaseStringUTFChars(vad, v);
    if (m == nullptr) {
        env->SetObjectArrayElement(error, 0, env->NewStringUTF(err));
        return 0;
    }
    auto *h = new Handle();
    h->models = m;
    return reinterpret_cast<jlong>(h);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_itedit_core_whisper_TinyAsrEngine_nativeFree(JNIEnv *, jclass, jlong handle) {
    auto *h = reinterpret_cast<Handle *>(handle);
    if (h == nullptr) return;
    tinyasr_free(h->models);
    delete h;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_itedit_core_whisper_TinyAsrEngine_nativeAbort(JNIEnv *, jclass, jlong handle) {
    auto *h = reinterpret_cast<Handle *>(handle);
    if (h != nullptr) h->abort = true;
}

// The languages the model file names, one per line.
extern "C" JNIEXPORT jstring JNICALL
Java_dev_itedit_core_whisper_TinyAsrEngine_nativeLanguages(JNIEnv *env, jclass, jlong handle) {
    auto *h = reinterpret_cast<Handle *>(handle);
    if (h == nullptr) return env->NewStringUTF("");
    std::string out;
    for (uint32_t i = 0; i < tinyasr_lang_count(h->models); i++) {
        out += tinyasr_lang(h->models, i);
        out += '\n';
    }
    return env->NewStringUTF(out.c_str());
}

// Recognises 16 kHz mono [samples] in one [language]. Returns null when aborted, else the text described at the top;
// a failure comes back as one line starting with "E".
extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_itedit_core_whisper_TinyAsrEngine_nativeTranscribe(
    JNIEnv *env, jclass, jlong handle, jfloatArray samples, jstring language, jint threads, jobject listener) {
    auto *h = reinterpret_cast<Handle *>(handle);
    tinyasr_set_threads(h->models, threads);
    const char *lang = env->GetStringUTFChars(language, nullptr);
    char err[512] = {0};
    tinyasr_file *f = tinyasr_file_new(h->models, lang, 0, err, sizeof err);
    env->ReleaseStringUTFChars(language, lang);
    auto result = [&](const std::string &s) {
        jbyteArray out = env->NewByteArray(static_cast<jsize>(s.size()));
        env->SetByteArrayRegion(out, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte *>(s.data()));
        return out;
    };
    if (f == nullptr) return result(std::string("E") + err);

    Progress progress{env, listener, nullptr};
    if (listener != nullptr) {
        jclass cls = env->GetObjectClass(listener);
        progress.method = env->GetMethodID(cls, "onProgress", "(I)V");
    }
    std::string out = std::string("L") + tinyasr_file_lang(f) + "\n";
    const jsize total = env->GetArrayLength(samples);
    jfloat *pcm = env->GetFloatArrayElements(samples, nullptr);
    const jsize chunk = 16000 * 10;
    int last = -1;
    auto drain = [&]() {
        while (const char *piece = tinyasr_file_next(f)) {
            out += piece;
            out += '\n';
        }
    };
    bool aborted = false;
    for (jsize at = 0; at < total && !aborted; at += chunk) {
        if (h->abort) { aborted = true; break; }
        tinyasr_file_push(f, pcm + at, static_cast<size_t>(std::min(chunk, total - at)));
        drain();
        const int pct = static_cast<int>(tinyasr_file_progress(f) * 100);
        if (progress.method != nullptr && pct != last) {
            last = pct;
            env->CallVoidMethod(listener, progress.method, pct);
            if (env->ExceptionCheck()) { aborted = true; break; }
        }
    }
    env->ReleaseFloatArrayElements(samples, pcm, JNI_ABORT);
    if (!aborted) {
        tinyasr_file_finish(f);
        drain();
    }
    tinyasr_file_free(f);
    h->abort = false;
    if (env->ExceptionCheck()) return nullptr;
    return aborted ? nullptr : result(out);
}
