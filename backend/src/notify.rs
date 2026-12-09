use anyhow::Result;
use chrono::{Local, Timelike};
use reqwest::Client;
use std::process::Command;
use tracing::{error, info, warn};

use crate::db::Database;
use crate::models::NotificationRule;

#[derive(Clone)]
pub struct Notifier {
    db: Database,
    http_client: Client,
}

fn escape_telegram_html(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for ch in raw.chars() {
        match ch {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            _ => out.push(ch),
        }
    }
    out
}

fn is_in_quiet_hours(start: Option<&str>, end: Option<&str>) -> bool {
    let (Some(s), Some(e)) = (start, end) else {
        return false;
    };
    let parse_mins = |raw: &str| -> Option<u32> {
        let mut p = raw.trim().split(':');
        let h: u32 = p.next()?.parse().ok()?;
        let m: u32 = p.next()?.parse().ok()?;
        if h < 24 && m < 60 {
            Some(h * 60 + m)
        } else {
            None
        }
    };
    let (Some(sm), Some(em)) = (parse_mins(s), parse_mins(e)) else {
        return false;
    };
    let now = Local::now();
    let cur = now.hour() * 60 + now.minute();
    if sm <= em {
        cur >= sm && cur < em
    } else {
        cur >= sm || cur < em
    }
}

fn rule_allows_event(rule: &NotificationRule, event_type: &str) -> bool {
    if !rule.enabled {
        return false;
    }
    match event_type {
        "privacy_change" | "account_opened" | "account_closed" => rule.privacy_change,
        "bio_change" | "full_name_change" | "username_change" => rule.bio_change,
        "avatar_change" => rule.avatar_change,
        "post_count_change" | "post_added" => rule.post_count_change,
        "post_vanished" => rule.post_vanished,
        "story_added"
        | "story_posted"
        | "story_vanished"
        | "highlight_added"
        | "highlight_updated"
        | "highlight_vanished"
        | "highlight_item_vanished" => rule.story_added,
        "followers_change" | "follower_gained" | "follower_lost" | "follower_pool_flush" | "follower_spike" => {
            rule.followers_change
        }
        "following_change" | "following_gained" | "following_lost" | "following_pool_flush" => {
            rule.following_change
        }
        _ => true,
    }
}

impl Notifier {
    pub fn new(db: Database) -> Self {
        Self {
            db,
            http_client: Client::new(),
        }
    }

    pub async fn send_event(
        &self,
        target_id: &str,
        username: &str,
        event_type: &str,
        title: &str,
        content: &str,
        high_priority: bool,
    ) -> Result<()> {
        self.send_event_with_media(
            target_id,
            username,
            event_type,
            title,
            content,
            high_priority,
            None,
            None,
            None,
        )
        .await
    }

    #[allow(clippy::too_many_arguments)]
    pub async fn send_event_with_media(
        &self,
        target_id: &str,
        username: &str,
        event_type: &str,
        title: &str,
        content: &str,
        high_priority: bool,
        media_thumbnail: Option<&str>,
        media_type: Option<&str>,
        ref_id: Option<&str>,
    ) -> Result<()> {
        let global_rule = self
            .db
            .get_notification_rule("global")
            .ok()
            .flatten()
            .unwrap_or_default();
        let target_rule = if !target_id.is_empty() {
            self.db.get_notification_rule(target_id).ok().flatten()
        } else {
            None
        };
        let effective = target_rule.as_ref().unwrap_or(&global_rule);
        if !rule_allows_event(effective, event_type) {
            return Ok(());
        }

        // Persist into Notification Center inbox regardless of quiet hours
        let notif_id = self
            .db
            .insert_notification_with_media(
                target_id,
                username,
                event_type,
                title,
                content,
                media_thumbnail,
                media_type,
                ref_id,
            )
            .ok();

        let quiet = is_in_quiet_hours(
            effective.quiet_start.as_deref().or(global_rule.quiet_start.as_deref()),
            effective.quiet_end.as_deref().or(global_rule.quiet_end.as_deref()),
        );
        if quiet && !high_priority {
            info!("[NOTIFY-QUIET] {}: {}", title, content);
            return Ok(());
        }

        self.send_with_id(notif_id, title, content, high_priority).await
    }

