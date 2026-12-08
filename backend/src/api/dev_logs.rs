use axum::{
    extract::Query,
    http::{header, StatusCode},
    response::IntoResponse,
    Json,
};
use chrono::Utc;
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::collections::VecDeque;
use std::fs::OpenOptions;
use std::io::Write;
use std::sync::atomic::{AtomicU8, AtomicUsize, Ordering};
use std::sync::{Mutex, OnceLock};
use tracing::field::{Field, Visit};
use tracing::{Event, Level, Subscriber};
use tracing_subscriber::layer::Context;
use tracing_subscriber::Layer;

const DEFAULT_MAX_DEV_LOGS: usize = 5_000;
const HARD_CAP_UNLIMITED: usize = 200_000;
const JSONL_LOG_PATH: &str = "logs/dev_logs.jsonl";
const JSONL_LOG_ROTATED_PATH: &str = "logs/dev_logs.jsonl.1";
const JSONL_MAX_BYTES: u64 = 10 * 1024 * 1024; // 10 MB rotating sink

static MAX_ENTRIES: AtomicUsize = AtomicUsize::new(DEFAULT_MAX_DEV_LOGS);
// 0 = D (DEBUG), 1 = I (INFO), 2 = W (WARN), 3 = E (ERROR)
static MIN_LEVEL: AtomicU8 = AtomicU8::new(0);
static FILE_WRITE_LOCK: OnceLock<Mutex<()>> = OnceLock::new();
static WS_EVENT_BUS: OnceLock<Mutex<Option<tokio::sync::broadcast::Sender<String>>>> = OnceLock::new();

pub fn register_event_bus(tx: tokio::sync::broadcast::Sender<String>) {
    let slot = WS_EVENT_BUS.get_or_init(|| Mutex::new(None));
    if let Ok(mut guard) = slot.lock() {
        *guard = Some(tx);
    }
}

pub fn broadcast_event(payload: serde_json::Value) {
    if let Some(slot) = WS_EVENT_BUS.get() {
        if let Ok(guard) = slot.lock() {
            if let Some(ref tx) = *guard {
                if tx.receiver_count() > 0 {
                    let _ = tx.send(payload.to_string());
                }
            }
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DevLogEntry {
    pub id: u64,
    pub timestamp: String,
    pub level: String, // "D" | "I" | "W" | "E"
    pub tag: String,
    pub message: String,
}

#[derive(Debug, Deserialize)]
pub struct DevLogsQuery {
    pub level: Option<String>,
    pub tag: Option<String>,
    pub category: Option<String>,
    pub problems: Option<bool>,
    pub q: Option<String>,
    pub limit: Option<usize>,
}

#[derive(Debug, Deserialize)]
pub struct DevLogsConfigPayload {
    pub max_entries: Option<usize>,
    pub min_level: Option<String>,
}

#[derive(Debug, Deserialize)]
pub struct DevLogsExportQuery {
    pub format: Option<String>,
    pub level: Option<String>,
    pub tag: Option<String>,
    pub category: Option<String>,
    pub problems: Option<bool>,
    pub q: Option<String>,
}

struct DevLogBuffer {
    next_id: u64,
    entries: VecDeque<DevLogEntry>,
}

fn level_to_rank(level: &str) -> u8 {
    match level.trim().to_uppercase().as_str() {
        "D" | "DEBUG" | "TRACE" => 0,
        "I" | "INFO" => 1,
        "W" | "WARN" | "WARNING" => 2,
        "E" | "ERROR" | "ERR" => 3,
        _ => 1,
    }
}

fn rank_to_level_str(rank: u8) -> &'static str {
    match rank {
        0 => "D",
        1 => "I",
        2 => "W",
        _ => "E",
    }
}

fn normalize_level_code(level: &str) -> &'static str {
    rank_to_level_str(level_to_rank(level))
}

pub fn current_max_entries() -> usize {
    MAX_ENTRIES.load(Ordering::Relaxed)
}

pub fn current_min_level() -> &'static str {
    rank_to_level_str(MIN_LEVEL.load(Ordering::Relaxed))
}

