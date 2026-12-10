use crossterm::event::{KeyCode, KeyEvent};
use serde_json::json;

use crate::i18n::{loc, t_on_off, tr, Key};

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
        let l = self.lang;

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
                            title: loc(l, "Loglarda Axtar", "Search Logs", "Поиск в логах", "Loglarda Ara").into(),
                            hint: loc(
                                l,
                                "Diaqnostika loglarını teq və ya mesajla filtrlə (təmizləmək üçün boş burax)",
                                "Filter diagnostic logs by tag or message (empty to clear)",
                                "Фильтр логов по тегу или сообщению (пусто — сброс)",
                                "Tanılama loglarını etiket veya mesajla filtrele (temizlemek için boş bırak)",
                            )
                            .into(),
                            value: self.logs_search.clone(),
                            masked: false,
                            action: InputAction::SearchLogs,
                        });
                    }
                    KeyCode::Enter => {
                        if let Some(entry) = self.logs.get(self.logs_selected) {
                            let lines = vec![
                                format!(
                                    "{:<11} {}",
                                    loc(l, "Vaxt:", "Timestamp:", "Время:", "Zaman:"),
                                    entry.timestamp
                                ),
                                format!(
                                    "{:<11} [{}]",
                                    format!("{}:", tr(l, Key::LogsLevel)),
                                    entry.level
                                ),
                                format!(
                                    "{:<11} {}",
                                    loc(l, "Teq:", "Tag:", "Тег:", "Etiket:"),
                                    entry.tag
                                ),
                                String::new(),
                                loc(l, "Mesaj:", "Message:", "Сообщение:", "Mesaj:").to_string(),
                                entry.message.clone(),
                            ];
                            self.modal = Some(Modal::DetailViewer {
                                title: format!(
                                    "{} · [{}] {}",
                                    loc(l, "Log Qeydi", "Log Entry", "Запись лога", "Log Kaydı"),
                                    entry.level,
                                    entry.tag
                                ),
                                lines,
                                scroll: 0,
                            });
                        }
                    }
                    KeyCode::Char('e') => {
                        self.prompt_or_run_export(
                            loc(
                                l,
                                "Logları İxrac Et (.txt və ya .json)",
                                "Export Logs (.txt or .json)",
                                "Экспорт логов (.txt или .json)",
                                "Logları Dışa Aktar (.txt veya .json)",
                            )
                            .into(),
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
                            title: tr(l, Key::ConfirmDeleteTitle).into(),
                            message: loc(
                                l,
                                "Bütün diaqnostika logları təmizlənsin?",
                                "Clear all diagnostic logs?",
                                "Очистить все диагностические логи?",
                                "Tüm tanılama logları temizlensin mi?",
                            )
                            .into(),
                            action: ConfirmAction::ClearLogs,
                        });
                    }
                    _ => {}
                }
            }
            SystemTab::Daemon => match key.code {
                KeyCode::Char('u') => {
                    self.toast(
                        ToastKind::Info,
                        loc(
                            l,
                            "GitHub buraxılışları yoxlanılır...",
                            "Checking GitHub releases...",
                            "Проверка релизов на GitHub...",
                            "GitHub sürümleri kontrol ediliyor...",
                        ),
                    );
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
                            let _ = tx
                                .send(BgResult::Toast(
                                    ToastKind::Ok,
                                    loc(
                                        l,
                                        "Endirmə mühərriklərinin gözləməsi sıfırlandı",
                                        "Download engine cooldowns reset",
                                        "Паузы движков загрузки сброшены",
                                        "İndirme motoru beklemeleri sıfırlandı",
                                    )
                                    .into(),
                                ))
                                .await;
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
        let l = self.lang;
        match self.settings_selected {
            0 => {
                let next = match s.archiver_speed_preset.as_str() {
                    "ECO" => "BALANCED",
                    "BALANCED" => "FAST",
                    "FAST" => "TURBO",
                    _ => "ECO",
                };
                self.spawn_update_setting(
                    "archiver_speed_preset",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetSpeedPreset), next),
                );
            }
            1 => {
                let next = if s.download_workers >= 10 { 1 } else { s.download_workers + 1 };
                self.spawn_update_setting(
                    "download_workers",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetDownloadWorkers), next),
                );
            }
            2 => {
                self.modal = Some(Modal::Input {
                    title: tr(l, Key::SetMaxPostsLimit).into(),
                    hint: loc(
                        l,
                        "0 = limitsiz, və ya 10..10000",
                        "0 = unlimited, or 10..10000",
                        "0 = без лимита или 10..10000",
                        "0 = sınırsız veya 10..10000",
                    )
                    .into(),
                    value: s.max_posts_sync_limit.to_string(),
                    masked: false,
                    action: InputAction::EditMaxPostsLimit,
                });
            }
            3 => {
                let next = !s.auto_download_media;
                self.spawn_update_setting(
                    "auto_download_media",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetAutoDownload), t_on_off(l, next)),
                );
            }
            4 => {
                let next = match s.yt_dlp_quality.as_str() {
                    "BEST" => "HD_1080",
                    "HD_1080" => "HD_720",
                    "HD_720" => "DATA_SAVER",
                    _ => "BEST",
                };
                self.spawn_update_setting(
                    "yt_dlp_quality",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetVideoQuality), next),
                );
            }
            5 => {
                let next = !s.yt_dlp_enabled;
                self.spawn_update_setting(
                    "yt_dlp_enabled",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetVideoEngine), t_on_off(l, next)),
                );
            }
            6 => {
                let next = if s.comment_archive_concurrency >= 8 { 1 } else { s.comment_archive_concurrency.max(0) + 1 };
                self.spawn_update_setting(
                    "comment_archive_concurrency",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetCommentConcurrency), next),
                );
            }
            7 => {
                self.modal = Some(Modal::Input {
                    title: tr(l, Key::SetCommentMaxPerPost).into(),
                    hint: loc(
                        l,
                        "0 = limitsiz, və ya 50..50000",
                        "0 = unlimited, or 50..50000",
                        "0 = без лимита или 50..50000",
                        "0 = sınırsız veya 50..50000",
                    )
                    .into(),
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
                self.spawn_update_setting(
                    "pool_mode",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetFollowerPool), next),
                );
            }
            9 => {
                self.modal = Some(Modal::Input {
                    title: tr(l, Key::SetPoolDigest).into(),
                    hint: loc(
                        l,
                        "Dəqiqə (5..1440)",
                        "Minutes (5..1440)",
                        "Минуты (5..1440)",
                        "Dakika (5..1440)",
                    )
                    .into(),
                    value: s.pool_digest_minutes.to_string(),
                    masked: false,
                    action: InputAction::EditPoolDigest,
                });
            }
            10 => {
                self.modal = Some(Modal::Input {
                    title: tr(l, Key::SetPoolCooldown).into(),
                    hint: loc(
                        l,
                        "Dəqiqə (1..1440)",
                        "Minutes (1..1440)",
                        "Минуты (1..1440)",
                        "Dakika (1..1440)",
                    )
                    .into(),
                    value: s.pool_cooldown_minutes.to_string(),
                    masked: false,
                    action: InputAction::EditPoolCooldown,
                });
            }
            11 => {
                let next = !s.pool_anti_flicker;
                self.spawn_update_setting(
                    "pool_anti_flicker",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetAntiFlicker), t_on_off(l, next)),
                );
            }
            12 => {
                let next = !s.list_completeness_guard;
                self.spawn_update_setting(
                    "list_completeness_guard",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetCompletenessGuard), t_on_off(l, next)),
                );
            }
            13 => {
                let next = !s.reposts_enabled;
                self.spawn_update_setting(
                    "reposts_enabled",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetRepostsTracking), t_on_off(l, next)),
                );
            }
            14 => {
                let next = !s.reposts_cache_on_open;
                self.spawn_update_setting(
                    "reposts_cache_on_open",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetCacheReposts), t_on_off(l, next)),
                );
            }
            15 => {
                self.modal = Some(Modal::Input {
                    title: tr(l, Key::SetLogMaxEntries).into(),
                    hint: loc(
                        l,
                        "0 = limitsiz, və ya 100..50000",
                        "0 = unlimited, or 100..50000",
                        "0 = без лимита или 100..50000",
                        "0 = sınırsız veya 100..50000",
                    )
                    .into(),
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
                self.spawn_update_setting(
                    "log_min_level",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetLogMinLevel), next),
                );
            }
            17 => {
                let next = !s.enable_termux_api;
                self.spawn_update_setting(
                    "enable_termux_api",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetTermuxAlerts), t_on_off(l, next)),
                );
            }
            18 => {
                self.modal = Some(Modal::Input {
                    title: tr(l, Key::SetTelegramToken).into(),
                    hint: loc(
                        l,
                        "BotFather tokeni (gizli)",
                        "BotFather token (masked)",
                        "Токен BotFather (скрыто)",
                        "BotFather tokenı (gizli)",
                    )
                    .into(),
                    value: String::new(),
                    masked: true,
                    action: InputAction::EditTelegramToken,
                });
            }
            19 => {
                self.modal = Some(Modal::Input {
                    title: tr(l, Key::SetTelegramChatId).into(),
                    hint: tr(l, Key::SetTelegramChatId).into(),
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
                    title: tr(l, Key::SetExportDir).into(),
                    hint: loc(
                        l,
                        "İxrac üçün standart qovluq (məs. /sdcard/Download, boş = cari qovluq)",
                        "Default folder for exports (e.g. /sdcard/Download, empty = current dir)",
                        "Папка экспорта по умолч. (напр. /sdcard/Download, пусто = текущая)",
                        "Varsayılan dışa aktarma klasörü (örn. /sdcard/Download, boş = mevcut)",
                    )
                    .into(),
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
