use serde_json::json;

use crate::api::dto::{NotificationRule, PostComment};
use crate::i18n::{tr, Key};

use super::super::filters::format_comments_local_export;
use super::super::{App, BgResult, InputAction, Modal, ToastKind, Workspace};

impl App {
    pub(super) fn exec_input(&mut self, action: InputAction, raw: String) {
        let val = raw.trim().to_string();
        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
        match action {
            InputAction::SearchList => {
                self.targets_filter = val;
                self.targets_selected = 0;
            }
            InputAction::AddProfile => {
                if val.is_empty() {
                    return;
                }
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
                if val.is_empty() {
                    return;
                }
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
                if val.is_empty() {
                    return;
                }
                let (provider_opt, raw_key) = match val.split_once(':') {
                    Some((pfx, rest))
                        if matches!(
                            pfx.trim().to_ascii_lowercase().as_str(),
                            "apish" | "api.sh" | "extracto" | "hasdata" | "apify" | "scraperapi" | "custom"
                        ) && !rest.trim().is_empty() =>
                    {
                        (Some(pfx.trim().to_ascii_lowercase()), rest.trim().to_string())
                    }
                    _ => (None, val),
                };
                tokio::spawn(async move {
                    let payload = if let Some(prov) = provider_opt {
                        json!({ "add_key": { "api_key": raw_key, "provider": prov } })
                    } else {
                        json!({ "add_key": { "api_key": raw_key } })
                    };
                    match api.update_gateway(payload).await {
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
                if val.is_empty() {
                    return;
                }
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
                self.parse_and_update_setting(&val, 0, 10000, "Enter integer (0 = unlimited)", "max_posts_sync_limit", "Max posts limit");
            }
            InputAction::EditCommentMaxPerPost => {
                self.parse_and_update_setting(&val, 0, 50000, "Enter integer (0 = unlimited)", "comment_archive_max_per_post", "Max comments/post");
            }
            InputAction::EditLogMaxEntries => {
                self.parse_and_update_setting(&val, 0, 50000, "Enter integer (0 = unlimited)", "log_max_entries", "Log capacity");
            }
            InputAction::EditPoolDigest => {
                self.parse_and_update_setting(&val, 5, 1440, "Enter minutes (5-1440)", "pool_digest_minutes", "Pool digest (m)");
            }
            InputAction::EditPoolCooldown => {
                self.parse_and_update_setting(&val, 1, 1440, "Enter minutes (1-1440)", "pool_cooldown_minutes", "Pool cooldown (m)");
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
                if val.is_empty() {
                    return;
                }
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
                    let cur_opt = (!cur.is_empty()).then_some(cur);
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
                if val.is_empty() {
                    return;
                }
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
                if val.is_empty() {
                    return;
                }
                self.cfg.remember_export_dir(&val);
                let _ = self.cfg.save();
                let lang = self.lang.code().to_string();
                let theme = self.cfg.theme.as_str().to_string();
                tokio::spawn(async move {
                    ensure_parent_dir(&val);
                    match api.export_backup(&format, &scope, include_secrets, &lang, &theme).await {
                        Ok(body) => send_write_result(&tx, &val, body, format!("Exported to {}", val)).await,
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            InputAction::ImportBackupPath { conflict_mode } => {
                if val.is_empty() {
                    return;
                }
                tokio::spawn(async move {
                    match std::fs::read_to_string(&val) {
                        Ok(content) => {
                            let fmt = if val.to_ascii_lowercase().ends_with(".csv") { "csv" } else { "json" };
                            match api.import_backup(fmt, &content, true, true, true, &conflict_mode, false).await {
                                Ok(rep) => {
                                    let _ = tx
                                        .send(BgResult::Toast(
                                            ToastKind::Ok,
                                            format!("Restored: +{} added, {} updated", rep.added_targets, rep.updated_targets),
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
            InputAction::ExportZipPath { target_id, username } => {
                if val.is_empty() {
                    return;
                }
                self.cfg.remember_export_dir(&val);
                let _ = self.cfg.save();
                self.toast(ToastKind::Info, format!("Exporting @{} archive...", username));
                tokio::spawn(async move {
                    ensure_parent_dir(&val);
                    let path = std::path::PathBuf::from(&val);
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
                let mut updated = self
                    .notif_rules
                    .iter()
                    .find(|r| r.scope_key == scope_key)
                    .cloned()
                    .unwrap_or_else(|| NotificationRule {
                        scope_key: scope_key.clone(),
                        ..NotificationRule::default()
                    });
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
                if val.is_empty() {
                    return;
                }
                self.spawn_update_setting("telegram_bot_token", json!(val), "Telegram bot token saved".into());
            }
            InputAction::EditTelegramChatId => {
                self.spawn_update_setting("telegram_chat_id", json!(val), "Telegram chat ID updated".into());
            }
            InputAction::SyncCommentShortcode(tid) => {
                if val.is_empty() {
                    return;
                }
                self.toast(ToastKind::Info, format!("Syncing comments for /p/{}...", val));
                tokio::spawn(async move {
                    let sync_err = match api.sync_post_comments(&tid, &val, None).await {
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
                        let toast = if count > 0 {
                            BgResult::Toast(ToastKind::Ok, format!("Synced {} comments", count))
                        } else if let Some(msg) = sync_err {
                            BgResult::Toast(ToastKind::Warn, msg)
                        } else {
                            BgResult::Toast(ToastKind::Info, "0 comments found for this post".into())
                        };
                        let _ = tx.send(toast).await;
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
            InputAction::ExportCommentsPath { target_id, shortcode } => {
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
                let snapshot: Vec<PostComment> = self.filtered_detail_comments().into_iter().cloned().collect();
                tokio::spawn(async move {
                    ensure_parent_dir(&val);
                    let payload = if let Some(ref sc) = shortcode {
                        api.export_post_comments(&target_id, sc, &fmt).await
                    } else {
                        Ok(format_comments_local_export(&snapshot, &fmt))
                    };
                    match payload {
                        Ok(body) => send_write_result(&tx, &val, body, format!("Exported comments to {}", val)).await,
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
                let fmt = if val.to_ascii_lowercase().ends_with(".json") { "json" } else { "txt" };
                let lvl = self.logs_level.clone();
                let cat = self.logs_network_only.then(|| "network".to_string());
                let probs = self.logs_problems_only;
                let q = (!self.logs_search.trim().is_empty()).then(|| self.logs_search.clone());
                tokio::spawn(async move {
                    ensure_parent_dir(&val);
                    match api
                        .export_dev_logs_filtered(fmt, lvl.as_deref(), None, q.as_deref(), cat.as_deref(), probs)
                        .await
                    {
                        Ok(body) => send_write_result(&tx, &val, body, format!("Exported logs to {}", val)).await,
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
                self.toast(ToastKind::Ok, format!("{}: {}", tr(self.lang, Key::SetExportDir), lbl));
            }
        }
    }

    fn parse_and_update_setting(
        &mut self,
        val: &str,
        min: i64,
        max: i64,
        err_hint: &str,
        setting_key: &str,
        label: &str,
    ) {
        let Ok(n) = val.parse::<i64>() else {
            self.toast(ToastKind::Err, err_hint);
            return;
        };
        let clamped = n.clamp(min, max);
        self.spawn_update_setting(setting_key, json!(clamped), format!("{}: {}", label, clamped));
    }
}

fn ensure_parent_dir(path: &str) {
    if let Some(parent) = std::path::Path::new(path).parent() {
        if !parent.as_os_str().is_empty() {
            let _ = std::fs::create_dir_all(parent);
        }
    }
}

async fn send_write_result(
    tx: &tokio::sync::mpsc::Sender<BgResult>,
    path: &str,
    body: String,
    ok_msg: String,
) {
    let msg = match std::fs::write(path, body) {
        Ok(_) => BgResult::Toast(ToastKind::Ok, ok_msg),
        Err(e) => BgResult::Toast(ToastKind::Err, e.to_string()),
    };
    let _ = tx.send(msg).await;
}
