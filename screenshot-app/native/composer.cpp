#include "composer.h"

#include <android/api-level.h>
#include <dlfcn.h>
#include <array>
#include <cstddef>
#include <cstdio>
#include <cstring>
#include <initializer_list>
#include <new>

namespace {
constexpr int kTopLayer = 0x7FFFFFF;
constexpr int kCreateHidden = 0x4;
// AOSP libs/gui/include/gui/LayerState.h 中的 eLayerSkipScreenshot。
constexpr uint32_t kSkipScreenshot = 0x40;

template<class Function>
Function lookup(void* library, std::initializer_list<const char*> names) {
    if (library != nullptr) {
        for (const char* name : names) {
            if (void* address = dlsym(library, name)) return reinterpret_cast<Function>(address);
        }
    }
    return nullptr;
}

// arm64 的 sp<T> 是一个指针，非平凡返回值通过间接结果槽传递。
// 本地包装不自行释放，持有者在确定 RefBase 地址后调用平台 decStrong。
struct Strong {
    void* pointer = nullptr;
    ~Strong() { }
};

constexpr const char* kCreateChecked =
        "_ZN7android21SurfaceComposerClient20createSurfaceCheckedERKNS_7String8EjjiPNS_2spINS_14SurfaceControlEEEiRKNS4_INS_7IBinderEEERKNS_3gui13LayerMetadataEPj";
constexpr const char* kCreateWithGuiMetadata =
        "_ZN7android21SurfaceComposerClient13createSurfaceERKNS_7String8EjjiiRKNS_2spINS_7IBinderEEERKNS_3gui13LayerMetadataEPj";
constexpr const char* kCreateWithLegacyMetadata =
        "_ZN7android21SurfaceComposerClient13createSurfaceERKNS_7String8EjjijRKNS_2spINS_7IBinderEEENS_13LayerMetadataEPj";
constexpr const char* kCreateSimple =
        "_ZN7android21SurfaceComposerClient13createSurfaceERKNS_7String8Ejjij";
}

struct Composer::Platform {
    using Singleton = Strong (*)();
    using Release = void (*)(void*, const void*);
    using CheckedCreate = int (*)(void*, const void*, uint32_t, uint32_t, int, Strong*, int,
                                   const Strong*, const void*, uint32_t*);
    using Create = Strong (*)(void*, const void*, uint32_t, uint32_t, int, int,
                              const Strong*, const void*, uint32_t*);
    using CreateSimple = Strong (*)(void*, const void*, uint32_t, uint32_t, int, int);
    using Toggle = void* (*)(void*, const Strong*, bool);
    using Visibility = void* (*)(void*, const Strong*);

    void* gui = nullptr;
    void* binder = nullptr;
    void* utils = nullptr;
    Strong client;
    Strong layer;
    Strong surface;
    // Ace 6 SDK 37 的 libandroid 调用点分配 0x248 字节。预留空间并维持 arm64 对齐。
    alignas(16) std::array<std::byte, 1024> transaction{};
    void (*transactionDtor)(void*) = nullptr;

    Release release = nullptr;
    void (*stringCtor)(void*, const char*) = nullptr;
    void (*stringDtor)(void*) = nullptr;
    void (*metadataCtor)(void*) = nullptr;
    void (*metadataDtor)(void*) = nullptr;
    CheckedCreate createChecked = nullptr;
    Create create = nullptr;
    CreateSimple createSimple = nullptr;
    Strong (*getSurface)(void*) = nullptr;
    void* (*setLayer)(void*, const Strong*, int) = nullptr;
    void* (*setPosition)(void*, const Strong*, float, float) = nullptr;
    void* (*setFlags)(void*, const Strong*, uint32_t, uint32_t) = nullptr;
    Toggle setTrustedOverlay = nullptr;
    Toggle setSkipScreenshot = nullptr;
    Visibility show = nullptr;
    Visibility hide = nullptr;
    int (*apply)(void*, bool, bool) = nullptr;
    int (*applyLegacy)(void*, bool) = nullptr;
    int (*surfaceLock)(void*, ANativeWindow_Buffer*, ARect*) = nullptr;
    int (*surfacePost)(void*) = nullptr;

    void drop(Strong& value) const {
        if (value.pointer != nullptr) release(value.pointer, &value);
        value.pointer = nullptr;
    }

    ~Platform() {
        if (transactionDtor) transactionDtor(transaction.data());
        drop(surface);
        drop(layer);
        drop(client);
        // Binder 线程可能仍在处理回调，系统库交给进程退出时释放。
    }

