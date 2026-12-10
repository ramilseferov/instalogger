use serde_json::json;

use crate::api::ApiError;
use crate::cli::RepostsCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{loc, tr, Key};
use crate::output::progress::spinner;
use crate::output::table::{render_responsive, Column};
use crate::output::{format_bytes, render_bar};

pub async fn run(ctx: &AppCtx, action: RepostsCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
    match action {
        RepostsCmd::Ls { target } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let list = with_auth(ctx, || ctx.api.list_reposts(&t.id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&json!({ "reposts": list }));
                return Ok(());
            }
            ctx.out
                .section(&format!("{} · @{} ({})", tr(l, Key::TabReposts), t.username, list.len()));
            if list.is_empty() {
                ctx.out.warn(tr(l, Key::EmptyReposts));
                return Ok(());
            }
            let cols = vec![
                Column::new(loc(l, "Müəllif", "Author", "Автор", "Yazar"), 16, 1),
                Column::new(loc(l, "Kod", "Code", "Код", "Kod"), 12, 1),
                Column::new(loc(l, "Mənbə", "Source", "Источник", "Kaynak"), 13, 1),
                Column::new(loc(l, "Növ", "Type", "Тип", "Tür"), 8, 2),
                Column::new(loc(l, "Vəziyyət", "State", "Статус", "Durum"), 9, 2),
                Column::new("ID", 14, 3),
            ];
            let rows = list
                .iter()
                .map(|r| {
                    let src = match r.quick_source.as_str() {
                        "own_archive" => loc(l, "Öz Arxivi", "Own Archive", "Свой архив", "Kendi Arşivi"),
                        "cross_archive" => loc(l, "Çarpaz Arxiv", "Cross Archive", "Кросс-архив", "Çapraz Arşiv"),
                        "repost_cache" => loc(l, "Keşdə", "Cached", "В кэше", "Önbellekte"),
                        _ => loc(l, "Onlayn", "Online", "Онлайн", "Çevrimiçi"),
                    };
                    vec![
                        format!("@{}", r.original_author_username),
                        r.original_shortcode.clone(),
                        src.to_string(),
                        r.media_type.clone(),
                        if r.is_vanished {
                            loc(l, "Silinib", "Removed", "Удалён", "Kaldırıldı")
                        } else {
                            loc(l, "Aktiv", "Live", "Активен", "Aktif")
                        }
                        .to_string(),
                        r.id.clone(),
                    ]
                })
                .collect::<Vec<_>>();
            print!("{}", render_responsive(&ctx.out, &cols, &rows));
            Ok(())
        }
        RepostsCmd::Sync { target } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let sp = spinner(
                &ctx.out,
                &format!(
                    "{} @{}...",
                    loc(l, "Repostlar sinxronizasiya edilir:", "Syncing reposts for", "Синхронизация репостов", "Repostlar eşitleniyor:"),
                    t.username
                ),
            );
            let resp = with_auth(ctx, || ctx.api.sync_reposts(&t.id)).await;
            sp.finish_and_clear();
            let resp = resp?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                let count = resp
                    .get("synced_count")
                    .and_then(|v| v.as_u64())
                    .unwrap_or(0);
                ctx.out.ok(&format!(
                    "@{}: {} {}",
                    t.username,
                    count,
                    loc(l, "repost sinxronizasiya edildi", "reposts synced", "репостов синхронизировано", "repost eşitlendi")
                ));
            }
            Ok(())
        }
        RepostsCmd::Open { target, repost_id } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let sp = spinner(&ctx.out, loc(l, "Repost mediası həll edilir...", "Resolving repost media...", "Загрузка медиа репоста...", "Repost medyası çözülüyor..."));
            let resp = with_auth(ctx, || ctx.api.open_repost(&t.id, &repost_id)).await;
            sp.finish_and_clear();
            let resp = resp?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
                return Ok(());
            }
            let src = resp
                .get("source")
                .and_then(|v| v.as_str())
                .unwrap_or("unknown");
            let url = resp
                .get("media_url")
                .and_then(|v| v.as_str())
                .unwrap_or("-");
            ctx.out.section(loc(l, "Repost Həll Edildi", "Repost Resolved", "Репост открыт", "Repost Çözüldü"));
            ctx.out.kv(loc(l, "Mənbə", "Source", "Источник", "Kaynak"), src);
            ctx.out.kv(loc(l, "Media", "Media", "Медиа", "Medya"), url);
            Ok(())
        }
        RepostsCmd::Cache { clear } => {
            if clear {
                let resp = with_auth(ctx, || ctx.api.clear_repost_cache()).await?;
                if ctx.out.json {
                    ctx.out.print_json(&resp);
                } else {
                    let freed = resp
                        .get("freed_bytes")
                        .and_then(|v| v.as_u64())
                        .unwrap_or(0);
                    ctx.out.ok(&format!(
                        "{} ({}: {})",
                        loc(l, "Repost keşi təmizləndi", "Cleared repost cache", "Кэш репостов очищен", "Repost önbelleği temizlendi"),
                        loc(l, "azad edildi", "freed", "освобождено", "boşaltıldı"),
                        format_bytes(freed)
                    ));
                }
                return Ok(());
            }
            let st = with_auth(ctx, || ctx.api.repost_cache_stats()).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
                return Ok(());
            }
            ctx.out.section(loc(l, "Ağıllı Repost Keşi", "Smart Repost Cache", "Умный кэш репостов", "Akıllı Repost Önbelleği"));
            let ratio = if st.max_bytes > 0 {
                st.total_bytes as f64 / st.max_bytes as f64
            } else {
                0.0
            };
            ctx.out.kv(
                loc(l, "İstifadə", "Usage", "Использование", "Kullanım"),
                &format!(
                    "{} {} / {}",
                    render_bar(ratio, 18, ctx.out.caps.unicode),
                    format_bytes(st.total_bytes),
                    format_bytes(st.max_bytes)
                ),
            );
            ctx.out.kv(loc(l, "Keşlənmiş Elementlər", "Cached Items", "Элементов в кэше", "Önbellekteki Öğeler"), &st.item_count.to_string());
            ctx.out.kv(
                loc(l, "Saxlama Müddəti", "Retention", "Хранение", "Saklama Süresi"),
                &format!("{} {}", st.retention_days, loc(l, "gün", "days", "дн.", "gün")),
            );
            Ok(())
        }
    }
}
