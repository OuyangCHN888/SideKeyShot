// Zygisk entry for FlagSecure Whitelist.
// Only processes whose package name is present in whitelist.txt get LSPlant
// and the embedded hook dex loaded. No system_server hooks are installed.
#include <jni.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <unistd.h>

#include <algorithm>
#include <cctype>
#include <cerrno>
#include <cstdio>
#include <cstring>
#include <string>
#include <string_view>
#include <vector>

#include <android/log.h>

#include "dobby.h"
#include "lsplant.hpp"
#include "zygisk.hpp"

#define LOG_TAG "FlagSecureWhitelist"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

extern "C" const unsigned char kModuleDex[];
extern "C" const unsigned int kModuleDexSize;

extern void *ResolveArtSymbol(std::string_view symbol_name);
extern void *ResolveArtSymbolPrefix(std::string_view symbol_prefix);
extern void ReleaseArtSymbols();
extern bool RegisterHookBridgeNatives(JNIEnv *env, jclass hookBridge);

namespace {

constexpr const char *kWhitelistPath =
        "/data/adb/modules/flagsecure_whitelist/whitelist.txt";
constexpr const char *kWhitelistName = "whitelist.txt";
constexpr const char *kFallbackPackage = "com.chaoxing.mobile";
int g_moduleDirFd = -1;

long NowMs() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec * 1000L + ts.tv_nsec / 1000000L;
}

std::string Trim(std::string s) {
    auto notSpace = [](unsigned char c) { return !std::isspace(c); };
    s.erase(s.begin(), std::find_if(s.begin(), s.end(), notSpace));
    s.erase(std::find_if(s.rbegin(), s.rend(), notSpace).base(), s.end());
    return s;
}

// Read the whitelist every time a process starts. The file is tiny, and this
// makes edits effective for newly launched / restarted apps without reboot.
std::vector<std::string> LoadWhitelist() {
    std::vector<std::string> entries;
    int fd = -1;
    // Preferred: use the module-directory fd handed to us by Zygisk. Path
    // lookup under /data/adb is denied to Zygote on some SELinux policies,
    // but an already-open directory fd can still be used with openat().
    if (g_moduleDirFd >= 0) {
        fd = openat(g_moduleDirFd, kWhitelistName, O_RDONLY | O_CLOEXEC);
    }
    if (fd < 0) {
        fd = open(kWhitelistPath, O_RDONLY | O_CLOEXEC);
    }
    FILE *fp = fd >= 0 ? fdopen(fd, "r") : nullptr;
    if (fp) {
        char buf[256];
        while (fgets(buf, sizeof(buf), fp)) {
            std::string line(buf);
            auto hash = line.find('#');
            if (hash != std::string::npos) line.resize(hash);
            line = Trim(line);
            if (line.empty()) continue;
            if (line == "system" || line == "android") continue;
            entries.push_back(line);
        }
        fclose(fp);
        LOGI("whitelist loaded: %zu entries", entries.size());
    } else {
        if (fd >= 0) close(fd);
        LOGE("whitelist open failed: %s", strerror(errno));
    }
    if (entries.empty()) entries.emplace_back(kFallbackPackage);
    return entries;
}

// Match package name, ignoring process suffix: com.foo:remote -> com.foo.
bool IsWhitelisted(JNIEnv *env, jstring niceName, std::string &outPackage) {
    if (!niceName) return false;
    jsize len = env->GetStringLength(niceName);
    if (len <= 0 || len > 200) return false;
    std::string name(static_cast<size_t>(len), '\0');
    env->GetStringUTFRegion(niceName, 0, len, name.data());
    auto colon = name.find(':');
    if (colon != std::string::npos) name.resize(colon);
    if (name.empty()) return false;

    for (const auto &entry : LoadWhitelist()) {
        if (name == entry) {
            outPackage = name;
            return true;
        }
    }
    return false;
}

// ---- LSPlant glue ----

void *InlineHooker(void *target, void *hooker) {
    long pageSize = sysconf(_SC_PAGESIZE);
    if (pageSize <= 0) pageSize = 4096;
    auto addr = reinterpret_cast<uintptr_t>(target);
    auto start = addr & ~(static_cast<uintptr_t>(pageSize) - 1);
    auto end = (addr + 16 + static_cast<uintptr_t>(pageSize) - 1) &
               ~(static_cast<uintptr_t>(pageSize) - 1);
    mprotect(reinterpret_cast<void *>(start), end - start, PROT_READ | PROT_WRITE | PROT_EXEC);

    void *origin = nullptr;
    if (DobbyHook(target, reinterpret_cast<dobby_dummy_func_t>(hooker),
                  reinterpret_cast<dobby_dummy_func_t *>(&origin)) == 0 && origin) {
        return origin;
    }
    return nullptr;
}

