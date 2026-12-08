use crossterm::event::{KeyCode, KeyEvent, KeyModifiers};
use serde_json::json;

use crate::api::dto::*;
use crate::i18n::{tr, Key};
use crate::tui::media_viewer::{self, MediaViewerKind};

use super::{
    format_comments_local_export, App, BgResult, ConfirmAction, InputAction, Modal, PaletteCmd,
    ProfileTab, Screen, ToastKind, Workspace,
};

impl App {
    pub(super) fn prompt_or_run_export(
        &mut self,
        title: String,
        filename: &str,
        action: InputAction,
    ) {
        let default_path = self
            .cfg
            .default_export_path(filename)
            .to_string_lossy()
            .to_string();
        if !self.cfg.ask_export_path {
            self.exec_input(action, default_path);
            return;
        }
        self.modal = Some(Modal::Input {
            title,
            hint: "Destination path  ·  [Enter] Export  ·  [Ctrl+D] Save folder & don't ask again".into(),
            value: default_path,
            masked: false,
            action,
        });
    }

    pub(super) async fn handle_modal_key(&mut self, key: KeyEvent) {
        let Some(modal) = self.modal.take() else {
            return;
        };
        match modal {
            Modal::Help => {
                if !matches!(key.code, KeyCode::Esc | KeyCode::Char('?') | KeyCode::Char('q') | KeyCode::Enter) {
                    self.modal = Some(Modal::Help);
                }
            }
            Modal::DetailViewer { title, lines, mut scroll } => match key.code {
                KeyCode::Esc | KeyCode::Char('q') | KeyCode::Enter => {}
                KeyCode::Down | KeyCode::Char('j') => {
                    scroll = scroll.saturating_add(1);
                    self.modal = Some(Modal::DetailViewer { title, lines, scroll });
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    scroll = scroll.saturating_sub(1);
                    self.modal = Some(Modal::DetailViewer { title, lines, scroll });
                }
                KeyCode::PageDown => {
                    scroll = scroll.saturating_add(8);
                    self.modal = Some(Modal::DetailViewer { title, lines, scroll });
                }
                KeyCode::PageUp => {
                    scroll = scroll.saturating_sub(8);
                    self.modal = Some(Modal::DetailViewer { title, lines, scroll });
                }
                _ => {
                    self.modal = Some(Modal::DetailViewer { title, lines, scroll });
                }
            },
            Modal::PostPicker {
                target_id,
                items,
                mut selected,
            } => match key.code {
                KeyCode::Esc | KeyCode::Char('q') => {}
                KeyCode::Down | KeyCode::Char('j') if !items.is_empty() => {
                    selected = (selected + 1).min(items.len() - 1);
                    self.modal = Some(Modal::PostPicker { target_id, items, selected });
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    selected = selected.saturating_sub(1);
                    self.modal = Some(Modal::PostPicker { target_id, items, selected });
                }
                KeyCode::Enter => {
                    if let Some((sc_opt, _)) = items.get(selected).cloned() {
                        self.detail_comments_post_filter = sc_opt.clone();
                        self.detail_comments_sel = 0;
                        let api = self.api.clone();
                        let tx = self.bg_tx.clone();
                        tokio::spawn(async move {
                            let res = if let Some(ref sc) = sc_opt {
                                api.list_post_comments(&target_id, sc)
                                    .await
                                    .map(|l| (sc.clone(), l))
                            } else {
                                api.list_target_comments(&target_id, Some(500))
                                    .await
                                    .map(|l| (String::new(), l))
                            };
                            if let Ok((code, list)) = res {
                                let _ = tx.send(BgResult::CommentsLoaded(code, list)).await;
                            }
                        });
                    }
                }
                _ => {
                    self.modal = Some(Modal::PostPicker { target_id, items, selected });
                }
            },
            Modal::MediaViewer(mut state) => match key.code {
                KeyCode::Esc | KeyCode::Char('q') => {}
                KeyCode::Left | KeyCode::Char('h') => {
                    if state.slides.len() > 1 {
                        state.slide_idx = if state.slide_idx == 0 {
                            state.slides.len() - 1
                        } else {
                            state.slide_idx - 1
                        };
                        state.preview_loading = true;
                        state.preview_lines.clear();
                        state.preview_error = None;
                        state.cached_bytes = None;
                        self.spawn_load_slide_preview(&state, false);
                    }
                    self.modal = Some(Modal::MediaViewer(state));
                }
                KeyCode::Right | KeyCode::Char('l') => {
                    if state.slides.len() > 1 {
                        state.slide_idx = (state.slide_idx + 1) % state.slides.len();
                        state.preview_loading = true;
                        state.preview_lines.clear();
                        state.preview_error = None;
                        state.cached_bytes = None;
                        self.spawn_load_slide_preview(&state, false);
                    }
                    self.modal = Some(Modal::MediaViewer(state));
                }
                KeyCode::Char('o') => {
                    let rel = state
                        .current_slide()
                        .map(|s| s.relative_path.clone())
                        .unwrap_or_default();
                    let hint = rel
                        .rsplit('/')
                        .next()
                        .filter(|s| !s.is_empty())
                        .unwrap_or(&state.item_id)
                        .to_string();
                    let local = state.resolved_local_path.clone();
                    let cached = state.cached_bytes.clone();
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        let bytes_to_open = if cached.is_some() {
                            cached
                        } else if local.is_some() {
                            None
                        } else if !rel.is_empty() && !rel.starts_with("http") {
                            api.download_archive_bytes(&rel).await.ok()
                        } else {
                            None
                        };
                        match media_viewer::open_in_native_viewer(
                            local.as_deref(),
                            bytes_to_open.as_deref(),
                            &hint,
                        ) {
                            Ok(msg) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, msg)).await;
                            }
                            Err(err) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Warn, err)).await;
                            }
                        }
                    });
                    self.modal = Some(Modal::MediaViewer(state));
                }
                KeyCode::Char('c') => {
                    if let Some(sc) = state.shortcode.clone() {
                        let tid = state.target_id.clone();
                        self.detail_tab = ProfileTab::Comments;
                        self.detail_comments_post_filter = Some(sc.clone());
                        self.detail_comments_sel = 0;
                        let api = self.api.clone();
                        let tx = self.bg_tx.clone();
                        tokio::spawn(async move {
                            if let Ok(list) = api.list_post_comments(&tid, &sc).await {
                                let _ = tx.send(BgResult::CommentsLoaded(sc, list)).await;
                            }
                        });
                    } else {
                        self.modal = Some(Modal::MediaViewer(state));
                    }
                }
                KeyCode::Char('d') => match state.kind {
                    MediaViewerKind::Media => {
                        self.modal = Some(Modal::Confirm {
                            title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                            message: format!("Delete archived media {}?", state.item_id),
                            action: ConfirmAction::DeleteMedia {
                                target_id: state.target_id,
                                media_id: state.item_id,
                            },
                        });
                    }
                    MediaViewerKind::Avatar => {
                        self.modal = Some(Modal::Confirm {
                            title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                            message: format!("Delete avatar {}?", state.item_id),
                            action: ConfirmAction::DeleteAvatar {
                                target_id: state.target_id,
                                filename: state.item_id,
                            },
                        });
                    }
                    MediaViewerKind::Repost => {
                        self.modal = Some(Modal::MediaViewer(state));
                    }
                },
                _ => {
                    self.modal = Some(Modal::MediaViewer(state));
                }
            },
            Modal::CommandPalette { mut query, mut selected } => match key.code {
                KeyCode::Esc => {}
                KeyCode::Backspace => {
                    query.pop();
                    selected = 0;
                    self.modal = Some(Modal::CommandPalette { query, selected });
                }
                KeyCode::Down => {
                    let n = self.build_palette_matches(&query).len();
                    if n > 0 {
                        selected = (selected + 1).min(n - 1);
                    }
                    self.modal = Some(Modal::CommandPalette { query, selected });
                }
                KeyCode::Up => {
                    selected = selected.saturating_sub(1);
                    self.modal = Some(Modal::CommandPalette { query, selected });
                }
                KeyCode::Char(c) => {
                    query.push(c);
                    selected = 0;
                    self.modal = Some(Modal::CommandPalette { query, selected });
                }
                KeyCode::Enter => {
                    let matches = self.build_palette_matches(&query);
                    if let Some(entry) = matches.get(selected).cloned() {
                        self.exec_palette_cmd(entry.cmd);
                    }
                }
                _ => self.modal = Some(Modal::CommandPalette { query, selected }),
            },
            Modal::Confirm { title, message, action } => match key.code {
                KeyCode::Esc | KeyCode::Char('n') | KeyCode::Char('N') => {}
                KeyCode::Enter | KeyCode::Char('y') | KeyCode::Char('Y') => {
                    self.exec_confirm(action);
                }
                _ => self.modal = Some(Modal::Confirm { title, message, action }),
            },
            Modal::Input {
                title,
                hint,
                mut value,
                masked,
                action,
            } => {
                if key.code == KeyCode::Char('d')
                    && key.modifiers.contains(KeyModifiers::CONTROL)
                    && action.is_export_action()
                {
                    self.cfg.remember_export_dir(&value);
                    self.cfg.ask_export_path = false;
                    let _ = self.cfg.save();
                    self.toast(
                        ToastKind::Info,
                        "Export folder saved (don't ask again ON — change in System → Settings)",
                    );
                    self.exec_input(action, value);
                    return;
                }
                match key.code {
                    KeyCode::Esc => {}
                    KeyCode::Backspace => {
                        value.pop();
                        self.modal = Some(Modal::Input {
                            title,
                            hint,
                            value,
                            masked,
                            action,
                        });
                    }
                    KeyCode::Char(c) => {
                        value.push(c);
                        self.modal = Some(Modal::Input {
                            title,
                            hint,
                            value,
                            masked,
                            action,
                        });
                    }
                    KeyCode::Enter => {
                        self.exec_input(action, value);
                    }
                    _ => {
                        self.modal = Some(Modal::Input {
                            title,
                            hint,
                            value,
                            masked,
                            action,
                        });
                    }
                }
            }
        }
    }

    pub(super) fn exec_palette_cmd(&mut self, cmd: PaletteCmd) {
        match cmd {
            PaletteCmd::SwitchWorkspace(ws) => {
                self.screen = Screen::Main;
                self.workspace = ws;
                self.refresh_workspace(ws);
            }
            PaletteCmd::OpenProfile(tid) => {
                if let Some(t) = self.targets.iter().find(|x| x.id == tid).cloned() {
                    self.detail_tab = ProfileTab::Overview;
                    self.load_profile_detail(t);
                }
            }
            PaletteCmd::PauseAllDownloads => {
                self.spawn_download_action("/api/downloads/pause-all".into(), "Paused all downloads");
            }
            PaletteCmd::ResumeAllDownloads => {
                self.spawn_download_action("/api/downloads/resume-all".into(), "Resumed all downloads");
            }
            PaletteCmd::LockNow => self.lock_now(),
            PaletteCmd::RefreshAll => {
                self.refresh_all();
                self.toast(ToastKind::Info, "Refreshed all views");
            }
            PaletteCmd::TestGateway => {
                self.workspace = Workspace::Gateway;
                self.toast(ToastKind::Info, "Testing Cloud API...");
                let api = self.api.clone();
                let tx = self.bg_tx.clone();
                tokio::spawn(async move {
                    if let Ok((r, gw)) = api.test_gateway(None, None).await {
                        let _ = tx.send(BgResult::GatewayTested(r, gw)).await;
                    }
                });
            }
            PaletteCmd::RestartDaemon => self.restart_daemon_bg(),
        }
    }

    fn exec_confirm(&mut self, action: ConfirmAction) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        match action {
            ConfirmAction::DeleteTarget { id, username } => {
                tokio::spawn(async move {
                    match api.delete_target(&id).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Removed @{}", username))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            ConfirmAction::DeleteMedia { target_id, media_id } => {
                tokio::spawn(async move {
                    if api.delete_media_item(&target_id, &media_id).await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Media deleted".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                    }
                });
            }
            ConfirmAction::DeleteAvatar { target_id, filename } => {
                tokio::spawn(async move {
                    if api.delete_target_avatar(&target_id, &filename).await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Avatar deleted".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                    }
                });
            }
            ConfirmAction::ClearNotifications => {
                tokio::spawn(async move {
                    if api.clear_notifications().await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Notifications cleared".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                    }
                });
            }
            ConfirmAction::ClearSession => {
                tokio::spawn(async move {
                    if api.update_settings(json!({ "clear_session_cookie": true })).await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Instagram session unlinked".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Account)).await;
                    }
                });
            }
            ConfirmAction::DeleteGatewayKey(kid) => {
                tokio::spawn(async move {
                    if let Ok(gw) = api.update_gateway(json!({ "remove_key_id": kid })).await {
                        let _ = tx.send(BgResult::Gateway(gw)).await;
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "API key removed".into())).await;
                    }
                });
            }
            ConfirmAction::DeleteShieldProxy(pid) => {
                tokio::spawn(async move {
                    match api.delete_network_proxy(&pid).await {
                        Ok(st) => {
                            let _ = tx.send(BgResult::Shield(st)).await;
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Proxy removed".into())).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            ConfirmAction::ClearRepostCache => {
                tokio::spawn(async move {
                    if api.clear_repost_cache().await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Repost cache cleared".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Storage)).await;
                    }
                });
            }
            ConfirmAction::CleanupStorage { scope, target_id } => {
                tokio::spawn(async move {
                    match api.cleanup_storage(&scope, target_id.as_deref()).await {
                        Ok(v) => {
                            let freed = v.get("freed_bytes").and_then(|x| x.as_u64()).unwrap_or(0);
                            let msg = if freed > 0 {
                                format!("Cleaned {} ({} freed)", scope, crate::output::format_bytes(freed))
                            } else {
                                format!("Cleaned {}", scope)
                            };
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, msg)).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Storage)).await;
                            if scope == "logs" {
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::System)).await;
                            }
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            ConfirmAction::ClearLogs => {
                tokio::spawn(async move {
                    if api.clear_dev_logs().await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Logs cleared".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::System)).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Storage)).await;
                    }
                });
            }
        }
    }

    fn exec_input(&mut self, action: InputAction, raw: String) {
        let val = raw.trim().to_string();
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        match action {
            InputAction::SearchList => {
                self.targets_filter = val;
                self.targets_selected = 0;
            }
            InputAction::AddProfile => {
                if val.is_empty() { return; }
                self.toast(ToastKind::Info, format!("Adding @{}...", val.trim_start_matches('@')));
                tokio::spawn(async move {
                    match api.add_target(&val, false).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Added @{}", val.trim_start_matches('@')))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::AddTracker => {
                if val.is_empty() { return; }
                let (user, note) = match val.split_once('|') {
                    Some((u, n)) => (u.trim().to_string(), n.trim().to_string()),
                    None => (val, String::new()),
                };
                tokio::spawn(async move {
                    match api.add_comment_tracker(&user, None, Some(&note)).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Tracking @{}", user.trim_start_matches('@')))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Trackers)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::AddGatewayKey => {
                if val.is_empty() { return; }
                tokio::spawn(async move {
                    match api.update_gateway(json!({ "add_key": { "api_key": val } })).await {
                        Ok(gw) => {
                            let _ = tx.send(BgResult::Gateway(gw)).await;
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "API key added".into())).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::AddShieldProxy => {
                if val.is_empty() { return; }
                tokio::spawn(async move {
                    match api.add_network_proxies(&val).await {
                        Ok(res) => {
                            let added = res.get("added_count").and_then(|v| v.as_u64()).unwrap_or(0);
                            if added > 0 {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Added {} proxy node(s)", added))).await;
                            } else {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, "Invalid proxy URI format".into())).await;
                            }
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Shield)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::EditExternalTor => {
                let Some((host, port_s)) = val.rsplit_once(':') else {
                    self.toast(ToastKind::Err, "Use host:port (e.g. 127.0.0.1:9050)");
                    return;
                };
                let Ok(port) = port_s.trim().parse::<u16>() else {
                    self.toast(ToastKind::Err, "Invalid port (1-65535)");
                    return;
                };
                let mut cfg = self.shield.config.clone();
                cfg.external_tor_host = host.trim().to_string();
                cfg.external_tor_port = port;
                cfg.tor_engine_source = "external".into();
                self.spawn_shield_config(cfg, format!("External Tor: {}:{}", host.trim(), port));
            }
            InputAction::EditTorBridges => {
                let mut cfg = self.shield.config.clone();
                cfg.custom_bridge_lines = val
                    .split(';')
                    .map(|s| s.trim().to_string())
                    .filter(|s| !s.is_empty())
                    .collect();
                let count = cfg.custom_bridge_lines.len();
                self.spawn_shield_config(cfg, format!("Saved {} obfs4 bridge line(s)", count));
            }
            InputAction::EditMaxPostsLimit => {
                let Ok(n) = val.parse::<i64>() else {
                    self.toast(ToastKind::Err, "Enter integer (0 = unlimited)");
                    return;
                };
                let clamped = n.clamp(0, 10000);
                self.spawn_update_setting("max_posts_sync_limit", json!(clamped), format!("Max posts limit: {}", clamped));
            }
            InputAction::EditCommentMaxPerPost => {
                let Ok(n) = val.parse::<i64>() else {
                    self.toast(ToastKind::Err, "Enter integer (0 = unlimited)");
                    return;
                };
                let clamped = n.clamp(0, 50000);
                self.spawn_update_setting("comment_archive_max_per_post", json!(clamped), format!("Max comments/post: {}", clamped));
            }
            InputAction::EditLogMaxEntries => {
                let Ok(n) = val.parse::<i64>() else {
                    self.toast(ToastKind::Err, "Enter integer (0 = unlimited)");
                    return;
                };
                let clamped = n.clamp(0, 50000);
                self.spawn_update_setting("log_max_entries", json!(clamped), format!("Log capacity: {}", clamped));
            }
            InputAction::EditPoolDigest => {
                let Ok(n) = val.parse::<i64>() else {
                    self.toast(ToastKind::Err, "Enter minutes (5-1440)");
                    return;
                };
                let clamped = n.clamp(5, 1440);
                self.spawn_update_setting("pool_digest_minutes", json!(clamped), format!("Pool digest: {}m", clamped));
            }
            InputAction::EditPoolCooldown => {
                let Ok(n) = val.parse::<i64>() else {
                    self.toast(ToastKind::Err, "Enter minutes (1-1440)");
                    return;
                };
                let clamped = n.clamp(1, 1440);
                self.spawn_update_setting("pool_cooldown_minutes", json!(clamped), format!("Pool cooldown: {}m", clamped));
            }
            InputAction::EditGatewayUrl => {
                tokio::spawn(async move {
                    match api.update_gateway(json!({ "base_url": val })).await {
                        Ok(gw) => {
                            let _ = tx.send(BgResult::Gateway(gw)).await;
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Endpoint updated".into())).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::SetSessionCookie => {
                if val.is_empty() { return; }
                tokio::spawn(async move {
                    match api.update_settings(json!({ "session_cookie": val })).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Instagram session linked".into())).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Account)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::SetupPin { step_current } => match step_current {
                None => {
                    // Collected current PIN; now prompt for new PIN
                    self.modal = Some(Modal::Input {
                        title: "Change PIN (Step 2/2)".into(),
                        hint: "Enter new 4-12 digit PIN".into(),
                        value: String::new(),
                        masked: true,
                        action: InputAction::SetupPin {
                            step_current: Some(val),
                        },
                    });
                }
                Some(cur) => {
                    let cur_opt = if cur.is_empty() { None } else { Some(cur) };
                    tokio::spawn(async move {
                        match api.auth_setup(&val, cur_opt.as_deref(), None, false).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, "PIN updated".into())).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Account)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            },
            InputAction::DisablePin => {
                if val.is_empty() { return; }
                tokio::spawn(async move {
                    match api.auth_disable(&val).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "PIN lock disabled".into())).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Account)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::SetPinTimeout => {
                let Ok(mins) = val.parse::<i64>() else {
                    self.toast(ToastKind::Err, "Enter a number between 1 and 1440");
                    return;
                };
                tokio::spawn(async move {
                    match api.auth_timeout(mins).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Timeout: {} min", mins.clamp(1, 1440)))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Account)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::SetTargetInterval(tid) => {
                let Ok(secs) = val.parse::<i64>() else {
                    self.toast(ToastKind::Err, "Enter seconds (30-86400)");
                    return;
                };
                tokio::spawn(async move {
                    if api.set_target_interval(&tid, secs).await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Interval: {}s", secs.clamp(30, 86400)))).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                    }
                });
            }
            InputAction::ExportBackupPath {
                format,
                scope,
                include_secrets,
            } => {
                if val.is_empty() { return; }
                self.cfg.remember_export_dir(&val);
                let _ = self.cfg.save();
                let lang = self.lang.code().to_string();
                let theme = self.cfg.theme.as_str().to_string();
                tokio::spawn(async move {
                    if let Some(parent) = std::path::Path::new(&val).parent() {
                        if !parent.as_os_str().is_empty() {
                            let _ = std::fs::create_dir_all(parent);
                        }
                    }
                    match api.export_backup(&format, &scope, include_secrets, &lang, &theme).await {
                        Ok(body) => match std::fs::write(&val, body) {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Exported to {}", val))).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        },
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::ImportBackupPath { conflict_mode } => {
                if val.is_empty() { return; }
                tokio::spawn(async move {
                    match std::fs::read_to_string(&val) {
                        Ok(content) => {
                            let fmt = if val.to_ascii_lowercase().ends_with(".csv") {
                                "csv"
                            } else {
                                "json"
                            };
                            match api
                                .import_backup(fmt, &content, true, true, true, &conflict_mode, false)
                                .await
                            {
                                Ok(rep) => {
                                    let _ = tx
                                        .send(BgResult::Toast(
                                            ToastKind::Ok,
                                            format!(
                                                "Restored: +{} added, {} updated",
                                                rep.added_targets, rep.updated_targets
                                            ),
                                        ))
                                        .await;
                                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                                }
                                Err(e) => {
                                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                                }
                            }
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, format!("Read failed: {}", e))).await;
                        }
                    }
                });
            }
            InputAction::ExportZipPath {
                target_id,
                username,
            } => {
                if val.is_empty() { return; }
                self.cfg.remember_export_dir(&val);
                let _ = self.cfg.save();
                self.toast(ToastKind::Info, format!("Exporting @{} archive...", username));
                tokio::spawn(async move {
                    let path = std::path::PathBuf::from(&val);
                    if let Some(parent) = path.parent() {
                        if !parent.as_os_str().is_empty() {
                            let _ = std::fs::create_dir_all(parent);
                        }
                    }
                    match api.export_target_zip(&target_id, &path, |_, _| {}).await {
                        Ok(n) => {
                            let _ = tx
                                .send(BgResult::Toast(
                                    ToastKind::Ok,
                                    format!("Saved {} ({})", val, crate::output::format_bytes(n)),
                                ))
                                .await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::EditQuietHours(scope_key) => {
                let existing = self
                    .notif_rules
                    .iter()
                    .find(|r| r.scope_key == scope_key)
                    .cloned()
                    .unwrap_or_else(|| NotificationRule {
                        scope_key: scope_key.clone(),
                        ..NotificationRule::default()
                    });
                let mut updated = existing;
                if val.is_empty() {
                    updated.quiet_start = None;
                    updated.quiet_end = None;
                } else if let Some((a, b)) = val.split_once('-') {
                    updated.quiet_start = Some(a.trim().to_string());
                    updated.quiet_end = Some(b.trim().to_string());
                } else {
                    self.toast(ToastKind::Err, "Use HH:MM-HH:MM");
                    return;
                }
                tokio::spawn(async move {
                    if api.upsert_notification_rule(&updated).await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Quiet hours updated".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                    }
                });
            }
            InputAction::EditTelegramToken => {
                if val.is_empty() { return; }
                self.spawn_update_setting("telegram_bot_token", json!(val), "Telegram bot token saved".into());
            }
            InputAction::EditTelegramChatId => {
                self.spawn_update_setting("telegram_chat_id", json!(val), "Telegram chat ID updated".into());
            }
            InputAction::SyncCommentShortcode(tid) => {
                if val.is_empty() { return; }
                self.toast(ToastKind::Info, format!("Syncing comments for /p/{}...", val));
                tokio::spawn(async move {
                    let sync_res = api.sync_post_comments(&tid, &val, None).await;
                    let sync_err = match &sync_res {
                        Ok(v) => v
                            .get("error_message")
                            .and_then(|m| m.as_str())
                            .filter(|s| !s.trim().is_empty())
                            .map(|s| s.to_string()),
                        Err(e) => Some(e.to_string()),
                    };
                    if let Ok(list) = api.list_post_comments(&tid, &val).await {
                        let count = list.len();
                        let _ = tx.send(BgResult::CommentsLoaded(val, list)).await;
                        if count == 0 {
                            if let Some(msg) = sync_err {
                                let _ = tx.send(BgResult::Toast(ToastKind::Warn, msg)).await;
                            } else {
                                let _ = tx.send(BgResult::Toast(ToastKind::Info, "0 comments found for this post".into())).await;
                            }
                        } else {
                            let _ = tx
                                .send(BgResult::Toast(
                                    ToastKind::Ok,
                                    format!("Synced {} comments", count),
                                ))
                                .await;
                        }
                    } else if let Some(msg) = sync_err {
                        let _ = tx.send(BgResult::Toast(ToastKind::Err, msg)).await;
                    }
                });
            }
            InputAction::SearchMedia => {
                self.detail_media_search = val;
                self.detail_media_sel = 0;
            }
            InputAction::SearchFollowers => {
                self.detail_rels_search = val;
                self.detail_rels_sel = 0;
            }
            InputAction::SearchComments => {
                self.detail_comments_search = val;
                self.detail_comments_sel = 0;
            }
            InputAction::SearchLogs => {
                self.logs_search = val;
                self.logs_selected = 0;
                self.refresh_workspace(Workspace::System);
            }
            InputAction::ExportCommentsPath {
                target_id,
                shortcode,
            } => {
                if val.is_empty() {
                    return;
                }
                self.cfg.remember_export_dir(&val);
                let _ = self.cfg.save();
                let lower = val.to_ascii_lowercase();
                let fmt = if lower.ends_with(".csv") {
                    "csv"
                } else if lower.ends_with(".txt") {
                    "txt"
                } else if lower.ends_with(".md") {
                    "md"
                } else {
                    "json"
                }
                .to_string();
                let snapshot_comments: Vec<PostComment> = self
                    .filtered_detail_comments()
                    .into_iter()
                    .cloned()
                    .collect();
                tokio::spawn(async move {
                    if let Some(parent) = std::path::Path::new(&val).parent() {
                        if !parent.as_os_str().is_empty() {
                            let _ = std::fs::create_dir_all(parent);
                        }
                    }
                    let payload = if let Some(ref sc) = shortcode {
                        api.export_post_comments(&target_id, sc, &fmt).await
                    } else {
                        Ok(format_comments_local_export(&snapshot_comments, &fmt))
                    };
                    match payload {
                        Ok(body) => match std::fs::write(&val, body) {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Exported comments to {}", val))).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        },
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::ExportLogsPath => {
                if val.is_empty() {
                    return;
                }
                self.cfg.remember_export_dir(&val);
                let _ = self.cfg.save();
                let fmt = if val.to_ascii_lowercase().ends_with(".json") {
                    "json"
                } else {
                    "txt"
                };
                let lvl = self.logs_level.clone();
                let cat = if self.logs_network_only {
                    Some("network".to_string())
                } else {
                    None
                };
                let probs = self.logs_problems_only;
                let q = if self.logs_search.trim().is_empty() {
                    None
                } else {
                    Some(self.logs_search.clone())
                };
                tokio::spawn(async move {
                    if let Some(parent) = std::path::Path::new(&val).parent() {
                        if !parent.as_os_str().is_empty() {
                            let _ = std::fs::create_dir_all(parent);
                        }
                    }
                    match api
                        .export_dev_logs_filtered(fmt, lvl.as_deref(), None, q.as_deref(), cat.as_deref(), probs)
                        .await
                    {
                        Ok(body) => match std::fs::write(&val, body) {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Exported logs to {}", val))).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        },
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::EditExportDir => {
                self.cfg.default_export_dir = val.trim().to_string();
                let _ = self.cfg.save();
                let lbl = if self.cfg.default_export_dir.is_empty() {
                    "current directory".to_string()
                } else {
                    self.cfg.default_export_dir.clone()
                };
                self.toast(
                    ToastKind::Ok,
                    format!("{}: {}", tr(self.lang, Key::SetExportDir), lbl),
                );
            }
        }
    }
}
