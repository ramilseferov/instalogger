use std::time::{Duration, Instant};

use crate::api::dto::*;
use crate::api::ws::WsEvent;
use crate::theme::ColorTier;
use crate::tui::media_viewer::{self, MediaSlide, MediaViewerKind, MediaViewerState};

use super::{App, BgResult, Modal, Screen, ToastKind, Workspace};

impl App {
    pub fn spawn_rebootstrap(&self) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            match api.health().await {
                Ok(h) => {
                    let auth = api.auth_status().await.unwrap_or_default();
                    let _ = tx
                        .send(BgResult::Bootstrap {
                            online: true,
                            version: h.version,
                            auth,
                        })
                        .await;
                }
                Err(_) => {
                    let _ = tx
                        .send(BgResult::Bootstrap {
                            online: false,
                            version: String::new(),
                            auth: AuthStatus::default(),
                        })
                        .await;
                }
            }
        });
    }

    pub fn refresh_all(&self) {
        self.refresh_workspace(Workspace::Profiles);
        self.refresh_workspace(Workspace::Downloads);
        self.refresh_workspace(Workspace::Alerts);
        self.refresh_workspace(Workspace::Gateway);
        self.refresh_workspace(Workspace::Shield);
        self.refresh_workspace(Workspace::Storage);
        self.refresh_workspace(Workspace::System);
        self.refresh_workspace(Workspace::Trackers);
    }

    pub fn refresh_workspace(&self, ws: Workspace) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        let log_lvl = self.logs_level.clone();
        let log_cat = if self.logs_network_only {
            Some("network".to_string())
        } else {
            None
        };
        let log_problems = self.logs_problems_only;
        let log_q = if self.logs_search.is_empty() {
            None
        } else {
            Some(self.logs_search.clone())
        };
        tokio::spawn(async move {
            match ws {
                Workspace::Profiles => {
                    if let Ok(list) = api.list_targets().await {
                        let _ = tx.send(BgResult::Targets(list)).await;
                    }
                }
                Workspace::Downloads => {
                    if let Ok(snap) = api.list_downloads().await {
                        let _ = tx.send(BgResult::Downloads(snap)).await;
                    }
                }
                Workspace::Alerts => {
                    if let Ok(notifs) = api.list_notifications().await {
                        let _ = tx.send(BgResult::Notifications(notifs)).await;
                    }
                    if let Ok(rules) = api.list_notification_rules().await {
                        let _ = tx.send(BgResult::NotificationRules(rules)).await;
                    }
                }
                Workspace::Trackers => {
                    if let Ok(list) = api.list_comment_trackers().await {
                        let _ = tx.send(BgResult::Trackers(list)).await;
                    }
                }
                Workspace::Gateway => {
                    if let Ok(gw) = api.get_gateway().await {
                        let _ = tx.send(BgResult::Gateway(gw)).await;
                    }
                }
                Workspace::Shield => {
                    if let Ok(st) = api.get_network_status().await {
                        let _ = tx.send(BgResult::Shield(st)).await;
                    }
                }
                Workspace::Account => {
                    if let Ok(s) = api.get_settings().await {
                        let _ = tx.send(BgResult::Settings(s)).await;
                    }
                    if let Ok(auth) = api.auth_status().await {
                        let _ = tx
                            .send(BgResult::Bootstrap {
                                online: true,
                                version: env!("CARGO_PKG_VERSION").into(),
                                auth,
                            })
                            .await;
                    }
                }
                Workspace::Storage => {
                    if let Ok(st) = api.get_storage().await {
                        let _ = tx.send(BgResult::Storage(st)).await;
                    }
                    if let Ok(pr) = api.list_providers().await {
                        let _ = tx.send(BgResult::Providers(pr)).await;
                    }
                }
                Workspace::Backup => {}
                Workspace::System => {
                    if let Ok(s) = api.get_settings().await {
                        let _ = tx.send(BgResult::Settings(s)).await;
                    }
                    if let Ok(pr) = api.list_providers().await {
                        let _ = tx.send(BgResult::Providers(pr)).await;
                    }
                    if let Ok(logs) = api
                        .get_dev_logs_filtered(
                            log_lvl.as_deref(),
                            None,
                            log_q.as_deref(),
                            Some(300),
                            log_cat.as_deref(),
                            log_problems,
                        )
                        .await
                    {
                        let _ = tx.send(BgResult::Logs(logs)).await;
                    }
                }
            }
        });
    }


    pub fn on_ws_event(&mut self, ev: WsEvent) {
        match ev {
            WsEvent::Connected => self.ws_connected = true,
            WsEvent::Disconnected => self.ws_connected = false,
            WsEvent::DownloadUpdate { summary, .. } => {
                self.downloads.summary = summary;
                self.refresh_workspace(Workspace::Downloads);
            }
            WsEvent::ArchiveState { target_id, active } => {
                if active {
                    self.archiving_ids.insert(target_id);
                } else {
                    self.archiving_ids.remove(&target_id);
                    self.refresh_workspace(Workspace::Profiles);
                }
            }
            WsEvent::ChangeDetected { .. } | WsEvent::MediaEvent { .. } | WsEvent::RepostVanished { .. } => {
                self.refresh_workspace(Workspace::Profiles);
                self.refresh_workspace(Workspace::Alerts);
            }
            WsEvent::Notification(rec) => {
                self.notifications.unread_count += 1;
                let toast_msg = format!("@{}: {}", rec.username, rec.title);
                self.notifications.notifications.insert(0, rec);
                self.notifications.notifications.truncate(200);
                self.toast(ToastKind::Info, toast_msg);
            }
            WsEvent::DevLog(entry) => {
                if self.logs_network_only && !App::is_network_log(&entry) {
                    return;
                }
                if self.logs_problems_only && !matches!(entry.level.as_str(), "W" | "E") {
                    return;
                }
                if let Some(ref lvl) = self.logs_level {
                    if !entry.level.eq_ignore_ascii_case(lvl) {
                        return;
                    }
                }
                if !self.logs_search.trim().is_empty() {
                    let q = self.logs_search.trim().to_ascii_lowercase();
                    if !entry.message.to_ascii_lowercase().contains(&q)
                        && !entry.tag.to_ascii_lowercase().contains(&q)
                    {
                        return;
                    }
                }
                self.logs.push(entry);
                if self.logs.len() > 2000 {
                    self.logs.drain(0..self.logs.len() - 2000);
                }
                if self.logs_follow && !self.logs.is_empty() {
                    self.logs_selected = self.logs.len() - 1;
                }
            }
            WsEvent::NetworkShieldUpdated(st) => {
                self.shield = st;
                if self.shield_selected >= self.shield.proxies.len() {
                    self.shield_selected = self.shield.proxies.len().saturating_sub(1);
                }
            }
            WsEvent::Other(_) => {}
        }
    }

    pub fn on_bg_result(&mut self, res: BgResult) {
        match res {
            BgResult::Bootstrap {
                online,
                version,
                auth,
            } => {
                self.starting_daemon = false;
                if !online {
                    self.screen = Screen::Offline;
                } else {
                    if !version.is_empty() {
                        self.service_version = version;
                    }
                    self.auth = auth.clone();
                    if auth.enabled && auth.locked {
                        self.screen = Screen::Locked;
                    } else if matches!(self.screen, Screen::Offline | Screen::Locked) {
                        self.screen = Screen::Main;
                        self.refresh_all();
                    }
                }
            }
            BgResult::Targets(list) => {
                self.targets = list;
                if self.targets_selected >= self.targets.len() {
                    self.targets_selected = self.targets.len().saturating_sub(1);
                }
            }
            BgResult::Downloads(snap) => {
                self.archiving_ids = snap.archiving_targets.iter().cloned().collect();
                self.downloads = snap;
                let n = self.filtered_downloads().len();
                if self.downloads_selected >= n {
                    self.downloads_selected = n.saturating_sub(1);
                }
            }
            BgResult::Notifications(n) => {
                self.notifications = n;
                let len = self.filtered_notifications().len();
                if self.notif_selected >= len {
                    self.notif_selected = len.saturating_sub(1);
                }
            }
            BgResult::NotificationRules(rules) => {
                self.notif_rules = rules;
                if self.rules_selected >= self.notif_rules.len() {
                    self.rules_selected = self.notif_rules.len().saturating_sub(1);
                }
            }
            BgResult::Trackers(list) => {
                self.trackers = list;
                if self.trackers_selected >= self.trackers.len() {
                    self.trackers_selected = self.trackers.len().saturating_sub(1);
                }
            }
            BgResult::Gateway(gw) => {
                self.gateway = gw;
                if self.gateway_selected >= self.gateway.keys.len() {
                    self.gateway_selected = self.gateway.keys.len().saturating_sub(1);
                }
            }
            BgResult::GatewayTested(report, gw) => {
                self.gateway = gw;
                if report.ok {
                    self.toast(
                        ToastKind::Ok,
                        format!("Cloud API OK (HTTP {} · {} ms)", report.http_code, report.latency_ms),
                    );
                } else {
                    self.toast(
                        ToastKind::Err,
                        report.message.clone().unwrap_or_else(|| report.status.clone()),
                    );
                }
                self.gateway_last_test = Some(report);
            }
            BgResult::Shield(st) => {
                self.shield = st;
                if self.shield_selected >= self.shield.proxies.len() {
                    self.shield_selected = self.shield.proxies.len().saturating_sub(1);
                }
            }
            BgResult::ShieldProbed(probe, st) => {
                self.shield = st;
                if probe.ok {
                    let ip = probe.exit_ip.clone().unwrap_or_else(|| "—".into());
                    let cc = probe.exit_country.clone().unwrap_or_default();
                    self.toast(
                        ToastKind::Ok,
                        format!("Shield OK: {} {} ({} ms)", ip, cc, probe.latency_ms),
                    );
                } else {
                    self.toast(
                        ToastKind::Err,
                        probe.error_message.clone().unwrap_or_else(|| "Route probe failed".into()),
                    );
                }
                self.shield_last_probe = Some(probe);
            }
            BgResult::Storage(st) => {
                self.storage = st;
                if self.storage_selected >= self.storage.targets.len() {
                    self.storage_selected = self.storage.targets.len().saturating_sub(1);
                }
            }
            BgResult::Providers(list) => self.providers = list,
            BgResult::Settings(s) => self.settings = s,
            BgResult::Logs(resp) => {
                self.logs = resp.logs;
                if self.logs_follow && !self.logs.is_empty() {
                    self.logs_selected = self.logs.len() - 1;
                }
            }
            BgResult::UpdateCheck(info) => {
                let msg = if info.update_available {
                    format!("Update available: {}", info.latest_tag)
                } else {
                    format!("Up to date ({})", info.current_version)
                };
                self.update_info = Some(info);
                self.toast(ToastKind::Info, msg);
            }
            BgResult::ProfileDetailLoaded {
                target,
                history,
                media,
                avatars,
                rels,
                comments,
                reposts,
                logs,
                pool,
                batch_comments,
            } => {
                self.detail_target = Some(target);
                self.detail_history = history;
                self.detail_media = media;
                self.detail_avatars = avatars;
                self.detail_rels = rels;
                self.detail_comments = comments;
                self.detail_reposts = reposts;
                self.detail_logs = logs;
                self.detail_pool = pool;
                self.detail_batch_comments = batch_comments;
            }
            BgResult::CommentsLoaded(sc, list) => {
                self.detail_comments_shortcode = sc.clone();
                if sc.is_empty() {
                    self.detail_comments_post_filter = None;
                } else {
                    self.detail_comments_post_filter = Some(sc);
                }
                self.detail_comments = list;
                self.detail_comments_sel = 0;
            }
            BgResult::MediaPreviewReady {
                item_id,
                slide_idx,
                slides,
                bytes,
                local_path,
                error,
            } => {
                if let Some(Modal::MediaViewer(ref mut st)) = self.modal {
                    if st.item_id == item_id {
                        if let Some(new_slides) = slides {
                            st.slides = new_slides;
                            if st.slide_idx >= st.slides.len() {
                                st.slide_idx = 0;
                            }
                        }
                        if st.slide_idx == slide_idx {
                            st.preview_loading = false;
                            st.resolved_local_path = local_path;
                            if let Some(raw) = bytes {
                                let truecolor = matches!(self.caps.color, ColorTier::Truecolor);
                                match media_viewer::render_image_preview(
                                    &raw,
                                    44,
                                    20,
                                    self.palette.unicode,
                                    truecolor,
                                ) {
                                    Ok((lines, dims)) => {
                                        st.preview_lines = lines;
                                        st.image_dims = Some(dims);
                                        st.preview_error = None;
                                    }
                                    Err(err) => {
                                        st.preview_lines.clear();
                                        st.preview_error = Some(err);
                                    }
                                }
                                st.cached_bytes = Some(raw);
                            } else {
                                st.preview_lines.clear();
                                st.preview_error = error;
                                st.cached_bytes = None;
                            }
                        }
                    }
                }
            }
            BgResult::RepostOpened {
                repost,
                relative_path,
                media_type,
                caption,
                bytes,
                local_path,
                source,
            } => {
                let target_id = self
                    .detail_target
                    .as_ref()
                    .map(|t| t.id.clone())
                    .unwrap_or_else(|| repost.target_id.clone());
                let target_username = self
                    .detail_target
                    .as_ref()
                    .map(|t| t.username.clone())
                    .unwrap_or_else(|| repost.target_username.clone());
                let size_b = bytes.as_ref().map(|b| b.len() as u64).unwrap_or(0);
                let slide = MediaSlide {
                    label: repost.original_shortcode.clone(),
                    media_type: media_type.clone(),
                    relative_path: relative_path.clone(),
                    file_size_bytes: size_b,
                    cdn_url: String::new(),
                };
                let (preview_lines, image_dims, preview_error) =
                    if media_viewer::is_video_hint(&media_type, &relative_path) {
                        (Vec::new(), None, None)
                    } else if let Some(ref raw) = bytes {
                        let truecolor = matches!(self.caps.color, ColorTier::Truecolor);
                        match media_viewer::render_image_preview(
                            raw,
                            44,
                            20,
                            self.palette.unicode,
                            truecolor,
                        ) {
                            Ok((lines, dims)) => (lines, Some(dims), None),
                            Err(err) => (Vec::new(), None, Some(err)),
                        }
                    } else {
                        (
                            Vec::new(),
                            None,
                            Some("Repost indexed — media file not cached locally yet".into()),
                        )
                    };
                let state = MediaViewerState {
                    kind: MediaViewerKind::Repost,
                    target_id,
                    target_username,
                    item_id: repost.id.clone(),
                    shortcode: Some(repost.original_shortcode.clone()).filter(|s| !s.is_empty()),
                    title: format!("Repost · @{} ({})", repost.original_author_username, source),
                    media_type,
                    caption,
                    status: source,
                    is_vanished: repost.is_vanished,
                    posted_at: String::new(),
                    slides: vec![slide],
                    slide_idx: 0,
                    preview_lines,
                    preview_loading: false,
                    preview_error,
                    image_dims,
                    resolved_local_path: local_path,
                    cached_bytes: bytes,
                };
                self.modal = Some(Modal::MediaViewer(state));
            }
            BgResult::Toast(k, msg) => self.toast(k, msg),
            BgResult::AuthUnlocked(resp) => {
                self.auth.locked = false;
                self.auth.enabled = resp.enabled;
                self.auth.timeout_minutes = resp.timeout_minutes;
                self.pin_buffer.clear();
                self.lock_error = None;
                self.screen = Screen::Main;
                self.last_activity = Instant::now();
                self.refresh_all();
                self.toast(ToastKind::Ok, "Unlocked");
            }
            BgResult::AuthFailed(msg) => {
                self.pin_buffer.clear();
                self.lock_error = Some(msg);
            }
            BgResult::DaemonStarted(res) => {
                self.starting_daemon = false;
                match res {
                    Ok(pid) => {
                        self.toast(ToastKind::Ok, format!("Service started (PID {})", pid));
                        self.spawn_rebootstrap();
                    }
                    Err(e) => {
                        self.toast(ToastKind::Err, e);
                    }
                }
            }
            BgResult::NeedRefresh(ws) => {
                self.refresh_workspace(ws);
                if self.screen == Screen::ProfileDetail {
                    if let Some(t) = self.detail_target.clone() {
                        self.load_profile_detail(t);
                    }
                }
            }
        }
    }

    pub async fn on_tick(&mut self) {
        self.tick_count = self.tick_count.wrapping_add(1);
        if let Some(ref t) = self.toast {
            if Instant::now() >= t.expires_at {
                self.toast = None;
            }
        }
        // Synchronized idle auto-lock when PIN lock is enabled
        if self.is_live_unlocked() && self.auth.enabled {
            let idle_limit = Duration::from_secs((self.auth.timeout_minutes.max(1) as u64) * 60);
            if self.last_activity.elapsed() >= idle_limit {
                self.lock_now();
                return;
            }
        }
        // Periodic lightweight sync for active downloads / batch comment jobs
        if self.is_live_unlocked() && self.last_poll.elapsed() >= Duration::from_secs(2) {
            self.last_poll = Instant::now();
            if self.workspace == Workspace::Downloads
                || self.downloads.summary.active > 0
                || self.downloads.summary.queued > 0
            {
                self.refresh_workspace(Workspace::Downloads);
            }
            if self.screen == Screen::ProfileDetail && self.detail_batch_comments.running {
                if let Some(t) = self.detail_target.clone() {
                    self.load_profile_detail(t);
                }
            }
        }
    }

}
