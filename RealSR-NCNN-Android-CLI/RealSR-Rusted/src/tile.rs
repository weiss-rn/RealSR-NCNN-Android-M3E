use crate::tensor::Tensor;

use anyhow::{ensure, Context, Result};
use image::RgbImage;

#[derive(Debug, Clone, Copy)]
pub struct Tile {
    pub x: usize,
    pub y: usize,
    pub width: usize,
    pub height: usize,
    pub padding: usize,
}

impl Tile {
    pub fn padded_width(&self) -> Result<usize> {
        self.padding
            .checked_mul(2)
            .and_then(|p| self.width.checked_add(p))
            .context("Padded tile width overflow")
    }

    pub fn padded_height(&self) -> Result<usize> {
        self.padding
            .checked_mul(2)
            .and_then(|p| self.height.checked_add(p))
            .context("Padded tile height overflow")
    }

    pub fn extract(&self, image: &RgbImage) -> Result<Tensor> {
        let width = self.padded_width()?;
        let height = self.padded_height()?;

        let source_width = image.width() as usize;
        let source_height = image.height() as usize;

        ensure!(
            source_width > 0 && source_height > 0,
            "Cannot extract tile from empty image"
        );

        let mut tensor = Tensor::new(width, height, 3)?;

        const NORMALIZATION: f32 = 1.0 / 255.0;

        let x_positions: Vec<usize> = (0..width)
            .map(|x| {
                reflect101(
                    self.x as i64
                        + x as i64
                        - self.padding as i64,
                    source_width,
                )
            })
            .collect();

        for y in 0..height {
            let source_y = reflect101(
                self.y as i64
                    + y as i64
                    - self.padding as i64,
                source_height,
            );

            for (x, &source_x) in x_positions.iter().enumerate() {
                let pixel = image.get_pixel(
                    source_x as u32,
                    source_y as u32,
                );

                tensor.set(
                    x,
                    y,
                    0,
                    pixel[0] as f32 * NORMALIZATION,
                );

                tensor.set(
                    x,
                    y,
                    1,
                    pixel[1] as f32 * NORMALIZATION,
                );

                tensor.set(
                    x,
                    y,
                    2,
                    pixel[2] as f32 * NORMALIZATION,
                );
            }
        }

        Ok(tensor)
    }
}

#[inline]
fn reflect101(position: i64, length: usize) -> usize {
    if length <= 1 {
        return 0;
    }

    let length = length as i64;
    let period = 2 * (length - 1);

    let position = position.rem_euclid(period);

    if position < length {
        position as usize
    } else {
        (period - position) as usize
    }
}

pub struct TileGrid {
    width: usize,
    height: usize,
    tile_size: usize,
    padding: usize,

    x_tiles: usize,
    y_tiles: usize,
    total: usize,
}

impl TileGrid {
    pub fn new(
        width: usize,
        height: usize,
        tile_size: usize,
        padding: usize,
    ) -> Result<Self> {
        ensure!(width > 0, "Invalid image width");
        ensure!(height > 0, "Invalid image height");
        ensure!(tile_size > 0, "Tile size must be resolved first");

        let x_tiles = width.div_ceil(tile_size);
        let y_tiles = height.div_ceil(tile_size);

        let total = x_tiles
            .checked_mul(y_tiles)
            .context("Too many tiles")?;

        Ok(Self {
            width,
            height,
            tile_size,
            padding,
            x_tiles,
            y_tiles,
            total,
        })
    }

    pub fn len(&self) -> usize {
        self.total
    }

    pub fn dimensions(&self) -> (usize, usize) {
        (self.x_tiles, self.y_tiles)
    }

    pub fn iter(&self) -> impl Iterator<Item = Tile> + '_ {
        (0..self.y_tiles).flat_map(move |yi| {
            (0..self.x_tiles).map(move |xi| {
                let x = xi * self.tile_size;
                let y = yi * self.tile_size;

                Tile {
                    x,
                    y,

                    width: self.tile_size.min(self.width - x),

                    height: self.tile_size.min(self.height - y),

                    padding: self.padding,
                }
            })
        })
    }
}
