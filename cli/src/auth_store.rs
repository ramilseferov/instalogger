use anyhow::{Context, Result};
use chrono::Utc;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::fs;
use std::path::PathBuf;

use crate::config::{ensure_private_dir, instalogger_dir, normalize_host_url};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StoredToken {
    pub token: String,
    pub saved_at: String,
}

#[derive(Debug, Default, Serialize, Deserialize)]
struct TokenStoreFile {
    tokens: BTreeMap<String, StoredToken>,
}

pub fn token_file_path() -> PathBuf {
    instalogger_dir().join("cli_token.json")
}

pub fn load_token_for_host(host: &str) -> Option<String> {
    if let Ok(env_tok) = std::env::var("INSTALOGGER_TOKEN") {
        let trimmed = env_tok.trim();
        if !trimmed.is_empty() {
            return Some(trimmed.to_string());
        }
    }
    let key = normalize_host_url(host);
    let raw = fs::read_to_string(token_file_path()).ok()?;
    let store: TokenStoreFile = serde_json::from_str(&raw).ok()?;
    store
        .tokens
        .get(&key)
        .map(|entry| entry.token.clone())
        .filter(|t| !t.trim().is_empty())
}

pub fn save_token_for_host(host: &str, token: &str) -> Result<()> {
    let dir = instalogger_dir();
    ensure_private_dir(&dir)?;
    let path = token_file_path();
    let mut store = fs::read_to_string(&path)
        .ok()
        .and_then(|s| serde_json::from_str::<TokenStoreFile>(&s).ok())
        .unwrap_or_default();
    store.tokens.insert(
        normalize_host_url(host),
        StoredToken {
            token: token.trim().to_string(),
            saved_at: Utc::now().to_rfc3339(),
        },
    );
    let body = serde_json::to_string_pretty(&store).context("serialize token store")?;
    write_secret_file(&path, &body)
}

pub fn remove_token_for_host(host: &str) -> Result<()> {
    let path = token_file_path();
    let Ok(raw) = fs::read_to_string(&path) else {
        return Ok(());
    };
    let mut store: TokenStoreFile = serde_json::from_str(&raw).unwrap_or_default();
    store.tokens.remove(&normalize_host_url(host));
    let body = serde_json::to_string_pretty(&store)?;
    write_secret_file(&path, &body)
}

pub fn write_secret_file(path: &std::path::Path, content: &str) -> Result<()> {
    if let Some(parent) = path.parent() {
        ensure_private_dir(parent)?;
    }
    #[cfg(unix)]
    {
        use std::io::Write;
        use std::os::unix::fs::{OpenOptionsExt, PermissionsExt};
        let mut f = fs::OpenOptions::new()
            .create(true)
            .write(true)
            .truncate(true)
            .mode(0o600)
            .open(path)
            .with_context(|| format!("open secret file {:?}", path))?;
        f.write_all(content.as_bytes())?;
        let _ = fs::set_permissions(path, fs::Permissions::from_mode(0o600));
    }
    #[cfg(not(unix))]
    {
        fs::write(path, content)?;
    }
    Ok(())
}

pub fn read_env_pin_if_available() -> Option<String> {
    if let Ok(path) = std::env::var("INSTALOGGER_PIN_FILE") {
        if let Ok(content) = fs::read_to_string(path.trim()) {
            let trimmed = content.trim();
            if !trimmed.is_empty() {
                return Some(trimmed.to_string());
            }
        }
    }
    if let Ok(pin) = std::env::var("INSTALOGGER_PIN") {
        let trimmed = pin.trim();
        if !trimmed.is_empty() {
            return Some(trimmed.to_string());
        }
    }
    None
}
