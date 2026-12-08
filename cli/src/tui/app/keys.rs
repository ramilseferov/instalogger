use crossterm::event::{KeyCode, KeyEvent, KeyEventKind, KeyModifiers};
use serde_json::json;
use std::time::Instant;

use crate::api::dto::NetworkShieldConfig;
use crate::api::ApiError;
use crate::daemon;
use crate::i18n::{tr, Key};

use super::{
    App, BgResult, ConfirmAction, InputAction, Modal, ProfileTab, Screen, SystemTab, ToastKind,
    Workspace,
};

impl App {
    pub fn on_paste(&mut self, text: &str) {
        let clean = text.trim_matches(['\r', '\n']);
        if self.screen == Screen::Locked {
            for c in clean.chars().filter(|c| c.is_ascii_digit()) {
                if self.pin_buffer.len() < 12 {
                    self.pin_buffer.push(c);
                }
            }
            return;
        }
        if let Some(Modal::Input { value, .. }) = &mut self.modal {
            value.push_str(clean);
        }
    }

    pub fn lock_now(&mut self) {
        if !self.auth.enabled {
            self.toast(ToastKind::Warn, "PIN lock is disabled. Set up a PIN in Account & PIN.");
            return;
        }
        let api = self.api.clone();
        tokio::spawn(async move {
            let _ = api.auth_lock().await;
        });
        self.auth.locked = true;
        self.pin_buffer.clear();
        self.lock_error = None;
        self.modal = None;
        self.screen = Screen::Locked;
    }

    pub async fn on_key(&mut self, key: KeyEvent) {
        if key.kind != KeyEventKind::Press {
            return;
        }
        self.last_activity = Instant::now();

        if key.code == KeyCode::Char('c') && key.modifiers.contains(KeyModifiers::CONTROL) {
            self.should_quit = true;
            return;
        }

        // Modal takes precedence
        if self.modal.is_some() {
            self.handle_modal_key(key).await;
            return;
        }

        match self.screen {
            Screen::Offline => self.handle_offline_key(key),
            Screen::Locked => self.handle_locked_key(key),
            Screen::ProfileDetail => self.handle_profile_detail_key(key),
            Screen::Main => self.handle_main_key(key),
        }
    }

    fn handle_offline_key(&mut self, key: KeyEvent) {
        match key.code {
            KeyCode::Char('q') | KeyCode::Esc => self.should_quit = true,
            KeyCode::Char('r') | KeyCode::Char('R') => {
                self.toast(ToastKind::Info, "Checking connection...");
                self.spawn_rebootstrap();
            }
            KeyCode::Enter | KeyCode::Char('s') | KeyCode::Char('S') => {
                if self.starting_daemon {
                    return;
                }
                self.starting_daemon = true;
                self.toast(ToastKind::Info, "Starting InstaLogger service...");
                let cfg = self.cfg.clone();
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
                tokio::spawn(async move {
                    let res = daemon::start_daemon(&cfg, &api, false)
                        .await
                        .map_err(|e| e.to_string());
                    let _ = tx.send(BgResult::DaemonStarted(res)).await;
                });
            }
            _ => {}
        }
    }

    fn handle_locked_key(&mut self, key: KeyEvent) {
        match key.code {
            KeyCode::Char('q') | KeyCode::Esc => self.should_quit = true,
            KeyCode::Backspace => {
                self.pin_buffer.pop();
                self.lock_error = None;
            }
            KeyCode::Char(c) if c.is_ascii_digit() => {
                if self.pin_buffer.len() < 12 {
                    self.pin_buffer.push(c);
                    self.lock_error = None;
                }
            }
            KeyCode::Enter => {
                if self.pin_buffer.len() < 4 {
                    self.lock_error = Some("PIN must be 4-12 digits".into());
                    return;
                }
                let pin = self.pin_buffer.clone();
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
                let lang = self.lang;
                tokio::spawn(async move {
                    match api.auth_unlock(&pin).await {
                        Ok(resp) => {
                            let _ = tx.send(BgResult::AuthUnlocked(resp)).await;
                        }
                        Err(ApiError::RateLimited) => {
                            let _ = tx
                                .send(BgResult::AuthFailed(tr(lang, Key::LockRateLimited).into()))
                                .await;
                        }
                        Err(_) => {
                            let _ = tx
                                .send(BgResult::AuthFailed(tr(lang, Key::LockWrongPin).into()))
                                .await;
                        }
                    }
                });
            }
            _ => {}
        }
    }

