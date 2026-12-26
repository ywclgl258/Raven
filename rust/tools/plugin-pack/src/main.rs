use std::path::PathBuf;
use std::process::ExitCode;

use plugin_pack::{build_and_pack, generate_keypair, verify_bundle, PackOptions};

fn print_usage() {
    eprintln!(
        "Usage:
  plugin-pack keygen --out-key <path> --out-pub <path>
  plugin-pack build --plugin <dir>... --out-dir <dir> [--base-url <url>] [--signing-key-file <path>] [--optimize] [--strict-size]
  plugin-pack verify --signed-manifest <path> --pub-key-file <path> --wasm-dir <path>"
    );
}

fn next_arg(args: &[String], i: &mut usize, flag: &str) -> Result<String, String> {
    *i += 1;
    args.get(*i)
        .cloned()
        .ok_or_else(|| format!("Missing value for {flag}"))
}

fn run(args: Vec<String>) -> Result<(), String> {
    let Some(cmd) = args.get(1).map(String::as_str) else {
        print_usage();
        return Err("Missing subcommand".to_string());
    };

    match cmd {
        "keygen" => {
            let mut out_key: Option<PathBuf> = None;
            let mut out_pub: Option<PathBuf> = None;
            let mut i = 2;
            while i < args.len() {
                match args[i].as_str() {
                    "--out-key" => out_key = Some(PathBuf::from(next_arg(&args, &mut i, "--out-key")?)),
                    "--out-pub" => out_pub = Some(PathBuf::from(next_arg(&args, &mut i, "--out-pub")?)),
                    other => return Err(format!("Unknown flag: {other}")),
                }
                i += 1;
            }
            let key_path = out_key.ok_or("--out-key is required")?;
            let pub_path = out_pub.ok_or("--out-pub is required")?;
            generate_keypair(&key_path, &pub_path)?;
            println!("Generated Ed25519 keypair: pub={}", pub_path.display());
            Ok(())
        }
        "build" => {
            let mut plugin_dirs = Vec::new();
            let mut out_dir: Option<PathBuf> = None;
            let mut base_url = "https://example.invalid/wasm".to_string();
            let mut signing_key_file: Option<PathBuf> = None;
            let mut optimize = false;
            let mut strict_size = false;
            let mut i = 2;
            while i < args.len() {
                match args[i].as_str() {
                    "--plugin" => {
                        plugin_dirs.push(PathBuf::from(next_arg(&args, &mut i, "--plugin")?))
                    }
                    "--out-dir" => out_dir = Some(PathBuf::from(next_arg(&args, &mut i, "--out-dir")?)),
                    "--base-url" => base_url = next_arg(&args, &mut i, "--base-url")?,
                    "--signing-key-file" => {
                        signing_key_file = Some(PathBuf::from(next_arg(
                            &args,
                            &mut i,
                            "--signing-key-file",
                        )?))
                    }
                    "--optimize" => optimize = true,
                    "--strict-size" => strict_size = true,
                    other => return Err(format!("Unknown flag: {other}")),
                }
                i += 1;
            }
            let out_dir = out_dir.ok_or("--out-dir is required")?;
            let summary = build_and_pack(&PackOptions {
                plugin_dirs,
                out_dir,
                base_url,
                signing_key_file,
                optimize,
                strict_size,
            })?;
            for warn in &summary.warnings {
                eprintln!("warning: {warn}");
            }
            println!(
                "Packed {} plugin(s) -> {}",
                summary.manifest.plugins.len(),
                summary.index_path.display()
            );
            for p in &summary.manifest.plugins {
                println!(
                    "  - {} v{} ({}) {:.2} KB sha256={}",
                    p.id,
                    p.version,
                    p.primary_kind,
                    p.size_bytes as f64 / 1024.0,
                    &p.sha256[..12]
                );
            }
            if let Some(signed) = &summary.signed_index_path {
                println!("Signed manifest -> {}", signed.display());
            }
            Ok(())
        }
        "verify" => {
            let mut signed_manifest: Option<PathBuf> = None;
            let mut pub_key_file: Option<PathBuf> = None;
            let mut wasm_dir: Option<PathBuf> = None;
            let mut i = 2;
            while i < args.len() {
                match args[i].as_str() {
                    "--signed-manifest" => {
                        signed_manifest = Some(PathBuf::from(next_arg(
                            &args,
                            &mut i,
                            "--signed-manifest",
                        )?))
                    }
                    "--pub-key-file" => {
                        pub_key_file = Some(PathBuf::from(next_arg(
                            &args,
                            &mut i,
                            "--pub-key-file",
                        )?))
                    }
                    "--wasm-dir" => {
                        wasm_dir = Some(PathBuf::from(next_arg(&args, &mut i, "--wasm-dir")?))
                    }
                    other => return Err(format!("Unknown flag: {other}")),
                }
                i += 1;
            }
            let manifest = verify_bundle(
                &signed_manifest.ok_or("--signed-manifest is required")?,
                &pub_key_file.ok_or("--pub-key-file is required")?,
                &wasm_dir.ok_or("--wasm-dir is required")?,
            )?;
            println!(
                "Verified {} plugin(s) (schema v{}, WIT {})",
                manifest.plugins.len(),
                manifest.schema_version,
                manifest.wit_version
            );
            Ok(())
        }
        _ => {
            print_usage();
            Err(format!("Unknown subcommand: {cmd}"))
        }
    }
}

fn main() -> ExitCode {
    match run(std::env::args().collect()) {
        Ok(()) => ExitCode::SUCCESS,
        Err(err) => {
            eprintln!("error: {err}");
            ExitCode::FAILURE
        }
    }
}
