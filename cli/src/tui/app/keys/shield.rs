use crossterm::event::{KeyCode, KeyEvent};

use crate::api::dto::NetworkShieldConfig;
use crate::i18n::{tr, Key};

use super::super::{App, BgResult, ConfirmAction, InputAction, Modal, ToastKind};

impl App {
    pub(super) fn key_shield(&mut self, key: KeyEvent) {
        let len = self.shield.proxies.len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                self.shield_selected = (self.shield_selected + 1).min(len - 1);
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.shield_selected = self.shield_selected.saturating_sub(1);
            }
            KeyCode::Char('m') => {
                let mut cfg = self.shield.config.clone();
                cfg.mode = match cfg.mode.as_str() {
                    "direct" => "tor".into(),
                    "tor" => "proxy".into(),
                    "proxy" => "smart".into(),
                    _ => "direct".into(),
                };
                let label = format!("Shield mode: {}", cfg.mode);
                self.spawn_shield_config(cfg, label);
            }
            KeyCode::Char('r') => {
                self.toast(ToastKind::Info, "Rotating exit IP...");
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    match api.rotate_network_ip().await {
                        Ok((p, st)) => {
                            let _ = tx.send(BgResult::ShieldProbed(p, st)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            KeyCode::Char('t') => {
                self.toast(ToastKind::Info, "Probing active route...");
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    match api.test_network_route().await {
                        Ok((p, st)) => {
                            let _ = tx.send(BgResult::ShieldProbed(p, st)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            KeyCode::Char('K') => {
                let mut cfg = self.shield.config.clone();
                cfg.kill_switch_enabled = !cfg.kill_switch_enabled;
                let msg = format!("Kill-Switch: {}", if cfg.kill_switch_enabled { "ON" } else { "OFF" });
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('o') => {
                let mut cfg = self.shield.config.clone();
                cfg.auto_rotate_on_rate_limit = !cfg.auto_rotate_on_rate_limit;
                let msg = format!("Auto-Rotate: {}", if cfg.auto_rotate_on_rate_limit { "ON" } else { "OFF" });
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('y') => {
                let mut cfg = self.shield.config.clone();
                cfg.sticky_session_protection = !cfg.sticky_session_protection;
                let msg = format!("Sticky Session: {}", if cfg.sticky_session_protection { "ON" } else { "OFF" });
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('b') => {
                let mut cfg = self.shield.config.clone();
                cfg.tor_bridge_mode = match cfg.tor_bridge_mode.as_str() {
                    "none" => "snowflake".into(),
                    "snowflake" => "obfs4".into(),
                    _ => "none".into(),
                };
                let msg = format!("Tor bridge mode: {}", cfg.tor_bridge_mode);
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('e') => {
                let mut cfg = self.shield.config.clone();
                cfg.tor_engine_source = if cfg.tor_engine_source == "external" {
                    "embedded".into()
                } else {
                    "external".into()
                };
                let msg = format!("Tor engine: {}", cfg.tor_engine_source);
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('s') => {
                let mut cfg = self.shield.config.clone();
                cfg.routing_scope.media_downloads = !cfg.routing_scope.media_downloads;
                let msg = format!(
                    "Media via Shield: {}",
                    if cfg.routing_scope.media_downloads { "ON" } else { "OFF (Direct Fast)" }
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('A') => {
                let mut cfg = self.shield.config.clone();
                cfg.routing_scope.instagram_api = !cfg.routing_scope.instagram_api;
                let msg = format!("API via Shield: {}", if cfg.routing_scope.instagram_api { "ON" } else { "OFF" });
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('W') => {
                let mut cfg = self.shield.config.clone();
                cfg.routing_scope.webview = !cfg.routing_scope.webview;
                let msg = format!("Web via Shield: {}", if cfg.routing_scope.webview { "ON" } else { "OFF" });
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('G') => {
                let mut cfg = self.shield.config.clone();
                cfg.routing_scope.gateway_and_updates = !cfg.routing_scope.gateway_and_updates;
                let msg = format!(
                    "Gateway via Shield: {}",
                    if cfg.routing_scope.gateway_and_updates { "ON" } else { "OFF" }
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('E') => {
                self.modal = Some(Modal::Input {
                    title: "External Tor SOCKS5".into(),
                    hint: "host:port (e.g. 127.0.0.1:9050)".into(),
                    value: format!(
                        "{}:{}",
                        self.shield.config.external_tor_host, self.shield.config.external_tor_port
                    ),
                    masked: false,
                    action: InputAction::EditExternalTor,
                });
            }
            KeyCode::Char('B') => {
                self.modal = Some(Modal::Input {
                    title: "Custom obfs4 Bridges".into(),
                    hint: "Separate bridge lines with ';' (empty to clear)".into(),
                    value: self.shield.config.custom_bridge_lines.join("; "),
                    masked: false,
                    action: InputAction::EditTorBridges,
                });
            }
            KeyCode::Char('x') => {
                let tor_running = matches!(
                    self.shield.tor.state.as_str(),
                    "bootstrapping" | "ready" | "connecting"
                );
                self.toast(
                    ToastKind::Info,
                    if tor_running { "Stopping Tor..." } else { "Starting Tor..." },
                );
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    let res = if tor_running {
                        api.stop_network_tor().await
                    } else {
                        api.start_network_tor().await
                    };
                    match res {
                        Ok(st) => {
                            let tor_err = (!tor_running && st.tor.state == "error").then(|| {
                                st.tor
                                    .error_message
                                    .clone()
                                    .filter(|s| !s.trim().is_empty())
                                    .unwrap_or_else(|| st.tor.summary.clone())
                            });
                            let _ = tx.send(BgResult::Shield(st)).await;
                            if let Some(err_msg) = tor_err {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, err_msg)).await;
                            } else {
                                let msg = if tor_running { "Tor stopped" } else { "Tor start requested" };
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, msg.into())).await;
                            }
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            KeyCode::Char('T') => {
                let ids: Vec<String> = self.shield.proxies.iter().map(|p| p.id.clone()).collect();
                if ids.is_empty() {
                    self.toast(ToastKind::Warn, "No proxies to test");
                } else {
                    self.toast(ToastKind::Info, format!("Testing {} proxy node(s)...", ids.len()));
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        let mut ok_cnt = 0usize;
                        let mut last_st = None;
                        for id in &ids {
                            if let Ok((pr, st)) = api.test_network_proxy(id).await {
                                if pr.ok {
                                    ok_cnt += 1;
                                }
                                last_st = Some(st);
                            }
                        }
                        if let Some(st) = last_st {
                            let _ = tx.send(BgResult::Shield(st)).await;
                        }
                        let _ = tx
                            .send(BgResult::Toast(
                                ToastKind::Ok,
                                format!("Tested {}: {}/{} healthy", ids.len(), ok_cnt, ids.len()),
                            ))
                            .await;
                    });
                }
            }
            KeyCode::Char('a') => {
                self.modal = Some(Modal::Input {
                    title: "Add Proxy to Pool".into(),
                    hint: "socks5h://[user:pass@]host:port or http://host:port".into(),
                    value: String::new(),
                    masked: false,
                    action: InputAction::AddShieldProxy,
                });
            }
            KeyCode::Char(' ') => {
                if let Some(p) = self.shield.proxies.get(self.shield_selected).cloned() {
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        match api.toggle_network_proxy(&p.id).await {
                            Ok(st) => {
                                let _ = tx.send(BgResult::Shield(st)).await;
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Proxy toggled".into())).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Enter => {
                if let Some(p) = self.shield.proxies.get(self.shield_selected).cloned() {
                    self.toast(ToastKind::Info, format!("Testing {}...", p.safe_uri));
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        let _ = api.select_network_proxy(&p.id).await;
                        match api.test_network_proxy(&p.id).await {
                            Ok((pr, st)) => {
                                let _ = tx.send(BgResult::ShieldProbed(pr, st)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Char('d') => {
                if let Some(p) = self.shield.proxies.get(self.shield_selected).cloned() {
                    self.modal = Some(Modal::Confirm {
                        title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                        message: format!("Remove proxy {}?", p.safe_uri),
                        action: ConfirmAction::DeleteShieldProxy(p.id),
                    });
                }
            }
            _ => {}
        }
    }

    pub(in crate::tui::app) fn spawn_shield_config(&self, cfg: NetworkShieldConfig, ok_msg: String) {
        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
        tokio::spawn(async move {
            match api.update_network_config(&cfg).await {
                Ok(st) => {
                    let tor_err = (st.config.mode == "tor" && st.tor.state == "error").then(|| {
                        st.tor
                            .error_message
                            .clone()
                            .filter(|s| !s.trim().is_empty())
                            .unwrap_or_else(|| st.tor.summary.clone())
                    });
                    let _ = tx.send(BgResult::Shield(st)).await;
                    if let Some(err_msg) = tor_err {
                        let _ = tx.send(BgResult::Toast(ToastKind::Err, err_msg)).await;
                    } else {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, ok_msg)).await;
                    }
                }
                Err(e) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                }
            }
        });
    }
}
