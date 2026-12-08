use reqwest::Method;
use serde_json::{json, Value};

use crate::auth_store;

use super::dto::{AuthStatus, AuthUnlockResponse, HealthResponse};
use super::{ApiClient, ApiError};

impl ApiClient {
    pub async fn health(&self) -> Result<HealthResponse, ApiError> {
        self.req_json(Method::GET, "/api/health", None, &[]).await
    }

    pub async fn auth_status(&self) -> Result<AuthStatus, ApiError> {
        self.req_json(Method::GET, "/api/auth/status", None, &[])
            .await
    }

    pub async fn auth_unlock(&self, pin: &str) -> Result<AuthUnlockResponse, ApiError> {
        let resp: AuthUnlockResponse = self
            .req_json(Method::POST, "/api/auth/unlock", Some(json!({ "pin": pin })), &[])
            .await?;
        if let Some(ref tok) = resp.token {
            self.set_token(Some(tok.clone()));
            let _ = auth_store::save_token_for_host(&self.base_url, tok);
        }
        Ok(resp)
    }

    pub async fn auth_lock(&self) -> Result<Value, ApiError> {
        let res = self.req_value(Method::POST, "/api/auth/lock", None, &[]).await;
        self.set_token(None);
        let _ = auth_store::remove_token_for_host(&self.base_url);
        res
    }

    pub async fn auth_setup(
        &self,
        pin: &str,
        current_pin: Option<&str>,
        timeout_minutes: Option<i64>,
        lock_immediately: bool,
    ) -> Result<AuthUnlockResponse, ApiError> {
        let payload = json!({
            "pin": pin,
            "current_pin": current_pin,
            "timeout_minutes": timeout_minutes,
            "lock_immediately": lock_immediately,
        });
        let resp: AuthUnlockResponse = self
            .req_json(Method::POST, "/api/auth/setup", Some(payload), &[])
            .await?;
        if let Some(ref tok) = resp.token {
            self.set_token(Some(tok.clone()));
            let _ = auth_store::save_token_for_host(&self.base_url, tok);
        } else if lock_immediately {
            self.set_token(None);
            let _ = auth_store::remove_token_for_host(&self.base_url);
        }
        Ok(resp)
    }

    pub async fn auth_disable(&self, current_pin: &str) -> Result<Value, ApiError> {
        let res = self
            .req_value(
                Method::POST,
                "/api/auth/disable",
                Some(json!({ "current_pin": current_pin })),
                &[],
            )
            .await?;
        self.set_token(None);
        let _ = auth_store::remove_token_for_host(&self.base_url);
        Ok(res)
    }

    pub async fn auth_timeout(&self, timeout_minutes: i64) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            "/api/auth/timeout",
            Some(json!({ "timeout_minutes": timeout_minutes })),
            &[],
        )
        .await
    }

    /// Tries env PIN (`INSTALOGGER_PIN_FILE` / `INSTALOGGER_PIN`) silently if configured.
    pub async fn try_env_auto_unlock(&self) -> bool {
        if let Some(pin) = auth_store::read_env_pin_if_available() {
            if self.auth_unlock(&pin).await.is_ok() {
                return true;
            }
        }
        false
    }

    pub async fn export_session_cookie(&self) -> Result<String, ApiError> {
        let v = self
            .req_value(Method::GET, "/api/settings/session-export", None, &[])
            .await?;
        Ok(v.get("cookie")
            .and_then(|c| c.as_str())
            .unwrap_or("")
            .to_string())
    }
}
