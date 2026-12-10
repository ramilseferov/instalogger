use serde_json::json;
use std::collections::HashSet;

use crate::api::dto::{
    ArchivedMedia, DevLogEntry, DownloadItem, FollowerAudit, NotificationRecord, PostComment,
    RelationshipUser, Target,
};

use crate::i18n::{loc, t_target_status, tr, Key};

use super::{App, PaletteCmd, PaletteEntry, Workspace};

impl App {
    pub fn filtered_detail_media(&self) -> Vec<&ArchivedMedia> {
        let q = self.detail_media_search.trim().to_ascii_lowercase();
        self.detail_media
            .iter()
            .filter(|m| {
                let mt = m.media_type.to_ascii_lowercase();
                let kind_ok = match self.detail_media_filter {
                    1 => mt.contains("post") || mt == "image" || mt == "carousel",
                    2 => mt.contains("reel") || mt.contains("video"),
                    3 => mt.contains("story"),
                    4 => mt.contains("highlight"),
                    5 => m.is_vanished,
                    _ => true,
                };
                let q_ok = q.is_empty()
                    || m.id.to_ascii_lowercase().contains(&q)
                    || m.media_type.to_ascii_lowercase().contains(&q)
                    || m.caption
                        .as_deref()
                        .unwrap_or("")
                        .to_ascii_lowercase()
                        .contains(&q)
                    || m.highlight_title
                        .as_deref()
                        .unwrap_or("")
                        .to_ascii_lowercase()
                        .contains(&q);
                kind_ok && q_ok
            })
            .collect()
    }

    pub fn filtered_detail_comments(&self) -> Vec<&PostComment> {
        let q = self.detail_comments_search.trim().to_ascii_lowercase();
        let tracked_set: HashSet<String> = self
            .trackers
            .iter()
            .filter(|t| t.enabled)
            .map(|t| t.tracked_username.trim().trim_start_matches('@').to_ascii_lowercase())
            .collect();
        self.detail_comments
            .iter()
            .filter(|c| {
                if let Some(ref sc) = self.detail_comments_post_filter {
                    if !c.post_id.eq_ignore_ascii_case(sc) {
                        return false;
                    }
                }
                let f_ok = match self.detail_comments_filter {
                    1 => c.is_deleted,
                    2 => c.parent_comment_id.is_some(),
                    3 => tracked_set
                        .contains(&c.author_username.trim().trim_start_matches('@').to_ascii_lowercase()),
                    _ => true,
                };
                if !f_ok {
                    return false;
                }
                if !q.is_empty() {
                    let hit = c.author_username.to_ascii_lowercase().contains(&q)
                        || c.author_full_name.to_ascii_lowercase().contains(&q)
                        || c.text.to_ascii_lowercase().contains(&q)
                        || c.post_id.to_ascii_lowercase().contains(&q);
                    if !hit {
                        return false;
                    }
                }
                true
            })
            .collect()
    }

    pub fn filtered_detail_followers(&self) -> Vec<&RelationshipUser> {
        filter_relationships(&self.detail_rels.followers, &self.detail_rels_search)
    }

    pub fn filtered_detail_following(&self) -> Vec<&RelationshipUser> {
        filter_relationships(&self.detail_rels.following, &self.detail_rels_search)
    }

    pub fn filtered_detail_audits(&self) -> Vec<&FollowerAudit> {
        let q = self.detail_rels_search.trim().to_ascii_lowercase();
        self.detail_rels
            .audits
            .iter()
            .filter(|a| {
                q.is_empty()
                    || a.username.to_ascii_lowercase().contains(&q)
                    || a.full_name.to_ascii_lowercase().contains(&q)
                    || a.event_type.to_ascii_lowercase().contains(&q)
            })
            .collect()
    }

    pub fn filtered_targets(&self) -> Vec<&Target> {
        let q = self.targets_filter.to_ascii_lowercase();
        self.targets
            .iter()
            .filter(|t| {
                let st_ok = match self.targets_status_filter {
                    1 => t.status == "active",
                    2 => t.status == "paused",
                    3 => t.turbo_mode,
                    4 => t.is_private,
                    5 => t.status == "error",
                    _ => true,
                };
                let q_ok = q.is_empty()
                    || t.username.to_ascii_lowercase().contains(&q)
                    || t.full_name.to_ascii_lowercase().contains(&q);
                st_ok && q_ok
            })
            .collect()
    }

    pub fn filtered_downloads(&self) -> Vec<&DownloadItem> {
        self.downloads
            .items
            .iter()
            .filter(|d| self.download_filter.matches(&d.status))
            .collect()
    }

    pub fn filtered_notifications(&self) -> Vec<&NotificationRecord> {
        self.notifications
            .notifications
            .iter()
            .filter(|n| !self.notif_unread_only || !n.is_read)
            .collect()
    }

    pub fn is_network_log(entry: &DevLogEntry) -> bool {
        let tag_l = entry.tag.to_ascii_lowercase();
        if matches!(
            tag_l.as_str(),
            "networkshield"
                | "tor"
                | "proxy"
                | "nettransport"
                | "relaygateway"
                | "relaygatewaypy"
                | "socks"
                | "network"
        ) {
            return true;
        }
        let msg_l = entry.message.to_ascii_lowercase();
        msg_l.contains("tor ")
            || msg_l.contains("socks5")
            || msg_l.contains("proxy")
            || msg_l.contains("kill-switch")
            || msg_l.contains("snowflake")
            || msg_l.contains("obfs4")
            || msg_l.contains("newnym")
            || msg_l.contains("shield")
    }

