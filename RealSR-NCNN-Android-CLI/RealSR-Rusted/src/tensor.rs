use anyhow::{ensure, Context, Result};

#[derive(Debug, Clone)]
pub struct Tensor {
    pub width: usize,
    pub height: usize,
    pub channels: usize,
    data: Vec<f32>,
}

impl Tensor {
    pub fn new(
        width: usize,
        height: usize,
        channels: usize,
    ) -> Result<Self> {
        ensure!(width > 0, "Tensor width cannot be zero");
        ensure!(height > 0, "Tensor height cannot be zero");
        ensure!(channels > 0, "Tensor channels cannot be zero");

        let len = width
            .checked_mul(height)
            .and_then(|n| n.checked_mul(channels))
            .context("Tensor dimension overflow")?;

        let mut data = Vec::new();

        data.try_reserve_exact(len)?;
        data.resize(len, 0.0);

        Ok(Self {
            width,
            height,
            channels,
            data,
        })
    }

    #[inline]
    pub fn plane_size(&self) -> usize {
        self.width * self.height
    }

    #[inline]
    pub fn index(
        &self,
        x: usize,
        y: usize,
        channel: usize,
    ) -> usize {
        debug_assert!(x < self.width);
        debug_assert!(y < self.height);
        debug_assert!(channel < self.channels);

        channel * self.plane_size()
            + y * self.width
            + x
    }

    #[inline]
    pub fn get(
        &self,
        x: usize,
        y: usize,
        channel: usize,
    ) -> f32 {
        self.data[self.index(x, y, channel)]
    }

    #[inline]
    pub fn set(
        &mut self,
        x: usize,
        y: usize,
        channel: usize,
        value: f32,
    ) {
        let index = self.index(x, y, channel);

        self.data[index] = value;
    }

    #[inline]
    pub fn channel(&self, channel: usize) -> &[f32] {
        let size = self.plane_size();
        let start = channel * size;

        &self.data[start..start + size]
    }

    #[inline]
    pub fn channel_mut(&mut self, channel: usize) -> &mut [f32] {
        let size = self.plane_size();
        let start = channel * size;

        &mut self.data[start..start + size]
    }

    #[inline]
    pub fn as_slice(&self) -> &[f32] {
        &self.data
    }

    #[inline]
    pub fn as_mut_slice(&mut self) -> &mut [f32] {
        &mut self.data
    }

    pub fn add_assign(&mut self, other: &Self) -> Result<()> {
        ensure!(
            self.width == other.width
                && self.height == other.height
                && self.channels == other.channels,
            "Tensor dimensions do not match"
        );

        for (a, b) in self.data.iter_mut().zip(other.data.iter()) {
            *a += *b;
        }

        Ok(())
    }

    pub fn multiply(&mut self, factor: f32) {
        for value in &mut self.data {
            *value *= factor;
        }
    }
}
