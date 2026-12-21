#include "net.h"
#include "gpu.h"
#include "mat.h"

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <limits>
#include <memory>
#include <string>

#ifdef _WIN32
#define RS_EXPORT extern "C" __declspec(dllexport)
#else
#define RS_EXPORT extern "C" \
    __attribute__((visibility("default")))
#endif

struct NcnnEngine
{
    ncnn::Net net;

    std::string input_name;
    std::string output_name;
};

// -------------------------------------------
// GPU runtime
// -------------------------------------------

RS_EXPORT void rs_gpu_init()
{
    ncnn::create_gpu_instance();
}

RS_EXPORT void rs_gpu_destroy()
{
    ncnn::destroy_gpu_instance();
}

RS_EXPORT int rs_gpu_count()
{
    return ncnn::get_gpu_count();
}

RS_EXPORT int rs_default_gpu()
{
    return ncnn::get_default_gpu_index();
}

RS_EXPORT uint32_t rs_heap_budget(int gpu_id)
{
    if (gpu_id < 0 ||
        gpu_id >= ncnn::get_gpu_count())
    {
        return 0;
    }

    const auto* device =
        ncnn::get_gpu_device(gpu_id);

    return device
        ? device->get_heap_budget()
        : 0;
}

RS_EXPORT int rs_is_adreno(int gpu_id)
{
    if (gpu_id < 0 ||
        gpu_id >= ncnn::get_gpu_count())
    {
        return 0;
    }

    const char* name =
        ncnn::get_gpu_info(gpu_id).device_name();

    return name &&
        std::strstr(name, "Adreno") != nullptr;
}

// -------------------------------------------
// Model loading
// -------------------------------------------

static int load_network(
    ncnn::Net& net,
    const char* param_path,
    const char* model_path)
{
#ifdef _WIN32

    const auto param =
        std::filesystem::u8path(param_path);

    const auto model =
        std::filesystem::u8path(model_path);

    using FilePtr =
        std::unique_ptr<FILE, decltype(&fclose)>;

    FilePtr parameter_file(
        _wfopen(param.c_str(), L"rb"),
        fclose
    );

    if (!parameter_file)
        return -1;

    int result =
        net.load_param(parameter_file.get());

    if (result != 0)
        return result;

    FilePtr model_file(
        _wfopen(model.c_str(), L"rb"),
        fclose
    );

    if (!model_file)
        return -2;

    return net.load_model(model_file.get());

#else

    int result = net.load_param(param_path);

    if (result != 0)
        return result;

    return net.load_model(model_path);

#endif
}

RS_EXPORT void* ncnn_rs_create(
    int gpu_id,
    int num_threads,
    const char* param_path,
    const char* model_path,
    const char* input_name,
    const char* output_name)
{
    if (!param_path ||
        !model_path ||
        !input_name ||
        !output_name ||
        num_threads <= 0 ||
        gpu_id < -1)
    {
        return nullptr;
    }

    try
    {
        auto engine =
            std::make_unique<NcnnEngine>();

        auto& net = engine->net;

        net.opt.num_threads = num_threads;

        net.opt.use_vulkan_compute =
            gpu_id >= 0;

        net.opt.use_fp16_packed = true;
        net.opt.use_fp16_storage = true;
        net.opt.use_fp16_arithmetic = true;

        net.opt.use_int8_storage = true;
        net.opt.use_int8_arithmetic = false;

        net.opt.use_winograd_convolution = true;
        net.opt.use_sgemm_convolution = true;

        if (gpu_id >= 0)
        {
            if (gpu_id >= ncnn::get_gpu_count())
                return nullptr;

            auto* device =
                ncnn::get_gpu_device(gpu_id);

            if (!device)
                return nullptr;

            net.set_vulkan_device(device);
        }

        const int result = load_network(
            net,
            param_path,
            model_path
        );

        if (result != 0)
        {
            std::fprintf(
                stderr,
                "NCNN model loading failed: %d\n",
                result
            );

            return nullptr;
        }

        const auto& input_names =
            net.input_names();

        const auto& output_names =
            net.output_names();

        if (input_names.empty() ||
            output_names.empty())
        {
            std::fprintf(
                stderr,
                "NCNN model has no input/output names\n"
            );

            return nullptr;
        }

        engine->input_name = input_name;
        engine->output_name = output_name;

        if (std::find(
                input_names.begin(),
                input_names.end(),
                engine->input_name
            ) == input_names.end())
        {
            engine->input_name =
                input_names.front();
        }

        if (std::find(
                output_names.begin(),
                output_names.end(),
                engine->output_name
            ) == output_names.end())
        {
            engine->output_name =
                output_names.front();
        }

        std::fprintf(
            stderr,
            "Network input: %s\n",
            engine->input_name.c_str()
        );

        std::fprintf(
            stderr,
            "Network output: %s\n",
            engine->output_name.c_str()
        );

        return engine.release();
    }
    catch (...)
    {
        return nullptr;
    }
}

