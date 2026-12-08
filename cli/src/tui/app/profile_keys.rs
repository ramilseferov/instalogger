use crossterm::event::{KeyCode, KeyEvent};
use serde_json::json;
use std::collections::HashSet;

use crate::i18n::{tr, Key};
use crate::tui::media_viewer;

use super::{
    App, BgResult, ConfirmAction, InputAction, Modal, ProfileTab, Screen, ToastKind, Workspace,
};

impl App {
    pub(super) fn handle_profile_detail_key(&mut self, key: KeyEvent) {
        match key.code {
            KeyCode::Esc | KeyCode::Backspace => {
                self.screen = Screen::Main;
                return;
            }
            KeyCode::Char('q') => {
                self.should_quit = true;
                return;
            }
            KeyCode::Tab | KeyCode::Right => {
                self.detail_tab = self.detail_tab.next();
                return;
            }
            KeyCode::BackTab | KeyCode::Left => {
                self.detail_tab = self.detail_tab.prev();
                return;
            }
            KeyCode::Char('R') => {
                if let Some(t) = self.detail_target.clone() {
                    self.load_profile_detail(t);
                }
                return;
            }
            _ => {}
        }

        let Some(target) = self.detail_target.clone() else {
            return;
        };

        match self.detail_tab {
            ProfileTab::Overview => match key.code {
                KeyCode::Char('[') => {
                    self.detail_range_idx = (self.detail_range_idx + 3) % 4;
                    self.load_profile_detail(target);
                }
                KeyCode::Char(']') => {
                    self.detail_range_idx = (self.detail_range_idx + 1) % 4;
                    self.load_profile_detail(target);
                }
                KeyCode::Char('m') => {
                    self.detail_chart_mode = (self.detail_chart_mode + 1) % 3;
                }
                KeyCode::Char('c') => {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.check_target_now(&target.id).await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Checked @{}", target.username))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        }
                    });
                }
                KeyCode::Char('s') => {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        if api.sync_target_media(&target.id).await.is_ok() {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Media sync started for @{}", target.username))).await;
                        }
                    });
                }
                _ => {}
            },
            ProfileTab::Media => {
                let len = self.filtered_detail_media().len();
                match key.code {
                    KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                        self.detail_media_sel = (self.detail_media_sel + 1).min(len - 1);
                    }
                    KeyCode::Up | KeyCode::Char('k') => {
                        self.detail_media_sel = self.detail_media_sel.saturating_sub(1);
                    }
                    KeyCode::Char('g') | KeyCode::Home => {
                        self.detail_media_sel = 0;
                    }
                    KeyCode::Char('G') | KeyCode::End if len > 0 => {
                        self.detail_media_sel = len - 1;
                    }
                    KeyCode::Char('f') => {
                        self.detail_media_filter = (self.detail_media_filter + 1) % 6;
                        self.detail_media_sel = 0;
                    }
                    KeyCode::Char('/') => {
                        self.modal = Some(Modal::Input {
                            title: "Search Media".into(),
                            hint: "Filter by shortcode, ID, or caption (empty to clear)".into(),
                            value: self.detail_media_search.clone(),
                            masked: false,
                            action: InputAction::SearchMedia,
                        });
                    }
                    KeyCode::Enter => {
                        let picked = self
                            .filtered_detail_media()
                            .get(self.detail_media_sel)
                            .copied()
                            .cloned();
                        if let Some(m) = picked {
                            self.open_media_viewer_for_media(&target, &m);
                        }
                    }
                    KeyCode::Char('d') => {
                        let picked = self
                            .filtered_detail_media()
                            .get(self.detail_media_sel)
                            .copied()
                            .cloned();
                        if let Some(m) = picked {
                            self.modal = Some(Modal::Confirm {
                                title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                                message: format!("Delete archived media {}?", m.id),
                                action: ConfirmAction::DeleteMedia {
                                    target_id: target.id,
                                    media_id: m.id,
                                },
                            });
                        }
                    }
                    _ => {}
                }
            }
            ProfileTab::Avatars => match key.code {
                KeyCode::Down | KeyCode::Char('j') if !self.detail_avatars.is_empty() => {
                    self.detail_avatars_sel = (self.detail_avatars_sel + 1).min(self.detail_avatars.len() - 1);
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.detail_avatars_sel = self.detail_avatars_sel.saturating_sub(1);
                }
                KeyCode::Char('g') | KeyCode::Home => {
                    self.detail_avatars_sel = 0;
                }
                KeyCode::Char('G') | KeyCode::End if !self.detail_avatars.is_empty() => {
                    self.detail_avatars_sel = self.detail_avatars.len() - 1;
                }
                KeyCode::Enter => {
                    if let Some(av) = self.detail_avatars.get(self.detail_avatars_sel).cloned() {
                        self.open_media_viewer_for_avatar(&target, &av);
                    }
                }
                KeyCode::Char('c') => {
                    self.toast(
                        ToastKind::Info,
                        format!("Checking @{} & archiving profile photo...", target.username),
                    );
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    let tid = target.id.clone();
                    let uname = target.username.clone();
                    tokio::spawn(async move {
                        match api.check_target_now(&tid).await {
                            Ok(_) => {
                                let _ = tx
                                    .send(BgResult::Toast(
                                        ToastKind::Ok,
                                        format!("Checked @{} — avatars refreshed", uname),
                                    ))
                                    .await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
                KeyCode::Char('d') => {
                    if let Some(av) = self.detail_avatars.get(self.detail_avatars_sel).cloned() {
                        let fname = av.rsplit('/').next().unwrap_or(&av).to_string();
                        self.modal = Some(Modal::Confirm {
                            title: tr(self.lang, Key::ConfirmDeleteTitle).into(),
                            message: format!("Delete avatar {}?", fname),
                            action: ConfirmAction::DeleteAvatar {
                                target_id: target.id,
                                filename: fname,
                            },
                        });
                    }
                }
                _ => {}
            },
            ProfileTab::Followers => match key.code {
                KeyCode::Char('f') => {
                    self.detail_rels_kind = (self.detail_rels_kind + 1) % 3;
                    self.detail_rels_sel = 0;
                }
                KeyCode::Char('/') => {
                    self.modal = Some(Modal::Input {
                        title: "Search Audience".into(),
                        hint: "Filter username, full name, or audit event (empty to clear)".into(),
                        value: self.detail_rels_search.clone(),
                        masked: false,
                        action: InputAction::SearchFollowers,
                    });
                }
                KeyCode::Down | KeyCode::Char('j') => {
                    let len = match self.detail_rels_kind {
                        0 => self.filtered_detail_followers().len(),
                        1 => self.filtered_detail_following().len(),
                        _ => self.filtered_detail_audits().len(),
                    };
                    if len > 0 {
                        self.detail_rels_sel = (self.detail_rels_sel + 1).min(len - 1);
                    }
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.detail_rels_sel = self.detail_rels_sel.saturating_sub(1);
                }
                KeyCode::Char('g') | KeyCode::Home => {
                    self.detail_rels_sel = 0;
                }
                KeyCode::Char('G') | KeyCode::End => {
                    let len = match self.detail_rels_kind {
                        0 => self.filtered_detail_followers().len(),
                        1 => self.filtered_detail_following().len(),
                        _ => self.filtered_detail_audits().len(),
                    };
                    if len > 0 {
                        self.detail_rels_sel = len - 1;
                    }
                }
                KeyCode::Char('s') => {
                    self.toast(ToastKind::Info, format!("Syncing followers for @{}...", target.username));
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        match api.sync_relationships(&target.id).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Followers synced".into())).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
                _ => {}
            },
            ProfileTab::Comments => {
                let filtered_len = self.filtered_detail_comments().len();
                match key.code {
                    KeyCode::Down | KeyCode::Char('j') if filtered_len > 0 => {
                        self.detail_comments_sel = (self.detail_comments_sel + 1).min(filtered_len - 1);
                    }
                    KeyCode::Up | KeyCode::Char('k') => {
                        self.detail_comments_sel = self.detail_comments_sel.saturating_sub(1);
                    }
                    KeyCode::Char('g') | KeyCode::Home => {
                        self.detail_comments_sel = 0;
                    }
                    KeyCode::Char('G') | KeyCode::End if filtered_len > 0 => {
                        self.detail_comments_sel = filtered_len - 1;
                    }
                    KeyCode::Char('f') => {
                        self.detail_comments_filter = (self.detail_comments_filter + 1) % 4;
                        self.detail_comments_sel = 0;
                    }
                    KeyCode::Char('/') => {
                        self.modal = Some(Modal::Input {
                            title: "Search Comments".into(),
                            hint: "Filter by author, text, or post shortcode (empty to clear)".into(),
                            value: self.detail_comments_search.clone(),
                            masked: false,
                            action: InputAction::SearchComments,
                        });
                    }
                    KeyCode::Char('p') => {
                        let mut counts = std::collections::HashMap::<String, usize>::new();
                        for c in &self.detail_comments {
                            *counts.entry(c.post_id.clone()).or_insert(0) += 1;
                        }
                        let mut items: Vec<(Option<String>, String)> = vec![(
                            None,
                            format!("All Archived Posts ({} comments)", self.detail_comments.len()),
                        )];
                        let mut seen = HashSet::new();
                        for m in &self.detail_media {
                            let mt = m.media_type.to_ascii_lowercase();
                            if matches!(mt.as_str(), "post" | "reel" | "carousel" | "image" | "video")
                                && seen.insert(m.id.clone())
                            {
                                let n = counts.get(&m.id).copied().unwrap_or(0);
                                let cap = m
                                    .caption
                                    .as_deref()
                                    .unwrap_or("")
                                    .replace('\n', " ");
                                let short_cap: String = cap.chars().take(34).collect();
                                items.push((
                                    Some(m.id.clone()),
                                    format!("/p/{}  ({} comments)  {}", m.id, n, short_cap),
                                ));
                            }
                        }
                        for (pid, n) in counts {
                            if seen.insert(pid.clone()) {
                                items.push((Some(pid.clone()), format!("/p/{}  ({} comments)", pid, n)));
                            }
                        }
                        let selected = self
                            .detail_comments_post_filter
                            .as_ref()
                            .and_then(|cur| {
                                items
                                    .iter()
                                    .position(|(sc, _)| sc.as_deref() == Some(cur.as_str()))
                            })
                            .unwrap_or(0);
                        self.modal = Some(Modal::PostPicker {
                            target_id: target.id,
                            items,
                            selected,
                        });
                    }
                    KeyCode::Char('s') => {
                        let default_sc = self
                            .detail_comments_post_filter
                            .clone()
                            .or_else(|| {
                                self.filtered_detail_comments()
                                    .get(self.detail_comments_sel)
                                    .map(|c| c.post_id.clone())
                            })
                            .unwrap_or_else(|| self.detail_comments_shortcode.clone());
                        self.modal = Some(Modal::Input {
                            title: "Load / Sync Post Comments".into(),
                            hint: "Enter post shortcode (e.g. C9xK2pL)".into(),
                            value: default_sc,
                            masked: false,
                            action: InputAction::SyncCommentShortcode(target.id),
                        });
                    }
                    KeyCode::Char('A') => {
                        let api = self.api.clone();
                        let tx = self.bg_tx.clone();
                        tokio::spawn(async move {
                            match api.archive_all_comments(&target.id, None, None).await {
                                Ok(job) => {
                                    let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Batch comment archive started ({} posts)", job.total_posts))).await;
                                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                                }
                                Err(e) => {
                                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                                }
                            }
                        });
                    }
                    KeyCode::Char('X') => {
                        let api = self.api.clone();
                        let tx = self.bg_tx.clone();
                        tokio::spawn(async move {
                            let _ = api.cancel_comment_archive(&target.id).await;
                            let _ = tx.send(BgResult::Toast(ToastKind::Warn, "Batch comment archive cancelled".into())).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        });
                    }
                    KeyCode::Char('t') => {
                        let author = self
                            .filtered_detail_comments()
                            .get(self.detail_comments_sel)
                            .map(|c| c.author_username.clone());
                        if let Some(username) = author {
                            let api = self.api.clone();
                            let tx = self.bg_tx.clone();
                            let tid = target.id.clone();
                            let tname = target.username.clone();
                            tokio::spawn(async move {
                                match api
                                    .add_comment_tracker(
                                        &username,
                                        Some(&tid),
                                        Some(&format!("Added from @{} comments", tname)),
                                    )
                                    .await
                                {
                                    Ok(_) => {
                                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Tracking commenter @{}", username))).await;
                                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Trackers)).await;
                                    }
                                    Err(e) => {
                                        let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                                    }
                                }
                            });
                        }
                    }
                    KeyCode::Char('e') => {
                        let sc = self.detail_comments_post_filter.clone();
                        let default_file = match sc.as_deref() {
                            Some(code) => format!("comments_{}_{}.json", target.username, code),
                            None => format!("comments_{}_all.json", target.username),
                        };
                        self.prompt_or_run_export(
                            "Export Comments (.json, .csv, .txt, .md)".into(),
                            &default_file,
                            InputAction::ExportCommentsPath {
                                target_id: target.id,
                                shortcode: sc,
                            },
                        );
                    }
                    KeyCode::Enter => {
                        let picked = self
                            .filtered_detail_comments()
                            .get(self.detail_comments_sel)
                            .copied()
                            .cloned();
                        if let Some(c) = picked {
                            let mut lines = vec![
                                format!("Author:    @{} ({})", c.author_username, c.author_full_name),
                                format!("Post:      /p/{}", c.post_id),
                                format!("CommentID: {}", c.id),
                                format!(
                                    "Status:    {}",
                                    if c.is_deleted { "DELETED" } else { "Live" }
                                ),
                                format!("Likes:     {}   Replies: {}", c.like_count, c.reply_count),
                                format!("Created:   {}", c.created_at),
                            ];
                            if let Some(ref parent) = c.parent_comment_id {
                                lines.push(format!("Reply To:  {}", parent));
                            }
                            if let Some(ref del) = c.deleted_at {
                                lines.push(format!("DeletedAt: {}", del));
                            }
                            if let Some(ref mt) = c.media_type {
                                if !mt.is_empty() {
                                    lines.push(format!("Media:     {}", mt));
                                }
                            }
                            if let Some(ref mu) = c.media_url {
                                if !mu.is_empty() {
                                    lines.push(format!("Media URL: {}", mu));
                                }
                            }
                            lines.push(String::new());
                            lines.push("Text:".to_string());
                            lines.push(c.text);
                            self.modal = Some(Modal::DetailViewer {
                                title: format!("Comment · @{}", c.author_username),
                                lines,
                                scroll: 0,
                            });
                        }
                    }
                    _ => {}
                }
            }
            ProfileTab::Reposts => match key.code {
                KeyCode::Down | KeyCode::Char('j') if !self.detail_reposts.is_empty() => {
                    self.detail_reposts_sel = (self.detail_reposts_sel + 1).min(self.detail_reposts.len() - 1);
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.detail_reposts_sel = self.detail_reposts_sel.saturating_sub(1);
                }
                KeyCode::Char('g') | KeyCode::Home => {
                    self.detail_reposts_sel = 0;
                }
                KeyCode::Char('G') | KeyCode::End if !self.detail_reposts.is_empty() => {
                    self.detail_reposts_sel = self.detail_reposts.len() - 1;
                }
                KeyCode::Char('s') => {
                    self.toast(ToastKind::Info, "Syncing reposts...");
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        match api.sync_reposts(&target.id).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Reposts synced".into())).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
                KeyCode::Char('o') | KeyCode::Enter => {
                    if let Some(rp) = self.detail_reposts.get(self.detail_reposts_sel).cloned() {
                        self.toast(ToastKind::Info, format!("Opening repost {}...", rp.original_shortcode));
                        let api = self.api.clone();
                        let tx = self.bg_tx.clone();
                        tokio::spawn(async move {
                            match api.open_repost(&target.id, &rp.id).await {
                                Ok(v) => {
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
                                    let is_vid = media_viewer::is_video_hint(&mt, &rel);
                                    let bytes = if is_vid {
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
                                Err(e) => {
                                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                                }
                            }
                        });
                    }
                }
                _ => {}
            },
            ProfileTab::Timeline => match key.code {
                KeyCode::Down | KeyCode::Char('j') if !self.detail_logs.is_empty() => {
                    self.detail_logs_sel = (self.detail_logs_sel + 1).min(self.detail_logs.len() - 1);
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.detail_logs_sel = self.detail_logs_sel.saturating_sub(1);
                }
                KeyCode::Char('g') | KeyCode::Home => {
                    self.detail_logs_sel = 0;
                }
                KeyCode::Char('G') | KeyCode::End if !self.detail_logs.is_empty() => {
                    self.detail_logs_sel = self.detail_logs.len() - 1;
                }
                KeyCode::Enter => {
                    if let Some(log) = self.detail_logs.get(self.detail_logs_sel) {
                        let lines = vec![
                            format!("Profile:   @{}", target.username),
                            format!("Event:     {}", log.event_type),
                            format!("Timestamp: {}", log.timestamp),
                            String::new(),
                            "Before:".to_string(),
                            if log.old_value.is_empty() { "—".into() } else { log.old_value.clone() },
                            String::new(),
                            "After:".to_string(),
                            if log.new_value.is_empty() { "—".into() } else { log.new_value.clone() },
                        ];
                        self.modal = Some(Modal::DetailViewer {
                            title: format!("Timeline · {}", log.event_type),
                            lines,
                            scroll: 0,
                        });
                    }
                }
                _ => {}
            },
            ProfileTab::Policies => match key.code {
                KeyCode::Down | KeyCode::Char('j') => {
                    self.detail_policy_sel = (self.detail_policy_sel + 1).min(5);
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.detail_policy_sel = self.detail_policy_sel.saturating_sub(1);
                }
                KeyCode::Enter | KeyCode::Char(' ') => {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    match self.detail_policy_sel {
                        0 => {
                            let next = if target.status == "paused" { "active" } else { "paused" };
                            tokio::spawn(async move {
                                let _ = api.set_target_status(&target.id, next).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            });
                        }
                        1 => {
                            let next = !target.turbo_mode;
                            tokio::spawn(async move {
                                let _ = api.set_target_turbo(&target.id, next).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            });
                        }
                        2 => {
                            self.modal = Some(Modal::Input {
                                title: format!("Check Interval · @{}", target.username),
                                hint: "Seconds between checks (30 - 86400)".into(),
                                value: target.check_interval_seconds.to_string(),
                                masked: false,
                                action: InputAction::SetTargetInterval(target.id),
                            });
                        }
                        3 => {
                            let next = match target.session_policy.as_str() {
                                "auto" => "use_session",
                                "use_session" => "no_session",
                                _ => "auto",
                            };
                            tokio::spawn(async move {
                                let _ = api.set_target_policies(&target.id, Some(next), None).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            });
                        }
                        4 => {
                            let next = match target.api_gateway_policy.as_str() {
                                "global" => "fallback",
                                "fallback" => "priority",
                                "priority" => "off",
                                _ => "global",
                            };
                            tokio::spawn(async move {
                                let _ = api.set_target_policies(&target.id, None, Some(next)).await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            });
                        }
                        _ => {
                            let next = match self.detail_pool.override_mode.as_str() {
                                "GLOBAL" => "OFF",
                                "OFF" => "FIXED_COUNT",
                                "FIXED_COUNT" => "PERCENTAGE",
                                "PERCENTAGE" => "AUTO_ADAPTIVE",
                                _ => "GLOBAL",
                            };
                            let p = self.detail_pool.clone();
                            tokio::spawn(async move {
                                let _ = api
                                    .update_target_pool(
                                        &target.id,
                                        json!({
                                            "override_mode": next,
                                            "custom_threshold": p.custom_threshold,
                                            "custom_percent": p.custom_percent,
                                            "custom_digest_minutes": p.custom_digest_minutes,
                                            "custom_cooldown_minutes": p.custom_cooldown_minutes
                                        }),
                                    )
                                    .await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            });
                        }
                    }
                }
                KeyCode::Char('f') => {
                    let api = self.api.clone();
                    let tx = self.bg_tx.clone();
                    tokio::spawn(async move {
                        let _ = api.flush_target_pool(&target.id).await;
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Follower pool flushed".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                    });
                }
                _ => {}
            },
        }
    }

}
