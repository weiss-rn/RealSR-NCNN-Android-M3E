// RealSR implemented with NCNN
//
// Rust conversion of realsr.h

use anyhow::{ensure, Result};
use std::path::PathBuf;

/// Neural network configuration.
#[derive(Debug, Clone)]
pub struct RealSrConfig {
    /// GPU device index.
    /// -1 selects CPU inference.
    pub gpu_id: i32,

    /// Enable test-time augmentation.
    pub tta_mode: bool,

    /// Number of CPU inference threads.
    pub num_threads: usize,

    /// Image upscale factor.
    pub scale: u32,

    /// Processing tile size.
    pub tile_size: u32,

    /// Padding around each tile.
    pub prepadding: u32,

    /// NCNN input blob name.
    pub net_input_name: String,

    /// NCNN output blob name.
    pub net_output_name: String,
}

impl Default for RealSrConfig {
    fn default() -> Self {
        Self {
            gpu_id: -1,
            tta_mode: false,
            num_threads: 1,

            scale: 4,
            tile_size: 0,
            prepadding: 10,

            net_input_name: String::from("data"),
            net_output_name: String::from("output"),
        }
    }
}

impl RealSrConfig {
    pub fn new(
        gpu_id: i32,
        tta_mode: bool,
        num_threads: usize,
    ) -> Self {
        Self {
            gpu_id,
            tta_mode,
            num_threads,
            ..Self::default()
        }
    }

    pub fn is_cpu(&self) -> bool {
        self.gpu_id == -1
    }

    pub fn is_gpu(&self) -> bool {
        self.gpu_id >= 0
    }

    pub fn validate(&self) -> Result<()> {
        ensure!(
            self.gpu_id >= -1,
            "Invalid GPU ID: {}",
            self.gpu_id
        );

        ensure!(
            self.num_threads > 0,
            "Thread count must be greater than zero"
        );

        ensure!(
            self.scale > 0,
            "Scale must be greater than zero"
        );

        ensure!(
            self.tile_size == 0 || self.tile_size >= 32,
            "Tile size must be zero or at least 32"
        );

        ensure!(
            !self.net_input_name.is_empty(),
            "Network input name cannot be empty"
        );

        ensure!(
            !self.net_output_name.is_empty(),
            "Network output name cannot be empty"
        );

        Ok(())
    }
}

/// Model file locations.
#[derive(Debug, Clone)]
pub struct ModelPaths {
    pub param_path: PathBuf,
    pub model_path: PathBuf,
}

impl ModelPaths {
    pub fn new(
        param_path: impl Into<PathBuf>,
        model_path: impl Into<PathBuf>,
    ) -> Self {
        Self {
            param_path: param_path.into(),
            model_path: model_path.into(),
        }
    }

    pub fn validate(&self) -> Result<()> {
        ensure!(
            self.param_path.is_file(),
            "Parameter file not found: {}",
            self.param_path.display()
        );

        ensure!(
            self.model_path.is_file(),
            "Model file not found: {}",
            self.model_path.display()
        );

        Ok(())
    }
}

use image::RgbImage;
use std::path::Path;

/// Common interface for RealSR inference backends.
pub trait RealSrBackend {
    /// Load NCNN model parameters and weights.
    fn load(
        &mut self,
        param_path: &Path,
        model_path: &Path,
    ) -> Result<()>;

    /// Process an image using the configured backend.
    fn process(
        &mut self,
        input: &RgbImage,
    ) -> Result<RgbImage>;

    /// Force CPU inference.
    fn process_cpu(
        &mut self,
        input: &RgbImage,
    ) -> Result<RgbImage>;

    /// Access the current configuration.
    fn config(&self) -> &RealSrConfig;
}

use crate::tensor::Tensor;
use crate::tile::{Tile, TileGrid};
use crate::tta::Transform;

use anyhow::{ensure, Context, Result};
use image::{Rgb, RgbImage};
use std::time::{Duration, Instant};

/// Backend responsible only for neural network inference.
pub trait InferenceBackend {
    fn infer(
        &mut self,
        input: &Tensor,
        scale: usize,
    ) -> Result<Tensor>;
}

/// RealSR image processing implementation.
pub struct RealSr<B: InferenceBackend> {
    config: RealSrConfig,
    backend: B,
}

impl<B: InferenceBackend> RealSr<B> {
    pub fn new(
        config: RealSrConfig,
        backend: B,
    ) -> Result<Self> {
        config.validate()?;

        ensure!(
            config.tile_size > 0,
            "Automatic tile size must be resolved before inference"
        );

        Ok(Self { config, backend })
    }

    pub fn config(&self) -> &RealSrConfig {
        &self.config
    }