    bool open() {
        if (android_get_device_api_level() != 37) return false;
        gui = dlopen("libgui.so", RTLD_NOW | RTLD_LOCAL);
        binder = dlopen("libbinder.so", RTLD_NOW | RTLD_LOCAL);
        utils = dlopen("libutils.so", RTLD_NOW | RTLD_LOCAL);
        if (!gui || !binder || !utils) return false;

        const auto getClient = lookup<Singleton>(gui, {"_ZN7android21SurfaceComposerClient10getDefaultEv"});
        const auto getProcess = lookup<Singleton>(binder, {"_ZN7android12ProcessState4selfEv"});
        const auto startPool = lookup<void (*)(void*)>(binder, {"_ZN7android12ProcessState15startThreadPoolEv"});
        release = lookup<Release>(utils, {"_ZNK7android7RefBase9decStrongEPKv"});
        stringCtor = lookup<decltype(stringCtor)>(utils, {"_ZN7android7String8C1EPKc", "_ZN7android7String8C2EPKc"});
        stringDtor = lookup<decltype(stringDtor)>(utils, {"_ZN7android7String8D1Ev", "_ZN7android7String8D2Ev"});
        metadataCtor = lookup<decltype(metadataCtor)>(gui,
                {"_ZN7android3gui13LayerMetadataC1Ev", "_ZN7android3gui13LayerMetadataC2Ev",
                 "_ZN7android13LayerMetadataC1Ev", "_ZN7android13LayerMetadataC2Ev"});
        metadataDtor = lookup<decltype(metadataDtor)>(gui,
                {"_ZN7android3gui13LayerMetadataD1Ev", "_ZN7android13LayerMetadataD1Ev"});
        createChecked = lookup<CheckedCreate>(gui, {kCreateChecked});
        create = lookup<Create>(gui, {kCreateWithGuiMetadata, kCreateWithLegacyMetadata});
        createSimple = lookup<CreateSimple>(gui, {kCreateSimple});
        getSurface = lookup<decltype(getSurface)>(gui, {"_ZN7android14SurfaceControl10getSurfaceEv"});
        setLayer = lookup<decltype(setLayer)>(gui, {"_ZN7android21SurfaceComposerClient11Transaction8setLayerERKNS_2spINS_14SurfaceControlEEEi"});
        setPosition = lookup<decltype(setPosition)>(gui, {"_ZN7android21SurfaceComposerClient11Transaction11setPositionERKNS_2spINS_14SurfaceControlEEEff"});
        setFlags = lookup<decltype(setFlags)>(gui, {"_ZN7android21SurfaceComposerClient11Transaction8setFlagsERKNS_2spINS_14SurfaceControlEEEjj"});
        setTrustedOverlay = lookup<Toggle>(gui, {"_ZN7android21SurfaceComposerClient11Transaction17setTrustedOverlayERKNS_2spINS_14SurfaceControlEEEb"});
        setSkipScreenshot = lookup<Toggle>(gui, {"_ZN7android21SurfaceComposerClient11Transaction17setSkipScreenshotERKNS_2spINS_14SurfaceControlEEEb"});
        show = lookup<Visibility>(gui, {"_ZN7android21SurfaceComposerClient11Transaction4showERKNS_2spINS_14SurfaceControlEEE"});
        hide = lookup<Visibility>(gui, {"_ZN7android21SurfaceComposerClient11Transaction4hideERKNS_2spINS_14SurfaceControlEEE"});
        apply = lookup<decltype(apply)>(gui, {"_ZN7android21SurfaceComposerClient11Transaction5applyEbb"});
        applyLegacy = lookup<decltype(applyLegacy)>(gui, {"_ZN7android21SurfaceComposerClient11Transaction5applyEb"});
        const auto transactionCtor = lookup<void (*)(void*)>(gui,
                {"_ZN7android21SurfaceComposerClient11TransactionC1Ev",
                 "_ZN7android21SurfaceComposerClient11TransactionC2Ev"});
        const auto transactionVtable = lookup<void**>(gui, {"_ZTVN7android21SurfaceComposerClient11TransactionE"});
        const auto exportedDtor = lookup<void (*)(void*)>(gui,
                {"_ZN7android21SurfaceComposerClient11TransactionD1Ev",
                 "_ZN7android21SurfaceComposerClient11TransactionD2Ev"});
        surfaceLock = lookup<decltype(surfaceLock)>(gui, {"_ZN7android7Surface4lockEP20ANativeWindow_BufferP5ARect"});
        surfacePost = lookup<decltype(surfacePost)>(gui, {"_ZN7android7Surface13unlockAndPostEv"});
        if (!getClient || !getProcess || !startPool || !release || !stringCtor || !stringDtor ||
            (!(createChecked || create) && !createSimple) || ((createChecked || create) && !metadataCtor) ||
            !getSurface || !setLayer || !setPosition || !setTrustedOverlay || (!setSkipScreenshot && !setFlags) ||
            !show || !hide || (!apply && !applyLegacy) || !surfaceLock || !surfacePost ||
            !transactionCtor || !transactionVtable) return false;

        transactionCtor(transaction.data());
        void** vptr = nullptr;
        std::memcpy(&vptr, transaction.data(), sizeof(vptr));
        if (vptr != transactionVtable + 2) return false;
        // 系统库隐藏析构函数符号时，从已核对的虚表调用完整对象析构槽。
        transactionDtor = exportedDtor ? exportedDtor : reinterpret_cast<void (*)(void*)>(vptr[0]);
        if (!transactionDtor) return false;

        Strong process = getProcess();
        if (!process.pointer) return false;
        startPool(process.pointer);
        // ProcessState 的 RefBase 是虚基类。句柄保留到进程退出，避免手工转换虚基类地址。
        new (&client) Strong(getClient());
        return client.pointer != nullptr;
    }

