use crossterm::event::{KeyCode, KeyEvent, KeyModifiers};
use serde_json::json;

use crate::i18n::{tr, Key};

use super::super::{
    nav_list, App, BgResult, ConfirmAction, InputAction, Modal, ProfileTab, ToastKind, Workspace,
};

impl App {
    pub(super) fn key_profiles(&mut self, key: KeyEvent) {
        let len = self.filtered_targets().len();
        if nav_list(&mut self.targets_selected, len, key.code) {
            return;
        }
        match key.code {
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
            KeyCode::Char('v') | KeyCode::Char('C') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    self.open_account_card(t, false);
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
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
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
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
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
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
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
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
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

    pub(super) fn key_downloads(&mut self, key: KeyEvent) {
        let len = self.filtered_downloads().len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                self.downloads_selected = (self.downloads_selected + 1).min(len - 1);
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
                let (path, msg) = if self.downloads.summary.paused_all {
                    ("/api/downloads/resume-all", "Resumed all downloads")
                } else {
                    ("/api/downloads/pause-all", "Paused all downloads")
                };
                self.spawn_download_action(path.into(), msg);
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

    pub(super) fn key_alerts(&mut self, key: KeyEvent) {
        if key.code == KeyCode::Char('g') {
            self.notif_rules_mode = !self.notif_rules_mode;
            return;
        }
        if self.notif_rules_mode {
            let len = self.notif_rules.len();
            match key.code {
                KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                    self.rules_selected = (self.rules_selected + 1).min(len - 1);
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
            KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                self.notif_selected = (self.notif_selected + 1).min(len - 1);
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.notif_selected = self.notif_selected.saturating_sub(1);
            }
            KeyCode::Char('u') => {
                self.notif_unread_only = !self.notif_unread_only;
                self.notif_selected = 0;
            }
            KeyCode::Char('M') | KeyCode::Char('a')
                if !key.modifiers.contains(KeyModifiers::CONTROL) =>
            {
                self.mark_all_alerts_read();
            }
            KeyCode::Char('m') if key.modifiers.contains(KeyModifiers::SHIFT) => {
                self.mark_all_alerts_read();
            }
            KeyCode::Enter | KeyCode::Char('o') => {
                if let Some(n) = self.filtered_notifications().get(self.notif_selected).copied().cloned() {
                    self.open_notification_interactive(n);
                }
            }
            KeyCode::Char('m') => {
                if let Some(n) = self.filtered_notifications().get(self.notif_selected).copied().cloned() {
                    if let Some(item) = self.notifications.notifications.iter_mut().find(|x| x.id == n.id) {
                        if !item.is_read {
                            item.is_read = true;
                            self.notifications.unread_count = self.notifications.unread_count.saturating_sub(1);
                        }
                    }
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        match api.mark_notification_read(n.id).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, format!("Failed: {}", e))).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Char('d') => {
                if let Some(n) = self.filtered_notifications().get(self.notif_selected).copied().cloned() {
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        match api.delete_notification(n.id).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, format!("Delete failed: {}", e))).await;
                            }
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
            KeyCode::Char('c') if key.modifiers.contains(KeyModifiers::SHIFT) => {
                self.modal = Some(Modal::Confirm {
                    title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                    message: "Clear all notifications?".into(),
                    action: ConfirmAction::ClearNotifications,
                });
            }
            _ => {}
        }
    }

    fn mark_all_alerts_read(&mut self) {
        for item in &mut self.notifications.notifications {
            item.is_read = true;
        }
        self.notifications.unread_count = 0;
        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
        tokio::spawn(async move {
            match api.mark_all_notifications_read().await {
                Ok(_) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Ok, "All alerts marked read".into())).await;
                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                }
                Err(e) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Err, format!("Mark all read failed: {}", e))).await;
                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                }
            }
        });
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
        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
        tokio::spawn(async move {
            if api.upsert_notification_rule(&rule).await.is_ok() {
                let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Rule updated".into())).await;
                let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
            }
        });
    }

    pub(super) fn key_trackers(&mut self, key: KeyEvent) {
        let len = self.trackers.len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                self.trackers_selected = (self.trackers_selected + 1).min(len - 1);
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
                if let Some(item) = self.trackers.get(self.trackers_selected).cloned() {
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        if api.toggle_comment_tracker(item.id, !item.enabled).await.is_ok() {
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Trackers)).await;
                        }
                    });
                }
            }
            KeyCode::Char('d') => {
                if let Some(item) = self.trackers.get(self.trackers_selected).cloned() {
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        if api.delete_comment_tracker(item.id).await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Tracker removed".into())).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Trackers)).await;
                        }
                    });
                }
            }
            _ => {}
        }
    }

    pub(super) fn key_gateway(&mut self, key: KeyEvent) {
        let len = self.gateway.keys.len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                self.gateway_selected = (self.gateway_selected + 1).min(len - 1);
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.gateway_selected = self.gateway_selected.saturating_sub(1);
            }
            KeyCode::Char('a') => {
                self.modal = Some(Modal::Input {
                    title: "Add Cloud API Key".into(),
                    hint: "Paste API key (auto-detects prefix, or provider:key e.g. apish:...)".into(),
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
            KeyCode::Char('+') | KeyCode::Char('=') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    let next = (k.priority + 10).clamp(0, 100);
                    self.spawn_gateway_update(
                        json!({ "update_key_priority": { "id": k.id, "priority": next } }),
                        format!("{} priority -> {}", k.label, next),
                    );
                }
            }
            KeyCode::Char('-') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    let next = (k.priority - 10).clamp(0, 100);
                    self.spawn_gateway_update(
                        json!({ "update_key_priority": { "id": k.id, "priority": next } }),
                        format!("{} priority -> {}", k.label, next),
                    );
                }
            }
            KeyCode::Char('b') => {
                self.toast(ToastKind::Info, "Syncing live balances (0-credit)...");
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    match api.sync_gateway_quotas(None).await {
                        Ok(resp) => {
                            let _ = tx.send(BgResult::GatewayQuotasSynced(resp)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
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
            KeyCode::Char('t') | KeyCode::Char('T') => {
                let live_probe = key.code == KeyCode::Char('T');
                self.toast(
                    ToastKind::Info,
                    if live_probe {
                        "Running live Cloud API profile probe..."
                    } else {
                        "Testing Cloud API connection (0-credit where supported)..."
                    },
                );
                let key_id = self.gateway.keys.get(self.gateway_selected).map(|k| k.id.clone());
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    match api.test_gateway(None, key_id.as_deref(), live_probe).await {
                        Ok((rep, gw)) => {
                            let _ = tx.send(BgResult::GatewayTested(rep, gw)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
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
        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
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

    pub(super) fn key_account(&mut self, key: KeyEvent) {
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

    pub(super) fn key_storage(&mut self, key: KeyEvent) {
        let len = self.storage.targets.len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                self.storage_selected = (self.storage_selected + 1).min(len - 1);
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

    pub(super) fn key_backup(&mut self, key: KeyEvent) {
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
                    0 => self.prompt_or_run_export(
                        "Export Full Backup (JSON)".into(),
                        &format!("instalogger-backup-{}.json", stamp),
                        InputAction::ExportBackupPath {
                            format: "json".into(),
                            scope: "full".into(),
                            include_secrets: false,
                        },
                    ),
                    1 => self.prompt_or_run_export(
                        "Export Profiles Only (JSON)".into(),
                        &format!("instalogger-targets-{}.json", stamp),
                        InputAction::ExportBackupPath {
                            format: "json".into(),
                            scope: "targets".into(),
                            include_secrets: false,
                        },
                    ),
                    2 => self.prompt_or_run_export(
                        "Export Profiles (CSV)".into(),
                        &format!("instalogger-targets-{}.csv", stamp),
                        InputAction::ExportBackupPath {
                            format: "csv".into(),
                            scope: "targets".into(),
                            include_secrets: false,
                        },
                    ),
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
}
