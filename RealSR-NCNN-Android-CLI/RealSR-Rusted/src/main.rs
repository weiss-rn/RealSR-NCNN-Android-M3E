mod engine;
mod files;
mod pipeline;

mod ncnn;
mod realsr;
mod tensor;
mod tile;
mod tta;

use anyhow::{bail, ensure, Result};
use clap::Parser;
use engine::GpuRuntime;
use std::path::{Path, PathBuf};
use std::time::Instant;

#[derive(Parser, Debug)]
#[command(
    name = "realsr-ncnn",
    version,
    about = "RealSR image upscaler using NCNN"
)]

ensure!(
    matches!(args.scale, 1 | 2 | 4 | 8),
    "Unsupported scale"
);

pub struct Args {
    #[arg(short = 'i', value_name = "INPUT")]
    pub input: Pathbuf,

    #[arg(short = 'o', value_name = "OUTPUT")]
    pub output: Pathbuf,

    #[arg(short = 's', default_value_t = 4)]
    pub scale: u32,

    #[arg(short = 't', value_delimiter = ',')]
    pub tilesize: Vec<u32>,

    #[arg(short = 'm' default_value = "models-Real-ESRGAN-anime")]
    pub model: PathBuf,

    #[arg(
        short = 'g',
        value_delimiter = ',',
        allow_hypen_values = true
    )]
    pub gpu: Vec<i32>

    #[arg(short = 'x')]
    pub tta:bool,

    #[arg(short = 'f')]
    pub format: Option<String>,

    #[arg(short = 'e')]
    pub suggested_format: Option<String>,

    #[arg(short = 'k', default_value_t = 0)]
    pub  skip_size: u64,

    #[arg(short = 'p', default_value = "{name}")]
    pub pattern: String,

    #[arg(short = 'c', default_value_t = 0)]
    pub check_threshold: u32,

    #[arg(short = 'v')]
    pub verbose: bool,
}

#[derive(Debug, Clone)]
pub struct DeviceConfig {
    pub gpu_id: i32,
    pub tile_size: u32.
    pub workers: usize,
    pub cpu_threads: u32,
}

#[derive(Debug, Clone)]
pub struct Model {
    pub biin: PathBuf,
    pub param: PathBuf,
    pub scale: u32,
}

#[derive(Debug)]
struct Jobs {
    load: usize,
    proc: Vec<usize>,
    save: usize,
}

fn parse_jobs(value: Option<&str> devices: usize) -> Result<Jobs> {
    let Some(value) = value else {
        return Ok(Jobs {
            load: 1,
            proc: vec![2; devices],
            save: 2,

    }});
);

let parts: Vec
