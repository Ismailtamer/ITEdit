// JNI bridge for offline captions (P3-01). Returns results as plain text lines so the Kotlin side stays simple:
//   S\t<t0 ms>\t<t1 ms>\t<segment text>
//   W\t<t0 ms>\t<t1 ms>\t<word text>
//   L\t0\t0\t<language code Whisper used>   (first line)
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <string>
#include "whisper.h"

namespace {

struct Handle {
    whisper_context *ctx = nullptr;
    std::atomic<bool> abort{false};
};

struct Progress {
    Handle *handle;
    JNIEnv *env;
    jobject listener;
    jmethodID method;
    int last;
};

std::string clean(const char *text) {
    std::string s = text ? text : "";
    for (auto &c : s) {
        if (c == '\t' || c == '\n' || c == '\r') c = ' ';
    }
    return s;
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_dev_itedit_core_whisper_WhisperEngine_nativeInit(JNIEnv *env, jclass, jstring modelPath) {
    const char *path = env->GetStringUTFChars(modelPath, nullptr);
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    params.flash_attn = true;
    whisper_context *ctx = whisper_init_from_file_with_params(path, params);
    env->ReleaseStringUTFChars(modelPath, path);
    if (ctx == nullptr) return 0;
    auto *h = new Handle();
    h->ctx = ctx;
    return reinterpret_cast<jlong>(h);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_itedit_core_whisper_WhisperEngine_nativeFree(JNIEnv *, jclass, jlong handle) {
    auto *h = reinterpret_cast<Handle *>(handle);
    if (h == nullptr) return;
    whisper_free(h->ctx);
    delete h;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_itedit_core_whisper_WhisperEngine_nativeAbort(JNIEnv *, jclass, jlong handle) {
    auto *h = reinterpret_cast<Handle *>(handle);
    if (h != nullptr) h->abort = true;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_itedit_core_whisper_WhisperEngine_nativeTranscribe(
        JNIEnv *env, jclass, jlong handle, jfloatArray samples, jstring language, jint threads, jboolean translate,
        jstring prompt, jobject listener) {
    auto *h = reinterpret_cast<Handle *>(handle);
    if (h == nullptr) return nullptr;
    // An abort that came in before this call still counts; the flag is cleared when the job ends.

    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    const char *lang = env->GetStringUTFChars(language, nullptr);
    std::string langCopy = lang;
    env->ReleaseStringUTFChars(language, lang);
    p.language = langCopy.c_str();
    p.n_threads = threads;
    p.translate = translate;
    p.token_timestamps = true;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_special = false;
    p.print_timestamps = false;
    p.no_context = true;
    std::string promptCopy;
    if (prompt != nullptr) {
        const char *pr = env->GetStringUTFChars(prompt, nullptr);
        if (pr != nullptr) {
            promptCopy = pr;
            env->ReleaseStringUTFChars(prompt, pr);
        }
        if (!promptCopy.empty()) p.initial_prompt = promptCopy.c_str();
    }

    Progress progress{h, env, listener, nullptr, -1};
    if (listener != nullptr) {
        jclass cls = env->GetObjectClass(listener);
        progress.method = env->GetMethodID(cls, "onProgress", "(I)V");
    }
    p.progress_callback = [](whisper_context *, whisper_state *, int percent, void *user) {
        auto *pr = static_cast<Progress *>(user);
        if (pr->method != nullptr && percent != pr->last) {
            pr->last = percent;
            pr->env->CallVoidMethod(pr->listener, pr->method, percent);
            if (pr->env->ExceptionCheck()) {
                // Leave the exception pending for Java and stop: no more JNI calls until we return.
                pr->method = nullptr;
                pr->handle->abort = true;
            }
        }
    };
    p.progress_callback_user_data = &progress;
    p.abort_callback = [](void *user) { return static_cast<Handle *>(user)->abort.load(); };
    p.abort_callback_user_data = h;

    jsize n = env->GetArrayLength(samples);
    jfloat *pcm = env->GetFloatArrayElements(samples, nullptr);
    int rc = whisper_full(h->ctx, p, pcm, n);
    bool aborted = h->abort.exchange(false);
    // Release is allowed with an exception pending.
    env->ReleaseFloatArrayElements(samples, pcm, JNI_ABORT);
    if (env->ExceptionCheck()) return nullptr;  // from onProgress; Java rethrows it
    if (rc != 0 || aborted) return nullptr;

    std::string out;
    const char *heard = whisper_lang_str(whisper_full_lang_id(h->ctx));
    if (heard != nullptr) out += std::string("L\t0\t0\t") + heard + "\n";
    const int segments = whisper_full_n_segments(h->ctx);
    for (int i = 0; i < segments; ++i) {
        // Segment times are in 10 ms units.
        long t0 = static_cast<long>(whisper_full_get_segment_t0(h->ctx, i)) * 10;
        long t1 = static_cast<long>(whisper_full_get_segment_t1(h->ctx, i)) * 10;
        out += "S\t" + std::to_string(t0) + "\t" + std::to_string(t1) + "\t" +
               clean(whisper_full_get_segment_text(h->ctx, i)) + "\n";
        // Tokens are sub-word pieces (and can split a multi-byte letter): join them into whole words, a new word
        // starting at each leading space.
        std::string word;
        long w0 = 0, w1 = 0;
        auto flush = [&]() {
            if (!word.empty() && word.find_first_not_of(' ') != std::string::npos) {
                out += "W\t" + std::to_string(w0) + "\t" + std::to_string(w1) + "\t" + word + "\n";
            }
            word.clear();
        };
        const int tokens = whisper_full_n_tokens(h->ctx, i);
        for (int j = 0; j < tokens; ++j) {
            whisper_token_data data = whisper_full_get_token_data(h->ctx, i, j);
            if (data.id >= whisper_token_eot(h->ctx)) continue;  // timestamps and special tokens
            std::string text = clean(whisper_full_get_token_text(h->ctx, i, j));
            if (text.empty()) continue;
            if (text[0] == ' ' || word.empty()) {
                flush();
                w0 = static_cast<long>(data.t0) * 10;
            }
            word += text;
            w1 = static_cast<long>(data.t1) * 10;
        }
        flush();
    }
    // Raw UTF-8 bytes: NewStringUTF needs modified UTF-8 and aborts on emoji or a damaged letter.
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(out.size()));
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(out.size()), reinterpret_cast<const jbyte *>(out.data()));
    return bytes;
}