    bool createLayer(int width, int height) {
        drop(surface);
        drop(layer);
        alignas(16) unsigned char name[32]{};
        alignas(16) unsigned char metadata[256]{};
        stringCtor(name, "ovl-panel");
        const Strong parent;
        uint32_t transform = 0;
        int result = 0;
        if (createChecked || create) {
            metadataCtor(metadata);
            if (createChecked) {
                result = createChecked(client.pointer, name, width, height, WINDOW_FORMAT_RGBA_8888, &layer,
                                       kCreateHidden, &parent, metadata, &transform);
            } else {
                new (&layer) Strong(create(client.pointer, name, width, height, WINDOW_FORMAT_RGBA_8888,
                                          kCreateHidden, &parent, metadata, &transform));
            }
            if (metadataDtor) metadataDtor(metadata);
        } else {
            new (&layer) Strong(createSimple(client.pointer, name, width, height, WINDOW_FORMAT_RGBA_8888, kCreateHidden));
        }
        stringDtor(name);
        if (result != 0) std::fprintf(stderr, "创建图层失败: %d\n", result);
        return result == 0 && layer.pointer != nullptr;
    }

    bool transact(int x, int y, bool visible, bool configure) {
        if (!layer.pointer) return false;
        void* txn = transaction.data();
        if (configure) {
            setLayer(txn, &layer, kTopLayer);
            setTrustedOverlay(txn, &layer, true);
            if (setSkipScreenshot) setSkipScreenshot(txn, &layer, true);
            else setFlags(txn, &layer, kSkipScreenshot, kSkipScreenshot);
        }
        setPosition(txn, &layer, static_cast<float>(x), static_cast<float>(y));
        (visible ? show : hide)(txn, &layer);
        return (apply ? apply(txn, true, false) : applyLegacy(txn, true)) == 0;
    }

    bool position(int x, int y) {
        if (!layer.pointer) return false;
        void* txn = transaction.data();
        setPosition(txn, &layer, static_cast<float>(x), static_cast<float>(y));
        return (apply ? apply(txn, false, false) : applyLegacy(txn, false)) == 0;
    }
};

Composer::Composer() : platform(std::make_unique<Platform>()) { }
Composer::~Composer() = default;

bool Composer::connect() { return platform->open(); }

bool Composer::configure(int width, int height, int x, int y) {
    if (!platform->createLayer(width, height) || !platform->transact(x, y, false, true)) return false;
    // SurfaceControl 会为此 Surface 初始化系统的 BLASTBufferQueue。
    new (&platform->surface) Strong(platform->getSurface(platform->layer.pointer));
    return platform->surface.pointer != nullptr;
}

bool Composer::place(int x, int y, bool visible) {
    return platform->transact(x, y, visible, false);
}

bool Composer::move(int x, int y) { return platform->position(x, y); }

bool Composer::lock(ANativeWindow_Buffer& buffer) {
    return platform->surface.pointer && platform->surfaceLock(platform->surface.pointer, &buffer, nullptr) == 0;
}

bool Composer::post() {
    return platform->surface.pointer && platform->surfacePost(platform->surface.pointer) == 0;
}
