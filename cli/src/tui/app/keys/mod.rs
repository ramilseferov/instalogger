mod shield;
mod system;
mod workspaces;

use crossterm::event::{KeyCode, KeyEvent, KeyEventKind, KeyModifiers};
use std::time::Instant;

use crate::api::ApiError;
use crate::daemon;
use crate::i18n::{loc, tr, Key};

use super::{App, BgResult, Modal, Screen, ToastKind, Workspace};

impl App {
    pub fn on_paste(&mut self, text: &str) {
        let clean = text.trim_matches(['\r', '\n']);
        if self.screen == Screen::Locked {
            if self.pin_submitting {
                return;
            }
            for c in clean.chars().filter(|c| c.is_ascii_digit()) {
                if self.pin_buffer.len() < 12 {
                    self.pin_buffer.push(c);
                    self.lock_error = None;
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
            self.toast(
                ToastKind::Warn,
                loc(
                    self.lang,
                    "PIN kilidi söndürülüb. Hesab və PIN bölməsindən qurun.",
                    "PIN lock is disabled. Set up a PIN in Account & PIN.",
                    "PIN-блокировка отключена. Настройте PIN в разделе Аккаунт и PIN.",
                    "PIN kilidi kapalı. Hesap ve PIN bölümünden ayarlayın.",
                ),
            );
            return;
        }
        let api = self.api.clone();
        tokio::spawn(async move {
            let _ = api.auth_lock().await;
        });
        self.auth.locked = true;
        self.pin_buffer.clear();
        self.pin_submitting = false;
        self.pin_visible = false;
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
        if key.code == KeyCode::Char('l') && key.modifiers.contains(KeyModifiers::CONTROL) {
            self.needs_full_clear = true;
            return;
        }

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
                self.toast(
                    ToastKind::Info,
                    loc(
                        self.lang,
                        "Bağlantı yoxlanılır...",
                        "Checking connection...",
                        "Проверка подключения...",
                        "Bağlantı kontrol ediliyor...",
                    ),
                );
                self.spawn_rebootstrap();
            }
            KeyCode::Enter | KeyCode::Char('s') | KeyCode::Char('S') => {
                if self.starting_daemon {
                    return;
                }
                self.starting_daemon = true;
                self.toast(
                    ToastKind::Info,
                    loc(
                        self.lang,
                        "InstaLogger xidməti başladılır...",
                        "Starting InstaLogger service...",
                        "Запуск службы InstaLogger...",
                        "InstaLogger servisi başlatılıyor...",
                    ),
                );
                let (cfg, api, tx) = (self.cfg.clone(), self.api.clone(), self.bg_tx.clone());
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
        if matches!(key.code, KeyCode::Char('q') | KeyCode::Esc) {
            self.should_quit = true;
            return;
        }
        if self.pin_submitting {
            return;
        }
        if key.code == KeyCode::Char('u') && key.modifiers.contains(KeyModifiers::CONTROL) {
            self.pin_buffer.clear();
            self.lock_error = None;
            return;
        }
        match key.code {
            KeyCode::Char('v') | KeyCode::Char('V') => {
                self.pin_visible = !self.pin_visible;
            }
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
            KeyCode::Enter | KeyCode::Char('\n') | KeyCode::Char('\r') => {
                if self.pin_buffer.len() < 4 {
                    self.lock_error = Some(
                        loc(
                            self.lang,
                            "PIN 4-12 rəqəmdən ibarət olmalıdır",
                            "PIN must be 4-12 digits",
                            "PIN должен содержать 4-12 цифр",
                            "PIN 4-12 haneli olmalıdır",
                        )
                        .into(),
                    );
                    return;
                }
                self.pin_submitting = true;
                self.lock_error = None;
                let (pin, api, tx, lang) = (
                    self.pin_buffer.clone(),
                    self.api.clone(),
                    self.bg_tx.clone(),
                    self.lang,
                );
                tokio::spawn(async move {
                    let msg = match api.auth_unlock(&pin).await {
                        Ok(resp) => BgResult::AuthUnlocked(resp),
                        Err(ApiError::AuthRequired) => BgResult::AuthFailed {
                            message: tr(lang, Key::LockWrongPin).into(),
                            clear_buffer: true,
                        },
                        Err(ApiError::RateLimited) => BgResult::AuthFailed {
                            message: tr(lang, Key::LockRateLimited).into(),
                            clear_buffer: true,
                        },
                        Err(err) => BgResult::AuthFailed {
                            message: err.to_string(),
                            clear_buffer: false,
                        },
                    };
                    let _ = tx.send(msg).await;
                });
            }
            _ => {}
        }
    }

    fn handle_main_key(&mut self, key: KeyEvent) {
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

    pub(in crate::tui::app) fn spawn_download_action(&self, path: String, ok_msg: &str) {
        let (api, tx, msg) = (self.api.clone(), self.bg_tx.clone(), ok_msg.to_string());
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

    pub(in crate::tui::app) fn spawn_update_setting(
        &self,
        key: &str,
        val: serde_json::Value,
        ok_msg: String,
    ) {
        let mut map = serde_json::Map::new();
        map.insert(key.to_string(), val);
        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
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

    pub(in crate::tui::app) fn restart_daemon_bg(&mut self) {
        self.toast(
            ToastKind::Info,
            loc(
                self.lang,
                "Arxa plan xidməti yenidən başladılır...",
                "Restarting background service...",
                "Перезапуск фоновой службы...",
                "Arka plan servisi yeniden başlatılıyor...",
            ),
        );
        let (cfg, api, tx) = (self.cfg.clone(), self.api.clone(), self.bg_tx.clone());
        tokio::spawn(async move {
            let _ = daemon::stop_daemon(&cfg).await;
            let res = daemon::start_daemon(&cfg, &api, false)
                .await
                .map_err(|e| e.to_string());
            let _ = tx.send(BgResult::DaemonStarted(res)).await;
        });
    }
}
