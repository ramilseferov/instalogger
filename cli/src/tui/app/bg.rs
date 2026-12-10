use std::time::{Duration, Instant};

use crate::api::dto::AuthStatus;
use crate::api::ws::WsEvent;
use crate::i18n::loc;
use crate::theme::ColorTier;
use crate::tui::media_viewer::{self, MediaSlide, MediaViewerKind, MediaViewerState};

use super::{clamp_index, App, BgResult, Modal, Screen, ToastKind, Workspace};

impl App {
    pub fn spawn_rebootstrap(&self) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        tokio::spawn(async move {
            let msg = match api.health().await {
                Ok(h) => BgResult::Bootstrap {
                    online: true,
                    version: h.version,
                    auth: api.auth_status().await.unwrap_or_default(),
                },
                Err(_) => BgResult::Bootstrap {
                    online: false,
                    version: String::new(),
                    auth: AuthStatus::default(),
                },
            };
            let _ = tx.send(msg).await;
        });
    }

    pub fn refresh_all(&self) {
        for ws in [
            Workspace::Profiles,
            Workspace::Downloads,
            Workspace::Alerts,
            Workspace::Gateway,
            Workspace::Shield,
            Workspace::Storage,
            Workspace::System,
            Workspace::Trackers,
        ] {
            self.refresh_workspace(ws);
        }
    }

    pub fn refresh_workspace(&self, ws: Workspace) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        let log_lvl = self.logs_level.clone();
        let log_cat = self.logs_network_only.then(|| "network".to_string());
        let log_problems = self.logs_problems_only;
        let log_q = (!self.logs_search.is_empty()).then(|| self.logs_search.clone());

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
            WsEvent::ChangeDetected { .. }
            | WsEvent::MediaEvent { .. }
            | WsEvent::RepostVanished { .. } => {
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
                let q = self.logs_search.trim().to_ascii_lowercase();
                if !q.is_empty()
                    && !entry.message.to_ascii_lowercase().contains(&q)
                    && !entry.tag.to_ascii_lowercase().contains(&q)
                {
                    return;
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
                clamp_index(&mut self.shield_selected, self.shield.proxies.len());
            }
            WsEvent::Other(_) => {}
        }
    }

    pub fn on_bg_result(&mut self, res: BgResult) {
        match res {
            BgResult::Bootstrap { online, version, auth } => {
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
                clamp_index(&mut self.targets_selected, self.targets.len());
            }
            BgResult::Downloads(snap) => {
                self.archiving_ids = snap.archiving_targets.iter().cloned().collect();
                self.downloads = snap;
                let n = self.filtered_downloads().len();
                clamp_index(&mut self.downloads_selected, n);
            }
            BgResult::Notifications(n) => {
                self.notifications = n;
                let len = self.filtered_notifications().len();
                clamp_index(&mut self.notif_selected, len);
            }
            BgResult::NotificationRules(rules) => {
                self.notif_rules = rules;
                clamp_index(&mut self.rules_selected, self.notif_rules.len());
            }
            BgResult::Trackers(list) => {
                self.trackers = list;
                clamp_index(&mut self.trackers_selected, self.trackers.len());
            }
            BgResult::Gateway(gw) => {
                self.gateway = gw;
                clamp_index(&mut self.gateway_selected, self.gateway.keys.len());
            }
            BgResult::GatewayTested(report, gw) => {
                self.gateway = gw;
                let l = self.lang;
                if report.ok {
                    let prov = report.provider.as_deref().unwrap_or("Cloud API");
                    let z = if report.zero_credit {
                        loc(l, " · 0 kredit", " · 0-cr", " · 0 кр.", " · 0 kredi")
                    } else {
                        ""
                    };
                    self.toast(
                        ToastKind::Ok,
                        format!("{} OK (HTTP {} · {} ms{})", prov, report.http_code, report.latency_ms, z),
                    );
                } else {
                    self.toast(
                        ToastKind::Err,
                        report.message.clone().unwrap_or_else(|| report.status.clone()),
                    );
                }
                self.gateway_last_test = Some(report);
            }
            BgResult::GatewayQuotasSynced(resp) => {
                self.gateway = resp.gateway;
                clamp_index(&mut self.gateway_selected, self.gateway.keys.len());
                let l = self.lang;
                if resp.status == "error" {
                    self.toast(
                        ToastKind::Err,
                        resp.message.unwrap_or_else(|| {
                            loc(
                                l,
                                "Balans sinxronizasiyası uğursuz oldu",
                                "Balance sync failed",
                                "Ошибка синхронизации баланса",
                                "Bakiye eşitleme başarısız",
                            )
                            .into()
                        }),
                    );
                } else {
                    self.toast(
                        ToastKind::Ok,
                        format!(
                            "{}: {} ({})",
                            loc(l, "Balans yeniləndi", "Synced balances", "Обновлено балансов", "Eşitlenen bakiye"),
                            resp.synced,
                            loc(l, "0 kredit", "0 credits used", "0 кредитов", "0 kredi")
                        ),
                    );
                }
            }
            BgResult::Shield(st) => {
                self.shield = st;
                clamp_index(&mut self.shield_selected, self.shield.proxies.len());
            }
            BgResult::ShieldProbed(probe, st) => {
                self.shield = st;
                let l = self.lang;
                if probe.ok {
                    let ip = probe.exit_ip.clone().unwrap_or_else(|| "—".into());
                    let cc = probe.exit_country.clone().unwrap_or_default();
                    self.toast(
                        ToastKind::Ok,
                        format!(
                            "{}: {} {} ({} ms)",
                            loc(l, "Qalxan OK", "Shield OK", "Щит OK", "Kalkan OK"),
                            ip,
                            cc,
                            probe.latency_ms
                        ),
                    );
                } else {
                    self.toast(
                        ToastKind::Err,
                        probe.error_message.clone().unwrap_or_else(|| {
                            loc(
                                l,
                                "Marşrut testi uğursuz oldu",
                                "Route probe failed",
                                "Проверка маршрута не удалась",
                                "Rota testi başarısız",
                            )
                            .into()
                        }),
                    );
                }
                self.shield_last_probe = Some(probe);
            }
            BgResult::Storage(st) => {
                self.storage = st;
                clamp_index(&mut self.storage_selected, self.storage.targets.len());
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
                let l = self.lang;
                let msg = if info.update_available {
                    format!(
                        "{}: {}",
                        loc(l, "Yeniləmə mövcuddur", "Update available", "Доступно обновление", "Güncelleme mevcut"),
                        info.latest_tag
                    )
                } else {
                    format!(
                        "{} ({})",
                        loc(l, "Ən son versiyadır", "Up to date", "Актуальная версия", "Güncel"),
                        info.current_version
                    )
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
                activity_heatmap,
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
                self.detail_activity = activity_heatmap;
            }
            BgResult::ActivityHeatmapLoaded { target_id, heatmap } => {
                if self.detail_target.as_ref().is_some_and(|t| t.id == target_id) {
                    self.detail_activity = Some(heatmap);
                }
            }
            BgResult::CommentsLoaded(sc, list) => {
                self.detail_comments_shortcode = sc.clone();
                self.detail_comments_post_filter = (!sc.is_empty()).then_some(sc);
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
                let truecolor = matches!(self.caps.color, ColorTier::Truecolor);
                let unicode = self.palette.unicode;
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
                                if let Some(slide) = st.slides.get_mut(slide_idx) {
                                    if slide.file_size_bytes == 0 {
                                        slide.file_size_bytes = raw.len() as u64;
                                    }
                                }
                                match media_viewer::render_image_preview(&raw, 44, 20, unicode, truecolor) {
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
                let slide = MediaSlide {
                    label: repost.original_shortcode.clone(),
                    media_type: media_type.clone(),
                    relative_path: relative_path.clone(),
                    file_size_bytes: bytes.as_ref().map(|b| b.len() as u64).unwrap_or(0),
                    cdn_url: String::new(),
                };
                let (preview_lines, image_dims, preview_error) =
                    if media_viewer::is_video_hint(&media_type, &relative_path) {
                        (Vec::new(), None, None)
                    } else if let Some(ref raw) = bytes {
                        let truecolor = matches!(self.caps.color, ColorTier::Truecolor);
                        match media_viewer::render_image_preview(raw, 44, 20, self.palette.unicode, truecolor) {
                            Ok((lines, dims)) => (lines, Some(dims), None),
                            Err(err) => (Vec::new(), None, Some(err)),
                        }
                    } else {
                        (
                            Vec::new(),
                            None,
                            Some(
                                loc(
                                    self.lang,
                                    "Repost indekslənib — media faylı hələ lokal keşdə yoxdur",
                                    "Repost indexed — media file not cached locally yet",
                                    "Репост проиндексирован — медиафайл ещё не кэширован локально",
                                    "Repost indekslendi — medya dosyası henüz yerel önbellekte değil",
                                )
                                .into(),
                            ),
                        )
                    };
                self.modal = Some(Modal::MediaViewer(MediaViewerState {
                    kind: MediaViewerKind::Repost,
                    target_id,
                    target_username,
                    item_id: repost.id.clone(),
                    shortcode: Some(repost.original_shortcode.clone()).filter(|s| !s.is_empty()),
                    title: format!(
                        "{} · @{} ({})",
                        loc(self.lang, "Repost", "Repost", "Репост", "Repost"),
                        repost.original_author_username,
                        source
                    ),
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
                }));
            }
            BgResult::AccountAboutLoaded { target_id, about } => {
                match about {
                    Ok(info) => {
                        if let Some(t) = self.targets.iter_mut().find(|x| x.id == target_id) {
                            if info.joined_date.is_some() {
                                t.account_joined_date = info.joined_date.clone();
                            }
                            if info.country.is_some() {
                                t.account_country = info.country.clone();
                            }
                            t.is_verified = info.is_verified || t.is_verified;
                            if info.checked_at > 0 {
                                t.account_about_checked_at = info.checked_at;
                            }
                        }
                        if let Some(ref mut dt) = self.detail_target {
                            if dt.id == target_id {
                                if info.joined_date.is_some() {
                                    dt.account_joined_date = info.joined_date.clone();
                                }
                                if info.country.is_some() {
                                    dt.account_country = info.country.clone();
                                }
                                dt.is_verified = info.is_verified || dt.is_verified;
                                if info.checked_at > 0 {
                                    dt.account_about_checked_at = info.checked_at;
                                }
                            }
                        }
                        if let Some(Modal::AccountCard(ref mut card)) = self.modal {
                            if card.target.id == target_id {
                                card.loading = false;
                                if info.joined_date.is_some() {
                                    card.target.account_joined_date = info.joined_date;
                                }
                                if info.country.is_some() {
                                    card.target.account_country = info.country;
                                }
                                card.target.is_verified = info.is_verified || card.target.is_verified;
                                if info.checked_at > 0 {
                                    card.target.account_about_checked_at = info.checked_at;
                                }
                                card.error = info.warning.or_else(|| {
                                    if info.requires_session
                                        && card.target.account_joined_date.is_none()
                                        && card.target.account_country.is_none()
                                    {
                                        Some(
                                            loc(
                                                self.lang,
                                                "Qoşulma tarixi və ölkə üçün Instagram sessiyası bağlayın",
                                                "Link Instagram session to fetch join date & country",
                                                "Подключите сессию Instagram для даты регистрации и страны",
                                                "Katılım tarihi ve ülke için Instagram oturumu bağlayın",
                                            )
                                            .into(),
                                        )
                                    } else {
                                        None
                                    }
                                });
                            }
                        }
                    }
                    Err(err) => {
                        if let Some(Modal::AccountCard(ref mut card)) = self.modal {
                            if card.target.id == target_id {
                                card.loading = false;
                                card.error = Some(err);
                            }
                        }
                    }
                }
            }
            BgResult::AlertMediaResolved {
                notification,
                target,
                media,
                avatars,
                reposts,
            } => {
                let et = notification.event_type.to_ascii_lowercase();
                let desired_tab = if et == "avatar_change" {
                    super::ProfileTab::Avatars
                } else if et.starts_with("repost") {
                    super::ProfileTab::Reposts
                } else if et.starts_with("post")
                    || et.starts_with("story")
                    || et.starts_with("highlight")
                    || notification.media_thumbnail.is_some()
                {
                    super::ProfileTab::Media
                } else if et.contains("follower") || et.contains("following") {
                    super::ProfileTab::Followers
                } else if et.contains("comment") {
                    super::ProfileTab::Comments
                } else {
                    super::ProfileTab::Overview
                };
                self.detail_tab = desired_tab;
                self.detail_media = media.clone();
                self.detail_avatars = avatars.clone();
                self.detail_reposts = reposts.clone();
                self.load_profile_detail(target.clone());

                if et == "avatar_change" {
                    let chosen = notification
                        .media_thumbnail
                        .as_deref()
                        .filter(|p| !p.is_empty())
                        .map(|s| s.to_string())
                        .or_else(|| avatars.first().cloned())
                        .or_else(|| target.profile_pic_path.clone());
                    if let Some(av) = chosen {
                        self.open_media_viewer_for_avatar(&target, &av);
                    }
                } else if et.starts_with("repost") {
                    let ref_id = notification.ref_id.as_deref().unwrap_or("");
                    let matched = reposts
                        .iter()
                        .find(|r| {
                            !ref_id.is_empty()
                                && (r.id == ref_id || r.original_shortcode == ref_id)
                        })
                        .or_else(|| reposts.first())
                        .cloned();
                    if let Some(rp) = matched {
                        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                        let tid = target.id.clone();
                        tokio::spawn(async move {
                            if let Ok(v) = api.open_repost(&tid, &rp.id).await {
                                let src = v
                                    .get("source")
                                    .and_then(|s| s.as_str())
                                    .unwrap_or("resolved")
                                    .to_string();
                                let rel = v
                                    .get("relative_file_path")
                                    .or_else(|| v.get("file_path"))
                                    .or_else(|| v.get("path"))
                                    .or_else(|| v.get("media_url"))
                                    .and_then(|s| s.as_str())
                                    .unwrap_or("")
                                    .to_string();
                                let mt = v
                                    .get("media_type")
                                    .and_then(|s| s.as_str())
                                    .unwrap_or(&rp.media_type)
                                    .to_string();
                                let cap = v
                                    .get("caption")
                                    .and_then(|s| s.as_str())
                                    .unwrap_or(&rp.caption)
                                    .to_string();
                                let local_path = media_viewer::find_local_archive_file(&rel);
                                let bytes = if media_viewer::is_video_hint(&mt, &rel) {
                                    None
                                } else if let Some(ref lp) = local_path {
                                    std::fs::read(lp).ok()
                                } else if !rel.is_empty() && !rel.starts_with("http") {
                                    api.download_archive_bytes(&rel).await.ok()
                                } else {
                                    None
                                };
                                let _ = tx
                                    .send(BgResult::RepostOpened {
                                        repost: rp,
                                        relative_path: rel,
                                        media_type: mt,
                                        caption: cap,
                                        bytes,
                                        local_path,
                                        source: src,
                                    })
                                    .await;
                            }
                        });
                    }
                } else if desired_tab == super::ProfileTab::Media {
                    let ref_id = notification.ref_id.as_deref().unwrap_or("");
                    let thumb = notification.media_thumbnail.as_deref().unwrap_or("");
                    let matched = media
                        .iter()
                        .find(|m| {
                            (!ref_id.is_empty() && m.id == ref_id)
                                || (!thumb.is_empty() && m.relative_file_path == thumb)
                        })
                        .or_else(|| {
                            if et.starts_with("story") {
                                media.iter().find(|m| m.media_type.eq_ignore_ascii_case("story"))
                            } else if et.starts_with("highlight") {
                                media
                                    .iter()
                                    .find(|m| m.media_type.eq_ignore_ascii_case("highlight"))
                            } else {
                                media.iter().find(|m| {
                                    matches!(
                                        m.media_type.to_ascii_lowercase().as_str(),
                                        "post" | "reel" | "carousel" | "video" | "image"
                                    )
                                })
                            }
                        })
                        .or_else(|| media.first());
                    if let Some(m) = matched {
                        self.open_media_viewer_for_media(&target, m);
                    }
                }
            }
            BgResult::Toast(k, msg) => self.toast(k, msg),
            BgResult::AuthUnlocked(resp) => {
                self.auth.locked = false;
                self.auth.enabled = resp.enabled;
                self.auth.timeout_minutes = resp.timeout_minutes;
                self.pin_buffer.clear();
                self.pin_submitting = false;
                self.pin_visible = false;
                self.lock_error = None;
                self.screen = Screen::Main;
                self.last_activity = Instant::now();
                self.refresh_all();
                let l = self.lang;
                self.toast(
                    ToastKind::Ok,
                    loc(l, "Kilid açıldı", "Unlocked", "Разблокировано", "Kilit açıldı"),
                );
            }
            BgResult::AuthFailed { message, clear_buffer } => {
                self.pin_submitting = false;
                if clear_buffer {
                    self.pin_buffer.clear();
                }
                self.lock_error = Some(message);
            }
            BgResult::DaemonStarted(res) => {
                self.starting_daemon = false;
                let l = self.lang;
                match res {
                    Ok(pid) => {
                        self.toast(
                            ToastKind::Ok,
                            format!(
                                "{} (PID {})",
                                loc(l, "Servis başladı", "Service started", "Служба запущена", "Servis başlatıldı"),
                                pid
                            ),
                        );
                        self.spawn_rebootstrap();
                    }
                    Err(e) => self.toast(ToastKind::Err, e),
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
        if self.is_live_unlocked() && self.auth.enabled {
            let idle_limit = Duration::from_secs((self.auth.timeout_minutes.max(1) as u64) * 60);
            if self.last_activity.elapsed() >= idle_limit {
                self.lock_now();
                return;
            }
        }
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