bool InlineUnhooker(void *func) { return DobbyDestroy(func) == 0; }

long g_initMs = 0;

bool InitLsPlant(JNIEnv *env) {
    long t0 = NowMs();
    lsplant::InitInfo info;
    info.inline_hooker = InlineHooker;
    info.inline_unhooker = InlineUnhooker;
    info.art_symbol_resolver = ResolveArtSymbol;
    info.art_symbol_prefix_resolver = ResolveArtSymbolPrefix;
    bool ok = lsplant::Init(env, info);
    ReleaseArtSymbols();
    if (!ok) LOGE("lsplant::Init failed");
    g_initMs = NowMs() - t0;
    return ok;
}

void ClearPendingException(JNIEnv *env, const char *what) {
    if (!env->ExceptionCheck()) return;
    env->ExceptionClear();
    LOGE("pending exception in %s", what);
}

bool ExemptHiddenApi(JNIEnv *env) {
    jclass vmRuntime = env->FindClass("dalvik/system/VMRuntime");
    if (!vmRuntime) {
        ClearPendingException(env, "FindClass VMRuntime");
        return false;
    }
    jmethodID getRuntime = env->GetStaticMethodID(vmRuntime, "getRuntime",
                                                  "()Ldalvik/system/VMRuntime;");
    if (!getRuntime) {
        ClearPendingException(env, "GetStaticMethodID VMRuntime.getRuntime");
        env->DeleteLocalRef(vmRuntime);
        return false;
    }
    jobject runtime = env->CallStaticObjectMethod(vmRuntime, getRuntime);
    env->DeleteLocalRef(vmRuntime);
    if (!runtime) {
        ClearPendingException(env, "VMRuntime.getRuntime");
        return false;
    }
    jclass runtimeClass = env->GetObjectClass(runtime);
    jmethodID setExemptions = env->GetMethodID(runtimeClass, "setHiddenApiExemptions",
                                               "([Ljava/lang/String;)V");
    env->DeleteLocalRef(runtimeClass);
    if (!setExemptions) {
        ClearPendingException(env, "VMRuntime.setHiddenApiExemptions");
        env->DeleteLocalRef(runtime);
        return false;
    }
    jclass stringClass = env->FindClass("java/lang/String");
    jobjectArray prefixes = env->NewObjectArray(1, stringClass, nullptr);
    env->DeleteLocalRef(stringClass);
    jstring all = env->NewStringUTF("L");
    env->SetObjectArrayElement(prefixes, 0, all);
    env->DeleteLocalRef(all);
    env->CallVoidMethod(runtime, setExemptions, prefixes);
    env->DeleteLocalRef(prefixes);
    env->DeleteLocalRef(runtime);
    if (env->ExceptionCheck()) {
        ClearPendingException(env, "setHiddenApiExemptions");
        return false;
    }
    return true;
}

jobject g_moduleClassLoader = nullptr;

