use crate::tensor::Tensor;

use anyhow::Result;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Transform {
    Identity,
    FlipVertical,
    FlipHorizontal,
    Rotate180,
    Transpose,
    Rotate90CounterClockwise,
    Rotate90Clockwise,
    AntiTranspose,
}

impl Transform {
    pub const ALL: [Self; 8] = [
        Self::Identity,
        Self::FlipVertical,
        Self::FlipHorizontal,
        Self::Rotate180,
        Self::Transpose,
        Self::Rotate90CounterClockwise,
        Self::Rotate90Clockwise,
        Self::AntiTranspose,
    ];

    #[inline]
    pub fn swaps_dimensions(self) -> bool {
        matches!(
            self,
            Self::Transpose
                | Self::Rotate90CounterClockwise
                | Self::Rotate90Clockwise
                | Self::AntiTranspose
        )
    }

    #[inline]
    pub fn dimensions(
        self,
        width: usize,
        height: usize,
    ) -> (usize, usize) {
        if self.swaps_dimensions() {
            (height, width)
        } else {
            (width, height)
        }
    }

    #[inline]
    pub fn map(
        self,
        x: usize,
        y: usize,
        width: usize,
        height: usize,
    ) -> (usize, usize) {
        match self {
            Self::Identity => {
                (x, y)
            }

            Self::FlipVertical => {
                (x, height - 1 - y)
            }

            Self::FlipHorizontal => {
                (width - 1 - x, y)
            }

            Self::Rotate180 => {
                (width - 1 - x, height - 1 - y)
            }

            Self::Transpose => {
                (y, x)
            }

            Self::Rotate90CounterClockwise => {
                (y, width - 1 - x)
            }

            Self::Rotate90Clockwise => {
                (height - 1 - y, x)
            }

            Self::AntiTranspose => {
                (height - 1 - y, width - 1 - x)
            }
        }
    }

    #[inline]
    pub fn inverse(self) -> Self {
        match self {
            Self::Rotate90Clockwise => {
                Self::Rotate90CounterClockwise
            }

            Self::Rotate90CounterClockwise => {
                Self::Rotate90Clockwise
            }

            other => other,
        }
    }

    pub fn apply(self, input: &Tensor) -> Result<Tensor> {
        let (width, height) = self.dimensions(
            input.width,
            input.height,
        );

        let mut output = Tensor::new(
            width,
            height,
            input.channels,
        )?;

        for channel in 0..input.channels {
            for y in 0..input.height {
                for x in 0..input.width {
                    let (tx, ty) = self.map(
                        x,
                        y,
                        input.width,
                        input.height,
                    );

                    output.set(
                        tx,
                        ty,
                        channel,
                        input.get(x, y, channel),
                    );
                }
            }
        }

        Ok(output)
    }
}

// Testing units for the damn TTA smh
#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn all_transforms_are_reversible() -> Result<()> {
        let mut source = Tensor::new(5, 3, 3)?;

        for (i, value) in source
            .as_mut_slice()
            .iter_mut()
            .enumerate()
        {
            *value = i as f32;
        }

        for transform in Transform::ALL {
            let transformed = transform.apply(&source)?;

            let restored = transform
                .inverse()
                .apply(&transformed)?;

            assert_eq!(restored.width, source.width);
            assert_eq!(restored.height, source.height);

            assert_eq!(
                restored.as_slice(),
                source.as_slice(),
                "Failed transform: {transform:?}"
            );
        }

        Ok(())
    }

    #[test]
    fn transpose_changes_dimensions() -> Result<()> {
        let source = Tensor::new(32, 16, 3)?;

        let result = Transform::Transpose.apply(&source)?;

        assert_eq!(result.width, 16);
        assert_eq!(result.height, 32);

        Ok(())
    }
}
