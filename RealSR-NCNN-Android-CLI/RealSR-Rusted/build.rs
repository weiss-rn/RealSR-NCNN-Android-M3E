use std::env;
use std::path::PathBuf;

fn main() {
    println!(
        "cargo:rerun-if-env-changed=REALSR_LIB_DIR"
    );

    let lib_dir = env::var_os("REALSR_LIB_DIR")
        .map(PathBuf::from)
        .unwrap_or_else(|| {
            PathBuf::from(
                env::var_os("CARGO_MANIFEST_DIR").unwrap()
            )
            .join("native")
            .join("lib")
        });

    println!(
        "cargo:rustc-link-search=native={}",
        lib_dir.display()
    );

    println!(
        "cargo:rustc-link-lib=dylib=realsr_bridge"
    );
}