bool StartModule(JNIEnv *env, const std::string &pkg) {
    long startMs = NowMs();
    ExemptHiddenApi(env);

    jclass byteBufferClass = env->FindClass("java/nio/ByteBuffer");
    if (!byteBufferClass) {
        ClearPendingException(env, "FindClass ByteBuffer");
        return false;
    }
    jmethodID wrap = env->GetStaticMethodID(byteBufferClass, "wrap",
                                             "([B)Ljava/nio/ByteBuffer;");
    jbyteArray dexBytes = env->NewByteArray(static_cast<jsize>(kModuleDexSize));
    env->SetByteArrayRegion(dexBytes, 0, static_cast<jsize>(kModuleDexSize),
                            reinterpret_cast<const jbyte *>(kModuleDex));
    jobject buffer = env->CallStaticObjectMethod(byteBufferClass, wrap, dexBytes);
    env->DeleteLocalRef(dexBytes);
    if (!buffer) {
        ClearPendingException(env, "ByteBuffer.wrap");
        env->DeleteLocalRef(byteBufferClass);
        return false;
    }

    jclass imdclClass = env->FindClass("dalvik/system/InMemoryDexClassLoader");
    if (!imdclClass) {
        ClearPendingException(env, "FindClass InMemoryDexClassLoader");
        env->DeleteLocalRef(buffer);
        env->DeleteLocalRef(byteBufferClass);
        return false;
    }
    jmethodID ctor = env->GetMethodID(imdclClass, "<init>",
                                      "(Ljava/nio/ByteBuffer;Ljava/lang/ClassLoader;)V");
    jobject loader = ctor ? env->NewObject(imdclClass, ctor, buffer, nullptr) : nullptr;
    env->DeleteLocalRef(imdclClass);
    env->DeleteLocalRef(buffer);
    env->DeleteLocalRef(byteBufferClass);
    if (!loader) {
        ClearPendingException(env, "InMemoryDexClassLoader.<init>");
        return false;
    }

    if (g_moduleClassLoader) env->DeleteGlobalRef(g_moduleClassLoader);
    g_moduleClassLoader = env->NewGlobalRef(loader);

    jclass classLoaderClass = env->FindClass("java/lang/ClassLoader");
    jmethodID loadClass = env->GetMethodID(classLoaderClass, "loadClass",
                                            "(Ljava/lang/String;)Ljava/lang/Class;");
    auto loadCls = [&](const char *name) -> jclass {
        jstring jname = env->NewStringUTF(name);
        jobject cls = env->CallObjectMethod(loader, loadClass, jname);
        env->DeleteLocalRef(jname);
        if (!cls) {
            ClearPendingException(env, name);
            return nullptr;
        }
        return static_cast<jclass>(cls);
    };

    jclass hookBridge = loadCls("io.github.lsposed.disableflagsecure.hook.HookBridge");
    if (hookBridge && !RegisterHookBridgeNatives(env, hookBridge)) {
        env->DeleteLocalRef(hookBridge);
        hookBridge = nullptr;
    }

    jclass mainClass = loadCls("io.github.lsposed.disableflagsecure.DisableFlagSecure");
    env->DeleteLocalRef(classLoaderClass);

    bool ok = false;
    if (mainClass && hookBridge) {
        jmethodID onProcessStart = env->GetStaticMethodID(
                mainClass, "onProcessStart", "(Ljava/lang/String;Z)V");
        if (onProcessStart) {
            jstring jpkg = env->NewStringUTF(pkg.c_str());
            env->CallStaticVoidMethod(mainClass, onProcessStart, jpkg, JNI_FALSE);
            env->DeleteLocalRef(jpkg);
            if (env->ExceptionCheck()) {
                env->ExceptionDescribe();
                env->ExceptionClear();
                LOGE("DisableFlagSecure.onProcessStart threw");
            } else {
                LOGI("module started in %s lsplant-init=%ldms total=%ldms", pkg.c_str(),
                     g_initMs, NowMs() - startMs);
                ok = true;
            }
        } else {
            ClearPendingException(env, "GetStaticMethodID onProcessStart");
        }
    } else {
        LOGE("failed to load module classes (main=%p bridge=%p)", mainClass, hookBridge);
    }
    if (mainClass) env->DeleteLocalRef(mainClass);
    if (hookBridge) env->DeleteLocalRef(hookBridge);
    return ok;
}

class Module : public zygisk::ModuleBase {
public:
    void onLoad(zygisk::Api *api, JNIEnv *env) override {
        api_ = api;
        env_ = env;
        int dirFd = api->getModuleDir();
        if (dirFd >= 0) {
            g_moduleDirFd = dup(dirFd);
            close(dirFd);
        }
    }

    void preAppSpecialize(zygisk::AppSpecializeArgs *args) override {
        std::string pkg;
        if (!IsWhitelisted(env_, args->nice_name, pkg)) {
            api_->setOption(zygisk::Option::DLCLOSE_MODULE_LIBRARY);
            return;
        }
        inScope_ = true;
        pkg_ = pkg;
        LOGI("whitelist match: %s", pkg_.c_str());
        booted_ = InitLsPlant(env_);
        if (!booted_) LOGE("lsplant init failed in %s", pkg_.c_str());
    }

    void postAppSpecialize(const zygisk::AppSpecializeArgs *) override {
        if (!inScope_ || !booted_) return;
        if (!StartModule(env_, pkg_)) {
            LOGE("module start failed in %s", pkg_.c_str());
        }
    }

    // This module is intentionally app-process only. Do not hook system_server.
    void preServerSpecialize(zygisk::ServerSpecializeArgs *) override {
        api_->setOption(zygisk::Option::DLCLOSE_MODULE_LIBRARY);
    }

    void postServerSpecialize(const zygisk::ServerSpecializeArgs *) override {}

private:
    zygisk::Api *api_ = nullptr;
    JNIEnv *env_ = nullptr;
    bool inScope_ = false;
    bool booted_ = false;
    std::string pkg_;
};

}  // namespace

REGISTER_ZYGISK_MODULE(Module)
