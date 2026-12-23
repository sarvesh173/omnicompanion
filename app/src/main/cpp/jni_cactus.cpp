#include <jni.h>
#include <vector>
#include <cstring>
#include <cstdio>
#include "cactus.h"

// Smoke-test JNI bridge: com.personal.omnicompanion.ai.CactusNative
// Only proves libcactus.a links and its cactus_* symbols resolve.

extern "C" JNIEXPORT jint JNICALL
Java_com_personal_omnicompanion_ai_CactusNative_nativeLoad(JNIEnv* env, jobject thiz, jbyteArray data) {
    (void)thiz;
    if (!data) return -1;
    jsize len = env->GetArrayLength(data);
    jboolean isCopy = JNI_FALSE;
    jbyte* ptr = env->GetByteArrayElements(data, &isCopy);
    if (!ptr) return -1;
    jint rc = cactus_load(reinterpret_cast<const unsigned char*>(ptr), static_cast<unsigned long long>(len));
    env->ReleaseByteArrayElements(data, ptr, JNI_ABORT);
    return rc;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_personal_omnicompanion_ai_CactusNative_nativeInit(JNIEnv* env, jobject thiz,
    jstring systemPrompt, jstring toolsJson, jstring toolIndexPath) {
    (void)thiz;
    const char* sys = systemPrompt ? env->GetStringUTFChars(systemPrompt, nullptr) : nullptr;
    const char* tools = toolsJson ? env->GetStringUTFChars(toolsJson, nullptr) : nullptr;
    const char* idx = toolIndexPath ? env->GetStringUTFChars(toolIndexPath, nullptr) : nullptr;
    jint rc = cactus_init(sys ? sys : "", tools ? tools : "", idx ? idx : "");
    if (sys) env->ReleaseStringUTFChars(systemPrompt, sys);
    if (tools) env->ReleaseStringUTFChars(toolsJson, tools);
    if (idx) env->ReleaseStringUTFChars(toolIndexPath, idx);
    return rc;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_personal_omnicompanion_ai_CactusNative_nativeComplete(JNIEnv* env, jobject thiz,
    jstring input, jint maxNewTokens) {
    (void)thiz;
    if (!input) return nullptr;
    const char* in = env->GetStringUTFChars(input, nullptr);
    if (!in) return nullptr;
    std::vector<char> buf(64 * 1024, '\0');
    int rc = cactus_complete(in, nullptr, 0, maxNewTokens, buf.data(), static_cast<int>(buf.size()));
    env->ReleaseStringUTFChars(input, in);
    if (rc < 0) return nullptr;
    return env->NewStringUTF(buf.data());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_personal_omnicompanion_ai_CactusNative_nativeLastError(JNIEnv* env, jobject thiz) {
    (void)thiz;
    const char* err = cactus_last_error();
    return env->NewStringUTF(err ? err : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_personal_omnicompanion_ai_CactusNative_nativeVersion(JNIEnv* env, jobject thiz) {
    (void)thiz;
    char b[32];
    std::snprintf(b, sizeof(b), "%d", cactus_models());
    return env->NewStringUTF(b);
}
