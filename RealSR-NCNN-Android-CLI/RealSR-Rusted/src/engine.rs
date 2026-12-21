use crate::{DeviceConfig, Model};

use anyhow::{ensure, Context, Result};
use image::RgbImage;
use std::ffi::{c_char, c_int, c_void, CString};
use std::path::Path;
use std::ptr::NonNull;

extern "C" {
    fn rs_gpu_init();
    fn rs_gpu_destroy();

    fn rs_gpu_count() -> c_int;
    fn rs_default_gpu() -> c_int;

    fn rs_heap_budget(gpu_id: c_int) -> u32;
    fn rs_is_adreno(gpu_id: c_int) -> c_int;

    // fn rs_create(
    //     gpu_id: c_int,
    //     tta: c_int,
    //     threads: c_int,
    //     scale: c_int,
    //     tile_size: c_int,
    //     prepadding: c_int,
    //     param_path: *const c_char,
    //     model_path: *const c_char,
    // ) -> *mut c_void;

    // fn rs_process(
    //     handle: *mut c_void,
    //     input: *const u8,
    //     width: c_int,
    //     height: c_int,
    //     output: *mut u8,
    //     output_len: usize,
    // ) -> c_int;

    // fn rs_destroy(handle: *mut c_void);

    use crate::ncnn::NcnnBackend;
    use crate::realsr::{
        RealSr as RealSrProcessor,
        RealSrConfig,
    };

    use crate::{DeviceConfig, Model};

    use anyhow::Result;
    use image::RgbImage;

    pub struct RealSr {
        processor: RealSrProcessor<NcnnBackend>,
    }

    impl RealSr {
        pub fn new(
            model: &Model,
            device: &DeviceConfig,
            tta: bool,
        ) -> Result<Self> {
            let config = RealSrConfig {
                gpu_id: device.gpu_id,
                tta_mode: tta,
                num_threads: device.cpu_threads,

                scale: model.scale,
                tile_size: device.tile_size,
                prepadding: 10,

                ..Default::default()
            };

            let backend = NcnnBackend::load(
                &config,
                &model.param,
                &model.bin,
            )?;

            let processor = RealSrProcessor::new(
                config,
                backend,
            )?;

            Ok(Self { processor })
        }

        pub fn process(
            &mut self,
            input: &RgbImage,
        ) -> Result<RgbImage> {
            self.processor.process(input)
        }

        pub fn config(&self) -> &RealSrConfig {
            self.processor.config()
        }
    }

}

pub struct GpuRuntime {
    _private: (),
}

impl GpuRuntime {
    pub fn new() -> Self {
        unsafe {
            rs_gpu_init();
        }

        Self { _private: () }
    }

    pub fn gpu_count(&self) -> i32 {
        unsafe { rs_gpu_count() }
    }

    pub fn default_gpu(&self) -> i32 {
        unsafe { rs_default_gpu() }
    }

    pub fn heap_budget(&self, gpu_id: i32) -> u32 {
        unsafe { rs_heap_budget(gpu_id) }
    }

    pub fn is_adreno(&self, gpu_id: i32) -> bool {
        unsafe { rs_is_adreno(gpu_id) != 0 }
    }
}

impl Drop for GpuRuntime {
    fn drop(&mut self) {
        unsafe {
            rs_gpu_destroy();
        }
    }
}

pub struct RealSr {
    handle: NonNull<c_void>,
    scale: u32,
}

fn native_path(path: &Path) -> Result<CString> {
    let text = path
        .to_str()
        .context("Model path must be valid UTF-8")?;

    Ok(CString::new(text)?)
}

impl RealSr {
    pub fn new(
        model: &Model,
        config: &DeviceConfig,
        tta: bool,
    ) -> Result<Self> {
        let param = native_path(&model.param)?;
        let bin = native_path(&model.bin)?;

        let handle = unsafe {
            rs_create(
                config.gpu_id,
                i32::from(tta),
                config.cpu_threads.try_into()?,
                model.scale.try_into()?,
                config.tile_size.try_into()?,
                10,
                param.as_ptr(),
                bin.as_ptr(),
            )
        };

        let handle = NonNull::new(handle)
            .context("Failed to initialize RealSR model")?;

        Ok(Self {
            handle,
            scale: model.scale,
        })
    }

    pub fn process(&mut self, input: &RgbImage) -> Result<RgbImage> {
        let (width, height) = input.dimensions();

        ensure!(width > 0 && height > 0, "Empty input image");

        let output_width = width
            .checked_mul(self.scale)
            .context("Output width overflow")?;

        let output_height = height
            .checked_mul(self.scale)
            .context("Output height overflow")?;

        ensure!(
            output_width <= i32::MAX as u32
                && output_height <= i32::MAX as u32,
            "Output dimensions exceed NCNN limits"
        );

        let output_size = (output_width as usize)
            .checked_mul(output_height as usize)
            .and_then(|n| n.checked_mul(3))
            .context("Output allocation overflow")?;

        let mut pixels = Vec::new();

        pixels.try_reserve_exact(output_size)?;
        pixels.resize(output_size, 0);

        let result = unsafe {
            rs_process(
                self.handle.as_ptr(),
                input.as_raw().as_ptr(),
                width.try_into()?,
                height.try_into()?,
                pixels.as_mut_ptr(),
                pixels.len(),
            )
        };

        ensure!(
            result == 0,
            "RealSR inference failed: error {result}"
        );

        RgbImage::from_raw(output_width, output_height, pixels)
            .context("Invalid output image dimensions")
    }
}

impl Drop for RealSr {
    fn drop(&mut self) {
        unsafe {
            rs_destroy(self.handle.as_ptr());
        }
    }
}
