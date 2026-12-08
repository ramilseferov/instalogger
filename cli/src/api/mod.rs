mod auth;
pub mod dto;
mod network;
mod system;
mod targets;
pub mod ws;

use std::sync::{Arc, RwLock};
use std::time::Duration;

use reqwest::{Client, Method, Response, StatusCode};
use serde::de::DeserializeOwned;
use serde_json::{json, Value};
use thiserror::Error;

use crate::auth_store;
use crate::config::normalize_host_url;

#[derive(Debug, Error)]
pub enum ApiError {
    #[error("Background service unreachable at {0}")]
    Offline(String),
    #[error("Dashboard is locked")]
    AuthRequired,
    #[error("Too many attempts. Wait 60 seconds.")]
    RateLimited,
    #[error("{0}")]
    NotFound(String),
    #[error("{0}")]
    Conflict(String),
    #[error("{0}")]
    BadRequest(String),
    #[error("{0}")]
    Server(String),
    #[error("Network error: {0}")]
    Transport(String),
}

impl ApiError {
    pub fn exit_code(&self) -> i32 {
        match self {
            Self::Offline(_) => 4,
            Self::AuthRequired | Self::RateLimited => 3,
            Self::NotFound(_) | Self::Conflict(_) => 5,
            Self::BadRequest(_) => 2,
            Self::Server(_) | Self::Transport(_) => 1,
        }
    }
}

#[derive(Clone)]
pub struct ApiClient {
    pub(super) base_url: String,
    http: Client,
    token: Arc<RwLock<Option<String>>>,
}

impl ApiClient {
    pub fn new(host: &str) -> Self {
        let base_url = normalize_host_url(host);
        let initial_token = auth_store::load_token_for_host(&base_url);
        let http = Client::builder()
            .connect_timeout(Duration::from_secs(4))
            .timeout(Duration::from_secs(90))
            .user_agent(concat!("InstaLogger-CLI/", env!("CARGO_PKG_VERSION")))
            .build()
            .expect("reqwest client");
        Self {
            base_url,
            http,
            token: Arc::new(RwLock::new(initial_token)),
        }
    }

    pub fn base_url(&self) -> &str {
        &self.base_url
    }

    pub fn current_token(&self) -> Option<String> {
        self.token.read().ok().and_then(|g| g.clone())
    }

    pub fn set_token(&self, tok: Option<String>) {
        if let Ok(mut g) = self.token.write() {
            *g = tok;
        }
    }

    fn url(&self, path: &str) -> String {
        if path.starts_with('/') {
            format!("{}{}", self.base_url, path)
        } else {
            format!("{}/{}", self.base_url, path)
        }
    }

    pub(super) async fn send_unchecked(
        &self,
        method: Method,
        path: &str,
        body: Option<Value>,
        query: &[(&str, String)],
    ) -> Result<Response, ApiError> {
        let mut req = self.http.request(method, self.url(path));
        if !query.is_empty() {
            req = req.query(query);
        }
        if let Some(tok) = self.current_token() {
            req = req.header("x-auth-token", tok);
        }
        if let Some(b) = body {
            req = req.json(&b);
        }
        req.send().await.map_err(|e| {
            if e.is_connect() {
                ApiError::Offline(self.base_url.clone())
            } else {
                ApiError::Transport(e.to_string())
            }
        })
    }

    pub(super) async fn send_raw(
        &self,
        method: Method,
        path: &str,
        body: Option<Value>,
        query: &[(&str, String)],
    ) -> Result<Response, ApiError> {
        let method_str = method.to_string();
        let resp = self.send_unchecked(method, path, body, query).await?;
        self.check_status(resp, &method_str, path).await
    }

    pub(super) async fn check_status(
        &self,
        resp: Response,
        method: &str,
        path: &str,
    ) -> Result<Response, ApiError> {
        let status = resp.status();
        if status.is_success() {
            return Ok(resp);
        }
        let body_text = resp.text().await.unwrap_or_default();
        let parsed_msg = serde_json::from_str::<Value>(&body_text)
            .ok()
            .and_then(|v| {
                v.get("message")
                    .or_else(|| v.get("error"))
                    .and_then(|m| m.as_str())
                    .map(|s| s.to_string())
            })
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(|| {
                if status == StatusCode::METHOD_NOT_ALLOWED {
                    format!(
                        "HTTP 405 on {} {} (backend outdated — run: instalogger build --backend && instalogger restart)",
                        method, path
                    )
                } else {
                    format!("HTTP {} ({} {})", status.as_u16(), method, path)
                }
            });

        Err(match status {
            StatusCode::UNAUTHORIZED => ApiError::AuthRequired,
            StatusCode::TOO_MANY_REQUESTS => ApiError::RateLimited,
            StatusCode::NOT_FOUND => ApiError::NotFound(parsed_msg),
            StatusCode::CONFLICT => ApiError::Conflict(parsed_msg),
            StatusCode::BAD_REQUEST | StatusCode::PAYLOAD_TOO_LARGE => {
                ApiError::BadRequest(parsed_msg)
            }
            _ => ApiError::Server(parsed_msg),
        })
    }

    pub(super) async fn req_json<T: DeserializeOwned>(
        &self,
        method: Method,
        path: &str,
        body: Option<Value>,
        query: &[(&str, String)],
    ) -> Result<T, ApiError> {
        let resp = self.send_raw(method, path, body, query).await?;
        resp.json::<T>()
            .await
            .map_err(|e| ApiError::Server(format!("Invalid response format: {}", e)))
    }

    pub(super) async fn req_value(
        &self,
        method: Method,
        path: &str,
        body: Option<Value>,
        query: &[(&str, String)],
    ) -> Result<Value, ApiError> {
        self.req_json(method, path, body, query).await
    }

    pub(super) async fn req_text(
        &self,
        method: Method,
        path: &str,
        query: &[(&str, String)],
    ) -> Result<String, ApiError> {
        let resp = self.send_raw(method, path, None, query).await?;
        resp.text()
            .await
            .map_err(|e| ApiError::Transport(e.to_string()))
    }

    pub(super) async fn req_object_field<T: DeserializeOwned>(
        &self,
        method: Method,
        path: &str,
        body: Option<Value>,
        query: &[(&str, String)],
        field: &str,
    ) -> Result<T, ApiError> {
        let v = self.req_value(method, path, body, query).await?;
        let node = v.get(field).cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(node).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub(super) async fn req_array_field<T: DeserializeOwned>(
        &self,
        method: Method,
        path: &str,
        query: &[(&str, String)],
        field: &str,
    ) -> Result<Vec<T>, ApiError> {
        let v = self.req_value(method, path, None, query).await?;
        let arr = v.get(field).cloned().unwrap_or_else(|| json!([]));
        serde_json::from_value(arr).map_err(|e| ApiError::Server(e.to_string()))
    }
}