/// Configures the ring buffer capacity (`0` = unlimited up to 200k) and minimum capture level.
pub fn configure(max_entries: Option<usize>, min_level: Option<&str>) {
    if let Some(m) = max_entries {
        let clamped = if m == 0 {
            0
        } else {
            m.clamp(500, HARD_CAP_UNLIMITED)
        };
        MAX_ENTRIES.store(clamped, Ordering::Relaxed);
        let cap = if clamped == 0 { HARD_CAP_UNLIMITED } else { clamped };
        if let Ok(mut guard) = buffer().lock() {
            while guard.entries.len() > cap {
                guard.entries.pop_front();
            }
        }
    }
    if let Some(lvl) = min_level {
        MIN_LEVEL.store(level_to_rank(lvl), Ordering::Relaxed);
    }
}

fn buffer() -> &'static Mutex<DevLogBuffer> {
    static STORE: OnceLock<Mutex<DevLogBuffer>> = OnceLock::new();
    STORE.get_or_init(|| {
        let mut init_entries = VecDeque::with_capacity(DEFAULT_MAX_DEV_LOGS);
        let mut next_id = 1u64;

        // Hydrate recent persisted JSONL logs if available so restarts preserve diagnostics
        if let Ok(content) = std::fs::read_to_string(JSONL_LOG_PATH) {
            for line in content.lines().rev().take(2000).collect::<Vec<_>>().into_iter().rev() {
                if let Ok(mut entry) = serde_json::from_str::<DevLogEntry>(line) {
                    entry.id = next_id;
                    next_id += 1;
                    init_entries.push_back(entry);
                }
            }
        }

        init_entries.push_back(DevLogEntry {
            id: next_id,
            timestamp: Utc::now().to_rfc3339(),
            level: "I".to_string(),
            tag: "Daemon".to_string(),
            message: format!(
                "Developer log ring buffer initialized (limit={}, min_level={}, redacted mode)",
                current_max_entries(),
                current_min_level()
            ),
        });
        next_id += 1;

        Mutex::new(DevLogBuffer {
            next_id,
            entries: init_entries,
        })
    })
}

fn append_to_jsonl_sink(entry: &DevLogEntry) {
    let lock = FILE_WRITE_LOCK.get_or_init(|| Mutex::new(()));
    let Ok(_guard) = lock.lock() else {
        return;
    };
    let _ = std::fs::create_dir_all("logs");
    if let Ok(meta) = std::fs::metadata(JSONL_LOG_PATH) {
        if meta.len() >= JSONL_MAX_BYTES {
            let _ = std::fs::rename(JSONL_LOG_PATH, JSONL_LOG_ROTATED_PATH);
        }
    }
    if let Ok(mut file) = OpenOptions::new().create(true).append(true).open(JSONL_LOG_PATH) {
        if let Ok(line) = serde_json::to_string(entry) {
            let _ = writeln!(file, "{}", line);
        }
    }
}

/// Redacts session cookies, Bearer tokens, API keys, and signed CDN query parameters so secrets never leak to UI logs.
pub fn redact_secrets(raw: &str) -> String {
    let mut out = raw.to_string();
    let mut lower = out.to_ascii_lowercase();
    for key in [
        "sessionid=",
        "csrftoken=",
        "ds_user_id=",
        "rur=",
        "oh=",
        "oe=",
        "token=",
        "authorization=",
        "authorization:",
        "x-csrftoken:",
        "cookie:",
        "password=",
        "relay_api_key=",
        "api_key=",
        "bearer ",
    ] {
        let mut search_from = 0usize;
        while search_from < lower.len() {
            let Some(pos) = lower[search_from..].find(key) else {
                break;
            };
            let mut start = search_from + pos + key.len();
            while start < out.len() && out.as_bytes()[start] == b' ' {
                start += 1;
            }
            let end = out[start..]
                .find(|c: char| {
                    c == ';' || c == '&' || c == ' ' || c == '"' || c == '\'' || c == '\n' || c == '\r'
                })
                .map(|rel| start + rel)
                .unwrap_or(out.len());
            if end > start {
                out.replace_range(start..end, "[REDACTED]");
                lower.replace_range(start..end, "[redacted]");
                search_from = start + "[REDACTED]".len();
            } else {
                search_from = start.max(search_from + pos + key.len());
            }
        }
    }
    crate::network::redact_proxy_secrets(&out)
}

