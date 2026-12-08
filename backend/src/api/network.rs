use axum::{
    extract::{Path, State},
    http::StatusCode,
    response::IntoResponse,
    Json,
};
use serde::Deserialize;
use serde_json::json;
use std::sync::Arc;

use crate::api::AppState;
use crate::network::NetworkShieldConfig;

#[derive(Debug, Deserialize)]
pub struct AddProxiesPayload {
    pub input: Option<String>,
    pub uri: Option<String>,
}

pub async fn get_status(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    let status = state.network_shield.status();
    (StatusCode::OK, Json(status))
}

pub async fn update_config(
    State(state): State<Arc<AppState>>,
    Json(payload): Json<NetworkShieldConfig>,
) -> impl IntoResponse {
    match state.network_shield.update_config(payload).await {
        Ok(status) => (StatusCode::OK, Json(json!({ "ok": true, "status": status }))),
        Err(e) => {
            crate::api::dev_logs::push_dev_log(
                "E",
                "NetworkShield",
                &format!("Failed to update network shield config: {}", e),
            );
            (
                StatusCode::BAD_REQUEST,
                Json(json!({ "ok": false, "error": e.to_string() })),
            )
        }
    }
}

pub async fn rotate_ip(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    let probe = state.network_shield.rotate_ip().await;
    let status = state.network_shield.status();
    (
        StatusCode::OK,
        Json(json!({ "ok": probe.ok, "probe": probe, "status": status })),
    )
}

pub async fn test_route(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    let probe = state.network_shield.test_current_route().await;
    let status = state.network_shield.status();
    (
        StatusCode::OK,
        Json(json!({ "ok": probe.ok, "probe": probe, "status": status })),
    )
}

pub async fn list_proxies(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    let status = state.network_shield.status();
    (StatusCode::OK, Json(json!({ "proxies": status.proxies, "active_proxy_id": status.active_proxy_id })))
}

pub async fn add_proxies(
    State(state): State<Arc<AppState>>,
    Json(payload): Json<AddProxiesPayload>,
) -> impl IntoResponse {
    let raw = payload.input.or(payload.uri).unwrap_or_default();
    if raw.trim().is_empty() {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "ok": false, "error": "Proxy input is empty" })),
        );
    }
    match state.network_shield.add_proxies_bulk(&raw) {
        Ok((added, errors)) => {
            // Trigger background health checks for newly added proxies
            for p in &added {
                let svc = state.network_shield.clone();
                let pid = p.id.clone();
                tokio::spawn(async move {
                    let _ = svc.test_proxy(&pid).await;
                });
            }
            (
                StatusCode::OK,
                Json(json!({
                    "ok": !added.is_empty(),
                    "added": added,
                    "added_count": added.len(),
                    "errors": errors,
                    "status": state.network_shield.status()
                })),
            )
        }
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "ok": false, "error": e.to_string() })),
        ),
    }
}

pub async fn toggle_proxy(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    match state.network_shield.toggle_proxy(&id) {
        Ok(enabled) => (
            StatusCode::OK,
            Json(json!({ "ok": true, "enabled": enabled, "status": state.network_shield.status() })),
        ),
        Err(e) => (
            StatusCode::NOT_FOUND,
            Json(json!({ "ok": false, "error": e.to_string() })),
        ),
    }
}

pub async fn select_proxy(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    match state.network_shield.select_proxy(&id) {
        Ok(()) => (
            StatusCode::OK,
            Json(json!({ "ok": true, "status": state.network_shield.status() })),
        ),
        Err(e) => (
            StatusCode::BAD_REQUEST,
            Json(json!({ "ok": false, "error": e.to_string() })),
        ),
    }
}

pub async fn test_proxy(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    match state.network_shield.test_proxy(&id).await {
        Ok(probe) => (
            StatusCode::OK,
            Json(json!({ "ok": probe.ok, "probe": probe, "status": state.network_shield.status() })),
        ),
        Err(e) => (
            StatusCode::NOT_FOUND,
            Json(json!({ "ok": false, "error": e.to_string() })),
        ),
    }
}

pub async fn delete_proxy(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    match state.network_shield.remove_proxy(&id) {
        Ok(()) => (
            StatusCode::OK,
            Json(json!({ "ok": true, "status": state.network_shield.status() })),
        ),
        Err(e) => (
            StatusCode::BAD_REQUEST,
            Json(json!({ "ok": false, "error": e.to_string() })),
        ),
    }
}

pub async fn start_tor(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    crate::api::dev_logs::push_dev_log("I", "Tor", "API requested Tor start");
    match state.network_shield.start_tor().await {
        Ok(tor) => {
            if tor.state == "error" {
                crate::api::dev_logs::push_dev_log(
                    "E",
                    "Tor",
                    tor.error_message
                        .as_deref()
                        .unwrap_or(&tor.summary),
                );
            }
            (
                StatusCode::OK,
                Json(json!({ "ok": tor.state != "error", "tor": tor, "status": state.network_shield.status() })),
            )
        }
        Err(e) => {
            crate::api::dev_logs::push_dev_log("E", "Tor", &format!("start_tor failed: {}", e));
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                Json(json!({ "ok": false, "error": e.to_string() })),
            )
        }
    }
}

pub async fn stop_tor(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    crate::api::dev_logs::push_dev_log("I", "Tor", "API requested Tor stop");
    state.network_shield.stop_tor();
    (
        StatusCode::OK,
        Json(json!({ "ok": true, "status": state.network_shield.status() })),
    )
}
