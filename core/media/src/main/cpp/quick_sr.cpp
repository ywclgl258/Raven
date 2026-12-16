#include <android/bitmap.h>
#include <android/log.h>
#include <jni.h>
#include <algorithm>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

// C API of the pinned libncnn.so. Only GPU discovery needs the C++ entry point.
namespace ncnn { int get_gpu_count(); }
using Handle = void*;
extern "C" {
Handle ncnn_net_create();
void ncnn_net_destroy(Handle);
Handle ncnn_net_get_option(Handle);
void ncnn_option_set_use_vulkan_compute(Handle, int);
void ncnn_option_set_use_fp16_arithmetic(Handle, int);
void ncnn_option_set_use_fp16_packed(Handle, int);
void ncnn_option_set_use_fp16_storage(Handle, int);
int ncnn_option_get_use_vulkan_compute(Handle);
void ncnn_net_set_vulkan_device(Handle, int);
int ncnn_net_load_param(Handle, const char*);
int ncnn_net_load_model(Handle, const char*);
Handle ncnn_mat_from_pixels(const unsigned char*, int, int, int, int, Handle);
void ncnn_mat_to_pixels(Handle, unsigned char*, int, int);
void ncnn_mat_substract_mean_normalize(Handle, const float*, const float*);
void ncnn_mat_destroy(Handle);
int ncnn_mat_get_w(Handle);
int ncnn_mat_get_h(Handle);
int ncnn_mat_get_c(Handle);
Handle ncnn_extractor_create(Handle);
int ncnn_extractor_input(Handle, const char*, Handle);
int ncnn_extractor_extract(Handle, const char*, Handle*);
void ncnn_extractor_destroy(Handle);
}

namespace {
constexpr int tile = 200;
constexpr int halo = 4; // Four 3x3 convolutions
constexpr int rgbaToRgb = 4 | (1 << 16);
constexpr int rgbToRgba = 1 | (4 << 16);
using Byte = unsigned char;
using Resource = std::unique_ptr<void, void(*)(Handle)>;

struct Bitmap {
    JNIEnv* env;
    jobject obj;
    AndroidBitmapInfo info{};
    void* data = nullptr;