    pub fn build_palette_matches(&self, query: &str) -> Vec<PaletteEntry> {
        let l = self.lang;
        let q = query.trim().to_ascii_lowercase();
        let mut all = Vec::new();
        let ws_word = loc(l, "Bölmə", "Workspace", "Раздел", "Alan");
        for ws in Workspace::ALL {
            all.push(PaletteEntry {
                label: ws.label(l).to_string(),
                detail: format!("{} [{}]", ws_word, (ws as usize) + 1),
                cmd: PaletteCmd::SwitchWorkspace(ws),
            });
        }
        let flw_word = tr(l, Key::LblFollowers).to_ascii_lowercase();
        for t in &self.targets {
            all.push(PaletteEntry {
                label: format!("@{}", t.username),
                detail: format!("{} {} · {}", t.followers_count, flw_word, t_target_status(l, &t.status)),
                cmd: PaletteCmd::OpenProfile(t.id.clone()),
            });
        }
        let act_tag = loc(l, "Əməliyyat", "Action", "Действие", "İşlem");
        let daemon_tag = loc(l, "Servis", "Daemon", "Служба", "Servis");
        let actions = [
            (
                loc(l, "Bütün yükləmələri dayandır", "Pause All Downloads", "Приостановить все загрузки", "Tüm indirmeleri duraklat"),
                act_tag,
                PaletteCmd::PauseAllDownloads,
            ),
            (
                loc(l, "Bütün yükləmələri davam etdir", "Resume All Downloads", "Возобновить все загрузки", "Tüm indirmeleri sürdür"),
                act_tag,
                PaletteCmd::ResumeAllDownloads,
            ),
            (
                loc(l, "Cloud API Gateway-i test et", "Test Cloud API Gateway", "Проверить Cloud API Gateway", "Cloud API Gateway'i test et"),
                act_tag,
                PaletteCmd::TestGateway,
            ),
            (
                loc(l, "Bütün məlumatları yenilə", "Refresh All Data", "Обновить все данные", "Tüm verileri yenile"),
                act_tag,
                PaletteCmd::RefreshAll,
            ),
            (
                loc(l, "Arxa plan servisini yenidən başlat", "Restart Background Service", "Перезапустить фоновую службу", "Arka plan servisini yeniden başlat"),
                daemon_tag,
                PaletteCmd::RestartDaemon,
            ),
        ];
        for (label, detail, cmd) in actions {
            all.push(PaletteEntry {
                label: label.into(),
                detail: detail.into(),
                cmd,
            });
        }
        if self.auth.enabled {
            all.push(PaletteEntry {
                label: loc(l, "Paneli kilidlə", "Lock Dashboard", "Заблокировать панель", "Paneli kilitle").into(),
                detail: loc(l, "Təhlükəsizlik", "Security", "Безопасность", "Güvenlik").into(),
                cmd: PaletteCmd::LockNow,
            });
        }

        if q.is_empty() {
            all
        } else {
            all.into_iter()
                .filter(|e| {
                    e.label.to_ascii_lowercase().contains(&q)
                        || e.detail.to_ascii_lowercase().contains(&q)
                })
                .collect()
        }
    }
}

fn filter_relationships<'a>(items: &'a [RelationshipUser], search: &str) -> Vec<&'a RelationshipUser> {
    let q = search.trim().to_ascii_lowercase();
    items
        .iter()
        .filter(|u| {
            q.is_empty()
                || u.username.to_ascii_lowercase().contains(&q)
                || u.full_name.to_ascii_lowercase().contains(&q)
        })
        .collect()
}

pub(in crate::tui::app) fn format_comments_local_export(comments: &[PostComment], fmt: &str) -> String {
    match fmt {
        "csv" => {
            let mut out = String::from("post_id,comment_id,parent_id,author,likes,deleted,created_at,text\n");
            for c in comments {
                let esc = c.text.replace('"', "\"\"").replace('\n', " ");
                out.push_str(&format!(
                    "{},{},{},{},{},{},{},\"{}\"\n",
                    c.post_id,
                    c.id,
                    c.parent_comment_id.as_deref().unwrap_or(""),
                    c.author_username,
                    c.like_count,
                    c.is_deleted,
                    c.created_at,
                    esc
                ));
            }
            out
        }
        "md" => {
            let mut out = format!("# Archived Comments ({})\n\n", comments.len());
            for c in comments {
                let del = if c.is_deleted { " `[DELETED]`" } else { "" };
                let reply = if c.parent_comment_id.is_some() { "  - ↳ " } else { "- " };
                out.push_str(&format!(
                    "{}**@{}**{} (`/p/{}` · {} likes · {}): {}\n",
                    reply,
                    c.author_username,
                    del,
                    c.post_id,
                    c.like_count,
                    c.created_at,
                    c.text.replace('\n', " ")
                ));
            }
            out
        }
        "txt" => {
            let mut out = format!("Archived Comments ({})\n\n", comments.len());
            for c in comments {
                let del = if c.is_deleted { " [DELETED]" } else { "" };
                let reply = if c.parent_comment_id.is_some() { "  -> " } else { "" };
                out.push_str(&format!(
                    "{}@{} (/p/{}){} [{} likes | {}]: {}\n",
                    reply,
                    c.author_username,
                    c.post_id,
                    del,
                    c.like_count,
                    c.created_at,
                    c.text.replace('\n', " ")
                ));
            }
            out
        }
        _ => serde_json::to_string_pretty(&json!({
            "count": comments.len(),
            "comments": comments
        }))
        .unwrap_or_else(|_| "{}".to_string()),
    }
}