pub fn push_dev_log(level: &str, tag: &str, message: &str) {
    let rank = level_to_rank(level);
    if rank < MIN_LEVEL.load(Ordering::Relaxed) {
        return;
    }
    let clean_msg = redact_secrets(message);
    let clean_tag = if tag.trim().is_empty() {
        "System".to_string()
    } else {
        tag.trim().to_string()
    };
    let effective_limit = {
        let configured = MAX_ENTRIES.load(Ordering::Relaxed);
        if configured == 0 {
            HARD_CAP_UNLIMITED
        } else {
            configured
        }
    };

    let entry_opt = if let Ok(mut guard) = buffer().lock() {
        let norm_lvl = normalize_level_code(level).to_string();
        let now_dt = Utc::now();
        let now_iso = now_dt.to_rfc3339();
        let window_start = guard.entries.len().saturating_sub(24);
        let mut collapsed = false;
        for idx in (window_start..guard.entries.len()).rev() {
            let existing = &guard.entries[idx];
            let base_msg = existing
                .message
                .rsplit_once(" (×")
                .map(|(head, _)| head)
                .unwrap_or(existing.message.as_str());
            if existing.level == norm_lvl && existing.tag == clean_tag && base_msg == clean_msg {
                let within_window = chrono::DateTime::parse_from_rfc3339(&existing.timestamp)
                    .map(|dt| (now_dt - dt.with_timezone(&Utc)).num_seconds().abs() <= 90)
                    .unwrap_or(false);
                if within_window {
                    let prev_count = existing
                        .message
                        .rsplit_once(" (×")
                        .and_then(|(_, tail)| tail.strip_suffix(')'))
                        .and_then(|n| n.parse::<u64>().ok())
                        .unwrap_or(1);
                    if let Some(slot) = guard.entries.get_mut(idx) {
                        slot.timestamp = now_iso.clone();
                        slot.message = format!("{} (×{})", clean_msg, prev_count + 1);
                    }
                    collapsed = true;
                    break;
                }
            }
        }
        if collapsed {
            None
        } else {
            let id = guard.next_id;
            guard.next_id += 1;
            while guard.entries.len() >= effective_limit {
                guard.entries.pop_front();
            }
            let entry = DevLogEntry {
                id,
                timestamp: now_iso,
                level: norm_lvl,
                tag: clean_tag,
                message: clean_msg,
            };
            guard.entries.push_back(entry.clone());
            Some(entry)
        }
    } else {
        None
    };

    if let Some(entry) = entry_opt {
        append_to_jsonl_sink(&entry);
        broadcast_event(json!({
            "type": "dev_log",
            "entry": entry
        }));
    }
}

/// Custom tracing Layer so all `tracing::info!/warn!/error!/debug!` events feed directly into dev_logs.
pub struct DevLogTracingLayer;

#[derive(Default)]
struct MessageVisitor {
    message: String,
    fields: Vec<String>,
}

impl Visit for MessageVisitor {
    fn record_debug(&mut self, field: &Field, value: &dyn std::fmt::Debug) {
        if field.name() == "message" {
            self.message = format!("{:?}", value);
        } else {
            self.fields.push(format!("{}={:?}", field.name(), value));
        }
    }

    fn record_str(&mut self, field: &Field, value: &str) {
        if field.name() == "message" {
            self.message = value.to_string();
        } else {
            self.fields.push(format!("{}={}", field.name(), value));
        }
    }
}

