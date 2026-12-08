use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Lang {
    Az,
    En,
    Ru,
    Tr,
}

impl Lang {
    pub fn parse(raw: &str) -> Option<Self> {
        let primary = raw.trim().to_ascii_lowercase();
        let code = primary.split(['-', '_', '.']).next().unwrap_or("");
        match code {
            "az" => Some(Self::Az),
            "en" => Some(Self::En),
            "ru" => Some(Self::Ru),
            "tr" => Some(Self::Tr),
            _ => None,
        }
    }

    pub fn code(self) -> &'static str {
        match self {
            Self::Az => "az",
            Self::En => "en",
            Self::Ru => "ru",
            Self::Tr => "tr",
        }
    }

    pub fn next(self) -> Self {
        match self {
            Self::Az => Self::En,
            Self::En => Self::Ru,
            Self::Ru => Self::Tr,
            Self::Tr => Self::Az,
        }
    }

    pub fn from_system_env() -> Self {
        for key in ["INSTALOGGER_LANG", "LC_ALL", "LANG"] {
            if let Ok(val) = std::env::var(key) {
                if let Some(l) = Self::parse(&val) {
                    return l;
                }
            }
        }
        Self::Az
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ThemePolarity {
    Auto,
    Dark,
    Light,
}

impl Default for ThemePolarity {
    fn default() -> Self {
        Self::Auto
    }
}

impl ThemePolarity {
    pub fn parse(raw: &str) -> Option<Self> {
        match raw.trim().to_ascii_lowercase().as_str() {
            "auto" => Some(Self::Auto),
            "dark" => Some(Self::Dark),
            "light" => Some(Self::Light),
            _ => None,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Auto => "auto",
            Self::Dark => "dark",
            Self::Light => "light",
        }
    }

    pub fn next(self) -> Self {
        match self {
            Self::Auto => Self::Dark,
            Self::Dark => Self::Light,
            Self::Light => Self::Auto,
        }
    }
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct CliConfig {
    pub host: String,
    pub language: String, // "auto" | "az" | "en" | "ru" | "tr"
    pub theme: ThemePolarity,
    pub ascii_only: bool,
    pub project_dir: String,
    pub default_export_dir: String,
    #[serde(default = "default_true")]
    pub ask_export_path: bool,
}

impl Default for CliConfig {
    fn default() -> Self {
        Self {
            host: "http://127.0.0.1:3000".to_string(),
            language: "auto".to_string(),
            theme: ThemePolarity::Auto,
            ascii_only: false,
            project_dir: String::new(),
            default_export_dir: String::new(),
            ask_export_path: true,
        }
    }
}

pub fn home_dir() -> PathBuf {
    if let Ok(h) = std::env::var("HOME") {
        if !h.trim().is_empty() {
            return PathBuf::from(h);
        }
    }
    if let Ok(h) = std::env::var("USERPROFILE") {
        if !h.trim().is_empty() {
            return PathBuf::from(h);
        }
    }
    PathBuf::from(".")
}

pub fn instalogger_dir() -> PathBuf {
    home_dir().join(".instalogger")
}

pub fn ensure_private_dir(dir: &Path) -> Result<()> {
    fs::create_dir_all(dir)?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = fs::set_permissions(dir, fs::Permissions::from_mode(0o700));
    }
    Ok(())
}

pub fn config_path() -> PathBuf {
    instalogger_dir().join("cli.toml")
}

pub fn normalize_host_url(raw: &str) -> String {
    let mut s = raw.trim().trim_end_matches('/').to_string();
    if let Some(stripped) = s.strip_suffix("/api") {
        s = stripped.to_string();
    }
    if s.is_empty() {
        return "http://127.0.0.1:3000".to_string();
    }
    if !s.starts_with("http://") && !s.starts_with("https://") {
        s = format!("http://{}", s);
    }
    s
}

impl CliConfig {
    pub fn load() -> Self {
        let path = config_path();
        if let Ok(content) = fs::read_to_string(&path) {
            if let Ok(cfg) = toml::from_str::<Self>(&content) {
                return cfg;
            }
        }
        Self::default()
    }

    pub fn save(&self) -> Result<()> {
        let dir = instalogger_dir();
        ensure_private_dir(&dir)?;
        let raw = toml::to_string_pretty(self).context("serialize cli config")?;
        let path = config_path();
        fs::write(&path, raw).context("write cli.toml")?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = fs::set_permissions(&path, fs::Permissions::from_mode(0o600));
        }
        Ok(())
    }

    pub fn resolve_host(&self, cli_override: Option<&str>) -> String {
        if let Some(h) = cli_override {
            if !h.trim().is_empty() {
                return normalize_host_url(h);
            }
        }
        if let Ok(env_url) = std::env::var("INSTALOGGER_URL") {
            if !env_url.trim().is_empty() {
                return normalize_host_url(&env_url);
            }
        }
        if let Ok(legacy) = std::env::var("INSTALOGGER_API") {
            if !legacy.trim().is_empty() {
                return normalize_host_url(&legacy);
            }
        }
        normalize_host_url(&self.host)
    }

    pub fn resolve_lang(&self, cli_override: Option<&str>) -> Lang {
        if let Some(l) = cli_override.and_then(Lang::parse) {
            return l;
        }
        if !self.language.eq_ignore_ascii_case("auto") {
            if let Some(l) = Lang::parse(&self.language) {
                return l;
            }
        }
        Lang::from_system_env()
    }

    pub fn resolve_project_dir(&self) -> Option<PathBuf> {
        if let Ok(env_dir) = std::env::var("INSTALOGGER_HOME") {
            let p = PathBuf::from(env_dir.trim());
            if is_project_root(&p) {
                return Some(p);
            }
        }
        if let Ok(cwd) = std::env::current_dir() {
            let mut cur = Some(cwd.as_path());
            while let Some(dir) = cur {
                if is_project_root(dir) {
                    return Some(dir.to_path_buf());
                }
                cur = dir.parent();
            }
        }
        if !self.project_dir.trim().is_empty() {
            let p = PathBuf::from(self.project_dir.trim());
            if is_project_root(&p) {
                return Some(p);
            }
        }
        for candidate in [
            PathBuf::from("/storage/emulated/0/instalogger"),
            home_dir().join("instalogger"),
        ] {
            if is_project_root(&candidate) {
                return Some(candidate);
            }
        }
        None
    }

    pub fn default_export_path(&self, filename: &str) -> PathBuf {
        let dir_str = self.default_export_dir.trim();
        if !dir_str.is_empty() {
            return PathBuf::from(dir_str).join(filename);
        }
        PathBuf::from(filename)
    }

    pub fn remember_export_dir(&mut self, file_path: &str) {
        let p = Path::new(file_path.trim());
        if let Some(parent) = p.parent() {
            let s = parent.to_string_lossy().trim().to_string();
            if !s.is_empty() && s != "." {
                self.default_export_dir = s;
            }
        }
    }
}

pub fn is_project_root(path: &Path) -> bool {
    path.join("backend").join("Cargo.toml").is_file()
}