    pub async fn send(&self, title: &str, content: &str, high_priority: bool) -> Result<()> {
        self.send_with_id(None, title, content, high_priority).await
    }

    pub async fn send_with_id(
        &self,
        notif_id: Option<i64>,
        title: &str,
        content: &str,
        high_priority: bool,
    ) -> Result<()> {
        info!("[NOTIFY] {}: {}", title, content);

        // Termux notification with localized Mark Read & Dismiss action buttons
        let priority_flag = if high_priority { "high" } else { "default" };
        let termux_api_enabled = self
            .db
            .get_setting("enable_termux_api")?
            .map(|v| v == "true" || v == "1")
            .unwrap_or(true);

        if termux_api_enabled {
            let lang_raw = self
                .db
                .get_setting("notification_language")
                .ok()
                .flatten()
                .unwrap_or_else(|| "az".to_string());
            let lang = lang_raw
                .trim()
                .to_lowercase()
                .split(['-', '_'])
                .next()
                .unwrap_or("az")
                .to_string();
            let (read_label, dismiss_label) = match lang.as_str() {
                "tr" => ("Okundu", "Kapat"),
                "ru" => ("Прочитано", "Скрыть"),
                "en" => ("Mark Read", "Dismiss"),
                _ => ("Oxundu", "Ləğv et"),
            };
            let termux_id = match notif_id {
                Some(id) => format!("instalogger-{}", id),
                None => format!("instalogger-{}", chrono::Utc::now().timestamp_millis()),
            };
            let port = std::env::var("PORT")
                .ok()
                .or_else(|| std::env::var("INSTALOGGER_PORT").ok())
                .filter(|p| !p.trim().is_empty())
                .unwrap_or_else(|| "3000".to_string());

            let mut cmd = Command::new("termux-notification");
            cmd.arg("--id")
                .arg(&termux_id)
                .arg("--title")
                .arg(title)
                .arg("--content")
                .arg(content)
                .arg("--priority")
                .arg(priority_flag);

            if let Some(id) = notif_id {
                let mark_read_cmd = format!(
                    "curl -fsS -X POST http://127.0.0.1:{}/api/notifications/{}/read >/dev/null 2>&1; termux-notification-remove {}",
                    port, id, termux_id
                );
                let dismiss_cmd = format!("termux-notification-remove {}", termux_id);
                cmd.arg("--button1")
                    .arg(read_label)
                    .arg("--button1-action")
                    .arg(mark_read_cmd)
                    .arg("--button2")
                    .arg(dismiss_label)
                    .arg("--button2-action")
                    .arg(dismiss_cmd);
            } else {
                let dismiss_cmd = format!("termux-notification-remove {}", termux_id);
                cmd.arg("--button1")
                    .arg(dismiss_label)
                    .arg("--button1-action")
                    .arg(dismiss_cmd);
            }

            let res = cmd.output();

            if let Err(e) = res {
                warn!("termux-notification command not available: {}", e);
            }
        }

        // Telegram notification
        let token_opt = self.db.get_setting("telegram_bot_token")?;
        let chat_id_opt = self.db.get_setting("telegram_chat_id")?;

        if let (Some(token), Some(chat_id)) = (token_opt, chat_id_opt) {
            if !token.is_empty() && !chat_id.is_empty() {
                let text = format!(
                    "<b>{}</b>\n{}",
                    escape_telegram_html(title),
                    escape_telegram_html(content)
                );
                let url = format!("https://api.telegram.org/bot{}/sendMessage", token);
                let payload = serde_json::json!({
                    "chat_id": chat_id,
                    "text": text,
                    "parse_mode": "HTML"
                });

                if let Err(e) = self.http_client.post(&url).json(&payload).send().await {
                    error!("Failed to send Telegram notification: {}", e);
                }
            }
        }

        Ok(())
    }
}
