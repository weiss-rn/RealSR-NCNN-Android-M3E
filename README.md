# RealSR-NCNN-Android-M3E

[中文说明](README_CHS.md)

> This is fork of RealSR-NCNN-Android, with Material 3 Expressive UI Change. Alongside some additional changes. There's also Rust port of the CLI but that's not finished.

RealSR-NCNN-Android is an Android app for image super-resolution, built on top of
[Waifu2x-NCNN](https://github.com/nihui/waifu2x-ncnn-vulkan),
[SRMD-NCNN](https://github.com/nihui/srmd-ncnn-vulkan),
[RealCUGAN-NCNN](https://github.com/nihui/realcugan-ncnn-vulkan),
[RealSR-NCNN](https://github.com/nihui/realsr-ncnn-vulkan),
[Real-ESRGAN](https://github.com/xinntao/Real-ESRGAN), and
[Anime4KCPP](https://github.com/TianZerL/Anime4KCPP).

The app does not collect any private information from your device.
<!-- 
**Download:** [GitHub Releases](https://github.com/tumuyan/RealSR-NCNN-Android/releases) -->

## Repository structure

This repository contains three projects:

1. **RealSR-NCNN-Android-CLI** | Builds console programs for Android (for example, Termux). It contains 7 modules: Anime4k, MNN-SR, RealSR, RealCUGAN, SRMD, Waifu2x, and Resize.
   - "realsr-ncnn" can use RealSR and Real-ESRGAN models in ncnn format.
   - "mnn-sr" can use models in MNN format.
   - "resize-ncnn" supports the classical interpolation modes "nearest", "bilinear", "bicubic", "avir", and "lancir".
2. **RealSR-NCNN-Android-GUI** | Builds the APK with a graphical interface. It is essentially a front end for the programs built from RealSR-NCNN-Android-CLI.
3. **Resize-CLI** — a demo similar to Resize-NCNN-Android-CLI, but it does not need ncnn and can be built with Visual Studio.

## How to use RealSR-NCNN-Android-GUI

### Selecting files

There are two ways to select images:

1. Share one or more images from another app (e.g. Gallery) to this app.
2. Click **Select Image** inside the app.

### Running

There are two ways to process an image:

1. Choose a model, click **Run**, and wait. The photo view shows the result when processing finishes. If you like it, click **Save**.
2. Enter a shell command. Type "help" to see the available commands.

While a task is running, the progress notification includes a **Stop** action. On Android 13 and later, allow notifications so you can see progress and completion updates.

Input and output:

> Following Screenshot is still showing the Older Version Instead, I will update them later

![](Screenshot.jpg)

### Adding custom models

Since version 1.7.6, RealSR-NCNN-Android-GUI can load extra models from storage automatically. You can download more models from https://huggingface.co/tumuyan2/realsr-models.

1. Create a directory on your device.
2. Enter the directory path in **Path for custom models (RealSR/ESRGAN/Waifu2x)** and save it.
3. Download models and copy them into that directory.
4. Return to the main activity; the new models will be available for selection.

![](Screenshot_models.jpg)

### Converting models to MNN format

Since version 1.11, [MNN](https://github.com/alibaba/MNN) models are supported. MNN supports more models than ncnn. Since version 1.12, the "-c" parameter or the model file name can be used to configure the color space.

See the [MNN conversion docs](https://mnn-docs.readthedocs.io/en/latest/tools/convert.html) for details; you can convert ONNX, TFLite, TorchScript, and TensorFlow models to MNN format.

1. "pip install mnn"
2. For example, convert ONNX to MNN:

   """sh
   MNNConvert -f ONNX --modelFile "{onnx_path}" --MNNModel "{mnn_path}" --bizCode biz --fp16 --info --detectSparseSpeedUp
   """

3. Rename the MNN model file so that it contains the scale, such as "4xabcdefg.mnn", "abc-x4-def.mnn", or "abc_4x_def.mnn", then copy it to your custom model folder. If the file name contains "Grayscale", "Gray2YCbCr", "Gray2YUV", "YCbCr", or "YUV", the app applies the corresponding color space.

### Converting PTH models to ncnn format yourself

You can also convert ESRGAN PTH models yourself.

#### Using pth2ncnn

1. Download ESRGAN PyTorch models from [OpenModelDB](https://openmodeldb.info/) and unzip them.
2. Download [Cupscale](https://github.com/n00mkrad/cupscale) and unzip it on your PC.
3. Open "CupscaleData\bin\pth2ncnn" and use "pth2ncnn.exe" to convert PTH files to ncnn files.
4. Rename the models as shown below:

   """
   models-Real-ESRGAN-AnimeSharp  # directory name must start with models-Real- or models-ESRGAN-
   ├─x4.bin                        # model name is x[n], where n is the scale
   ├─x4.param
   """

> This tool can only convert ESRGAN models, not Real-ESRGAN models. If there are Real-ESRGAN models with great results that need to be converted, I can help convert them manually.

#### Using chaiNNer

1. Download the model from [OpenModelDB](https://openmodeldb.info/).
2. Download and install [chaiNNer](https://chainner.app/) (this requires a good internet connection).
3. Open chaiNNer and connect the nodes, or use the provided project: https://github.com/tumuyan/RealSR-NCNN-Android/raw/main/chainner-pth2ncnn.chn
4. Drag the model onto the leftmost node, click **Run**, and wait. Note that not every model can be converted to ncnn format.
5. Rename the output file (same as the previous method). If you used the provided project file, this step is unnecessary.

![](chainner-pth2ncnn.png)

## How to build RealSR-NCNN-Android-GUI

Build "RealSR-NCNN-Android-CLI" yourself, or extract the runtime assets from the matching official release APK. For version 1.13.2, unzip the "assets/realsr" folder from the [official 1.13.2 APK](https://github.com/tumuyan/RealSR-NCNN-Android/releases/download/1.13.2/RealSR-NCNN-Android-GUI-armv8a-1.13.2.apk) into "RealSR-NCNN-Android-GUI/app/src/main/assets/realsr/", then build with Android Studio or Gradle.

The folder is gitignored and contains the models, NCNN/MNN libraries, and CLI binaries (about 328 MB). The build fails early if it is missing. Older "assets.zip" archives (1.13.0 and earlier) contain different binaries, so do not mix them with the current CLI.

Release builds can be signed using Gradle properties or environment variables: "RELEASE_STORE_FILE", "RELEASE_STORE_PASSWORD", "RELEASE_KEY_ALIAS", and "RELEASE_KEY_PASSWORD". If these are not set, an unsigned release APK is produced.

```
RealSR-NCNN-Android-GUI\app\src\main\assets\
└─realsr
    │  Anime4k
    │  colors.xml
    │  delegates.xml
    │  libc++_shared.so
    │  libncnn.so
    │  libomp.so
    │  magick
    │  realcugan-ncnn
    │  realsr-ncnn
    │  resize-ncnn
    │  srmd-ncnn
    │  waifu2x-ncnn
    │
    ├─models-nose
    │      up2x-no-denoise.bin
    │      up2x-no-denoise.param
    │
    ├─models-pro
    │      up2x-conservative.bin
    │      up2x-conservative.param
    │      up2x-denoise3x.bin
    │      up2x-denoise3x.param
    │      up2x-no-denoise.bin
    │      up2x-no-denoise.param
    │      up3x-conservative.bin
    │      up3x-conservative.param
    │      up3x-denoise3x.bin
    │      up3x-denoise3x.param
    │      up3x-no-denoise.bin
    │      up3x-no-denoise.param
    │
    ├─models-Real-ESRGAN
    │      x4.bin
    │      x4.param
    │
    ├─models-Real-ESRGAN-anime
    │      x4.bin
    │      x4.param
    │
    ├─models-Real-ESRGANv2-anime
    │      x2.bin
    │      x2.param
    │      x4.bin
    │      x4.param
    │
    ├─models-Real-ESRGANv3-anime
    │      x2.bin
    │      x2.param
    │      x3.bin
    │      x3.param
    │      x4.bin
    │      x4.param
    │
    ├─models-ESRGAN-Nomos8kSC
    │      x4.bin
    │      x4.param
    │
    └─models-se
           up2x-conservative.bin
           up2x-conservative.param
           up2x-denoise1x.bin
           up2x-denoise1x.param
           up2x-denoise2x.bin
           up2x-denoise2x.param
           up2x-denoise3x.bin
           up2x-denoise3x.param
           up2x-no-denoise.bin
           up2x-no-denoise.param
           up3x-conservative.bin
           up3x-conservative.param
           up3x-denoise3x.bin
           up3x-denoise3x.param
           up3x-no-denoise.bin
           up3x-no-denoise.param
           up4x-conservative.bin
           up4x-conservative.param
           up4x-denoise3x.bin
           up4x-denoise3x.param
           up4x-no-denoise.bin
           up4x-no-denoise.param
```

## Limitations

This is a simple, flexible, and powerful tool with the following known limitations (there are no plans to address them):

### Batch processing

1. You can load multiple images by opening the album, selecting multiple pictures, sharing them, and choosing RealSR. However, you cannot select multiple images inside the app.
2. After loading multiple images, only one image can be previewed; there is no image list.
3. Results are saved directly to the album without preview.

### GIF animation

1. GIF animation mode can only process a single GIF at a time; otherwise, only one frame can be processed.
2. GIFs cannot be previewed.
3. Results are saved directly to the album without preview.

### ImageMagick (Magick)

Magick, including the quick menu in the top-right corner, does not support batch processing or GIF processing.

## Acknowledgements

### Original super-resolution projects

- https://github.com/xinntao/Real-ESRGAN
- https://github.com/jixiaozhong/RealSR
- https://github.com/cszn/SRMD
- https://github.com/bilibili/ailab/tree/main/Real-CUGAN
- https://github.com/bloc97/Anime4K

### ncnn projects and models

Most of the C code is copied from Nihui. Because the directory structure had to be adjusted, the original Git history was lost.

- https://github.com/nihui/realsr-ncnn-vulkan
- https://github.com/nihui/srmd-ncnn-vulkan
- https://github.com/nihui/waifu2x-ncnn-vulkan
- https://github.com/nihui/realcugan-ncnn-vulkan
- https://github.com/TianZerL/Anime4KCPP

### Other open-source code used

- [Tencent/ncnn](https://github.com/Tencent/ncnn) — fast neural network inference on all platforms
- [alibaba/MNN](https://github.com/alibaba/MNN) — a lightweight deep learning framework
- [nothings/stb](https://github.com/nothings/stb) — image decoding and encoding on Linux/macOS
- [tronkko/dirent](https://github.com/tronkko/dirent) — directory listing on Windows
- [webmproject/libwebp](https://github.com/webmproject/libwebp) — WebP encoding and decoding on all platforms
- [avaneev/avir](https://github.com/avaneev/avir) — AVIR image resizing algorithm by Aleksey Vaneev
- [ImageMagick/ImageMagick6](https://github.com/ImageMagick/ImageMagick6) — resizing and converting images with ImageMagick
- [MolotovCherry/Android-ImageMagick7](https://github.com/MolotovCherry/Android-ImageMagick7) and [Miseryset/Android-ImageMagick7](https://github.com/Miseryset/Android-ImageMagick7)

### Packaged models

- Real-ESRGAN model [Nomos8kSC](https://github.com/Phhofm/models/tree/main/4xNomos8kSC) trained by Phhofm.
- Real-ESRGAN model [MoeSR](https://github.com/TeamMoeAI/MoeSR/releases/download/v1.0.0/MoeSR.models.RealESRGAN.7z) trained by luoyily.
