use crate::api::ApiError;
use crate::cli::FollowersCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{loc, tr, Key};
use crate::output::format_relative_time;
use crate::output::progress::spinner;
use crate::output::table::{render_responsive, Column};

pub async fn run(ctx: &AppCtx, action: FollowersCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
    match action {
        FollowersCmd::Ls {
            target,
            kind,
            search,
            limit,
        } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let rel = with_auth(ctx, || ctx.api.get_relationships(&t.id)).await?;
            let q = search.as_deref().map(|s| s.to_ascii_lowercase());

            if ctx.out.json {
                ctx.out.print_json(&rel);
                return Ok(());
            }

            let kind_l = kind.to_ascii_lowercase();
            if kind_l == "audits" {
                let items: Vec<_> = rel
                    .audits
                    .into_iter()
                    .filter(|a| {
                        q.as_deref()
                            .map(|s| {
                                a.username.to_ascii_lowercase().contains(s)
                                    || a.full_name.to_ascii_lowercase().contains(s)
                            })
                            .unwrap_or(true)
                    })
                    .take(limit)
                    .collect();
                ctx.out.section(&format!(
                    "{} · @{} ({})",
                    loc(l, "İzləyici Auditləri", "Follower Audits", "Аудит подписчиков", "Takipçi Denetimleri"),
                    t.username,
                    items.len()
                ));
                if items.is_empty() {
                    ctx.out.warn(loc(
                        l,
                        "Hələlik izləyici/izlənilən dəyişikliyi qeydə alınmayıb.",
                        "No follower/following changes recorded yet.",
                        "Изменения подписчиков/подписок пока не зафиксированы.",
                        "Henüz takipçi/takip değişikliği kaydedilmedi.",
                    ));
                    return Ok(());
                }
                let cols = vec![
                    Column::new(loc(l, "Dəyişiklik", "Change", "Изменение", "Değişiklik"), 14, 1),
                    Column::new(loc(l, "Hesab", "Account", "Аккаунт", "Hesap"), 18, 1),
                    Column::new(loc(l, "Ad", "Name", "Имя", "Ad"), 20, 2),
                    Column::new(loc(l, "Vaxt", "When", "Когда", "Zaman"), 6, 1).right(),
                ];
                let rows = items
                    .iter()
                    .map(|a| {
                        let ev = match a.event_type.as_str() {
                            "follower_gained" => loc(l, "+ İzləyici", "+ Follower", "+ Подписчик", "+ Takipçi"),
                            "follower_lost" => loc(l, "- İzləyici", "- Follower", "- Подписчик", "- Takipçi"),
                            "following_gained" => loc(l, "+ İzlənən", "+ Following", "+ Подписка", "+ Takip"),
                            "following_lost" => loc(l, "- İzlənən", "- Following", "- Подписка", "- Takip"),
                            other => other,
                        };
                        vec![
                            ev.to_string(),
                            format!("@{}", a.username),
                            a.full_name.clone(),
                            format_relative_time(Some(&a.timestamp)),
                        ]
                    })
                    .collect::<Vec<_>>();
                print!("{}", render_responsive(&ctx.out, &cols, &rows));
                return Ok(());
            }

            let (title, list) = if kind_l == "following" {
                (tr(l, Key::LblFollowing), rel.following)
            } else {
                (tr(l, Key::LblFollowers), rel.followers)
            };
            let total = list.len();
            let filtered: Vec<_> = list
                .into_iter()
                .filter(|u| {
                    q.as_deref()
                        .map(|s| {
                            u.username.to_ascii_lowercase().contains(s)
                                || u.full_name.to_ascii_lowercase().contains(s)
                        })
                        .unwrap_or(true)
                })
                .take(limit)
                .collect();
            ctx.out.section(&format!(
                "{} · @{} ({}/{})",
                title,
                t.username,
                filtered.len(),
                total
            ));
            if filtered.is_empty() {
                ctx.out.warn(loc(
                    l,
                    "Hesab tapılmadı. Əvvəlcə `instalogger followers sync <user>` icra edin.",
                    "No accounts found. Run `instalogger followers sync <user>` first.",
                    "Аккаунты не найдены. Сначала выполните `instalogger followers sync <user>`.",
                    "Hesap bulunamadı. Önce `instalogger followers sync <user>` çalıştırın.",
                ));
                return Ok(());
            }
            let cols = vec![
                Column::new(loc(l, "Hesab", "Account", "Аккаунт", "Hesap"), 20, 1),
                Column::new(loc(l, "Tam Ad", "Full Name", "Полное имя", "Ad Soyad"), 24, 1),
                Column::new(loc(l, "Məxfilik", "Privacy", "Приватность", "Gizlilik"), 8, 2),
            ];
            let rows = filtered
                .iter()
                .map(|u| {
                    vec![
                        format!("@{}", u.username),
                        u.full_name.clone(),
                        if u.is_private { tr(l, Key::Private) } else { tr(l, Key::Public) }.to_string(),
                    ]
                })
                .collect::<Vec<_>>();
            print!("{}", render_responsive(&ctx.out, &cols, &rows));
            Ok(())
        }
        FollowersCmd::Sync { target } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let sp = spinner(
                &ctx.out,
                &format!(
                    "{} @{}...",
                    loc(l, "İzləyicilər sinxronizasiya edilir:", "Syncing followers for", "Синхронизация подписчиков", "Takipçiler eşitleniyor:"),
                    t.username
                ),
            );
            let resp = with_auth(ctx, || ctx.api.sync_relationships(&t.id)).await;
            sp.finish_and_clear();
            let resp = resp?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                let fl = resp
                    .get("followers")
                    .and_then(|v| v.as_array())
                    .map(|a| a.len())
                    .unwrap_or(0);
                let fg = resp
                    .get("following")
                    .and_then(|v| v.as_array())
                    .map(|a| a.len())
                    .unwrap_or(0);
                ctx.out.ok(&format!(
                    "@{}: {} {}, {} {}",
                    t.username,
                    fl,
                    tr(l, Key::LblFollowers),
                    fg,
                    tr(l, Key::LblFollowing)
                ));
            }
            Ok(())
        }
    }
}
