use crate::Args;

use anyhow::{bail, ensure, Result};
use chrono::Local;
use std::collections::HashSet;
use std::path::{Path, PathBuf};
use walkdir::WalkDir;

#[derive(Debug, Clone)]
pub struct FilePair {
    pub input: PathBuf,
    pub output: PathBuf,
}

pub fn normalize_format(value: &str) -> Result<&'static str> {
    match value.trim_start_matches('.').to_ascii_lowercase().as_str() {
        "jpg" | "jpeg" => Ok("jpg"),
        "png" => Ok("png"),
        "webp" => Ok("webp"),
        "bmp" => Ok("bmp"),
        "tif" | "tiff" => Ok("tiff"),
        _ => bail!("Unsupported image format: {value}"),
    }
}

fn supported_image(path: &Path) -> bool {
    path.extension()
        .and_then(|s| s.to_str())
        .is_some_and(|ext| normalize_format(ext).is_ok())
}

pub fn should_skip(path: &Path, threshold: u64) -> bool {
    threshold > 0
        && path
            .metadata()
            .map(|m| m.is_file() && m.len() >= threshold)
            .unwrap_or(false)
}

fn program_name() -> String {
    let executable = std::env::args_os()
        .next()
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from("realsr-ncnn"));

    let name = executable
        .file_stem()
        .unwrap_or_default()
        .to_string_lossy();

    name.strip_suffix("-ncnn")
        .unwrap_or(&name)
        .to_owned()
}

fn generate_name(
    pattern: &str,
    input: &Path,
    index: usize,
) -> Result<String> {
    let now = Local::now();

    let name = input
        .file_stem()
        .unwrap_or_default()
        .to_string_lossy();

    let result = pattern
        .replace("{prog}", &program_name())
        .replace("{index}", &index.to_string())
        .replace("{timestamp}", &now.timestamp().to_string())
        .replace("{datetime}", &now.format("%Y%m%d_%H%M%S").to_string())
        .replace("{date}", &now.format("%Y%m%d").to_string())
        .replace("{time}", &now.format("%H%M%S").to_string())
        .replace("{name}", &name);

    ensure!(
        !result.is_empty()
            && result != "."
            && result != ".."
            && !result.contains('/')
            && !result.contains('\\'),
        "Invalid generated filename: {result}"
    );

    Ok(result)
}

pub fn collect_files(args: &Args) -> Result<Vec<FilePair>> {
    let mut result = Vec::new();
    let mut outputs = HashSet::new();

    let format = args
        .format
        .as_deref()
        .or(args.suggested_format.as_deref())
        .map(normalize_format)
        .transpose()?;

    let batch = args.input.is_dir();

    if batch {
        ensure!(
            !args.output.is_file(),
            "Directory input requires a directory output"
        );
    }

    let mut inputs = Vec::new();

    if batch {
        let input_root = args.input.canonicalize()?;
        let output_root = args.output.canonicalize().ok();

        ensure!(
            output_root.as_ref() != Some(&input_root),
            "Input and output directories must be different"
        );

        for entry in WalkDir::new(&args.input)
            .into_iter()
            .filter_entry(|entry| {
                if !entry.file_type().is_dir() {
                    return true;
                }

                match &output_root {
                    Some(root) => {
                        entry.path().canonicalize().ok().as_ref() != Some(root)
                    }
                    None => true,
                }
            })
        {
            let entry = entry?;

            if entry.file_type().is_file()
                && supported_image(entry.path())
            {
                inputs.push(entry.into_path());
            }
        }

        inputs.sort();
    } else {
        ensure!(args.input.is_file(), "Invalid input path");
        inputs.push(args.input.clone());
    }

    for (index, input) in inputs.into_iter().enumerate() {
        let output = if batch || args.output.is_dir() {
            let relative_parent = if batch {
                input
                    .strip_prefix(&args.input)?
                    .parent()
                    .unwrap_or(Path::new(""))
            } else {
                Path::new("")
            };

            let name = generate_name(
                &args.pattern,
                &input,
                index + 1,
            )?;

            let extension = match format {
                Some(ext) => ext,
                None => normalize_format(
                    input
                        .extension()
                        .and_then(|s| s.to_str())
                        .unwrap_or("png"),
                )?,
            };

            args.output
                .join(relative_parent)
                .join(format!("{name}.{extension}"))
        } else {
            let mut output = args.output.clone();

            if let Some(forced) = args.format.as_deref() {
                output.set_extension(normalize_format(forced)?);
            } else if output.extension().is_none() {
                output.set_extension(format.unwrap_or("png"));
            }

            output
        };

        ensure!(
            supported_image(&output),
            "Unsupported output format: {}",
            output.display()
        );

        ensure!(
            input != output,
            "Refusing to overwrite input: {}",
            input.display()
        );

        ensure!(
            outputs.insert(output.clone()),
            "Duplicate output filename: {}",
            output.display()
        );

        result.push(FilePair { input, output });
    }

    Ok(result)
}
