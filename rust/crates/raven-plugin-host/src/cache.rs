use std::fs::{self, File};
use std::io::Write;
use std::path::{Path, PathBuf};

use sha2::{Digest, Sha256};
use wasmtime::component::Component;
use wasmtime::Engine;

use crate::manifest::WIT_CONTRACT_VERSION;

const CACHE_MAGIC: &[u8; 8] = b"RVNCW01\0";

/// Disk cache storing Wasmtime precompiled `.cwasm` artifacts keyed by
/// `sha256(wasm_bytes)` + target arch + WIT contract version.
/// Falls back cleanly to cold compilation if missing, stale, or corrupted.
pub struct CompiledArtifactCache {
    dir: PathBuf,
    engine_fingerprint: String,
}

impl CompiledArtifactCache {
    pub fn new(dir: impl Into<PathBuf>) -> Self {
        let engine_fingerprint = format!(
            "{}-{}-wit{}-{}",
            std::env::consts::OS,
            std::env::consts::ARCH,
            WIT_CONTRACT_VERSION,
            option_env!("CARGO_PKG_VERSION").unwrap_or("0.1.0")
        );
        Self {
            dir: dir.into(),
            engine_fingerprint,
        }
    }

    pub fn dir(&self) -> &Path {
        &self.dir
    }

    fn artifact_path(&self, wasm_sha256: &str) -> PathBuf {
        let key_hash = hex::encode(Sha256::digest(
            format!("{}:{wasm_sha256}", self.engine_fingerprint).as_bytes(),
        ));
        self.dir.join(format!("{key_hash}.cwasm"))
    }

    pub fn load_or_compile(
        &self,
        engine: &Engine,
        wasm_bytes: &[u8],
    ) -> Result<(Component, bool), String> {
        let wasm_sha256 = hex::encode(Sha256::digest(wasm_bytes));
        let path = self.artifact_path(&wasm_sha256);

        if let Some(component) = self.try_load(engine, &path) {
            return Ok((component, true));
        }

        let component = Component::new(engine, wasm_bytes)
            .map_err(|e| format!("Failed to compile WASM component: {e}"))?;

        let _ = self.store(&path, &component);
        Ok((component, false))
    }

    fn try_load(&self, engine: &Engine, path: &Path) -> Option<Component> {
        let bytes = fs::read(path).ok()?;
        let header_len = CACHE_MAGIC.len() + 4;
        if bytes.len() < header_len || &bytes[..CACHE_MAGIC.len()] != CACHE_MAGIC {
            let _ = fs::remove_file(path);
            return None;
        }
        let fp_len = u32::from_be_bytes([
            bytes[CACHE_MAGIC.len()],
            bytes[CACHE_MAGIC.len() + 1],
            bytes[CACHE_MAGIC.len() + 2],
            bytes[CACHE_MAGIC.len() + 3],
        ]) as usize;
        let payload_start = header_len.checked_add(fp_len)?;
        let fp_bytes = bytes.get(header_len..payload_start)?;
        if fp_bytes != self.engine_fingerprint.as_bytes() {
            let _ = fs::remove_file(path);
            return None;
        }
        let cwasm = &bytes[payload_start..];
        // SAFETY: Cache files are written atomically by this host under its private cache dir
        // and tagged with the exact OS/arch/WIT/host fingerprint above. Corrupted/mismatched
        // artifacts are deleted and recompiled.
        match unsafe { Component::deserialize(engine, cwasm) } {
            Ok(component) => Some(component),
            Err(_) => {
                let _ = fs::remove_file(path);
                None
            }
        }
    }

    fn store(&self, path: &Path, component: &Component) -> Result<(), String> {
        let serialized = component
            .serialize()
            .map_err(|e| format!("Failed to serialize WASM component: {e}"))?;
        fs::create_dir_all(&self.dir)
            .map_err(|e| format!("Failed to create WASM cache dir: {e}"))?;
        let tmp_path = path.with_extension("cwasm.tmp");
        let fp_bytes = self.engine_fingerprint.as_bytes();
        let fp_len = u32::try_from(fp_bytes.len())
            .map_err(|_| "Engine fingerprint exceeds u32".to_string())?;
        {
            let mut file = File::create(&tmp_path)
                .map_err(|e| format!("Failed to create temp cache file: {e}"))?;
            file.write_all(CACHE_MAGIC)
                .and_then(|_| file.write_all(&fp_len.to_be_bytes()))
                .and_then(|_| file.write_all(fp_bytes))
                .and_then(|_| file.write_all(&serialized))
                .and_then(|_| file.sync_all())
                .map_err(|e| format!("Failed to write temp cache file: {e}"))?;
        }
        if path.exists() {
            let _ = fs::remove_file(path);
        }
        fs::rename(&tmp_path, path)
            .map_err(|e| format!("Failed to commit cache file: {e}"))?;
        Ok(())
    }
}