    bool lock() {
        return AndroidBitmap_getInfo(env, obj, &info) == ANDROID_BITMAP_RESULT_SUCCESS &&
               info.format == ANDROID_BITMAP_FORMAT_RGBA_8888 && info.width && info.height &&
               AndroidBitmap_lockPixels(env, obj, &data) == ANDROID_BITMAP_RESULT_SUCCESS && data;
    }
    ~Bitmap() { if (data) AndroidBitmap_unlockPixels(env, obj); }
    Byte* row(int y) const { return static_cast<Byte*>(data) + size_t(y) * info.stride; }
};

struct Utf {
    JNIEnv* env;
    jstring value;
    const char* text = env->GetStringUTFChars(value, nullptr);
    ~Utf() { if (text) env->ReleaseStringUTFChars(value, text); }
};

// The caller serializes access. Keep only the most recently used scale resident.
Handle loadNet(const char* param, const char* weights) {
    static Resource net(nullptr, ncnn_net_destroy);
    static std::string path;
    if (net && path == param) return net.get();
    Resource next(ncnn_net_create(), ncnn_net_destroy);
    if (!next) return nullptr;
    auto opt = ncnn_net_get_option(next.get());
    ncnn_option_set_use_vulkan_compute(opt, 1);
    ncnn_option_set_use_fp16_packed(opt, 0);
    ncnn_option_set_use_fp16_storage(opt, 0);
    ncnn_option_set_use_fp16_arithmetic(opt, 0);
    ncnn_net_set_vulkan_device(next.get(), 0);
    if (ncnn_net_load_param(next.get(), param) || ncnn_net_load_model(next.get(), weights) ||
        !ncnn_option_get_use_vulkan_compute(opt)) return nullptr;
    path = param;
    net = std::move(next);
    return net.get();
}

bool infer(Handle net, const Byte* input, Byte* output, int w, int h, int scale) {
    constexpr float norm[] = {1.f/255, 1.f/255, 1.f/255};
    constexpr float bytes[] = {255.f, 255.f, 255.f};
    Resource src(ncnn_mat_from_pixels(input, rgbaToRgb, w, h, w * 4, nullptr), ncnn_mat_destroy);
    Resource ex(ncnn_extractor_create(net), ncnn_extractor_destroy);
    if (!src || !ex) return false;
    ncnn_mat_substract_mean_normalize(src.get(), nullptr, norm);
    if (ncnn_extractor_input(ex.get(), "x0", src.get())) return false;
    Handle result = nullptr;
    int status = ncnn_extractor_extract(ex.get(), "output", &result);
    Resource dst(result, ncnn_mat_destroy);
    if (status || !result || ncnn_mat_get_w(result) != w * scale ||
        ncnn_mat_get_h(result) != h * scale || ncnn_mat_get_c(result) != 3) return false;
    ncnn_mat_substract_mean_normalize(result, nullptr, bytes);
    ncnn_mat_to_pixels(result, output, rgbToRgba, w * scale * 4);
    return true;
}

void extractTile(const Bitmap& src, Byte* input, int x, int y, int w, int h) {
    for (int j = 0; j < h + 2 * halo; ++j) {
        auto row = src.row(std::clamp(y + j - halo, 0, int(src.info.height) - 1));
        auto line = input + j * (w + 2 * halo) * 4;
        memcpy(line + halo * 4, row + x * 4, w * 4);
        for (int i = 0; i < halo; ++i) {
            memcpy(line + i * 4, row + 4 * std::max(0, x + i - halo), 4);
            int right = std::min(int(src.info.width) - 1, x + w + i);
            memcpy(line + (halo + w + i) * 4, row + right * 4, 4);
        }
    }
}

bool run(JNIEnv* env, Bitmap& src, Bitmap& dst, int scale, Handle net, jobject task) {
    auto cancelled = env->GetMethodID(env->GetObjectClass(task), "isCancelled", "()Z");
    if (!cancelled || !src.lock() || !dst.lock() || dst.info.width != src.info.width * scale ||
        dst.info.height != src.info.height * scale) return false;
    std::vector<Byte> input((tile + 2 * halo) * (tile + 2 * halo) * 4);
    std::vector<Byte> output(input.size() * scale * scale);
    for (int y = 0; y < int(src.info.height); y += tile) {
        for (int x = 0; x < int(src.info.width); x += tile) {
            if (env->CallBooleanMethod(task, cancelled) || env->ExceptionCheck()) return false;
            int w = std::min(tile, int(src.info.width) - x);
            int h = std::min(tile, int(src.info.height) - y);
            int stride = (w + 2 * halo) * scale * 4;
            extractTile(src, input.data(), x, y, w, h);
            if (!infer(net, input.data(), output.data(), w + 2 * halo, h + 2 * halo, scale)) return false;
            for (int j = 0; j < h * scale; ++j) {
                memcpy(dst.row(y * scale + j) + x * scale * 4,
                       output.data() + (j + halo * scale) * stride + halo * scale * 4, w * scale * 4);
            }
        }
    }
    return true;
}
} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_raven_app_core_media_reader_NcnnImageUpscalerBridge_gpuCount(JNIEnv*, jobject) {
    return ncnn::get_gpu_count();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_raven_app_core_media_reader_NcnnImageUpscalerBridge_upscaleBitmapNative(
    JNIEnv* env, jobject, jobject source, jobject destination, jstring param, jstring weights,
    jint scale, jobject task) {
    if (scale != 2 && scale != 4) return false;
    try {
        static std::mutex gate;
        std::lock_guard<std::mutex> lock(gate);
        Utf graph{env, param};
        if (!graph.text) return false;
        Utf bin{env, weights};
        if (!bin.text) return false;
        auto net = loadNet(graph.text, bin.text);
        Bitmap src{env, source}, dst{env, destination};
        return net && run(env, src, dst, scale, net, task);
    } catch (const std::exception& error) {
        __android_log_print(ANDROID_LOG_WARN, "QuickSRNet", "%s", error.what());
        return false;
    }
}