    fn handle_main_key(&mut self, key: KeyEvent) {
        // Global shortcuts
        if (key.code == KeyCode::Char('k') && key.modifiers.contains(KeyModifiers::CONTROL))
            || key.code == KeyCode::Char(':')
        {
            self.modal = Some(Modal::CommandPalette {
                query: String::new(),
                selected: 0,
            });
            return;
        }
        match key.code {
            KeyCode::Char('q') => {
                self.should_quit = true;
                return;
            }
            KeyCode::Char('?') => {
                self.modal = Some(Modal::Help);
                return;
            }
            KeyCode::Char('L') => {
                self.lock_now();
                return;
            }
            KeyCode::Char('i') => {
                self.show_inspector = !self.show_inspector;
                return;
            }
            KeyCode::Char('R') => {
                self.refresh_workspace(self.workspace);
                self.toast(ToastKind::Info, tr(self.lang, Key::Refresh));
                return;
            }
            KeyCode::Tab => {
                self.workspace = self.workspace.next();
                self.refresh_workspace(self.workspace);
                return;
            }
            KeyCode::BackTab => {
                self.workspace = self.workspace.prev();
                self.refresh_workspace(self.workspace);
                return;
            }
            KeyCode::Char(d @ '1'..='9') => {
                if let Some(ws) = Workspace::from_num((d as u8) - b'0') {
                    self.workspace = ws;
                    self.refresh_workspace(ws);
                    return;
                }
            }
            KeyCode::Char('0') => {
                if let Some(ws) = Workspace::from_num(10) {
                    self.workspace = ws;
                    self.refresh_workspace(ws);
                    return;
                }
            }
            _ => {}
        }

        match self.workspace {
            Workspace::Profiles => self.key_profiles(key),
            Workspace::Downloads => self.key_downloads(key),
            Workspace::Alerts => self.key_alerts(key),
            Workspace::Trackers => self.key_trackers(key),
            Workspace::Gateway => self.key_gateway(key),
            Workspace::Shield => self.key_shield(key),
            Workspace::Account => self.key_account(key),
            Workspace::Storage => self.key_storage(key),
            Workspace::Backup => self.key_backup(key),
            Workspace::System => self.key_system(key),
        }
    }

