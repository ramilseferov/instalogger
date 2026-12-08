use crossterm::event::{KeyCode, KeyEvent};
use serde_json::json;

use crate::i18n::{tr, Key};

use super::super::{App, BgResult, ConfirmAction, InputAction, Modal, SystemTab, ToastKind, Workspace};

impl App {
    pub(super) fn key_system(&mut self, key: KeyEvent) {
        if (key.code == KeyCode::Char('s') && self.system_tab != SystemTab::Logs)
            || matches!(key.code, KeyCode::Right | KeyCode::Left)
        {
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
                    KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                        self.logs_selected = (self.logs_selected + 1).min(len - 1);
                        self.logs_follow = self.logs_selected + 1 >= len;
                    }
                    KeyCode::Up | KeyCode::Char('k') => {
                        self.logs_selected = self.logs_selected.saturating_sub(1);
                        self.logs_follow = false;
                    }
                    KeyCode::Char('g') | KeyCode::Home => {
                        self.logs_selected = 0;
                        self.logs_follow = false;
                    }
                    KeyCode::Char('G') | KeyCode::End if len > 0 => {
                        self.logs_selected = len - 1;
                        self.logs_follow = true;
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
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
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
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        if api.reset_providers().await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Download engine cooldowns reset".into())).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::System)).await;
                        }
                    });
                }
                KeyCode::Char('d') => self.restart_daemon_bg(),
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
                self.toast(ToastKind::Ok, format!("{}: {}", tr(self.lang, Key::SetAskExportPath), st_lbl));
            }
        }
    }
}
