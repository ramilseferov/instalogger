mod confirm;
mod input;

use crossterm::event::{KeyCode, KeyEvent, KeyModifiers};

use crate::i18n::{loc, tr, Key};
use crate::tui::media_viewer::{self, MediaViewerKind};

use super::{
    App, BgResult, ConfirmAction, InputAction, Modal, PaletteCmd, ProfileTab, Screen, ToastKind,
    Workspace,
};

impl App {
    pub(in crate::tui::app) fn prompt_or_run_export(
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
            hint: loc(
                self.lang,
                "Hədəf yol  ·  [Enter] İxrac  ·  [Ctrl+D] Qovluğu saxla və bir daha soruşma",
                "Destination path  ·  [Enter] Export  ·  [Ctrl+D] Save folder & don't ask again",
                "Путь сохранения  ·  [Enter] Экспорт  ·  [Ctrl+D] Сохранить папку и не спрашивать",
                "Hedef yol  ·  [Enter] Dışa Aktar  ·  [Ctrl+D] Klasörü kaydet ve tekrar sorma",
            )
            .into(),
            value: default_path,
            masked: false,
            action,
        });
    }

    pub(in crate::tui::app) async fn handle_modal_key(&mut self, key: KeyEvent) {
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
                _ => self.modal = Some(Modal::DetailViewer { title, lines, scroll }),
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
                        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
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
                _ => self.modal = Some(Modal::PostPicker { target_id, items, selected }),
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
                    let cur_slide = state.current_slide();
                    let rel = cur_slide
                        .map(|s| s.relative_path.clone())
                        .unwrap_or_default();
                    let is_vid = state.is_current_video();
                    let hint = rel
                        .rsplit('/')
                        .next()
                        .filter(|s| !s.is_empty())
                        .map(|s| s.to_string())
                        .unwrap_or_else(|| {
                            format!(
                                "{}_slide_{}.{}",
                                state.item_id,
                                state.slide_idx,
                                if is_vid { "mp4" } else { "jpg" }
                            )
                        });
                    let (local, cached, api, tx) = (
                        state.resolved_local_path.clone(),
                        state.cached_bytes.clone(),
                        self.api.clone(),
                        self.bg_tx.clone(),
                    );
                    let kind = state.kind;
                    let is_carousel = state.slides.len() > 1;
                    let target_id = state.target_id.clone();
                    let item_id = state.item_id.clone();
                    let slide_idx = state.slide_idx;
                    tokio::spawn(async move {
                        let mut bytes_to_open = if cached.is_some() {
                            cached
                        } else if local.is_some() {
                            None
                        } else if !rel.is_empty() && !rel.starts_with("http") {
                            api.download_archive_bytes(&rel).await.ok()
                        } else {
                            None
                        };
                        if bytes_to_open.is_none()
                            && local.is_none()
                            && kind == MediaViewerKind::Media
                            && is_carousel
                        {
                            bytes_to_open = api
                                .download_media_asset_bytes(&target_id, &item_id, slide_idx)
                                .await
                                .ok();
                        }
                        let res = media_viewer::open_in_native_viewer(
                            local.as_deref(),
                            bytes_to_open.as_deref(),
                            &hint,
                        );
                        let (kind, msg) = match res {
                            Ok(m) => (ToastKind::Ok, m),
                            Err(e) => (ToastKind::Warn, e),
                        };
                        let _ = tx.send(BgResult::Toast(kind, msg)).await;
                    });
                    self.modal = Some(Modal::MediaViewer(state));
                }
                KeyCode::Char('c') => {
                    if let Some(sc) = state.shortcode.clone() {
                        let tid = state.target_id.clone();
                        self.detail_tab = ProfileTab::Comments;
                        self.detail_comments_post_filter = Some(sc.clone());
                        self.detail_comments_sel = 0;
                        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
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
                            message: format!(
                                "{} {}?",
                                loc(
                                    self.lang,
                                    "Arxivlənmiş media silinsin:",
                                    "Delete archived media",
                                    "Удалить архивное медиа",
                                    "Arşivlenen medya silinsin mi:",
                                ),
                                state.item_id
                            ),
                            action: ConfirmAction::DeleteMedia {
                                target_id: state.target_id,
                                media_id: state.item_id,
                            },
                        });
                    }
                    MediaViewerKind::Avatar => {
                        self.modal = Some(Modal::Confirm {
                            title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                            message: format!(
                                "{} {}?",
                                loc(
                                    self.lang,
                                    "Avatar silinsin:",
                                    "Delete avatar",
                                    "Удалить аватар",
                                    "Avatar silinsin mi:",
                                ),
                                state.item_id
                            ),
                            action: ConfirmAction::DeleteAvatar {
                                target_id: state.target_id,
                                filename: state.item_id,
                            },
                        });
                    }
                    MediaViewerKind::Repost => self.modal = Some(Modal::MediaViewer(state)),
                },
                _ => self.modal = Some(Modal::MediaViewer(state)),
            },
            Modal::AccountCard(state) => match key.code {
                KeyCode::Esc | KeyCode::Char('q') | KeyCode::Char('v') | KeyCode::Char('C') => {}
                KeyCode::Char('r') | KeyCode::Char('R') => {
                    self.open_account_card(state.target, true);
                }
                _ => self.modal = Some(Modal::AccountCard(state)),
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
                KeyCode::Enter | KeyCode::Char('y') | KeyCode::Char('Y') => self.exec_confirm(action),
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
                        loc(
                            self.lang,
                            "İxrac qovluğu saxlandı (Sistem → Ayarlar bölməsindən dəyişmək olar)",
                            "Export folder saved (don't ask again ON — change in System → Settings)",
                            "Папка экспорта сохранена (изменить в Система → Настройки)",
                            "Dışa aktarma klasörü kaydedildi (Sistem → Ayarlar'dan değiştirilebilir)",
                        ),
                    );
                    self.exec_input(action, value);
                    return;
                }
                match key.code {
                    KeyCode::Esc => {}
                    KeyCode::Backspace => {
                        value.pop();
                        self.modal = Some(Modal::Input { title, hint, value, masked, action });
                    }
                    KeyCode::Char(c) => {
                        value.push(c);
                        self.modal = Some(Modal::Input { title, hint, value, masked, action });
                    }
                    KeyCode::Enter => self.exec_input(action, value),
                    _ => self.modal = Some(Modal::Input { title, hint, value, masked, action }),
                }
            }
        }
    }

    pub(in crate::tui::app) fn exec_palette_cmd(&mut self, cmd: PaletteCmd) {
        let l = self.lang;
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
                self.spawn_download_action(
                    "/api/downloads/pause-all".into(),
                    loc(
                        l,
                        "Bütün endirmələr dayandırıldı",
                        "Paused all downloads",
                        "Все загрузки на паузе",
                        "Tüm indirmeler duraklatıldı",
                    ),
                );
            }
            PaletteCmd::ResumeAllDownloads => {
                self.spawn_download_action(
                    "/api/downloads/resume-all".into(),
                    loc(
                        l,
                        "Bütün endirmələr davam edir",
                        "Resumed all downloads",
                        "Все загрузки возобновлены",
                        "Tüm indirmeler devam ediyor",
                    ),
                );
            }
            PaletteCmd::LockNow => self.lock_now(),
            PaletteCmd::RefreshAll => {
                self.refresh_all();
                self.toast(
                    ToastKind::Info,
                    loc(
                        l,
                        "Bütün ekranlar yeniləndi",
                        "Refreshed all views",
                        "Все разделы обновлены",
                        "Tüm görünümler yenilendi",
                    ),
                );
            }
            PaletteCmd::TestGateway => {
                self.workspace = Workspace::Gateway;
                self.toast(
                    ToastKind::Info,
                    loc(
                        l,
                        "Bulud API yoxlanılır...",
                        "Testing Cloud API...",
                        "Проверка облачного API...",
                        "Bulut API test ediliyor...",
                    ),
                );
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    if let Ok((r, gw)) = api.test_gateway(None, None, false).await {
                        let _ = tx.send(BgResult::GatewayTested(r, gw)).await;
                    }
                });
            }
            PaletteCmd::RestartDaemon => self.restart_daemon_bg(),
        }
    }
}
