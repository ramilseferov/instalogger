use reqwest::{Method, StatusCode};
use serde_json::{json, Value};

use super::dto::{
    GatewayQuotaSyncResponse, GatewaySnapshot, GatewayTestResult, NetworkShieldConfig,
    NetworkShieldStatus, RouteProbeResult,
};
use super::{ApiClient, ApiError};

impl ApiClient {
    pub async fn get_gateway(&self) -> Result<GatewaySnapshot, ApiError> {
        self.req_object_field(Method::GET, "/api/gateway", None, &[], "gateway")
            .await
    }

    pub async fn update_gateway(&self, payload: Value) -> Result<GatewaySnapshot, ApiError> {
        self.req_object_field(Method::POST, "/api/gateway", Some(payload), &[], "gateway")
            .await
    }

    pub async fn test_gateway(
        &self,
        probe_username: Option<&str>,
        key_id: Option<&str>,
        live_probe: bool,
    ) -> Result<(GatewayTestResult, GatewaySnapshot), ApiError> {
        let v = self
            .req_value(
                Method::POST,
                "/api/gateway/test",
                Some(json!({
                    "probe_username": probe_username,
                    "key_id": key_id,
                    "live_probe": live_probe
                })),
                &[],
            )
            .await?;
        let res = serde_json::from_value(v.get("result").cloned().unwrap_or_else(|| json!({})))
            .unwrap_or_default();
        let gw = serde_json::from_value(v.get("gateway").cloned().unwrap_or_else(|| json!({})))
            .unwrap_or_default();
        Ok((res, gw))
    }

    pub async fn sync_gateway_quotas(
        &self,
        key_id: Option<&str>,
    ) -> Result<GatewayQuotaSyncResponse, ApiError> {
        self.req_json(
            Method::POST,
            "/api/gateway/sync-quotas",
            Some(json!({ "key_id": key_id })),
            &[],
        )
        .await
    }

    pub async fn get_network_status(&self) -> Result<NetworkShieldStatus, ApiError> {
        self.req_json(Method::GET, "/api/network/status", None, &[])
            .await
    }

    /// Sends `PUT /api/network/config` (canonical route) and falls back to `POST` on HTTP 405
    /// for compatibility across backend daemon versions.
    pub async fn update_network_config(
        &self,
        cfg: &NetworkShieldConfig,
    ) -> Result<NetworkShieldStatus, ApiError> {
        let body = serde_json::to_value(cfg).map_err(|e| ApiError::Server(e.to_string()))?;
        let path = "/api/network/config";
        let resp = self
            .send_unchecked(Method::PUT, path, Some(body.clone()), &[])
            .await?;
        let checked = if resp.status() == StatusCode::METHOD_NOT_ALLOWED {
            self.send_raw(Method::POST, path, Some(body), &[]).await?
        } else {
            self.check_status(resp, "PUT", path).await?
        };
        let v: Value = checked
            .json()
            .await
            .map_err(|e| ApiError::Server(format!("Invalid response format: {}", e)))?;
        let st = v.get("status").cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(st).map_err(|e| ApiError::Server(e.to_string()))
    }

    async fn req_probe_and_status(
        &self,
        path: &str,
    ) -> Result<(RouteProbeResult, NetworkShieldStatus), ApiError> {
        let v = self.req_value(Method::POST, path, None, &[]).await?;
        let probe = serde_json::from_value(v.get("probe").cloned().unwrap_or_else(|| json!({})))
            .unwrap_or_default();
        let st = serde_json::from_value(v.get("status").cloned().unwrap_or_else(|| json!({})))
            .unwrap_or_default();
        Ok((probe, st))
    }

    pub async fn rotate_network_ip(
        &self,
    ) -> Result<(RouteProbeResult, NetworkShieldStatus), ApiError> {
        self.req_probe_and_status("/api/network/rotate").await
    }

    pub async fn test_network_route(
        &self,
    ) -> Result<(RouteProbeResult, NetworkShieldStatus), ApiError> {
        self.req_probe_and_status("/api/network/test").await
    }

    pub async fn add_network_proxies(&self, input: &str) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            "/api/network/proxies",
            Some(json!({ "input": input })),
            &[],
        )
        .await
    }

    pub async fn toggle_network_proxy(&self, id: &str) -> Result<NetworkShieldStatus, ApiError> {
        self.req_object_field(
            Method::POST,
            &format!("/api/network/proxies/{}/toggle", id),
            None,
            &[],
            "status",
        )
        .await
    }

    pub async fn select_network_proxy(&self, id: &str) -> Result<NetworkShieldStatus, ApiError> {
        self.req_object_field(
            Method::POST,
            &format!("/api/network/proxies/{}/select", id),
            None,
            &[],
            "status",
        )
        .await
    }

    pub async fn test_network_proxy(
        &self,
        id: &str,
    ) -> Result<(RouteProbeResult, NetworkShieldStatus), ApiError> {
        self.req_probe_and_status(&format!("/api/network/proxies/{}/test", id))
            .await
    }

    pub async fn delete_network_proxy(&self, id: &str) -> Result<NetworkShieldStatus, ApiError> {
        self.req_object_field(
            Method::DELETE,
            &format!("/api/network/proxies/{}", id),
            None,
            &[],
            "status",
        )
        .await
    }

    pub async fn start_network_tor(&self) -> Result<NetworkShieldStatus, ApiError> {
        self.req_object_field(Method::POST, "/api/network/tor/start", None, &[], "status")
            .await
    }

    pub async fn stop_network_tor(&self) -> Result<NetworkShieldStatus, ApiError> {
        self.req_object_field(Method::POST, "/api/network/tor/stop", None, &[], "status")
            .await
    }
}
