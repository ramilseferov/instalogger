use futures_util::StreamExt;
use serde_json::Value;
use std::time::Duration;
use tokio::sync::mpsc;
use tokio_tungstenite::tungstenite::client::IntoClientRequest;
use tokio_tungstenite::tungstenite::http::HeaderValue;
use tokio_tungstenite::tungstenite::Message;

use crate::api::dto::{DevLogEntry, DownloadSummary, NetworkShieldStatus, NotificationRecord};
use crate::api::ApiClient;

#[derive(Debug, Clone)]
pub enum WsEvent {
    Connected,
    Disconnected,
    DownloadUpdate {
        target_id: String,
        summary: DownloadSummary,
    },
    ArchiveState {
        target_id: String,
        active: bool,
    },
    ChangeDetected {
        raw: Value,
    },
    MediaEvent {
        kind: String,
        target_id: String,
    },
    RepostVanished {
        raw: Value,
    },
    Notification(NotificationRecord),
    DevLog(DevLogEntry),
    NetworkShieldUpdated(NetworkShieldStatus),
    Other(Value),
}

pub fn http_to_ws_url(base_url: &str) -> String {
    let trimmed = base_url.trim_end_matches('/');
    if let Some(rest) = trimmed.strip_prefix("https://") {
        format!("wss://{}/api/ws", rest)
    } else if let Some(rest) = trimmed.strip_prefix("http://") {
        format!("ws://{}/api/ws", rest)
    } else {
        format!("ws://{}/api/ws", trimmed)
    }
}

pub fn parse_ws_frame(text: &str) -> Option<WsEvent> {
    let val: Value = serde_json::from_str(text).ok()?;
    let kind = val.get("type").and_then(|v| v.as_str()).unwrap_or("");
    match kind {
        "download_update" => {
            let target_id = val
                .get("target_id")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            let summary = val
                .get("summary")
                .cloned()
                .and_then(|s| serde_json::from_value(s).ok())
                .unwrap_or_default();
            Some(WsEvent::DownloadUpdate { target_id, summary })
        }
        "archive_started" => Some(WsEvent::ArchiveState {
            target_id: val
                .get("target_id")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string(),
            active: true,
        }),
        "archive_completed" => Some(WsEvent::ArchiveState {
            target_id: val
                .get("target_id")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string(),
            active: false,
        }),
        "change_detected" => Some(WsEvent::ChangeDetected { raw: val }),
        "media_discovered" | "media_updated" => Some(WsEvent::MediaEvent {
            kind: kind.to_string(),
            target_id: val
                .get("target_id")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string(),
        }),
        "repost_vanished" => Some(WsEvent::RepostVanished { raw: val }),
        "notification" => val
            .get("notification")
            .cloned()
            .and_then(|n| serde_json::from_value::<NotificationRecord>(n).ok())
            .map(WsEvent::Notification),
        "dev_log" => val
            .get("entry")
            .cloned()
            .and_then(|e| serde_json::from_value::<DevLogEntry>(e).ok())
            .map(WsEvent::DevLog),
        "network_shield_updated" => val
            .get("status")
            .cloned()
            .and_then(|s| serde_json::from_value::<NetworkShieldStatus>(s).ok())
            .map(WsEvent::NetworkShieldUpdated),
        _ => Some(WsEvent::Other(val)),
    }
}

/// Spawns a resilient background WebSocket listener with exponential backoff.
pub fn spawn_ws_listener(api: ApiClient, tx: mpsc::Sender<WsEvent>) -> tokio::task::JoinHandle<()> {
    tokio::spawn(async move {
        let backoff_secs = [1u64, 2, 5, 10];
        let mut attempt = 0usize;
        loop {
            let ws_url = http_to_ws_url(api.base_url());
            let mut req = match ws_url.into_client_request() {
                Ok(r) => r,
                Err(_) => {
                    tokio::time::sleep(Duration::from_secs(5)).await;
                    continue;
                }
            };
            if let Some(tok) = api.current_token() {
                if let Ok(hv) = HeaderValue::from_str(&tok) {
                    req.headers_mut().insert("x-auth-token", hv);
                }
            }
            match tokio_tungstenite::connect_async(req).await {
                Ok((ws_stream, _)) => {
                    attempt = 0;
                    if tx.send(WsEvent::Connected).await.is_err() {
                        return;
                    }
                    let (_, mut read) = ws_stream.split();
                    while let Some(msg) = read.next().await {
                        match msg {
                            Ok(Message::Text(text)) => {
                                if let Some(ev) = parse_ws_frame(&text) {
                                    if tx.send(ev).await.is_err() {
                                        return;
                                    }
                                }
                            }
                            Ok(Message::Close(_)) | Err(_) => break,
                            _ => {}
                        }
                    }
                    if tx.send(WsEvent::Disconnected).await.is_err() {
                        return;
                    }
                }
                Err(_) => {
                    if tx.send(WsEvent::Disconnected).await.is_err() {
                        return;
                    }
                }
            }
            let wait = backoff_secs[attempt.min(backoff_secs.len() - 1)];
            attempt = attempt.saturating_add(1);
            tokio::time::sleep(Duration::from_secs(wait)).await;
        }
    })
}