impl<S: Subscriber> Layer<S> for DevLogTracingLayer {
    fn on_event(&self, event: &Event<'_>, _ctx: Context<'_, S>) {
        let meta = event.metadata();
        let target = meta.target();
        // Skip noisy low-level hyper/h2/mio internals at debug level
        if (target.starts_with("hyper") || target.starts_with("h2") || target.starts_with("mio"))
            && *meta.level() >= Level::DEBUG
        {
            return;
        }
        let level_code = match *meta.level() {
            Level::ERROR => "E",
            Level::WARN => "W",
            Level::INFO => "I",
            Level::DEBUG | Level::TRACE => "D",
        };
        let mut visitor = MessageVisitor::default();
        event.record(&mut visitor);
        let combined = if visitor.fields.is_empty() {
            visitor.message
        } else if visitor.message.is_empty() {
            visitor.fields.join(" ")
        } else {
            format!("{} ({})", visitor.message, visitor.fields.join(", "))
        };
        if combined.trim().is_empty() {
            return;
        }
        let short_tag = target
            .rsplit("::")
            .next()
            .unwrap_or(target);
        push_dev_log(level_code, short_tag, &combined);
    }
}

fn strip_ansi(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut chars = input.chars().peekable();
    while let Some(c) = chars.next() {
        if c == '\x1b' {
            if matches!(chars.peek(), Some('[')) {
                chars.next();
                while let Some(nc) = chars.next() {
                    if nc.is_ascii_alphabetic() {
                        break;
                    }
                }
                continue;
            }
        }
        out.push(c);
    }
    out
}

fn parse_line_timestamp(line: &str) -> Option<String> {
    let first = line.split_whitespace().next()?;
    if first.len() >= 19 && first.contains('T') && first.as_bytes().get(4) == Some(&b'-') {
        return Some(first.trim_matches(|c| c == '[' || c == ']').to_string());
    }
    None
}

fn is_network_log_entry(e: &DevLogEntry) -> bool {
    let tag_l = e.tag.to_lowercase();
    if matches!(
        tag_l.as_str(),
        "networkshield" | "network" | "tor" | "proxy" | "nettransport" | "relaygateway" | "relaygatewaypy" | "socks"
    ) || tag_l.contains("proxy")
        || tag_l.contains("tor")
        || tag_l.contains("shield")
        || tag_l.contains("network")
    {
        return true;
    }
    let msg_l = e.message.to_lowercase();
    msg_l.contains("socks5")
        || msg_l.contains("tor ")
        || msg_l.contains("proxy")
        || msg_l.contains("kill-switch")
        || msg_l.contains("newnym")
        || msg_l.contains("snowflake")
        || msg_l.contains("obfs4")
}