    /// Equivalent to RealSR::process().
    pub fn process(
        &mut self,
        input: &RgbImage,
    ) -> Result<RgbImage> {
        let start = Instant::now();

        let scale = self.config.scale;

        let (width, height) = input.dimensions();

        ensure!(
            width > 0 && height > 0,
            "Cannot process empty image"
        );

        let output_width = width
            .checked_mul(scale)
            .context("Output width overflow")?;

        let output_height = height
            .checked_mul(scale)
            .context("Output height overflow")?;

        let output_len = (output_width as usize)
            .checked_mul(output_height as usize)
            .and_then(|n| n.checked_mul(3))
            .context("Output image allocation overflow")?;

        let mut pixels = Vec::new();

        pixels.try_reserve_exact(output_len)?;
        pixels.resize(output_len, 0);

        let mut output = RgbImage::from_raw(
            output_width,
            output_height,
            pixels,
        )
        .context("Cannot allocate output image")?;

        let grid = TileGrid::new(
            width as usize,
            height as usize,
            self.config.tile_size as usize,
            self.config.prepadding as usize,
        )?;

        let total_tiles = grid.len();

        let mut last_progress = Instant::now();

        for (index, tile) in grid.iter().enumerate() {
            let input_tensor = tile.extract(input)?;

            let prediction = if self.config.tta_mode {
                self.process_tta(&input_tensor)?
            } else {
                self.backend.infer(
                    &input_tensor,
                    scale as usize,
                )?
            };

            Self::write_tile(
                &mut output,
                &prediction,
                &tile,
                scale as usize,
            )?;

            let completed = index + 1;

            if last_progress.elapsed() >= Duration::from_millis(500)
                || completed == total_tiles
            {
                Self::print_progress(
                    completed,
                    total_tiles,
                    start,
                );

                last_progress = Instant::now();
            }
        }

        Ok(output)
    }

    /// Run all eight test-time augmentations.
    fn process_tta(
        &mut self,
        input: &Tensor,
    ) -> Result<Tensor> {
        let scale = self.config.scale as usize;

        let width = input.width
            .checked_mul(scale)
            .context("TTA output width overflow")?;

        let height = input.height
            .checked_mul(scale)
            .context("TTA output height overflow")?;

        let mut accumulated = Tensor::new(
            width,
            height,
            3,
        )?;

        for transform in Transform::ALL {
            let prediction = if transform == Transform::Identity {
                self.backend.infer(input, scale)?
            } else {
                let transformed = transform.apply(input)?;

                self.backend.infer(
                    &transformed,
                    scale,
                )?
            };

            let expected = transform.dimensions(width, height);

            ensure!(
                prediction.width == expected.0
                    && prediction.height == expected.1
                    && prediction.channels == 3,
                "Unexpected TTA output shape for {:?}",
                transform
            );

            // Read each prediction using its transformed
            // coordinates, accumulating into the original
            // image orientation.
            for channel in 0..3 {
                let destination = accumulated.channel_mut(channel);
                let source = prediction.channel(channel);

                for y in 0..height {
                    for x in 0..width {
                        let (tx, ty) = transform.map(
                            x,
                            y,
                            width,
                            height,
                        );

                        destination[y * width + x] +=
                            source[ty * prediction.width + tx];
                    }
                }
            }
        }

        accumulated.multiply(1.0 / 8.0);

        Ok(accumulated)
    }

    /// Remove scaled padding and stitch a processed tile
    /// into the final output image.
    fn write_tile(
        output: &mut RgbImage,
        prediction: &Tensor,
        tile: &Tile,
        scale: usize,
    ) -> Result<()> {
        let padding = tile.padding
            .checked_mul(scale)
            .context("Padding overflow")?;

        let width = tile.width
            .checked_mul(scale)
            .context("Tile width overflow")?;

        let height = tile.height
            .checked_mul(scale)
            .context("Tile height overflow")?;

        let output_x = tile.x
            .checked_mul(scale)
            .context("Tile X position overflow")?;

        let output_y = tile.y
            .checked_mul(scale)
            .context("Tile Y position overflow")?;

        let expected_width = tile.padded_width()?
            .checked_mul(scale)
            .context("Prediction width overflow")?;

        let expected_height = tile.padded_height()?
            .checked_mul(scale)
            .context("Prediction height overflow")?;

        ensure!(
            prediction.channels == 3,
            "Expected RGB model output"
        );

        ensure!(
            prediction.width == expected_width
                && prediction.height == expected_height,
            "Unexpected model output: {}x{}, expected {}x{}",
            prediction.width,
            prediction.height,
            expected_width,
            expected_height
        );

        ensure!(
            output_x.checked_add(width)
                .is_some_and(|end| end <= output.width() as usize)
                && output_y.checked_add(height)
                    .is_some_and(|end| end <= output.height() as usize),
            "Tile exceeds output image boundaries"
        );

        let red = prediction.channel(0);
        let green = prediction.channel(1);
        let blue = prediction.channel(2);

        for y in 0..height {
            let source_row =
                (y + padding) * prediction.width + padding;

            for x in 0..width {
                let index = source_row + x;

                let pixel = Rgb([
                    Self::to_u8(red[index]),
                    Self::to_u8(green[index]),
                    Self::to_u8(blue[index]),
                ]);

                output.put_pixel(
                    (output_x + x) as u32,
                    (output_y + y) as u32,
                    pixel,
                );
            }
        }

        Ok(())
    }

    #[inline]
    fn to_u8(value: f32) -> u8 {
        (value * 255.0 + 0.5)
            .clamp(0.0, 255.0) as u8
    }

    fn print_progress(
        completed: usize,
        total: usize,
        start: Instant,
    ) {
        let progress = completed as f64 / total as f64;

        let elapsed = start.elapsed().as_secs_f64();

        let eta = elapsed / progress - elapsed;

        eprintln!(
            "{:5.2}%\t[{:5.2}s / {:5.2}s ETA]",
            progress * 100.0,
            elapsed,
            eta
        );
    }
}
