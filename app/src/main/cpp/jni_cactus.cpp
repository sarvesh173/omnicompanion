#include <jni.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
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
Java_com_personal_omnicompanion_ai_CactusNative_nativeLoadPath(JNIEnv* env, jobject thiz, jstring path) {
    (void)thiz;
    if (!path) return -1;
    const char* p = env->GetStringUTFChars(path, nullptr);
    if (!p) return -1;
    int fd = open(p, O_RDONLY);
    env->ReleaseStringUTFChars(path, p);
    if (fd < 0) return -1;
    struct stat st;
    if (fstat(fd, &st) != 0 || st.st_size <= 0) { close(fd); return -1; }
    void* mem = mmap(nullptr, st.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
    if (mem == MAP_FAILED) { close(fd); return -1; }
    jint rc = cactus_load(reinterpret_cast<const unsigned char*>(mem), static_cast<unsigned long long>(st.st_size));
    // NOTE: assumes cactus_load copies/parses eagerly; if engine retains pointer this is still unsafe - verify on device via complete test.
    munmap(mem, st.st_size);
    close(fd);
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
    const int cap = 64 * 1024;
    std::vector<char> buf(cap + 1, '\0');
    int rc = cactus_complete(in, nullptr, 0, maxNewTokens, buf.data(), cap);
    env->ReleaseStringUTFChars(input, in);
    if (rc < 0) return nullptr;
    buf[cap] = '\0';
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