fn collect_filtered_entries(
    level_filter: Option<&str>,
    tag_filter: Option<&str>,
    category_filter: Option<&str>,
    problems_only: bool,
    q_filter: Option<&str>,
    limit: Option<usize>,
) -> Vec<DevLogEntry> {
    let mut entries: Vec<DevLogEntry> = buffer()
        .lock()
        .map(|g| g.entries.iter().cloned().collect())
        .unwrap_or_default();

    // Include tail of legacy logs/instalogger.log only when the structured ring buffer is empty
    // so structured runtime tags (Tor, Proxy, NetworkShield, CommentsAPI, etc.) are never drowned out.
    if entries.is_empty() {
        if let Ok(content) = std::fs::read_to_string("logs/instalogger.log") {
            let file_mtime = std::fs::metadata("logs/instalogger.log")
                .and_then(|m| m.modified())
                .ok()
                .map(|st| chrono::DateTime::<Utc>::from(st).to_rfc3339())
                .unwrap_or_else(|| Utc::now().to_rfc3339());
            let mut disk_id = 10_000_000u64;
            for line in content.lines().rev().take(120).collect::<Vec<_>>().into_iter().rev() {
                let cleaned_line = strip_ansi(line);
                let trimmed = cleaned_line.trim();
                if trimmed.is_empty() {
                    continue;
                }
                let level = if trimmed.contains("ERROR") || trimmed.contains("ERR") {
                    "E"
                } else if trimmed.contains("WARN") {
                    "W"
                } else if trimmed.contains("DEBUG") {
                    "D"
                } else {
                    "I"
                };
                let ts = parse_line_timestamp(trimmed).unwrap_or_else(|| file_mtime.clone());
                entries.push(DevLogEntry {
                    id: disk_id,
                    timestamp: ts,
                    level: level.to_string(),
                    tag: "LogFile".to_string(),
                    message: redact_secrets(trimmed),
                });
                disk_id += 1;
            }
        }
    }

    let lvl_norm = level_filter
        .map(|s| s.trim().to_uppercase())
        .filter(|s| !s.is_empty() && s != "ALL");
    let tag_norm = tag_filter
        .map(|s| s.trim().to_lowercase())
        .filter(|s| !s.is_empty() && s != "all");
    let cat_norm = category_filter
        .map(|s| s.trim().to_lowercase())
        .filter(|s| !s.is_empty() && s != "all");
    let q_norm = q_filter
        .map(|s| s.trim().to_lowercase())
        .filter(|s| !s.is_empty());

    let mut filtered: Vec<DevLogEntry> = entries
        .into_iter()
        .filter(|e| {
            let norm_e = normalize_level_code(&e.level);
            let ok_problems = if problems_only {
                norm_e == "W" || norm_e == "E"
            } else {
                true
            };
            let ok_lvl = match lvl_norm.as_deref() {
                Some("WE") | Some("W+E") => norm_e == "W" || norm_e == "E",
                Some(l) => norm_e == normalize_level_code(l),
                None => true,
            };
            let ok_tag = match tag_norm.as_deref() {
                Some(t) => e.tag.to_lowercase() == t,
                None => true,
            };
            let ok_cat = match cat_norm.as_deref() {
                Some("network") | Some("proxy") | Some("network_proxy") => is_network_log_entry(e),
                _ => true,
            };
            let ok_q = match q_norm.as_deref() {
                Some(q) => {
                    e.message.to_lowercase().contains(q) || e.tag.to_lowercase().contains(q)
                }
                None => true,
            };
            ok_problems && ok_lvl && ok_tag && ok_cat && ok_q
        })
        .collect();

    if let Some(lim) = limit {
        if lim > 0 && filtered.len() > lim {
            let start = filtered.len() - lim;
            filtered = filtered.split_off(start);
        }
    }
    filtered
}

pub async fn get_dev_logs(Query(query): Query<DevLogsQuery>) -> impl IntoResponse {
    let entries = collect_filtered_entries(
        query.level.as_deref(),
        query.tag.as_deref(),
        query.category.as_deref(),
        query.problems.unwrap_or(false),
        query.q.as_deref(),
        query.limit,
    );
    let mut tags: Vec<String> = entries
        .iter()
        .map(|e| e.tag.clone())
        .collect::<std::collections::BTreeSet<_>>()
        .into_iter()
        .collect();
    tags.truncate(40);

    (
        StatusCode::OK,
        Json(json!({
            "status": "ok",
            "logs": entries,
            "count": entries.len(),
            "tags": tags,
            "config": {
                "max_entries": current_max_entries(),
                "min_level": current_min_level(),
                "presets": [1500, 5000, 10000, 25000, 50000, 0]
            }
        })),
    )
}

pub async fn update_dev_logs_config(
    axum::extract::State(state): axum::extract::State<std::sync::Arc<crate::api::AppState>>,
    Json(payload): Json<DevLogsConfigPayload>,
) -> impl IntoResponse {
    configure(payload.max_entries, payload.min_level.as_deref());
    let max_val = current_max_entries();
    let min_lvl = current_min_level();
    let _ = state.db.set_setting("log_max_entries", &max_val.to_string());
    let _ = state.db.set_setting("log_min_level", min_lvl);
    push_dev_log(
        "I",
        "DevLogs",
        &format!("Log config updated: max_entries={}, min_level={}", max_val, min_lvl),
    );
    (
        StatusCode::OK,
        Json(json!({
            "status": "ok",
            "config": {
                "max_entries": max_val,
                "min_level": min_lvl
            }
        })),
    )
}

