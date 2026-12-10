use serde_json::json;

use crate::api::dto::NotificationRule;
use crate::api::ApiError;
use crate::cli::{NotificationsCmd, RulesCmd};
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{loc, t_yes_no, tr, Key};
use crate::output::format_relative_time;
use crate::output::prompt;
use crate::output::table::{render_responsive, Column};

pub async fn run(ctx: &AppCtx, action: NotificationsCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
    match action {
        NotificationsCmd::Ls {
            unread,
            event_type,
            limit,
        } => {
            let resp = with_auth(ctx, || ctx.api.list_notifications()).await?;
            let items: Vec<_> = resp
                .notifications
                .into_iter()
                .filter(|n| !unread || !n.is_read)
                .filter(|n| {
                    event_type
                        .as_deref()
                        .map(|et| n.event_type.to_ascii_lowercase().contains(&et.to_ascii_lowercase()))
                        .unwrap_or(true)
                })
                .take(limit)
                .collect();

            if ctx.out.json {
                ctx.out.print_json(&json!({
                    "unread_count": resp.unread_count,
                    "notifications": items
                }));
                return Ok(());
            }
            ctx.out.section(&format!(
                "{} · {} {}",
                tr(l, Key::NavAlerts),
                resp.unread_count,
                loc(l, "oxunmamış", "unread", "непрочит.", "okunmamış")
            ));
            if items.is_empty() {
                ctx.out.warn(tr(l, Key::EmptyNotifications));
                return Ok(());
            }
            let cols = vec![
                Column::new("ID", 5, 2).right(),
                Column::new(loc(l, "Profil", "Profile", "Профиль", "Profil"), 14, 1),
                Column::new(loc(l, "Başlıq", "Title", "Заголовок", "Başlık"), 28, 1),
                Column::new(loc(l, "Təfərrüat", "Details", "Детали", "Detaylar"), 28, 3),
                Column::new(loc(l, "Vaxt", "When", "Когда", "Zaman"), 6, 1).right(),
            ];
            let rows = items
                .iter()
                .map(|n| {
                    let mark = if n.is_read { " " } else { "●" };
                    let media_tag = match n.media_type.as_deref().map(|s| s.to_ascii_lowercase()) {
                        Some(ref mt) if mt == "video" || mt == "reel" => "[VIDEO] ",
                        Some(ref mt) if mt == "story" => "[STORY] ",
                        Some(ref mt) if mt == "highlight" => "[HIGHLIGHT] ",
                        Some(ref mt) if mt == "repost" => "[REPOST] ",
                        Some(ref mt) if mt == "avatar" => "[AVATAR] ",
                        Some(ref mt) if !mt.is_empty() => "[MEDIA] ",
                        _ => "",
                    };
                    vec![
                        n.id.to_string(),
                        format!("{} @{}", mark, n.username),
                        format!("{}{}", media_tag, n.title),
                        n.body.clone(),
                        format_relative_time(Some(&n.timestamp)),
                    ]
                })
                .collect::<Vec<_>>();
            print!("{}", render_responsive(&ctx.out, &cols, &rows));
            Ok(())
        }
        NotificationsCmd::Read { id, all } => {
            let resp = if all {
                with_auth(ctx, || ctx.api.mark_all_notifications_read()).await?
            } else if let Some(nid) = id {
                with_auth(ctx, || ctx.api.mark_notification_read(nid)).await?
            } else {
                return Err(ApiError::BadRequest(
                    loc(l, "Bildiriş ID-si göstərin və ya --all əlavə edin", "Specify notification ID or pass --all", "Укажите ID уведомления или --all", "Bildirim ID'si belirtin veya --all kullanın").into(),
                ));
            };
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(if all {
                    loc(l, "Bütün bildirişlər oxunmuş kimi işarələndi.", "All notifications marked read.", "Все уведомления отмечены прочитанными.", "Tüm bildirimler okundu işaretlendi.")
                } else {
                    loc(l, "Bildiriş oxunmuş kimi işarələndi.", "Notification marked read.", "Уведомление отмечено прочитанным.", "Bildirim okundu işaretlendi.")
                });
            }
            Ok(())
        }
        NotificationsCmd::Rm { id } => {
            let resp = with_auth(ctx, || ctx.api.delete_notification(id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!(
                    "{} #{}",
                    loc(l, "Bildiriş silindi:", "Deleted notification", "Уведомление удалено:", "Bildirim silindi:"),
                    id
                ));
            }
            Ok(())
        }
        NotificationsCmd::Clear { yes } => {
            let confirmed = prompt::confirm(
                loc(l, "Bütün bildirişlər təmizlənsin?", "Clear all notifications?", "Очистить все уведомления?", "Tüm bildirimler temizlensin mi?"),
                yes,
                ctx.out.non_interactive,
            )
            .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            if !confirmed {
                return Ok(());
            }
            let resp = with_auth(ctx, || ctx.api.clear_notifications()).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(loc(l, "Bildirişlər təmizləndi.", "Notifications cleared.", "Уведомления очищены.", "Bildirimler temizlendi."));
            }
            Ok(())
        }
        NotificationsCmd::Rules { action } => match action {
            RulesCmd::Ls => {
                let rules = with_auth(ctx, || ctx.api.list_notification_rules()).await?;
                let targets = with_auth(ctx, || ctx.api.list_targets())
                    .await
                    .unwrap_or_default();
                if ctx.out.json {
                    ctx.out.print_json(&json!({ "rules": rules }));
                    return Ok(());
                }
                ctx.out.section(loc(l, "Bildiriş Qaydaları", "Notification Rules", "Правила уведомлений", "Bildirim Kuralları"));
                let cols = vec![
                    Column::new(loc(l, "Əhatə", "Scope", "Область", "Kapsam"), 16, 1),
                    Column::new(loc(l, "Aktiv", "On", "Вкл", "Açık"), 4, 1),
                    Column::new(loc(l, "Hadisələr", "Events", "События", "Olaylar"), 32, 1),
                    Column::new(loc(l, "Sakit Saatlar", "Quiet Hours", "Тихие часы", "Sessiz Saatler"), 13, 2),
                ];
                let rows = rules
                    .iter()
                    .map(|r| {
                        let scope_label = if r.scope_key == "global" {
                            loc(l, "Qlobal Standart", "Global Default", "Глобально", "Genel Varsayılan").to_string()
                        } else {
                            targets
                                .iter()
                                .find(|t| t.id == r.scope_key)
                                .map(|t| format!("@{}", t.username))
                                .unwrap_or_else(|| r.scope_key.clone())
                        };
                        let mut evs = Vec::new();
                        if r.privacy_change { evs.push(loc(l, "məxfilik", "privacy", "приватность", "gizlilik")); }
                        if r.bio_change { evs.push(loc(l, "bio", "bio", "био", "biyografi")); }
                        if r.avatar_change { evs.push(loc(l, "avatar", "avatar", "аватар", "avatar")); }
                        if r.post_count_change { evs.push(loc(l, "postlar", "posts", "посты", "gönderiler")); }
                        if r.post_vanished { evs.push(loc(l, "itmiş", "vanished", "исчезло", "kaybolan")); }
                        if r.story_added { evs.push(loc(l, "hekayələr", "stories", "истории", "hikayeler")); }
                        if r.followers_change { evs.push(loc(l, "izləyicilər", "followers", "подписчики", "takipçiler")); }
                        if r.following_change { evs.push(loc(l, "izlənilənlər", "following", "подписки", "takip")); }
                        let quiet = match (&r.quiet_start, &r.quiet_end) {
                            (Some(s), Some(e)) if !s.is_empty() && !e.is_empty() => {
                                format!("{}–{}", s, e)
                            }
                            _ => "-".to_string(),
                        };
                        vec![
                            scope_label,
                            t_yes_no(l, r.enabled).to_string(),
                            if evs.is_empty() {
                                loc(l, "yoxdur", "none", "нет", "yok").to_string()
                            } else {
                                evs.join(", ")
                            },
                            quiet,
                        ]
                    })
                    .collect::<Vec<_>>();
                print!("{}", render_responsive(&ctx.out, &cols, &rows));
                Ok(())
            }
            RulesCmd::Set(args) => {
                let scope_key = if args.scope.eq_ignore_ascii_case("global") {
                    "global".to_string()
                } else {
                    with_auth(ctx, || ctx.api.resolve_target(&args.scope))
                        .await?
                        .id
                };
                let existing = with_auth(ctx, || ctx.api.list_notification_rules()).await?;
                let mut rule = existing
                    .into_iter()
                    .find(|r| r.scope_key == scope_key)
                    .unwrap_or_else(|| NotificationRule {
                        scope_key: scope_key.clone(),
                        ..NotificationRule::default()
                    });
                if let Some(v) = args.enabled { rule.enabled = v; }
                if let Some(v) = args.privacy { rule.privacy_change = v; }
                if let Some(v) = args.bio { rule.bio_change = v; }
                if let Some(v) = args.avatar { rule.avatar_change = v; }
                if let Some(v) = args.posts { rule.post_count_change = v; }
                if let Some(v) = args.vanished { rule.post_vanished = v; }
                if let Some(v) = args.stories { rule.story_added = v; }
                if let Some(v) = args.followers { rule.followers_change = v; }
                if let Some(v) = args.following { rule.following_change = v; }
                if args.clear_quiet {
                    rule.quiet_start = None;
                    rule.quiet_end = None;
                } else {
                    if let Some(qs) = args.quiet_start { rule.quiet_start = Some(qs); }
                    if let Some(qe) = args.quiet_end { rule.quiet_end = Some(qe); }
                }
                let resp = with_auth(ctx, || ctx.api.upsert_notification_rule(&rule)).await?;
                if ctx.out.json {
                    ctx.out.print_json(&resp);
                } else {
                    ctx.out.ok(&format!(
                        "{}: {}",
                        loc(l, "Bildiriş qaydası saxlanıldı", "Saved notification rule for", "Правило уведомлений сохранено для", "Bildirim kuralı kaydedildi:"),
                        args.scope
                    ));
                }
                Ok(())
            }
        },
    }
}