    fn key_profiles(&mut self, key: KeyEvent) {
        let len = self.filtered_targets().len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.targets_selected = (self.targets_selected + 1).min(len - 1);
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.targets_selected = self.targets_selected.saturating_sub(1);
            }
            KeyCode::Char('g') => self.targets_selected = 0,
            KeyCode::Char('G') => self.targets_selected = len.saturating_sub(1),
            KeyCode::Char('/') => {
                self.modal = Some(Modal::Input {
                    title: "Search Profiles".into(),
                    hint: "Filter by username or full name (empty to clear)".into(),
                    value: self.targets_filter.clone(),
                    masked: false,
                    action: InputAction::SearchList,
                });
            }
            KeyCode::Char('f') => {
                self.targets_status_filter = (self.targets_status_filter + 1) % 6;
                self.targets_selected = 0;
            }
            KeyCode::Enter => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    self.detail_tab = ProfileTab::Overview;
                    self.load_profile_detail(t);
                }
            }
            KeyCode::Char('a') => {
                self.modal = Some(Modal::Input {
                    title: "Add Profile".into(),
                    hint: "Enter Instagram username (without @)".into(),
                    value: String::new(),
                    masked: false,
                    action: InputAction::AddProfile,
                });
            }
            KeyCode::Char('d') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    self.modal = Some(Modal::Confirm {
                        title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                        message: format!("Stop monitoring and remove @{}?", t.username),
                        action: ConfirmAction::DeleteTarget {
                            id: t.id,
                            username: t.username,
                        },
                    });
                }
            }
            KeyCode::Char('c') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    self.toast(ToastKind::Info, format!("Checking @{}...", t.username));
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        match api.check_target_now(&t.id).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Checked @{}", t.username))).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Char('s') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        match api.sync_target_media(&t.id).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Media sync started for @{}", t.username))).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Downloads)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Char('p') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    let next = if t.status == "paused" { "active" } else { "paused" };
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.set_target_status(&t.id, next).await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("@{} -> {}", t.username, next))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        }
                    });
                }
            }
            KeyCode::Char('t') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    let next = !t.turbo_mode;
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.set_target_turbo(&t.id, next).await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("@{} turbo: {}", t.username, if next { "ON" } else { "OFF" }))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        }
                    });
                }
            }
            _ => {}
        }
    }

    fn key_downloads(&mut self, key: KeyEvent) {
        let len = self.filtered_downloads().len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.downloads_selected = (self.downloads_selected + 1).min(len - 1);
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.downloads_selected = self.downloads_selected.saturating_sub(1);
            }
            KeyCode::Char('f') => {
                self.download_filter = self.download_filter.next();
                self.downloads_selected = 0;
            }
            KeyCode::Char('p') => {
                if let Some(item) = self.filtered_downloads().get(self.downloads_selected).copied().cloned() {
                    let path = if item.status == "paused" {
                        format!("/api/downloads/{}/resume", item.id)
                    } else {
                        format!("/api/downloads/{}/pause", item.id)
                    };
                    self.spawn_download_action(path, "Updated download state");
                }
            }
            KeyCode::Char('P') => {
                let path = if self.downloads.summary.paused_all {
                    "/api/downloads/resume-all"
                } else {
                    "/api/downloads/pause-all"
                };
                self.spawn_download_action(path.into(), if self.downloads.summary.paused_all { "Resumed all downloads" } else { "Paused all downloads" });
            }
            KeyCode::Char('r') => {
                if let Some(item) = self.filtered_downloads().get(self.downloads_selected).copied().cloned() {
                    self.spawn_download_action(format!("/api/downloads/{}/retry", item.id), "Download re-queued");
                }
            }
            KeyCode::Char('x') => {
                if let Some(item) = self.filtered_downloads().get(self.downloads_selected).copied().cloned() {
                    self.spawn_download_action(format!("/api/downloads/{}/cancel", item.id), "Download cancelled");
                }
            }
            KeyCode::Char('c') => {
                self.spawn_download_action("/api/downloads/clear-completed".into(), "Cleared completed downloads");
            }
            KeyCode::Char('+') | KeyCode::Char('=') => {
                let next = (self.downloads.summary.workers as i64 + 1).clamp(1, 10);
                self.spawn_update_setting("download_workers", json!(next), format!("Workers: {}", next));
            }
            KeyCode::Char('-') => {
                let next = (self.downloads.summary.workers as i64 - 1).clamp(1, 10);
                self.spawn_update_setting("download_workers", json!(next), format!("Workers: {}", next));
            }
            _ => {}
        }
    }

    pub(super) fn spawn_download_action(&self, path: String, ok_msg: &str) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        let msg = ok_msg.to_string();
        tokio::spawn(async move {
            match api.download_action(&path).await {
                Ok(_) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Ok, msg)).await;
                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Downloads)).await;
                }
                Err(e) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                }
            }
        });
    }

    fn key_alerts(&mut self, key: KeyEvent) {
        if key.code == KeyCode::Char('g') {
            self.notif_rules_mode = !self.notif_rules_mode;
            return;
        }
        if self.notif_rules_mode {
            let len = self.notif_rules.len();
            match key.code {
                KeyCode::Down | KeyCode::Char('j') => {
                    if len > 0 {
                        self.rules_selected = (self.rules_selected + 1).min(len - 1);
                    }
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.rules_selected = self.rules_selected.saturating_sub(1);
                }
                KeyCode::Char(' ') => self.toggle_rule_field(0),
                KeyCode::Char('p') => self.toggle_rule_field(1),
                KeyCode::Char('b') => self.toggle_rule_field(2),
                KeyCode::Char('v') => self.toggle_rule_field(3),
                KeyCode::Char('m') => self.toggle_rule_field(4),
                KeyCode::Char('s') => self.toggle_rule_field(5),
                KeyCode::Char('f') => self.toggle_rule_field(6),
                KeyCode::Char('h') => {
                    if let Some(r) = self.notif_rules.get(self.rules_selected).cloned() {
                        let cur = match (&r.quiet_start, &r.quiet_end) {
                            (Some(a), Some(b)) => format!("{}-{}", a, b),
                            _ => String::new(),
                        };
                        self.modal = Some(Modal::Input {
                            title: "Quiet Hours".into(),
                            hint: "Format HH:MM-HH:MM (e.g. 23:00-07:00), or empty to clear".into(),
                            value: cur,
                            masked: false,
                            action: InputAction::EditQuietHours(r.scope_key),
                        });
                    }
                }
                _ => {}
            }
            return;
        }

        let len = self.filtered_notifications().len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.notif_selected = (self.notif_selected + 1).min(len - 1);
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.notif_selected = self.notif_selected.saturating_sub(1);
            }
            KeyCode::Char('u') => {
                self.notif_unread_only = !self.notif_unread_only;
                self.notif_selected = 0;
            }
            KeyCode::Char('m') | KeyCode::Enter => {
                if let Some(n) = self.filtered_notifications().get(self.notif_selected).copied().cloned() {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.mark_notification_read(n.id).await.is_ok() {
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                        }
                    });
                }
            }
            KeyCode::Char('M') => {
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
                tokio::spawn(async move {
                    if api.mark_all_notifications_read().await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "All alerts marked read".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                    }
                });
            }
            KeyCode::Char('d') => {
                if let Some(n) = self.filtered_notifications().get(self.notif_selected).copied().cloned() {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.delete_notification(n.id).await.is_ok() {
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                        }
                    });
                }
            }
            KeyCode::Char('C') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                    message: "Clear all notifications?".into(),
                    action: ConfirmAction::ClearNotifications,
                });
            }
            _ => {}
        }
    }

    fn toggle_rule_field(&mut self, field: usize) {
        let Some(mut rule) = self.notif_rules.get(self.rules_selected).cloned() else {
            return;
        };
        match field {
            0 => rule.enabled = !rule.enabled,
            1 => rule.privacy_change = !rule.privacy_change,
            2 => rule.bio_change = !rule.bio_change,
            3 => rule.avatar_change = !rule.avatar_change,
            4 => {
                rule.post_count_change = !rule.post_count_change;
                rule.post_vanished = rule.post_count_change;
            }
            5 => rule.story_added = !rule.story_added,
            6 => {
                rule.followers_change = !rule.followers_change;
                rule.following_change = rule.followers_change;
            }
            _ => {}
        }
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            if api.upsert_notification_rule(&rule).await.is_ok() {
                let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Rule updated".into())).await;
                let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
            }
        });
    }

    fn key_trackers(&mut self, key: KeyEvent) {
        let len = self.trackers.len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.trackers_selected = (self.trackers_selected + 1).min(len - 1);
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.trackers_selected = self.trackers_selected.saturating_sub(1);
            }
            KeyCode::Char('a') => {
                self.modal = Some(Modal::Input {
                    title: "Add Comment Tracker".into(),
                    hint: "Commenter username (optional: username | note)".into(),
                    value: String::new(),
                    masked: false,
                    action: InputAction::AddTracker,
                });
            }
            KeyCode::Char(' ') => {
                if let Some(tr_item) = self.trackers.get(self.trackers_selected).cloned() {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    let next = !tr_item.enabled;
                    tokio::spawn(async move {
                        if api.toggle_comment_tracker(tr_item.id, next).await.is_ok() {
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Trackers)).await;
                        }
                    });
                }
            }
            KeyCode::Char('d') => {
                if let Some(tr_item) = self.trackers.get(self.trackers_selected).cloned() {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.delete_comment_tracker(tr_item.id).await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Tracker removed".into())).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Trackers)).await;
                        }
                    });
                }
            }
            _ => {}
        }
    }

    fn key_gateway(&mut self, key: KeyEvent) {
        let len = self.gateway.keys.len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.gateway_selected = (self.gateway_selected + 1).min(len - 1);
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.gateway_selected = self.gateway_selected.saturating_sub(1);
            }
            KeyCode::Char('a') => {
                self.modal = Some(Modal::Input {
                    title: "Add Cloud API Key".into(),
                    hint: "Paste API key (masked input)".into(),
                    value: String::new(),
                    masked: true,
                    action: InputAction::AddGatewayKey,
                });
            }
            KeyCode::Char('m') => {
                let next = match self.gateway.mode.as_str() {
                    "off" => "fallback",
                    "fallback" => "priority",
                    _ => "off",
                };
                self.spawn_gateway_update(json!({ "mode": next }), format!("Routing mode: {}", next));
            }
            KeyCode::Char('u') => {
                self.modal = Some(Modal::Input {
                    title: "Gateway Endpoint URL".into(),
                    hint: "HTTPS URL (or empty to restore default)".into(),
                    value: self.gateway.base_url.clone(),
                    masked: false,
                    action: InputAction::EditGatewayUrl,
                });
            }
            KeyCode::Char(' ') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    self.spawn_gateway_update(json!({ "toggle_pause_key_id": k.id }), format!("Toggled {}", k.label));
                }
            }
            KeyCode::Char('p') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    let next = match k.plan.as_str() {
                        "free" => "pro",
                        "pro" => "ultra",
                        "ultra" => "mega",
                        _ => "free",
                    };
                    self.spawn_gateway_update(
                        json!({ "update_key_plan": { "id": k.id, "plan": next } }),
                        format!("{} plan -> {}", k.label, next),
                    );
                }
            }
            KeyCode::Char('z') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    self.spawn_gateway_update(json!({ "reset_key_id": k.id }), format!("Reset quota for {}", k.label));
                }
            }
            KeyCode::Char('Z') => {
                self.spawn_gateway_update(json!({ "reset_usage": true }), "Reset all key quotas".into());
            }
            KeyCode::Char('d') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    self.modal = Some(Modal::Confirm {
                        title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                        message: format!("Remove API key {} ({})?", k.label, k.key_masked),
                        action: ConfirmAction::DeleteGatewayKey(k.id),
                    });
                }
            }
            KeyCode::Char('t') => {
                self.toast(ToastKind::Info, "Testing Cloud API connection...");
                let key_id = self.gateway.keys.get(self.gateway_selected).map(|k| k.id.clone());
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
                tokio::spawn(async move {
                    match api.test_gateway(None, key_id.as_deref()).await {
                        Ok((rep, gw)) => {
                            let _ = tx.send(BgResult::GatewayTested(rep, gw)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            // Feature scope toggles: S(stories), C(comments), P(profiles), O(posts), A(audience)
            KeyCode::Char('S') => {
                let v = !self.gateway.features.stories;
                self.spawn_gateway_update(json!({ "features": { "stories": v } }), format!("Stories scope: {}", if v { "ON" } else { "OFF" }));
            }
            KeyCode::Char('C') => {
                let v = !self.gateway.features.comments;
                self.spawn_gateway_update(json!({ "features": { "comments": v } }), format!("Comments scope: {}", if v { "ON" } else { "OFF" }));
            }
            KeyCode::Char('P') => {
                let v = !self.gateway.features.profiles;
                self.spawn_gateway_update(json!({ "features": { "profiles": v } }), format!("Profiles scope: {}", if v { "ON" } else { "OFF" }));
            }
            KeyCode::Char('O') => {
                let v = !self.gateway.features.posts;
                self.spawn_gateway_update(json!({ "features": { "posts": v } }), format!("Posts scope: {}", if v { "ON" } else { "OFF" }));
            }
            KeyCode::Char('A') => {
                let v = !self.gateway.features.audience;
                self.spawn_gateway_update(json!({ "features": { "audience": v } }), format!("Audience scope: {}", if v { "ON" } else { "OFF" }));
            }
            _ => {}
        }
    }

    fn spawn_gateway_update(&self, payload: serde_json::Value, ok_msg: String) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            match api.update_gateway(payload).await {
                Ok(gw) => {
                    let _ = tx.send(BgResult::Gateway(gw)).await;
                    let _ = tx.send(BgResult::Toast(ToastKind::Ok, ok_msg)).await;
                }
                Err(e) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                }
            }
        });
    }

    fn key_shield(&mut self, key: KeyEvent) {
        let len = self.shield.proxies.len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.shield_selected = (self.shield_selected + 1).min(len - 1);
                }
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
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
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
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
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
                let msg = format!(
                    "Kill-Switch: {}",
                    if cfg.kill_switch_enabled { "ON" } else { "OFF" }
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('o') => {
                let mut cfg = self.shield.config.clone();
                cfg.auto_rotate_on_rate_limit = !cfg.auto_rotate_on_rate_limit;
                let msg = format!(
                    "Auto-Rotate: {}",
                    if cfg.auto_rotate_on_rate_limit { "ON" } else { "OFF" }
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('y') => {
                let mut cfg = self.shield.config.clone();
                cfg.sticky_session_protection = !cfg.sticky_session_protection;
                let msg = format!(
                    "Sticky Session: {}",
                    if cfg.sticky_session_protection { "ON" } else { "OFF" }
                );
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
                let msg = format!(
                    "API via Shield: {}",
                    if cfg.routing_scope.instagram_api { "ON" } else { "OFF" }
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('W') => {
                let mut cfg = self.shield.config.clone();
                cfg.routing_scope.webview = !cfg.routing_scope.webview;
                let msg = format!(
                    "Web via Shield: {}",
                    if cfg.routing_scope.webview { "ON" } else { "OFF" }
                );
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
                        self.shield.config.external_tor_host,
                        self.shield.config.external_tor_port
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
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
                tokio::spawn(async move {
                    let res = if tor_running {
                        api.stop_network_tor().await
                    } else {
                        api.start_network_tor().await
                    };
                    match res {
                        Ok(st) => {
                            let tor_err = if !tor_running && st.tor.state == "error" {
                                Some(
                                    st.tor
                                        .error_message
                                        .clone()
                                        .filter(|s| !s.trim().is_empty())
                                        .unwrap_or_else(|| st.tor.summary.clone()),
                                )
                            } else {
                                None
                            };
                            let _ = tx.send(BgResult::Shield(st)).await;
                            if let Some(err_msg) = tor_err {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, err_msg)).await;
                            } else {
                                let _ = tx
                                    .send(BgResult::Toast(
                                        ToastKind::Ok,
                                        if tor_running { "Tor stopped" } else { "Tor start requested" }.into(),
                                    ))
                                    .await;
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
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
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
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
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
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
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

    pub(super) fn spawn_shield_config(&self, cfg: NetworkShieldConfig, ok_msg: String) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            match api.update_network_config(&cfg).await {
                Ok(st) => {
                    let _ = tx.send(BgResult::Shield(st)).await;
                    let _ = tx.send(BgResult::Toast(ToastKind::Ok, ok_msg)).await;
                }
                Err(e) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                }
            }
        });
    }

    fn key_account(&mut self, key: KeyEvent) {
        match key.code {
            KeyCode::Char('s') => {
                self.modal = Some(Modal::Input {
                    title: "Link Instagram Session".into(),
                    hint: "Paste session cookie JSON or Cookie header (masked)".into(),
                    value: String::new(),
                    masked: true,
                    action: InputAction::SetSessionCookie,
                });
            }
            KeyCode::Char('x') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                    message: "Unlink saved Instagram session cookie?".into(),
                    action: ConfirmAction::ClearSession,
                });
            }
            KeyCode::Char('p') => {
                if self.auth.enabled {
                    self.modal = Some(Modal::Input {
                        title: "Change PIN (Step 1/2)".into(),
                        hint: "Enter current PIN".into(),
                        value: String::new(),
                        masked: true,
                        action: InputAction::SetupPin { step_current: None },
                    });
                } else {
                    self.modal = Some(Modal::Input {
                        title: "Enable PIN Lock".into(),
                        hint: "Enter new 4-12 digit PIN".into(),
                        value: String::new(),
                        masked: true,
                        action: InputAction::SetupPin {
                            step_current: Some(String::new()),
                        },
                    });
                }
            }
            KeyCode::Char('t') => {
                self.modal = Some(Modal::Input {
                    title: "Auto-Lock Timeout".into(),
                    hint: "Minutes of inactivity before lock (1-1440)".into(),
                    value: self.auth.timeout_minutes.to_string(),
                    masked: false,
                    action: InputAction::SetPinTimeout,
                });
            }
            KeyCode::Char('d') if self.auth.enabled => {
                self.modal = Some(Modal::Input {
                    title: "Disable PIN Lock".into(),
                    hint: "Enter current PIN to disable lock".into(),
                    value: String::new(),
                    masked: true,
                    action: InputAction::DisablePin,
                });
            }
            _ => {}
        }
    }

    fn key_storage(&mut self, key: KeyEvent) {
        let len = self.storage.targets.len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                if len > 0 {
                    self.storage_selected = (self.storage_selected + 1).min(len - 1);
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.storage_selected = self.storage_selected.saturating_sub(1);
            }
            KeyCode::Char('z') => {
                if let Some(t) = self.storage.targets.get(self.storage_selected).cloned() {
                    let fname = format!("instalogger_{}.zip", t.username);
                    self.prompt_or_run_export(
                        format!("Export ZIP · @{}", t.username),
                        &fname,
                        InputAction::ExportZipPath {
                            target_id: t.target_id,
                            username: t.username,
                        },
                    );
                }
            }
            KeyCode::Char('l') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                    message: "Clear runtime & diagnostic log files?".into(),
                    action: ConfirmAction::CleanupStorage {
                        scope: "logs".into(),
                        target_id: None,
                    },
                });
            }
            KeyCode::Char('o') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                    message: "Remove orphan archive folders?".into(),
                    action: ConfirmAction::CleanupStorage {
                        scope: "orphans".into(),
                        target_id: None,
                    },
                });
            }
            KeyCode::Char('c') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                    message: "Clear repost cache?".into(),
                    action: ConfirmAction::ClearRepostCache,
                });
            }
            KeyCode::Char('m') => {
                if let Some(t) = self.storage.targets.get(self.storage_selected).cloned() {
                    self.modal = Some(Modal::Confirm {
                        title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                        message: format!("Clear all archived media for @{}?", t.username),
                        action: ConfirmAction::CleanupStorage {
                            scope: "target_media".into(),
                            target_id: Some(t.target_id),
                        },
                    });
                }
            }
            _ => {}
        }
    }

    fn key_backup(&mut self, key: KeyEvent) {
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                self.backup_cursor = (self.backup_cursor + 1).min(4);
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.backup_cursor = self.backup_cursor.saturating_sub(1);
            }
            KeyCode::Enter => {
                let stamp = chrono::Utc::now().format("%Y%m%d-%H%M");
                match self.backup_cursor {
                    0 => {
                        let fname = format!("instalogger-backup-{}.json", stamp);
                        self.prompt_or_run_export(
                            "Export Full Backup (JSON)".into(),
                            &fname,
                            InputAction::ExportBackupPath {
                                format: "json".into(),
                                scope: "full".into(),
                                include_secrets: false,
                            },
                        );
                    }
                    1 => {
                        let fname = format!("instalogger-targets-{}.json", stamp);
                        self.prompt_or_run_export(
                            "Export Profiles Only (JSON)".into(),
                            &fname,
                            InputAction::ExportBackupPath {
                                format: "json".into(),
                                scope: "targets".into(),
                                include_secrets: false,
                            },
                        );
                    }
                    2 => {
                        let fname = format!("instalogger-targets-{}.csv", stamp);
                        self.prompt_or_run_export(
                            "Export Profiles (CSV)".into(),
                            &fname,
                            InputAction::ExportBackupPath {
                                format: "csv".into(),
                                scope: "targets".into(),
                                include_secrets: false,
                            },
                        );
                    }
                    3 => {
                        self.modal = Some(Modal::Input {
                            title: "Restore Backup (Merge)".into(),
                            hint: "Path to .json or .csv backup file".into(),
                            value: String::new(),
                            masked: false,
                            action: InputAction::ImportBackupPath {
                                conflict_mode: "merge".into(),
                            },
                        });
                    }
                    _ => {
                        self.modal = Some(Modal::Input {
                            title: "Restore Backup (Skip Existing)".into(),
                            hint: "Path to .json or .csv backup file".into(),
                            value: String::new(),
                            masked: false,
                            action: InputAction::ImportBackupPath {
                                conflict_mode: "skip".into(),
                            },
                        });
                    }
                }
            }
            _ => {}
        }
    }

    fn key_system(&mut self, key: KeyEvent) {
        if key.code == KeyCode::Char('s') && self.system_tab != SystemTab::Logs {
            self.system_tab = self.system_tab.next();
            self.refresh_workspace(Workspace::System);
            return;
        }
        if key.code == KeyCode::Right || key.code == KeyCode::Left {
            self.system_tab = self.system_tab.next();
            self.refresh_workspace(Workspace::System);
            return;
        }

        match self.system_tab {
            SystemTab::Settings => match key.code {
                KeyCode::Down | KeyCode::Char('j') => {
                    self.settings_selected = (self.settings_selected + 1).min(23);
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.settings_selected = self.settings_selected.saturating_sub(1);
                }
                KeyCode::Enter | KeyCode::Char(' ') => self.toggle_selected_setting(),
                _ => {}
            },
            SystemTab::Logs => {
                let len = self.logs.len();
                match key.code {
                    KeyCode::Down | KeyCode::Char('j') => {
                        if len > 0 {
                            self.logs_selected = (self.logs_selected + 1).min(len - 1);
                            self.logs_follow = self.logs_selected + 1 >= len;
                        }
                    }
                    KeyCode::Up | KeyCode::Char('k') => {
                        self.logs_selected = self.logs_selected.saturating_sub(1);
                        self.logs_follow = false;
                    }
                    KeyCode::Char('g') | KeyCode::Home => {
                        self.logs_selected = 0;
                        self.logs_follow = false;
                    }
                    KeyCode::Char('G') | KeyCode::End => {
                        if len > 0 {
                            self.logs_selected = len - 1;
                            self.logs_follow = true;
                        }
                    }
                    KeyCode::Char('/') => {
                        self.modal = Some(Modal::Input {
                            title: "Search Logs".into(),
                            hint: "Filter diagnostic logs by tag or message (empty to clear)".into(),
                            value: self.logs_search.clone(),
                            masked: false,
                            action: InputAction::SearchLogs,
                        });
                    }
                    KeyCode::Enter => {
                        if let Some(entry) = self.logs.get(self.logs_selected) {
                            let lines = vec![
                                format!("Timestamp: {}", entry.timestamp),
                                format!("Level:     [{}]", entry.level),
                                format!("Tag:       {}", entry.tag),
                                String::new(),
                                "Message:".to_string(),
                                entry.message.clone(),
                            ];
                            self.modal = Some(Modal::DetailViewer {
                                title: format!("Log Entry · [{}] {}", entry.level, entry.tag),
                                lines,
                                scroll: 0,
                            });
                        }
                    }
                    KeyCode::Char('e') => {
                        self.prompt_or_run_export(
                            "Export Logs (.txt or .json)".into(),
                            "instalogger_logs.txt",
                            InputAction::ExportLogsPath,
                        );
                    }
                    KeyCode::Char('f') => {
                        self.logs_follow = !self.logs_follow;
                        if self.logs_follow && len > 0 {
                            self.logs_selected = len - 1;
                        }
                    }
                    KeyCode::Char('l') => {
                        self.logs_problems_only = false;
                        self.logs_level = match self.logs_level.as_deref() {
                            None => Some("I".into()),
                            Some("I") => Some("W".into()),
                            Some("W") => Some("E".into()),
                            Some("E") => Some("D".into()),
                            _ => None,
                        };
                        self.refresh_workspace(Workspace::System);
                    }
                    KeyCode::Char('n') => {
                        self.logs_network_only = !self.logs_network_only;
                        self.logs_selected = 0;
                        self.refresh_workspace(Workspace::System);
                    }
                    KeyCode::Char('w') => {
                        self.logs_problems_only = !self.logs_problems_only;
                        if self.logs_problems_only {
                            self.logs_level = None;
                        }
                        self.logs_selected = 0;
                        self.refresh_workspace(Workspace::System);
                    }
                    KeyCode::Char('C') => {
                        self.modal = Some(Modal::Confirm {
                            title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                            message: "Clear all diagnostic logs?".into(),
                            action: ConfirmAction::ClearLogs,
                        });
                    }
                    _ => {}
                }
            }
            SystemTab::Daemon => match key.code {
                KeyCode::Char('u') => {
                    self.toast(ToastKind::Info, "Checking GitHub releases...");
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        match api.check_updates(true).await {
                            Ok(info) => {
                                let _ = tx.send(BgResult::UpdateCheck(info)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
                KeyCode::Char('r') => {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.reset_providers().await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Download engine cooldowns reset".into())).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::System)).await;
                        }
                    });
                }
                KeyCode::Char('d') => {
                    self.restart_daemon_bg();
                }
                _ => {}
            },
        }
    }

    fn toggle_selected_setting(&mut self) {
        let s = self.settings.clone();
        match self.settings_selected {
            0 => {
                let next = match s.archiver_speed_preset.as_str() {
                    "ECO" => "BALANCED",
                    "BALANCED" => "FAST",
                    "FAST" => "TURBO",
                    _ => "ECO",
                };
                self.spawn_update_setting("archiver_speed_preset", json!(next), format!("Speed preset: {}", next));
            }
            1 => {
                let next = if s.download_workers >= 10 { 1 } else { s.download_workers + 1 };
                self.spawn_update_setting("download_workers", json!(next), format!("Workers: {}", next));
            }
            2 => {
                self.modal = Some(Modal::Input {
                    title: tr(self.lang, Key::SetMaxPostsLimit).into(),
                    hint: "0 = unlimited, or 10..10000".into(),
                    value: s.max_posts_sync_limit.to_string(),
                    masked: false,
                    action: InputAction::EditMaxPostsLimit,
                });
            }
            3 => {
                let next = !s.auto_download_media;
                self.spawn_update_setting("auto_download_media", json!(next), format!("Auto download: {}", if next { "ON" } else { "OFF" }));
            }
            4 => {
                let next = match s.yt_dlp_quality.as_str() {
                    "BEST" => "HD_1080",
                    "HD_1080" => "HD_720",
                    "HD_720" => "DATA_SAVER",
                    _ => "BEST",
                };
                self.spawn_update_setting("yt_dlp_quality", json!(next), format!("Video quality: {}", next));
            }
            5 => {
                let next = !s.yt_dlp_enabled;
                self.spawn_update_setting("yt_dlp_enabled", json!(next), format!("Video engine: {}", if next { "ON" } else { "OFF" }));
            }
            6 => {
                let next = if s.comment_archive_concurrency >= 8 { 1 } else { s.comment_archive_concurrency.max(0) + 1 };
                self.spawn_update_setting("comment_archive_concurrency", json!(next), format!("Comment workers: {}", next));
            }
            7 => {
                self.modal = Some(Modal::Input {
                    title: tr(self.lang, Key::SetCommentMaxPerPost).into(),
                    hint: "0 = unlimited, or 50..50000".into(),
                    value: s.comment_archive_max_per_post.to_string(),
                    masked: false,
                    action: InputAction::EditCommentMaxPerPost,
                });
            }
            8 => {
                let next = match s.pool_mode.as_str() {
                    "OFF" => "FIXED_COUNT",
                    "FIXED_COUNT" => "PERCENTAGE",
                    "PERCENTAGE" => "AUTO_ADAPTIVE",
                    _ => "OFF",
                };
                self.spawn_update_setting("pool_mode", json!(next), format!("Follower pool: {}", next));
            }
            9 => {
                self.modal = Some(Modal::Input {
                    title: tr(self.lang, Key::SetPoolDigest).into(),
                    hint: "Minutes (5..1440)".into(),
                    value: s.pool_digest_minutes.to_string(),
                    masked: false,
                    action: InputAction::EditPoolDigest,
                });
            }
            10 => {
                self.modal = Some(Modal::Input {
                    title: tr(self.lang, Key::SetPoolCooldown).into(),
                    hint: "Minutes (1..1440)".into(),
                    value: s.pool_cooldown_minutes.to_string(),
                    masked: false,
                    action: InputAction::EditPoolCooldown,
                });
            }
            11 => {
                let next = !s.pool_anti_flicker;
                self.spawn_update_setting("pool_anti_flicker", json!(next), format!("Anti-flicker: {}", if next { "ON" } else { "OFF" }));
            }
            12 => {
                let next = !s.list_completeness_guard;
                self.spawn_update_setting("list_completeness_guard", json!(next), format!("Completeness guard: {}", if next { "ON" } else { "OFF" }));
            }
            13 => {
                let next = !s.reposts_enabled;
                self.spawn_update_setting("reposts_enabled", json!(next), format!("Reposts: {}", if next { "ON" } else { "OFF" }));
            }
            14 => {
                let next = !s.reposts_cache_on_open;
                self.spawn_update_setting("reposts_cache_on_open", json!(next), format!("Cache reposts on open: {}", if next { "ON" } else { "OFF" }));
            }
            15 => {
                self.modal = Some(Modal::Input {
                    title: tr(self.lang, Key::SetLogMaxEntries).into(),
                    hint: "0 = unlimited, or 100..50000".into(),
                    value: s.log_max_entries.to_string(),
                    masked: false,
                    action: InputAction::EditLogMaxEntries,
                });
            }
            16 => {
                let next = match s.log_min_level.as_str() {
                    "D" => "I",
                    "I" => "W",
                    "W" => "E",
                    _ => "D",
                };
                self.spawn_update_setting("log_min_level", json!(next), format!("Log min level: {}", next));
            }
            17 => {
                let next = !s.enable_termux_api;
                self.spawn_update_setting("enable_termux_api", json!(next), format!("Termux notifications: {}", if next { "ON" } else { "OFF" }));
            }
            18 => {
                self.modal = Some(Modal::Input {
                    title: tr(self.lang, Key::SetTelegramToken).into(),
                    hint: "BotFather token (masked)".into(),
                    value: String::new(),
                    masked: true,
                    action: InputAction::EditTelegramToken,
                });
            }
            19 => {
                self.modal = Some(Modal::Input {
                    title: tr(self.lang, Key::SetTelegramChatId).into(),
                    hint: "Telegram chat ID".into(),
                    value: s.telegram_chat_id,
                    masked: false,
                    action: InputAction::EditTelegramChatId,
                });
            }
            20 => {
                self.lang = self.lang.next();
                self.cfg.language = self.lang.code().to_string();
                let _ = self.cfg.save();
                self.spawn_update_setting(
                    "notification_language",
                    json!(self.lang.code()),
                    format!("{}: {}", tr(self.lang, Key::SetLanguage), self.lang.code().to_uppercase()),
                );
            }
            21 => {
                self.cfg.theme = self.cfg.theme.next();
                self.caps.polarity = self.cfg.theme;
                self.palette = self.caps.palette();
                let _ = self.cfg.save();
                self.toast(ToastKind::Ok, format!("{}: {}", tr(self.lang, Key::SetTheme), self.cfg.theme.as_str()));
            }
            22 => {
                self.modal = Some(Modal::Input {
                    title: tr(self.lang, Key::SetExportDir).into(),
                    hint: "Default folder for exports (e.g. /sdcard/Download, empty = current dir)".into(),
                    value: self.cfg.default_export_dir.clone(),
                    masked: false,
                    action: InputAction::EditExportDir,
                });
            }
            _ => {
                self.cfg.ask_export_path = !self.cfg.ask_export_path;
                let _ = self.cfg.save();
                let st_lbl = if self.cfg.ask_export_path {
                    tr(self.lang, Key::Enabled)
                } else {
                    tr(self.lang, Key::Disabled)
                };
                self.toast(
                    ToastKind::Ok,
                    format!("{}: {}", tr(self.lang, Key::SetAskExportPath), st_lbl),
                );
            }
        }
    }

    pub(super) fn spawn_update_setting(&self, key: &str, val: serde_json::Value, ok_msg: String) {
        let mut map = serde_json::Map::new();
        map.insert(key.to_string(), val);
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            match api.update_settings(serde_json::Value::Object(map)).await {
                Ok(_) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Ok, ok_msg)).await;
                    let _ = tx.send(BgResult::NeedRefresh(Workspace::System)).await;
                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Downloads)).await;
                }
                Err(e) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                }
            }
        });
    }

    pub(super) fn restart_daemon_bg(&mut self) {
        self.toast(ToastKind::Info, "Restarting background service...");
        let cfg = self.cfg.clone();
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            let _ = daemon::stop_daemon(&cfg).await;
            let res = daemon::start_daemon(&cfg, &api, false)
                .await
                .map_err(|e| e.to_string());
            let _ = tx.send(BgResult::DaemonStarted(res)).await;
        });
    }

}