pub async fn export_dev_logs(Query(query): Query<DevLogsExportQuery>) -> impl IntoResponse {
    let entries = collect_filtered_entries(
        query.level.as_deref(),
        query.tag.as_deref(),
        query.category.as_deref(),
        query.problems.unwrap_or(false),
        query.q.as_deref(),
        None,
    );
    let fmt = query.format.unwrap_or_else(|| "txt".to_string()).to_lowercase();
    if fmt == "jsonl" || fmt == "json" {
        let mut body = String::new();
        for e in &entries {
            if let Ok(line) = serde_json::to_string(e) {
                body.push_str(&line);
                body.push('\n');
            }
        }
        (
            StatusCode::OK,
            [
                (header::CONTENT_TYPE, "application/x-ndjson; charset=utf-8".to_string()),
                (
                    header::CONTENT_DISPOSITION,
                    "attachment; filename=\"instalogger_dev_logs.jsonl\"".to_string(),
                ),
            ],
            body,
        )
    } else {
        let mut body = format!(
            "# InstaLogger Diagnostic Logs ({} entries, limit={}, min_level={})\n",
            entries.len(),
            current_max_entries(),
            current_min_level()
        );
        for e in &entries {
            body.push_str(&format!(
                "{} [{}] [{}] {}\n",
                e.timestamp, e.level, e.tag, e.message
            ));
        }
        (
            StatusCode::OK,
            [
                (header::CONTENT_TYPE, "text/plain; charset=utf-8".to_string()),
                (
                    header::CONTENT_DISPOSITION,
                    "attachment; filename=\"instalogger_dev_logs.txt\"".to_string(),
                ),
            ],
            body,
        )
    }
}

/// Clears the in-memory diagnostic ring buffer and truncates/removes every log file under `logs/`.
/// Returns the approximate number of bytes freed on disk.
pub fn clear_all_logs() -> u64 {
    if let Ok(mut guard) = buffer().lock() {
        guard.entries.clear();
    }
    let mut freed_bytes: u64 = 0;

    fn truncate_or_remove_path(path: &std::path::Path, freed: &mut u64) {
        let size = std::fs::metadata(path).map(|m| m.len()).unwrap_or(0);
        let name = path
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or("")
            .to_ascii_lowercase();
        let keep_in_place = name.ends_with(".log") || name.ends_with(".jsonl");
        if keep_in_place {
            let truncated = std::fs::OpenOptions::new()
                .write(true)
                .truncate(true)
                .open(path)
                .is_ok()
                || std::fs::write(path, "").is_ok();
            if truncated {
                *freed = freed.saturating_add(size);
            }
        } else if std::fs::remove_file(path).is_ok() {
            *freed = freed.saturating_add(size);
        }
    }

    let logs_dir = std::path::Path::new("logs");
    if let Ok(read_dir) = std::fs::read_dir(logs_dir) {
        for entry in read_dir.flatten() {
            let path = entry.path();
            if path.is_file() {
                truncate_or_remove_path(&path, &mut freed_bytes);
            } else if path.is_dir() {
                if let Ok(sub) = std::fs::read_dir(&path) {
                    for child in sub.flatten() {
                        let cp = child.path();
                        if cp.is_file() {
                            truncate_or_remove_path(&cp, &mut freed_bytes);
                        }
                    }
                }
            }
        }
    }

    // Ensure known log files are truncated/removed even if outside the directory walk
    for known in ["logs/instalogger.log", JSONL_LOG_PATH] {
        let p = std::path::Path::new(known);
        if p.exists() {
            let _ = std::fs::OpenOptions::new().write(true).truncate(true).open(p);
        }
    }
    let _ = std::fs::remove_file(JSONL_LOG_ROTATED_PATH);

    freed_bytes
}

pub async fn clear_dev_logs() -> impl IntoResponse {
    let freed_bytes = clear_all_logs();
    (
        StatusCode::OK,
        Json(json!({ "status": "ok", "freed_bytes": freed_bytes })),
    )
}
