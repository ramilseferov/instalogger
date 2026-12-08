use aes_gcm::aead::{Aead, KeyInit};
use aes_gcm::{Aes256Gcm, Nonce};
use anyhow::{anyhow, Result};
use base64::{engine::general_purpose::STANDARD as B64, Engine};
use chrono::Utc;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::collections::HashMap;
use std::fs;
use std::io::{BufRead, BufReader, Write};
use std::net::{SocketAddr, TcpListener, TcpStream, ToSocketAddrs};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tracing::{info, warn};

use crate::db::Database;

const SHIELD_CONFIG_KEY: &str = "network_shield_config_json";
const COOLDOWN_RATE_LIMIT_MS: i64 = 180_000;
const COOLDOWN_FAILURE_MS: i64 = 120_000;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RoutingScope {
    #[serde(default = "default_true")]
    pub instagram_api: bool,
    #[serde(default = "default_true")]
    pub webview: bool,
    #[serde(default)]
    pub media_downloads: bool,
    #[serde(default)]
    pub gateway_and_updates: bool,
}

fn default_true() -> bool {
    true
}

impl Default for RoutingScope {
    fn default() -> Self {
        Self {
            instagram_api: true,
            webview: true,
            media_downloads: false,
            gateway_and_updates: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct NetworkShieldConfig {
    #[serde(default = "default_mode")]
    pub mode: String, // "direct" | "tor" | "proxy" | "smart"
    #[serde(default = "default_true")]
    pub kill_switch_enabled: bool,
    #[serde(default = "default_true")]
    pub auto_rotate_on_rate_limit: bool,
    #[serde(default = "default_true")]
    pub sticky_session_protection: bool,
    #[serde(default = "default_tor_source")]
    pub tor_engine_source: String, // "embedded" | "external"
    #[serde(default = "default_ext_tor_host")]
    pub external_tor_host: String,
    #[serde(default = "default_ext_tor_port")]
    pub external_tor_port: u16,
    #[serde(default = "default_bridge_mode")]
    pub tor_bridge_mode: String, // "none" | "snowflake" | "obfs4"
    #[serde(default)]
    pub custom_bridge_lines: Vec<String>,
    #[serde(default)]
    pub routing_scope: RoutingScope,
    #[serde(default)]
    pub mask_exit_ip: bool,
}

fn default_mode() -> String {
    "direct".to_string()
}
fn default_tor_source() -> String {
    "embedded".to_string()
}
fn default_ext_tor_host() -> String {
    "127.0.0.1".to_string()
}
fn default_ext_tor_port() -> u16 {
    9050
}
fn default_bridge_mode() -> String {
    "none".to_string()
}

impl Default for NetworkShieldConfig {
    fn default() -> Self {
        Self {
            mode: default_mode(),
            kill_switch_enabled: true,
            auto_rotate_on_rate_limit: true,
            sticky_session_protection: true,
            tor_engine_source: default_tor_source(),
            external_tor_host: default_ext_tor_host(),
            external_tor_port: default_ext_tor_port(),
            tor_bridge_mode: default_bridge_mode(),
            custom_bridge_lines: Vec::new(),
            routing_scope: RoutingScope::default(),
            mask_exit_ip: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ProxyNodePublic {
    pub id: String,
    pub label: String,
    pub protocol: String,
    pub host: String,
    pub port: u16,
    pub has_auth: bool,
    pub safe_uri: String,
    pub enabled: bool,
    pub status: String,
    pub latency_ms: i64,
    pub exit_ip: Option<String>,
    pub exit_country: Option<String>,
    pub consecutive_failures: i64,
    pub cooldown_until: i64,
    pub last_tested_at: i64,
}

#[derive(Debug, Clone)]
pub struct ProxyNodeInternal {
    pub public: ProxyNodePublic,
    pub username: Option<String>,
    pub password: Option<String>,
}

impl ProxyNodeInternal {
    pub fn runtime_uri(&self) -> String {
        let scheme = if self.public.protocol == "socks5" {
            "socks5h"
        } else {
            self.public.protocol.as_str()
        };
        match (&self.username, &self.password) {
            (Some(u), Some(p)) if !u.is_empty() => {
                format!("{}://{}:{}@{}:{}", scheme, u, p, self.public.host, self.public.port)
            }
            (Some(u), None) if !u.is_empty() => {
                format!("{}://{}@{}:{}", scheme, u, self.public.host, self.public.port)
            }
            _ => format!("{}://{}:{}", scheme, self.public.host, self.public.port),
        }
    }

    pub fn is_available(&self, now_ms: i64) -> bool {
        self.public.enabled
            && self.public.status != "offline"
            && self.public.cooldown_until <= now_ms
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TorStatusDto {
    pub state: String, // "stopped" | "starting" | "bootstrapping" | "ready" | "error"
    pub bootstrap_percent: u8,
    pub summary: String,
    pub socks_host: String,
    pub socks_port: u16,
    pub control_port: u16,
    pub active_bridge_mode: String,
    pub error_message: Option<String>,
}

impl Default for TorStatusDto {
    fn default() -> Self {
        Self {
            state: "stopped".to_string(),
            bootstrap_percent: 0,
            summary: String::new(),
            socks_host: "127.0.0.1".to_string(),
            socks_port: 0,
            control_port: 0,
            active_bridge_mode: "none".to_string(),
            error_message: None,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct NetworkShieldStatus {
    pub config: NetworkShieldConfig,
    pub tor: TorStatusDto,
    pub proxies: Vec<ProxyNodePublic>,
    pub active_proxy_id: Option<String>,
    pub active_route_label: String,
    pub exit_ip: Option<String>,
    pub exit_country: Option<String>,
    pub latency_ms: i64,
    pub kill_switch_blocking: bool,
    pub healthy_proxy_count: usize,
    pub total_rotations: u64,
    pub tor_binary_installed: bool,
    pub snowflake_installed: bool,
    pub obfs4_installed: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RouteProbeResult {
    pub ok: bool,
    pub exit_ip: Option<String>,
    pub exit_country: Option<String>,
    pub latency_ms: i64,
    pub route_label: String,
    pub error_message: Option<String>,
}

/// Redacts credentials inside proxy URIs (`scheme://user:pass@host:port`) before logging.
pub fn redact_proxy_secrets(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut rest = input;
    while let Some(pos) = rest.find("://") {
        let prefix_end = pos + 3;
        out.push_str(&rest[..prefix_end]);
        rest = &rest[prefix_end..];
        let stop = rest
            .find(|c: char| c.is_whitespace() || c == '"' || c == '\'' || c == ')')
            .unwrap_or(rest.len());
        let segment = &rest[..stop];
        if let Some(at_pos) = segment.rfind('@') {
            out.push_str("[REDACTED]@");
            out.push_str(&segment[at_pos + 1..]);
        } else {
            out.push_str(segment);
        }
        rest = &rest[stop..];
    }
    out.push_str(rest);
    out
}

pub fn is_local_host(host: &str) -> bool {
    let h = host.trim().trim_matches(|c| c == '[' || c == ']').to_lowercase();
    if h.is_empty() {
        return false;
    }
    if matches!(h.as_str(), "localhost" | "127.0.0.1" | "::1" | "0.0.0.0" | "10.0.2.2") {
        return true;
    }
    if h.ends_with(".local") || h.ends_with(".localhost") {
        return true;
    }
    if h.starts_with("127.") || h.starts_with("10.") || h.starts_with("192.168.") {
        return true;
    }
    if h.starts_with("172.") {
        if let Some(second) = h.split('.').nth(1).and_then(|s| s.parse::<u8>().ok()) {
            if (16..=31).contains(&second) {
                return true;
            }
        }
    }
    false
}

pub fn parse_proxy_line(raw: &str) -> Option<(String, String, u16, Option<String>, Option<String>)> {
    let line = raw.trim();
    if line.is_empty() || line.starts_with('#') || line.contains('\n') || line.contains('\r') || line.contains(' ') {
        return None;
    }

    // Support host:port:user:pass shorthand
    if !line.contains("://") && !line.contains('@') {
        let parts: Vec<&str> = line.split(':').collect();
        if parts.len() == 4 {
            let host = parts[0].trim();
            let port: u16 = parts[1].trim().parse().ok()?;
            if host.is_empty() || port == 0 {
                return None;
            }
            let proto = guess_protocol_for_port(port).to_string();
            let user = (!parts[2].trim().is_empty()).then(|| parts[2].trim().to_string());
            let pass = (!parts[3].trim().is_empty()).then(|| parts[3].trim().to_string());
            return Some((proto, host.to_string(), port, user, pass));
        }
    }

    let (explicit_scheme, remainder) = if let Some((s, r)) = line.split_once("://") {
        let norm = match s.to_lowercase().as_str() {
            "http" => "http",
            "https" => "https",
            "socks" | "socks5" => "socks5",
            "socks5h" => "socks5h",
            _ => return None,
        };
        (Some(norm.to_string()), r)
    } else {
        (None, line)
    };

    let authority = remainder.split('/').next().unwrap_or("");
    let (auth_part, host_port) = match authority.rsplit_once('@') {
        Some((a, hp)) => (Some(a), hp),
        None => (None, authority),
    };

    let (host, port_str) = host_port.rsplit_once(':')?;
    let host = host.trim().trim_matches(|c| c == '[' || c == ']');
    let port: u16 = port_str.trim().parse().ok()?;
    if host.is_empty() || host.len() > 253 || port == 0 {
        return None;
    }
    if !host
        .chars()
        .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_' | ':'))
    {
        return None;
    }

    let (user, pass) = match auth_part {
        Some(a) if !a.is_empty() => match a.split_once(':') {
            Some((u, p)) => (Some(u.to_string()), Some(p.to_string())),
            None => (Some(a.to_string()), None),
        },
        _ => (None, None),
    };

    let protocol = explicit_scheme.unwrap_or_else(|| guess_protocol_for_port(port).to_string());
    Some((protocol, host.to_string(), port, user, pass))
}

fn guess_protocol_for_port(port: u16) -> &'static str {
    match port {
        80 | 8080 | 8888 | 3128 | 8000 => "http",
        443 | 8443 => "https",
        _ => "socks5h",
    }
}

pub fn parse_bootstrap_line(line: &str) -> Option<(u8, String)> {
    if let Some(pos) = line.find("Bootstrapped ") {
        let tail = &line[pos + "Bootstrapped ".len()..];
        let pct_end = tail.find('%')?;
        let pct: u8 = tail[..pct_end].trim().parse().ok()?;
        let summary = tail[pct_end + 1..]
            .trim()
            .trim_start_matches(':')
            .trim()
            .to_string();
        return Some((pct.min(100), summary));
    }
    None
}

pub fn is_valid_bridge_line(raw: &str) -> bool {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.contains('\n') || trimmed.contains('\r') {
        return false;
    }
    let stripped = trimmed
        .strip_prefix("Bridge ")
        .or_else(|| trimmed.strip_prefix("bridge "))
        .unwrap_or(trimmed)
        .trim();
    stripped.starts_with("obfs4 ")
        || stripped.starts_with("snowflake ")
        || stripped.starts_with("webtunnel ")
        || stripped.starts_with("meek_lite ")
}

struct ShieldCrypto {
    key: [u8; 32],
}

impl ShieldCrypto {
    fn load_or_create() -> Self {
        let key_path = Self::key_file_path();
        if let Ok(bytes) = fs::read(&key_path) {
            if bytes.len() == 32 {
                let mut key = [0u8; 32];
                key.copy_from_slice(&bytes);
                return Self { key };
            }
        }
        let mut key = [0u8; 32];
        rand::thread_rng().fill_bytes(&mut key);
        if let Some(parent) = key_path.parent() {
            let _ = fs::create_dir_all(parent);
        }
        if fs::write(&key_path, &key).is_ok() {
            #[cfg(unix)]
            {
                use std::os::unix::fs::PermissionsExt;
                let _ = fs::set_permissions(&key_path, fs::Permissions::from_mode(0o600));
            }
        }
        Self { key }
    }

    fn key_file_path() -> PathBuf {
        let archives = crate::vault::archives_root();
        if let Some(parent) = archives.parent() {
            if !parent.as_os_str().is_empty() {
                return parent.join(".shield_key");
            }
        }
        PathBuf::from("data/.shield_key")
    }

    fn encrypt(&self, plain: &str) -> Option<String> {
        let cipher = Aes256Gcm::new_from_slice(&self.key).ok()?;
        let mut nonce_bytes = [0u8; 12];
        rand::thread_rng().fill_bytes(&mut nonce_bytes);
        let nonce = Nonce::from_slice(&nonce_bytes);
        let ct = cipher.encrypt(nonce, plain.as_bytes()).ok()?;
        let mut combined = Vec::with_capacity(12 + ct.len());
        combined.extend_from_slice(&nonce_bytes);
        combined.extend_from_slice(&ct);
        Some(format!("v1:{}", B64.encode(combined)))
    }

    fn decrypt(&self, encoded: &str) -> Option<String> {
        let payload = encoded.strip_prefix("v1:")?;
        let raw = B64.decode(payload).ok()?;
        if raw.len() < 13 {
            return None;
        }
        let cipher = Aes256Gcm::new_from_slice(&self.key).ok()?;
        let nonce = Nonce::from_slice(&raw[..12]);
        let pt = cipher.decrypt(nonce, &raw[12..]).ok()?;
        String::from_utf8(pt).ok()
    }
}

struct TorProcessHandle {
    child: Option<Child>,
    control_port: u16,
    cookie_path: PathBuf,
}

impl Drop for TorProcessHandle {
    fn drop(&mut self) {
        if let Some(mut c) = self.child.take() {
            let _ = send_tor_control_cmd(self.control_port, &self.cookie_path, "SIGNAL SHUTDOWN");
            let _ = c.kill();
            let _ = c.wait();
        }
    }
}

pub fn find_binary(names: &[&str]) -> Option<PathBuf> {
    let mut dirs: Vec<PathBuf> = Vec::new();
    if let Some(path_var) = std::env::var_os("PATH") {
        dirs.extend(std::env::split_paths(&path_var));
    }
    if let Ok(prefix) = std::env::var("PREFIX") {
        let p = PathBuf::from(prefix).join("bin");
        if !dirs.contains(&p) {
            dirs.push(p);
        }
    }
    for fallback in [
        "/data/data/com.termux/files/usr/bin",
        "/usr/local/bin",
        "/usr/bin",
        "/bin",
    ] {
        let p = PathBuf::from(fallback);
        if !dirs.contains(&p) {
            dirs.push(p);
        }
    }

    for dir in dirs {
        for name in names {
            let candidate = dir.join(name);
            if candidate.is_file() {
                return Some(candidate);
            }
        }
    }
    None
}

fn allocate_local_port(start: u16) -> u16 {
    for p in start..(start.saturating_add(40)) {
        if TcpListener::bind(("127.0.0.1", p)).is_ok() {
            return p;
        }
    }
    TcpListener::bind(("127.0.0.1", 0))
        .and_then(|l| l.local_addr())
        .map(|a| a.port())
        .unwrap_or(19050)
}

fn probe_tcp(host: &str, port: u16, timeout: Duration) -> bool {
    let addr_str = format!("{}:{}", host, port);
    if let Ok(addr) = addr_str.parse::<SocketAddr>() {
        return TcpStream::connect_timeout(&addr, timeout).is_ok();
    }
    if let Ok(addrs) = addr_str.to_socket_addrs() {
        for addr in addrs {
            if TcpStream::connect_timeout(&addr, timeout).is_ok() {
                return true;
            }
        }
    }
    false
}

fn send_tor_control_cmd(control_port: u16, cookie_path: &Path, command: &str) -> Result<String> {
    if control_port == 0 || !cookie_path.exists() {
        return Err(anyhow!("Tor ControlPort or auth cookie unavailable"));
    }
    let cookie = fs::read(cookie_path)?;
    let hex_cookie: String = cookie.iter().map(|b| format!("{:02x}", b)).collect();
    let addr: SocketAddr = format!("127.0.0.1:{}", control_port).parse()?;
    let mut stream = TcpStream::connect_timeout(&addr, Duration::from_secs(3))?;
    stream.set_read_timeout(Some(Duration::from_secs(3)))?;
    stream.set_write_timeout(Some(Duration::from_secs(3)))?;

    let mut reader = BufReader::new(stream.try_clone()?);
    write!(stream, "AUTHENTICATE {}\r\n", hex_cookie)?;
    stream.flush()?;
    let mut line = String::new();
    reader.read_line(&mut line)?;
    if !line.starts_with("250") {
        return Err(anyhow!("Tor control auth rejected: {}", line.trim()));
    }

    line.clear();
    write!(stream, "{}\r\n", command)?;
    stream.flush()?;
    reader.read_line(&mut line)?;
    if !line.starts_with("250") {
        return Err(anyhow!("Tor control command failed: {}", line.trim()));
    }
    Ok(line)
}

struct RuntimeInner {
    config: NetworkShieldConfig,
    tor_status: TorStatusDto,
    tor_handle: Option<TorProcessHandle>,
    active_proxy_id: Option<String>,
    exit_ip: Option<String>,
    exit_country: Option<String>,
    latency_ms: i64,
    total_rotations: u64,
    last_auto_rotate_ms: i64,
}

pub struct NetworkShieldService {
    db: Database,
    crypto: ShieldCrypto,
    inner: Arc<Mutex<RuntimeInner>>,
}

impl NetworkShieldService {
    fn lock_inner(&self) -> std::sync::MutexGuard<'_, RuntimeInner> {
        self.inner.lock().unwrap_or_else(|e| e.into_inner())
    }

    pub fn new(db: Database) -> Arc<Self> {
        let config = db
            .get_setting(SHIELD_CONFIG_KEY)
            .ok()
            .flatten()
            .and_then(|raw| serde_json::from_str::<NetworkShieldConfig>(&raw).ok())
            .unwrap_or_default();

        let service = Arc::new(Self {
            db,
            crypto: ShieldCrypto::load_or_create(),
            inner: Arc::new(Mutex::new(RuntimeInner {
                config: config.clone(),
                tor_status: TorStatusDto::default(),
                tor_handle: None,
                active_proxy_id: None,
                exit_ip: None,
                exit_country: None,
                latency_ms: 0,
                total_rotations: 0,
                last_auto_rotate_ms: 0,
            })),
        });

        if let Ok(proxies) = service.load_proxies_internal() {
            if let Some(first) = proxies.iter().find(|p| p.public.enabled) {
                if let Ok(mut g) = service.inner.lock() {
                    g.active_proxy_id = Some(first.public.id.clone());
                }
            }
        }

        if config.mode == "tor" || (config.mode == "smart" && service.healthy_or_enabled_proxy().is_none()) {
            let svc = service.clone();
            tokio::spawn(async move {
                let _ = svc.start_tor().await;
            });
        }

        service
    }

    pub fn load_proxies_internal(&self) -> Result<Vec<ProxyNodeInternal>> {
        let conn = self.db.conn.lock().map_err(|_| anyhow!("DB lock poisoned"))?;
        let mut stmt = conn.prepare(
            "SELECT id, label, protocol, host, port, username_enc, password_enc, enabled,
                    status, latency_ms, exit_ip, exit_country, consecutive_failures,
                    cooldown_until, last_tested_at
             FROM network_proxies ORDER BY created_at ASC",
        )?;
        let rows = stmt.query_map([], |row| {
            let id: String = row.get(0)?;
            let label: String = row.get(1)?;
            let protocol: String = row.get(2)?;
            let host: String = row.get(3)?;
            let port: i64 = row.get(4)?;
            let user_enc: Option<String> = row.get(5)?;
            let pass_enc: Option<String> = row.get(6)?;
            let enabled: bool = row.get(7)?;
            let status: String = row.get(8)?;
            let latency_ms: i64 = row.get(9)?;
            let exit_ip: Option<String> = row.get(10)?;
            let exit_country: Option<String> = row.get(11)?;
            let consecutive_failures: i64 = row.get(12)?;
            let cooldown_until: i64 = row.get(13)?;
            let last_tested_at: i64 = row.get(14)?;

            let username = user_enc.as_deref().and_then(|s| self.crypto.decrypt(s));
            let password = pass_enc.as_deref().and_then(|s| self.crypto.decrypt(s));
            let has_auth = username.as_deref().map(|s| !s.is_empty()).unwrap_or(false);
            let auth_marker = if has_auth { "***@" } else { "" };
            let safe_uri = format!("{}://{}{}:{}", protocol, auth_marker, host, port);

            Ok(ProxyNodeInternal {
                public: ProxyNodePublic {
                    id,
                    label,
                    protocol,
                    host,
                    port: port.clamp(1, 65535) as u16,
                    has_auth,
                    safe_uri,
                    enabled,
                    status,
                    latency_ms,
                    exit_ip,
                    exit_country,
                    consecutive_failures,
                    cooldown_until,
                    last_tested_at,
                },
                username,
                password,
            })
        })?;

        let mut list = Vec::new();
        for r in rows.flatten() {
            list.push(r);
        }
        Ok(list)
    }

    fn healthy_or_enabled_proxy(&self) -> Option<ProxyNodeInternal> {
        let now = Utc::now().timestamp_millis();
        let proxies = self.load_proxies_internal().ok()?;
        let available: Vec<ProxyNodeInternal> =
            proxies.into_iter().filter(|p| p.is_available(now)).collect();
        if available.is_empty() {
            return None;
        }
        let active_id = self.inner.lock().ok().and_then(|g| g.active_proxy_id.clone());
        if let Some(id) = active_id {
            if let Some(found) = available.iter().find(|p| p.public.id == id) {
                return Some(found.clone());
            }
        }
        available
            .iter()
            .find(|p| p.public.status == "healthy")
            .cloned()
            .or_else(|| available.into_iter().next())
    }

    fn resolve_active_route_uri_unscoped(&self) -> Result<Option<String>> {
        let (cfg, tor) = {
            let g = self.lock_inner();
            (g.config.clone(), g.tor_status.clone())
        };

        if cfg.mode == "direct" {
            return Ok(None);
        }

        let tor_uri = if tor.state == "ready" && tor.socks_port > 0 {
            Some(format!("socks5h://{}:{}", tor.socks_host, tor.socks_port))
        } else {
            None
        };
        let proxy_uri = self.healthy_or_enabled_proxy().map(|p| p.runtime_uri());

        let chosen = match cfg.mode.as_str() {
            "tor" => tor_uri,
            "proxy" => proxy_uri,
            "smart" => proxy_uri.or(tor_uri),
            _ => None,
        };

        if let Some(uri) = chosen {
            Ok(Some(uri))
        } else if cfg.kill_switch_enabled {
            Err(anyhow!(
                "Network Shield Kill-Switch blocked request (mode={} route unavailable)",
                cfg.mode
            ))
        } else {
            Ok(None)
        }
    }

    pub fn effective_route_uri(&self, category: &str) -> Result<Option<String>> {
        let cfg = self.lock_inner().config.clone();

        if cfg.mode == "direct" {
            return Ok(None);
        }
        let applies = match category {
            "instagram_api" => cfg.routing_scope.instagram_api,
            "media_downloads" => cfg.routing_scope.media_downloads,
            "gateway_and_updates" => cfg.routing_scope.gateway_and_updates,
            _ => true,
        };
        if !applies {
            return Ok(None);
        }

        self.resolve_active_route_uri_unscoped()
    }

    pub fn python_env_vars(&self) -> HashMap<String, String> {
        let mut env = HashMap::new();
        let cfg = self.lock_inner().config.clone();

        env.insert("INSTALOGGER_PROXY_MODE".into(), cfg.mode.clone());
        env.insert(
            "INSTALOGGER_PROXY_KILLSWITCH".into(),
            if cfg.kill_switch_enabled { "1" } else { "0" }.into(),
        );
        env.insert(
            "INSTALOGGER_PROXY_STICKY_SESSION".into(),
            if cfg.sticky_session_protection { "1" } else { "0" }.into(),
        );
        env.insert(
            "INSTALOGGER_PROXY_SCOPE_API".into(),
            if cfg.routing_scope.instagram_api { "1" } else { "0" }.into(),
        );
        env.insert(
            "INSTALOGGER_PROXY_SCOPE_MEDIA".into(),
            if cfg.routing_scope.media_downloads { "1" } else { "0" }.into(),
        );
        env.insert(
            "INSTALOGGER_PROXY_SCOPE_GATEWAY".into(),
            if cfg.routing_scope.gateway_and_updates { "1" } else { "0" }.into(),
        );

        let any_scope_routed = cfg.routing_scope.instagram_api
            || cfg.routing_scope.media_downloads
            || cfg.routing_scope.gateway_and_updates;

        if cfg.mode == "direct" || !any_scope_routed {
            env.insert("INSTALOGGER_PROXY_URL".into(), String::new());
            return env;
        }

        match self.resolve_active_route_uri_unscoped() {
            Ok(Some(uri)) => {
                env.insert("INSTALOGGER_PROXY_URL".into(), uri);
            }
            Ok(None) => {
                env.insert("INSTALOGGER_PROXY_URL".into(), String::new());
            }
            Err(_) => {
                env.insert("INSTALOGGER_PROXY_URL".into(), "__BLOCKED__".into());
            }
        }
        env
    }

    pub fn status(&self) -> NetworkShieldStatus {
        let proxies = self.load_proxies_internal().unwrap_or_default();
        let now = Utc::now().timestamp_millis();
        let healthy_count = proxies
            .iter()
            .filter(|p| p.public.enabled && p.public.status == "healthy" && p.public.cooldown_until <= now)
            .count();

        let (cfg, tor, active_proxy_id, exit_ip, exit_country, latency_ms, total_rotations) = {
            let g = self.lock_inner();
            (
                g.config.clone(),
                g.tor_status.clone(),
                g.active_proxy_id.clone(),
                g.exit_ip.clone(),
                g.exit_country.clone(),
                g.latency_ms,
                g.total_rotations,
            )
        };

        let (active_route_label, kill_switch_blocking) = match cfg.mode.as_str() {
            "direct" => ("Direct".to_string(), false),
            "tor" => {
                if tor.state == "ready" && tor.socks_port > 0 {
                    let lbl = if cfg.tor_engine_source == "external" {
                        "External Tor".to_string()
                    } else {
                        "Tor Shield".to_string()
                    };
                    (lbl, false)
                } else if cfg.kill_switch_enabled {
                    ("Kill-Switch Blocked".to_string(), true)
                } else {
                    ("Direct (Tor pending)".to_string(), false)
                }
            }
            "proxy" => {
                if let Some(p) = self.healthy_or_enabled_proxy() {
                    (format!("Proxy ({}:{})", p.public.host, p.public.port), false)
                } else if cfg.kill_switch_enabled {
                    ("Kill-Switch Blocked".to_string(), true)
                } else {
                    ("Direct (no proxy)".to_string(), false)
                }
            }
            "smart" => {
                if let Some(p) = self.healthy_or_enabled_proxy() {
                    (format!("Smart Proxy ({}:{})", p.public.host, p.public.port), false)
                } else if tor.state == "ready" && tor.socks_port > 0 {
                    ("Smart Tor Shield".to_string(), false)
                } else if cfg.kill_switch_enabled {
                    ("Kill-Switch Blocked".to_string(), true)
                } else {
                    ("Direct".to_string(), false)
                }
            }
            _ => ("Direct".to_string(), false),
        };

        NetworkShieldStatus {
            config: cfg,
            tor,
            proxies: proxies.into_iter().map(|p| p.public).collect(),
            active_proxy_id,
            active_route_label,
            exit_ip,
            exit_country,
            latency_ms,
            kill_switch_blocking,
            healthy_proxy_count: healthy_count,
            total_rotations,
            tor_binary_installed: find_binary(&["tor"]).is_some(),
            snowflake_installed: find_binary(&["snowflake-client"]).is_some(),
            obfs4_installed: find_binary(&["lyrebird", "obfs4proxy"]).is_some(),
        }
    }

    fn emit_ws_status(&self) {
        let snap = self.status();
        crate::api::dev_logs::broadcast_event(json!({
            "type": "network_shield_updated",
            "status": snap
        }));
    }

    pub async fn update_config(self: &Arc<Self>, mut new_cfg: NetworkShieldConfig) -> Result<NetworkShieldStatus> {
        if !matches!(new_cfg.mode.as_str(), "direct" | "tor" | "proxy" | "smart") {
            new_cfg.mode = "direct".to_string();
        }
        if !matches!(new_cfg.tor_engine_source.as_str(), "embedded" | "external") {
            new_cfg.tor_engine_source = "embedded".to_string();
        }
        if !matches!(new_cfg.tor_bridge_mode.as_str(), "none" | "snowflake" | "obfs4") {
            new_cfg.tor_bridge_mode = "none".to_string();
        }
        let mut dedup_bridges = Vec::new();
        for raw in new_cfg.custom_bridge_lines.drain(..) {
            if !is_valid_bridge_line(&raw) {
                continue;
            }
            let clean = raw
                .trim()
                .strip_prefix("Bridge ")
                .or_else(|| raw.trim().strip_prefix("bridge "))
                .unwrap_or(raw.trim())
                .trim()
                .to_string();
            if !dedup_bridges.contains(&clean) {
                dedup_bridges.push(clean);
            }
        }
        new_cfg.custom_bridge_lines = dedup_bridges;

        let serialized = serde_json::to_string(&new_cfg)?;
        self.db.set_setting(SHIELD_CONFIG_KEY, &serialized)?;

        let needs_restart_tor = {
            let mut g = self.inner.lock().map_err(|_| anyhow!("Lock poisoned"))?;
            let changed = g.config.tor_engine_source != new_cfg.tor_engine_source
                || g.config.external_tor_host != new_cfg.external_tor_host
                || g.config.external_tor_port != new_cfg.external_tor_port
                || g.config.tor_bridge_mode != new_cfg.tor_bridge_mode
                || g.config.custom_bridge_lines != new_cfg.custom_bridge_lines;
            g.config = new_cfg.clone();
            changed
        };

        let needs_tor = new_cfg.mode == "tor"
            || (new_cfg.mode == "smart" && self.healthy_or_enabled_proxy().is_none());

        if needs_tor {
            if needs_restart_tor {
                self.stop_tor();
            }
            let _ = self.start_tor().await;
        } else {
            self.stop_tor();
        }

        info!("Network Shield updated: mode={}, kill_switch={}", new_cfg.mode, new_cfg.kill_switch_enabled);
        crate::api::dev_logs::push_dev_log(
            "I",
            "NetworkShield",
            &format!(
                "Shield config saved: mode={}, source={}, bridge={}, kill_switch={}, auto_rotate={}, sticky={}, scopes(api={}, web={}, media={}, gw={})",
                new_cfg.mode,
                new_cfg.tor_engine_source,
                new_cfg.tor_bridge_mode,
                new_cfg.kill_switch_enabled,
                new_cfg.auto_rotate_on_rate_limit,
                new_cfg.sticky_session_protection,
                new_cfg.routing_scope.instagram_api,
                new_cfg.routing_scope.webview,
                new_cfg.routing_scope.media_downloads,
                new_cfg.routing_scope.gateway_and_updates
            ),
        );
        self.emit_ws_status();
        Ok(self.status())
    }

    pub async fn start_tor(self: &Arc<Self>) -> Result<TorStatusDto> {
        let cfg = {
            let g = self.inner.lock().map_err(|_| anyhow!("Lock poisoned"))?;
            if g.tor_status.state == "ready" || g.tor_status.state == "bootstrapping" {
                return Ok(g.tor_status.clone());
            }
            g.config.clone()
        };

        if cfg.tor_engine_source == "external" {
            self.stop_tor();
            let host = if cfg.external_tor_host.trim().is_empty() {
                "127.0.0.1".to_string()
            } else {
                cfg.external_tor_host.trim().to_string()
            };
            let port = if cfg.external_tor_port == 0 {
                9050
            } else {
                cfg.external_tor_port
            };
            let ok = probe_tcp(&host, port, Duration::from_millis(2000));
            let st = if ok {
                crate::api::dev_logs::push_dev_log(
                    "I",
                    "Tor",
                    &format!("External Tor SOCKS5 connected at {}:{}", host, port),
                );
                TorStatusDto {
                    state: "ready".into(),
                    bootstrap_percent: 100,
                    summary: format!("External Tor connected ({}:{})", host, port),
                    socks_host: host,
                    socks_port: port,
                    control_port: 0,
                    active_bridge_mode: "none".into(),
                    error_message: None,
                }
            } else {
                let err_msg = format!(
                    "External Tor/Orbot is not listening on {}:{}. Start Orbot or `tor` daemon and verify the port.",
                    host, port
                );
                crate::api::dev_logs::push_dev_log("E", "Tor", &err_msg);
                TorStatusDto {
                    state: "error".into(),
                    bootstrap_percent: 0,
                    summary: format!("External Tor unreachable ({}:{})", host, port),
                    socks_host: host,
                    socks_port: 0,
                    control_port: 0,
                    active_bridge_mode: "none".into(),
                    error_message: Some(err_msg),
                }
            };
            if let Ok(mut g) = self.inner.lock() {
                g.tor_status = st.clone();
            }
            self.emit_ws_status();
            return Ok(st);
        }

        let Some(tor_bin) = find_binary(&["tor"]) else {
            // If an external Tor/Orbot SOCKS5 proxy is already listening locally, connect seamlessly.
            for port in [9050u16, 9150u16] {
                if probe_tcp("127.0.0.1", port, Duration::from_millis(450)) {
                    let st = TorStatusDto {
                        state: "ready".into(),
                        bootstrap_percent: 100,
                        summary: format!("Local Tor SOCKS5 detected (127.0.0.1:{})", port),
                        socks_host: "127.0.0.1".into(),
                        socks_port: port,
                        control_port: 0,
                        active_bridge_mode: "none".into(),
                        error_message: None,
                    };
                    crate::api::dev_logs::push_dev_log(
                        "I",
                        "Tor",
                        &format!("Embedded tor binary not installed; connected to local Tor SOCKS5 on 127.0.0.1:{}", port),
                    );
                    if let Ok(mut g) = self.inner.lock() {
                        g.tor_status = st.clone();
                    }
                    self.emit_ws_status();
                    return Ok(st);
                }
            }
            let err_msg = "Tor binary not installed. Run `instalogger net tor setup` (or `pkg install tor` in Termux), or start Orbot/Tor and switch to External Tor.".to_string();
            crate::api::dev_logs::push_dev_log("E", "Tor", &err_msg);
            let st = TorStatusDto {
                state: "error".into(),
                bootstrap_percent: 0,
                summary: "Tor binary not installed (pkg install tor)".into(),
                error_message: Some(err_msg),
                ..Default::default()
            };
            if let Ok(mut g) = self.inner.lock() {
                g.tor_status = st.clone();
            }
            self.emit_ws_status();
            return Ok(st);
        };

        self.stop_tor();

        let socks_port = allocate_local_port(19050);
        let control_port = allocate_local_port(socks_port.saturating_add(1));
        let raw_tor_dir = crate::vault::archives_root()
            .parent()
            .map(|p| p.join("tor_state"))
            .unwrap_or_else(|| PathBuf::from("data/tor_state"));
        crate::vault::ensure_private_dir(&raw_tor_dir);
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = fs::set_permissions(&raw_tor_dir, fs::Permissions::from_mode(0o700));
        }
        let tor_dir = fs::canonicalize(&raw_tor_dir).unwrap_or(raw_tor_dir);
        let cookie_path = tor_dir.join("control_auth_cookie");
        let torrc_path = tor_dir.join("torrc");

        let mut active_bridge_mode = cfg.tor_bridge_mode.clone();
        let mut torrc = format!(
            "DataDirectory {}\nSocksPort 127.0.0.1:{} IsolateDestAddr IsolateDestPort\nControlPort 127.0.0.1:{}\nCookieAuthentication 1\nCookieAuthFile {}\nAvoidDiskWrites 1\nClientOnly 1\nLog notice stdout\n",
            tor_dir.display(),
            socks_port,
            control_port,
            cookie_path.display()
        );

        if cfg.tor_bridge_mode == "snowflake" {
            if let Some(sf_bin) = find_binary(&["snowflake-client"]) {
                torrc.push_str("UseBridges 1\n");
                torrc.push_str(&format!("ClientTransportPlugin snowflake exec {}\n", sf_bin.display()));
                torrc.push_str("Bridge snowflake 192.0.2.3:80 2B280B23E1107BB62ABFC40DDCC8824814F80A72 fingerprint=2B280B23E1107BB62ABFC40DDCC8824814F80A72 url=https://1098762253.rsc.cdn77.org/ fronts=www.cdn77.com,www.phpmyadmin.net ice=stun:stun.l.google.com:19302,stun:stun.antisip.com:3478 utls-imitate=hellorandomizedalpn\n");
                crate::api::dev_logs::push_dev_log("I", "Tor", &format!("Snowflake PT enabled: {}", sf_bin.display()));
            } else {
                active_bridge_mode = "none".into();
                crate::api::dev_logs::push_dev_log(
                    "W",
                    "Tor",
                    "snowflake-client binary not found — starting Tor without Snowflake bridge",
                );
            }
        } else if cfg.tor_bridge_mode == "obfs4" {
            if cfg.custom_bridge_lines.is_empty() {
                active_bridge_mode = "none".into();
                crate::api::dev_logs::push_dev_log(
                    "W",
                    "Tor",
                    "obfs4 bridge mode selected but no bridge lines configured — starting direct Tor",
                );
            } else if let Some(pt_bin) = find_binary(&["lyrebird", "obfs4proxy"]) {
                torrc.push_str("UseBridges 1\n");
                torrc.push_str(&format!("ClientTransportPlugin obfs4 exec {}\n", pt_bin.display()));
                for line in &cfg.custom_bridge_lines {
                    let clean = line
                        .trim()
                        .strip_prefix("Bridge ")
                        .or_else(|| line.trim().strip_prefix("bridge "))
                        .unwrap_or(line.trim());
                    torrc.push_str(&format!("Bridge {}\n", clean));
                }
                crate::api::dev_logs::push_dev_log(
                    "I",
                    "Tor",
                    &format!("obfs4 PT enabled ({} bridges via {})", cfg.custom_bridge_lines.len(), pt_bin.display()),
                );
            } else {
                active_bridge_mode = "none".into();
                crate::api::dev_logs::push_dev_log(
                    "W",
                    "Tor",
                    "lyrebird/obfs4proxy binary not found — starting Tor without obfs4 bridges",
                );
            }
        }

        if let Err(e) = fs::write(&torrc_path, torrc) {
            let err_msg = format!("Failed to write torrc ({}): {}", torrc_path.display(), e);
            crate::api::dev_logs::push_dev_log("E", "Tor", &err_msg);
            return Err(anyhow!(err_msg));
        }

        let spawn_res = Command::new(&tor_bin)
            .arg("-f")
            .arg(&torrc_path)
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .spawn();

        let mut child = match spawn_res {
            Ok(c) => c,
            Err(e) => {
                let err_msg = format!("Failed to spawn Tor ({}): {}", tor_bin.display(), e);
                crate::api::dev_logs::push_dev_log("E", "Tor", &err_msg);
                let st = TorStatusDto {
                    state: "error".into(),
                    bootstrap_percent: 0,
                    summary: "Failed to launch Tor binary".into(),
                    error_message: Some(err_msg),
                    ..Default::default()
                };
                if let Ok(mut g) = self.inner.lock() {
                    g.tor_status = st.clone();
                }
                self.emit_ws_status();
                return Ok(st);
            }
        };

        let stdout = child.stdout.take();
        let stderr = child.stderr.take();
        let last_err: Arc<Mutex<Option<String>>> = Arc::new(Mutex::new(None));

        let initial = TorStatusDto {
            state: "starting".into(),
            bootstrap_percent: 5,
            summary: format!("Starting Tor ({}:{})...", "127.0.0.1", socks_port),
            socks_host: "127.0.0.1".into(),
            socks_port,
            control_port,
            active_bridge_mode: active_bridge_mode.clone(),
            error_message: None,
        };
        if let Ok(mut g) = self.inner.lock() {
            g.tor_status = initial.clone();
            g.tor_handle = Some(TorProcessHandle {
                child: Some(child),
                control_port,
                cookie_path,
            });
        }
        crate::api::dev_logs::push_dev_log(
            "I",
            "Tor",
            &format!(
                "Launching Tor ({}) on socks=127.0.0.1:{}, control=127.0.0.1:{}, bridge={}",
                tor_bin.display(),
                socks_port,
                control_port,
                active_bridge_mode
            ),
        );
        self.emit_ws_status();

        if let Some(err_pipe) = stderr {
            let last_err_clone = last_err.clone();
            std::thread::spawn(move || {
                let reader = BufReader::new(err_pipe);
                for line in reader.lines().map_while(Result::ok) {
                    let trimmed = line.trim();
                    if trimmed.is_empty() {
                        continue;
                    }
                    let lvl = if trimmed.contains("[err]") || trimmed.to_lowercase().contains("error") || trimmed.to_lowercase().contains("failed") {
                        "E"
                    } else {
                        "W"
                    };
                    crate::api::dev_logs::push_dev_log(lvl, "Tor", trimmed);
                    if let Ok(mut slot) = last_err_clone.lock() {
                        *slot = Some(trimmed.to_string());
                    }
                }
            });
        }

        if let Some(out) = stdout {
            let svc = self.clone();
            let bridge_mode = active_bridge_mode;
            let last_err_out = last_err.clone();
            std::thread::spawn(move || {
                let reader = BufReader::new(out);
                for line in reader.lines().map_while(Result::ok) {
                    let trimmed = line.trim();
                    if trimmed.contains("[err]") {
                        crate::api::dev_logs::push_dev_log("E", "Tor", trimmed);
                        if let Ok(mut slot) = last_err_out.lock() {
                            *slot = Some(trimmed.to_string());
                        }
                    } else if trimmed.contains("[warn]") {
                        crate::api::dev_logs::push_dev_log("W", "Tor", trimmed);
                        if let Ok(mut slot) = last_err_out.lock() {
                            if slot.is_none() {
                                *slot = Some(trimmed.to_string());
                            }
                        }
                    } else if trimmed.contains("Bootstrapped") || trimmed.contains("Opened Socks listener") {
                        crate::api::dev_logs::push_dev_log("I", "Tor", trimmed);
                    }

                    if let Some((pct, summary)) = parse_bootstrap_line(&line) {
                        let ready = pct >= 100;
                        if let Ok(mut g) = svc.inner.lock() {
                            g.tor_status = TorStatusDto {
                                state: if ready { "ready" } else { "bootstrapping" }.into(),
                                bootstrap_percent: pct,
                                summary: if summary.is_empty() {
                                    format!("Bootstrapped {}%", pct)
                                } else {
                                    summary
                                },
                                socks_host: "127.0.0.1".into(),
                                socks_port,
                                control_port,
                                active_bridge_mode: bridge_mode.clone(),
                                error_message: None,
                            };
                        }
                        if ready {
                            crate::api::dev_logs::push_dev_log(
                                "I",
                                "Tor",
                                &format!("Tor circuit ready (100%) on socks5h://127.0.0.1:{}", socks_port),
                            );
                        }
                        svc.emit_ws_status();
                    }
                }
                // Detect unexpected Tor termination (ignore deliberate stop_tor())
                let captured_err = last_err_out.lock().ok().and_then(|s| s.clone());
                let transitioned_to_error = {
                    let mut g = svc.lock_inner();
                    let still_same_instance = g.tor_status.socks_port == socks_port
                        && g.tor_status.control_port == control_port
                        && g.tor_status.state != "stopped";
                    if still_same_instance {
                        g.tor_handle = None;
                        let detail = captured_err
                            .clone()
                            .unwrap_or_else(|| "Isolated Tor daemon terminated unexpectedly (check Tor logs)".into());
                        g.tor_status = TorStatusDto {
                            state: "error".into(),
                            bootstrap_percent: 0,
                            summary: "Tor exited unexpectedly".into(),
                            socks_host: "127.0.0.1".into(),
                            socks_port: 0,
                            control_port: 0,
                            active_bridge_mode: bridge_mode,
                            error_message: Some(detail),
                        };
                        true
                    } else {
                        false
                    }
                };
                if transitioned_to_error {
                    let err_summary = captured_err.unwrap_or_else(|| "unknown reason".into());
                    warn!("Isolated Tor process on port {} exited unexpectedly: {}", socks_port, err_summary);
                    crate::api::dev_logs::push_dev_log(
                        "E",
                        "Tor",
                        &format!("Tor exited unexpectedly (port {}): {}", socks_port, err_summary),
                    );
                    svc.emit_ws_status();
                }
            });
        }

        info!("Isolated Tor launched on 127.0.0.1:{} (control={})", socks_port, control_port);
        Ok(initial)
    }

    pub fn stop_tor(&self) {
        let was_running = if let Ok(mut g) = self.inner.lock() {
            let active = g.tor_handle.is_some() || g.tor_status.state != "stopped";
            g.tor_handle = None; // Drop cleanly sends SIGNAL SHUTDOWN + kills child
            g.tor_status = TorStatusDto::default();
            active
        } else {
            false
        };
        if was_running {
            crate::api::dev_logs::push_dev_log("I", "Tor", "Tor engine stopped");
        }
        self.emit_ws_status();
    }

    pub fn add_proxies_bulk(&self, raw_text: &str) -> Result<(Vec<ProxyNodePublic>, Vec<String>)> {
        let mut added = Vec::new();
        let mut errors = Vec::new();
        let now = Utc::now().to_rfc3339();

        for (idx, line) in raw_text.lines().enumerate() {
            let trimmed = line.trim();
            if trimmed.is_empty() || trimmed.starts_with('#') {
                continue;
            }
            match parse_proxy_line(trimmed) {
                Some((protocol, host, port, user, pass)) => {
                    let id = format!("px_{}_{}", Utc::now().timestamp_millis(), rand::random::<u32>());
                    let user_enc = user.as_deref().and_then(|u| self.crypto.encrypt(u));
                    let pass_enc = pass.as_deref().and_then(|p| self.crypto.encrypt(p));
                    let has_auth = user.as_deref().map(|u| !u.is_empty()).unwrap_or(false);
                    let safe_uri = format!("{}://{}{}:{}", protocol, if has_auth { "***@" } else { "" }, host, port);

                    let conn = self.db.conn.lock().map_err(|_| anyhow!("DB lock poisoned"))?;
                    conn.execute(
                        "INSERT INTO network_proxies (id, label, protocol, host, port, username_enc, password_enc, enabled, status, created_at)
                         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, 1, 'untested', ?8)",
                        rusqlite::params![id, "", protocol, host, port as i64, user_enc, pass_enc, now],
                    )?;

                    added.push(ProxyNodePublic {
                        id: id.clone(),
                        label: String::new(),
                        protocol,
                        host,
                        port,
                        has_auth,
                        safe_uri,
                        enabled: true,
                        status: "untested".into(),
                        latency_ms: 0,
                        exit_ip: None,
                        exit_country: None,
                        consecutive_failures: 0,
                        cooldown_until: 0,
                        last_tested_at: 0,
                    });
                }
                None => {
                    errors.push(format!("Line {}: invalid proxy format", idx + 1));
                }
            }
        }

        if !added.is_empty() || !errors.is_empty() {
            crate::api::dev_logs::push_dev_log(
                if errors.is_empty() { "I" } else { "W" },
                "Proxy",
                &format!("Proxy bulk import: added={}, invalid_lines={}", added.len(), errors.len()),
            );
        }

        if let Some(first) = added.first() {
            if let Ok(mut g) = self.inner.lock() {
                if g.active_proxy_id.is_none() {
                    g.active_proxy_id = Some(first.id.clone());
                }
            }
            self.emit_ws_status();
        }
        Ok((added, errors))
    }

    pub fn toggle_proxy(&self, id: &str) -> Result<bool> {
        let conn = self.db.conn.lock().map_err(|_| anyhow!("DB lock poisoned"))?;
        let current: bool = conn.query_row(
            "SELECT enabled FROM network_proxies WHERE id = ?1",
            rusqlite::params![id],
            |r| r.get(0),
        )?;
        let next = !current;
        conn.execute(
            "UPDATE network_proxies SET enabled = ?1, cooldown_until = 0, consecutive_failures = 0 WHERE id = ?2",
            rusqlite::params![next, id],
        )?;
        drop(conn);
        crate::api::dev_logs::push_dev_log(
            "I",
            "Proxy",
            &format!("Proxy {} {}", id, if next { "enabled" } else { "disabled" }),
        );
        self.emit_ws_status();
        Ok(next)
    }

    pub fn remove_proxy(&self, id: &str) -> Result<()> {
        let conn = self.db.conn.lock().map_err(|_| anyhow!("DB lock poisoned"))?;
        conn.execute("DELETE FROM network_proxies WHERE id = ?1", rusqlite::params![id])?;
        drop(conn);
        if let Ok(mut g) = self.inner.lock() {
            if g.active_proxy_id.as_deref() == Some(id) {
                g.active_proxy_id = None;
            }
        }
        crate::api::dev_logs::push_dev_log("I", "Proxy", &format!("Proxy {} removed from pool", id));
        self.emit_ws_status();
        Ok(())
    }

    pub fn select_proxy(&self, id: &str) -> Result<()> {
        if let Ok(mut g) = self.inner.lock() {
            g.active_proxy_id = Some(id.to_string());
        }
        crate::api::dev_logs::push_dev_log("I", "Proxy", &format!("Active proxy selected: {}", id));
        self.emit_ws_status();
        Ok(())
    }

    pub async fn test_proxy(&self, id: &str) -> Result<RouteProbeResult> {
        let proxies = self.load_proxies_internal()?;
        let node = proxies
            .into_iter()
            .find(|p| p.public.id == id)
            .ok_or_else(|| anyhow!("Proxy not found"))?;
        let res = probe_proxy_url(Some(&node.runtime_uri()), &node.public.safe_uri).await;
        let now = Utc::now().timestamp_millis();
        let conn = self.db.conn.lock().map_err(|_| anyhow!("DB lock poisoned"))?;
        if res.ok {
            conn.execute(
                "UPDATE network_proxies SET status = 'healthy', latency_ms = ?1, exit_ip = ?2, exit_country = ?3,
                 consecutive_failures = 0, cooldown_until = 0, last_tested_at = ?4 WHERE id = ?5",
                rusqlite::params![res.latency_ms, res.exit_ip, res.exit_country, now, id],
            )?;
            crate::api::dev_logs::push_dev_log(
                "I",
                "Proxy",
                &format!(
                    "Proxy OK {} -> exit={} {} ({} ms)",
                    node.public.safe_uri,
                    res.exit_ip.as_deref().unwrap_or("?"),
                    res.exit_country.as_deref().unwrap_or(""),
                    res.latency_ms
                ),
            );
        } else {
            conn.execute(
                "UPDATE network_proxies SET status = 'offline', latency_ms = ?1,
                 consecutive_failures = consecutive_failures + 1, last_tested_at = ?2 WHERE id = ?3",
                rusqlite::params![res.latency_ms, now, id],
            )?;
            crate::api::dev_logs::push_dev_log(
                "W",
                "Proxy",
                &format!(
                    "Proxy FAIL {} ({} ms): {}",
                    node.public.safe_uri,
                    res.latency_ms,
                    res.error_message.as_deref().unwrap_or("unknown error")
                ),
            );
        }
        drop(conn);
        self.emit_ws_status();
        Ok(res)
    }

    pub async fn test_current_route(&self) -> RouteProbeResult {
        let route_uri = match self.effective_route_uri("instagram_api") {
            Ok(opt) => opt,
            Err(e) => {
                crate::api::dev_logs::push_dev_log(
                    "W",
                    "NetworkShield",
                    &format!("Route probe blocked by Kill-Switch: {}", e),
                );
                return RouteProbeResult {
                    ok: false,
                    exit_ip: None,
                    exit_country: None,
                    latency_ms: 0,
                    route_label: "Kill-Switch Blocked".into(),
                    error_message: Some(e.to_string()),
                };
            }
        };
        let label = self.status().active_route_label;
        let res = probe_proxy_url(route_uri.as_deref(), &label).await;
        if res.ok {
            if let Ok(mut g) = self.inner.lock() {
                g.exit_ip = res.exit_ip.clone();
                g.exit_country = res.exit_country.clone();
                g.latency_ms = res.latency_ms;
            }
            crate::api::dev_logs::push_dev_log(
                "I",
                "NetworkShield",
                &format!(
                    "Route check OK [{}]: exit={} {} ({} ms)",
                    label,
                    res.exit_ip.as_deref().unwrap_or("?"),
                    res.exit_country.as_deref().unwrap_or(""),
                    res.latency_ms
                ),
            );
            self.emit_ws_status();
        } else {
            crate::api::dev_logs::push_dev_log(
                "W",
                "NetworkShield",
                &format!(
                    "Route check FAIL [{}] ({} ms): {}",
                    label,
                    res.latency_ms,
                    res.error_message.as_deref().unwrap_or("probe failed")
                ),
            );
        }
        res
    }

    pub async fn rotate_ip(self: &Arc<Self>) -> RouteProbeResult {
        let mode = self.lock_inner().config.mode.clone();

        if mode == "proxy" || mode == "smart" {
            let rotated = self.advance_next_proxy();
            if !rotated && mode == "smart" {
                self.signal_tor_newnym();
            }
        } else if mode == "tor" {
            self.signal_tor_newnym();
        }

        if let Ok(mut g) = self.inner.lock() {
            g.total_rotations = g.total_rotations.saturating_add(1);
        }
        crate::api::dev_logs::push_dev_log(
            "I",
            "NetworkShield",
            &format!("Exit IP rotation triggered (mode={})", mode),
        );
        let probe = self.test_current_route().await;
        self.emit_ws_status();
        probe
    }

    pub fn report_rate_limit(self: &Arc<Self>, source: &str) {
        let now = Utc::now().timestamp_millis();
        let should_rotate = {
            let mut g = match self.inner.lock() {
                Ok(g) => g,
                Err(_) => return,
            };
            if !g.config.auto_rotate_on_rate_limit || g.config.mode == "direct" {
                return;
            }
            if now - g.last_auto_rotate_ms < 18_000 {
                return;
            }
            g.last_auto_rotate_ms = now;
            if let Some(ref pid) = g.active_proxy_id {
                if let Ok(conn) = self.db.conn.lock() {
                    let _ = conn.execute(
                        "UPDATE network_proxies SET status = 'cooldown', cooldown_until = ?1 WHERE id = ?2",
                        rusqlite::params![now + COOLDOWN_RATE_LIMIT_MS, pid],
                    );
                }
            }
            true
        };
        if should_rotate {
            warn!("Rate limit ({}) detected — auto-rotating Network Shield exit", source);
            crate::api::dev_logs::push_dev_log(
                "W",
                "NetworkShield",
                &format!("Rate limit ({}) detected — auto-rotating exit route", source),
            );
            let svc = self.clone();
            tokio::spawn(async move {
                let _ = svc.rotate_ip().await;
            });
        }
    }

    pub fn report_proxy_failure(&self, proxy_id: &str) {
        let now = Utc::now().timestamp_millis();
        if let Ok(conn) = self.db.conn.lock() {
            let _ = conn.execute(
                "UPDATE network_proxies SET consecutive_failures = consecutive_failures + 1,
                 status = CASE WHEN consecutive_failures + 1 >= 3 THEN 'cooldown' ELSE 'degraded' END,
                 cooldown_until = CASE WHEN consecutive_failures + 1 >= 3 THEN ?1 ELSE cooldown_until END
                 WHERE id = ?2",
                rusqlite::params![now + COOLDOWN_FAILURE_MS, proxy_id],
            );
        }
    }

    fn advance_next_proxy(&self) -> bool {
        let now = Utc::now().timestamp_millis();
        let Ok(proxies) = self.load_proxies_internal() else {
            return false;
        };
        let available: Vec<ProxyNodeInternal> =
            proxies.into_iter().filter(|p| p.is_available(now)).collect();
        if available.is_empty() {
            return false;
        }
        if let Ok(mut g) = self.inner.lock() {
            let cur_idx = g
                .active_proxy_id
                .as_deref()
                .and_then(|id| available.iter().position(|p| p.public.id == id));
            let next_idx = match cur_idx {
                Some(i) => (i + 1) % available.len(),
                None => 0,
            };
            g.active_proxy_id = Some(available[next_idx].public.id.clone());
            return true;
        }
        false
    }

    fn signal_tor_newnym(&self) {
        let control_info = self.inner.lock().ok().and_then(|g| {
            g.tor_handle
                .as_ref()
                .map(|h| (h.control_port, h.cookie_path.clone()))
        });
        if let Some((port, cookie)) = control_info {
            match send_tor_control_cmd(port, &cookie, "SIGNAL NEWNYM") {
                Ok(_) => {
                    info!("Tor SIGNAL NEWNYM sent — fresh exit circuit active");
                    crate::api::dev_logs::push_dev_log("I", "Tor", "SIGNAL NEWNYM sent — fresh exit circuit requested");
                }
                Err(e) => {
                    warn!("Tor SIGNAL NEWNYM failed: {}", e);
                    crate::api::dev_logs::push_dev_log("W", "Tor", &format!("SIGNAL NEWNYM failed: {}", e));
                }
            }
        }
    }
}

async fn probe_proxy_url(proxy_uri: Option<&str>, route_label: &str) -> RouteProbeResult {
    let mut builder = reqwest::Client::builder()
        .timeout(Duration::from_secs(14))
        .connect_timeout(Duration::from_secs(9))
        .user_agent("InstaLogger-NetworkShield/1.0");

    if let Some(uri) = proxy_uri {
        match reqwest::Proxy::all(uri) {
            Ok(px) => {
                builder = builder.proxy(px);
            }
            Err(e) => {
                return RouteProbeResult {
                    ok: false,
                    exit_ip: None,
                    exit_country: None,
                    latency_ms: 0,
                    route_label: route_label.to_string(),
                    error_message: Some(redact_proxy_secrets(&format!("Invalid proxy URI: {}", e))),
                };
            }
        }
    }

    let client = match builder.build() {
        Ok(c) => c,
        Err(e) => {
            return RouteProbeResult {
                ok: false,
                exit_ip: None,
                exit_country: None,
                latency_ms: 0,
                route_label: route_label.to_string(),
                error_message: Some(redact_proxy_secrets(&format!("Failed to build probe client: {}", e))),
            };
        }
    };

    let started = Instant::now();
    let endpoints = [
        "https://www.cloudflare.com/cdn-cgi/trace",
        "https://api.myip.com",
        "https://check.torproject.org/api/ip",
        "https://api.ipify.org?format=json",
    ];
    let mut last_error: Option<String> = None;

    for ep in endpoints {
        match client.get(ep).send().await {
            Ok(resp) => {
                let code = resp.status();
                if code.is_success() {
                    match resp.text().await {
                        Ok(body) => {
                            let ms = started.elapsed().as_millis().max(1) as i64;
                            let (ip, cc) = parse_ip_probe(&body);
                            if ip.is_some() {
                                return RouteProbeResult {
                                    ok: true,
                                    exit_ip: ip,
                                    exit_country: cc,
                                    latency_ms: ms,
                                    route_label: route_label.to_string(),
                                    error_message: None,
                                };
                            }
                            last_error = Some(format!("{} returned 200 without IP payload", ep));
                        }
                        Err(e) => {
                            last_error = Some(redact_proxy_secrets(&format!("Body read failed ({}): {}", ep, e)));
                        }
                    }
                } else {
                    last_error = Some(format!("{} returned HTTP {}", ep, code.as_u16()));
                }
            }
            Err(e) => {
                let cause = if e.is_timeout() {
                    format!("Connection timed out ({})", ep)
                } else if e.is_connect() {
                    format!("Proxy/endpoint connection refused or unreachable ({})", e)
                } else {
                    format!("{}", e)
                };
                last_error = Some(redact_proxy_secrets(&cause));
            }
        }
    }

    RouteProbeResult {
        ok: false,
        exit_ip: None,
        exit_country: None,
        latency_ms: started.elapsed().as_millis() as i64,
        route_label: route_label.to_string(),
        error_message: Some(
            last_error.unwrap_or_else(|| format!("Route probe failed ({})", route_label)),
        ),
    }
}

fn parse_ip_probe(body: &str) -> (Option<String>, Option<String>) {
    let trimmed = body.trim();
    if trimmed.starts_with('{') {
        if let Ok(v) = serde_json::from_str::<serde_json::Value>(trimmed) {
            let ip = v
                .get("ip")
                .or_else(|| v.get("IP"))
                .or_else(|| v.get("query"))
                .and_then(|x| x.as_str())
                .map(|s| s.trim().to_string());
            let cc = v
                .get("cc")
                .or_else(|| v.get("country_code"))
                .or_else(|| v.get("country"))
                .and_then(|x| x.as_str())
                .map(|s| s.trim().to_uppercase().chars().take(4).collect());
            return (ip, cc);
        }
    }
    if trimmed.contains("ip=") {
        let mut ip = None;
        let mut cc = None;
        for line in trimmed.lines() {
            if let Some(v) = line.strip_prefix("ip=") {
                ip = Some(v.trim().to_string());
            } else if let Some(v) = line.strip_prefix("loc=") {
                cc = Some(v.trim().to_uppercase());
            }
        }
        return (ip, cc);
    }
    (None, None)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn redacts_proxy_credentials_without_leaking_password() {
        let raw = "Connecting via socks5h://alice:SuperSecret99@198.51.100.5:1080 failed";
        let safe = redact_proxy_secrets(raw);
        assert!(!safe.contains("SuperSecret99"));
        assert!(!safe.contains("alice"));
        assert!(safe.contains("socks5h://[REDACTED]@198.51.100.5:1080"));
    }

    #[test]
    fn parses_multiple_proxy_formats() {
        let p1 = parse_proxy_line("198.51.100.10:1080").unwrap();
        assert_eq!(p1.0, "socks5h");
        assert_eq!(p1.1, "198.51.100.10");
        assert_eq!(p1.2, 1080);

        let p2 = parse_proxy_line("http://u1:p1@proxy.example.com:8080").unwrap();
        assert_eq!(p2.0, "http");
        assert_eq!(p2.3.as_deref(), Some("u1"));
        assert_eq!(p2.4.as_deref(), Some("p1"));

        let p3 = parse_proxy_line("203.0.113.5:3128:user:pass").unwrap();
        assert_eq!(p3.0, "http");
        assert_eq!(p3.3.as_deref(), Some("user"));
        assert_eq!(p3.4.as_deref(), Some("pass"));

        assert!(parse_proxy_line("not a valid proxy").is_none());
        assert!(parse_proxy_line("http://bad:0").is_none());
    }

    #[test]
    fn parses_tor_bootstrap_and_validates_bridges() {
        let (pct, summary) = parse_bootstrap_line("Dec 07 15:00:00.000 [notice] Bootstrapped 75% (enough_dirinfo): Loaded enough directory info").unwrap();
        assert_eq!(pct, 75);
        assert!(summary.contains("Loaded enough directory info"));

        assert!(is_valid_bridge_line("obfs4 192.0.2.1:443 ABCDEF cert=xyz iat-mode=0"));
        assert!(is_valid_bridge_line("Bridge snowflake 192.0.2.3:80 ABCDEF"));
        assert!(!is_valid_bridge_line("random malicious config\nControlPort 0"));
    }

    #[test]
    fn local_hosts_always_bypassed() {
        assert!(is_local_host("127.0.0.1"));
        assert!(is_local_host("localhost"));
        assert!(is_local_host("192.168.1.50"));
        assert!(is_local_host("10.0.0.8"));
        assert!(!is_local_host("www.instagram.com"));
    }
}