// -------------------------------------------
// Tensor validation
// -------------------------------------------

static bool valid_tensor(
    int width,
    int height,
    size_t available)
{
    if (width <= 0 || height <= 0)
        return false;

    const size_t w = static_cast<size_t>(width);
    const size_t h = static_cast<size_t>(height);

    const size_t max =
        std::numeric_limits<size_t>::max();

    if (w > max / h / 3 / sizeof(float))
        return false;

    return available >= w * h * 3;
}

// -------------------------------------------
// Neural network inference
// -------------------------------------------

RS_EXPORT int ncnn_rs_infer(
    void* handle,
    const float* input,
    size_t input_len,
    int width,
    int height,
    float* output,
    size_t output_len,
    int expected_width,
    int expected_height)
{
    if (!handle || !input || !output)
        return -1;

    if (!valid_tensor(width, height, input_len))
        return -2;

    if (!valid_tensor(
            expected_width,
            expected_height,
            output_len))
    {
        return -3;
    }

    try
    {
        auto* engine =
            static_cast<NcnnEngine*>(handle);

        ncnn::Mat in(width, height, 3);

        if (in.empty())
            return -4;

        const size_t input_plane =
            static_cast<size_t>(width) * height;

        for (int channel = 0; channel < 3; channel++)
        {
            float* destination =
                in.channel(channel);

            std::memcpy(
                destination,
                input + input_plane * channel,
                input_plane * sizeof(float)
            );
        }

        ncnn::Extractor extractor =
            engine->net.create_extractor();

        int result = extractor.input(
            engine->input_name.c_str(),
            in
        );

        if (result != 0)
            return -5;

        ncnn::Mat out;

        result = extractor.extract(
            engine->output_name.c_str(),
            out
        );

        if (result != 0 || out.empty())
            return -6;

        if (out.w != expected_width ||
            out.h != expected_height)
        {
            std::fprintf(
                stderr,
                "Unexpected output size: "
                "%dx%d, expected %dx%d\n",
                out.w,
                out.h,
                expected_width,
                expected_height
            );

            return -7;
        }

        if (out.dims != 3 ||
            out.c != 3 ||
            out.elempack != 1 ||
            out.elemsize != sizeof(float))
        {
            return -8;
        }

        const size_t output_plane =
            static_cast<size_t>(out.w) * out.h;

        for (int channel = 0; channel < 3; channel++)
        {
            const float* source =
                out.channel(channel);

            std::memcpy(
                output + output_plane * channel,
                source,
                output_plane * sizeof(float)
            );
        }

        return 0;
    }
    catch (...)
    {
        return -9;
    }
}

// -------------------------------------------
// Resource cleanup
// -------------------------------------------

RS_EXPORT void ncnn_rs_destroy(void* handle)
{
    delete static_cast<NcnnEngine*>(handle);
}
