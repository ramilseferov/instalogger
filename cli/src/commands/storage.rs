use serde_json::json;

use crate::api::ApiError;
use crate::cli::StorageCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{loc, tr, Key};
use crate::output::progress::byte_bar;
use crate::output::prompt;
use crate::output::table::{render_responsive, Column};
use crate::output::{format_bytes, human_provider_name, render_bar};

pub async fn run(ctx: &AppCtx, action: StorageCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
    match action {
        StorageCmd::Status => {
            let st = with_auth(ctx, || ctx.api.get_storage()).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
                return Ok(());
            }
            ctx.out.section(loc(l, "Yaddaş və Arxiv Xəzinəsi", "Storage & Archive Vault", "Хранилище и архив", "Depolama ve Arşiv Kasası"));
            let vault_txt = if st.vault_isolated {
                format!(
                    "{}{}",
                    tr(l, Key::VaultProtected),
                    if st.vault_nomedia {
                        loc(l, " · Qalereyada gizli", " · Gallery Hidden", " · Скрыто из галереи", " · Galeriden Gizli")
                    } else {
                        ""
                    }
                )
            } else {
                tr(l, Key::VaultStandard).to_string()
            };
            ctx.out.kv(loc(l, "Xəzinə", "Vault", "Хранилище", "Kasa"), &vault_txt);
            ctx.out.kv(loc(l, "Ümumi İstifadə", "Total Used", "Всего занято", "Toplam Kullanım"), &format_bytes(st.total_bytes));

            let denom = st.total_bytes.max(1) as f64;
            for (lbl, val) in [
                (loc(l, "Arxivlər", "Archives", "Архивы", "Arşivler"), st.archives_bytes),
                (loc(l, "Verilənlər Bazası", "Database", "База данных", "Veritabanı"), st.db_bytes),
                (loc(l, "Repost Keşi", "Repost Cache", "Кэш репостов", "Repost Önbelleği"), st.repost_cache_bytes),
                (loc(l, "Şərh Mediası", "Comment Media", "Медиа комментариев", "Yorum Medyası"), st.comment_cache_bytes),
                (loc(l, "Loglar", "Logs", "Логи", "Günlükler"), st.logs_bytes),
                (loc(l, "Sahibsiz Qovluqlar", "Orphan Folders", "Осиротевшие папки", "Sahipsiz Klasörler"), st.orphan_bytes),
            ] {
                let ratio = val as f64 / denom;
                ctx.out.kv(
                    lbl,
                    &format!(
                        "{} {:>9} ({:>2}%)",
                        render_bar(ratio, 14, ctx.out.caps.unicode),
                        format_bytes(val),
                        (ratio * 100.0).round() as u64
                    ),
                );
            }

            if !st.targets.is_empty() {
                ctx.out.section(loc(l, "Profil üzrə Yaddaş", "Per-Profile Storage", "Хранилище по профилям", "Profil Bazlı Depolama"));
                let mut sorted = st.targets;
                sorted.sort_by(|a, b| b.total_bytes.cmp(&a.total_bytes));
                let cols = vec![
                    Column::new(loc(l, "Profil", "Profile", "Профиль", "Profil"), 16, 1),
                    Column::new(loc(l, "Cəmi", "Total", "Всего", "Toplam"), 10, 1).right(),
                    Column::new(loc(l, "Fayl", "Files", "Файлы", "Dosya"), 6, 1).right(),
                    Column::new(tr(l, Key::LblPosts), 9, 2).right(),
                    Column::new("Reels", 9, 2).right(),
                    Column::new(loc(l, "Hekayələr", "Stories", "Истории", "Hikayeler"), 9, 3).right(),
                    Column::new(tr(l, Key::TabComments), 8, 3).right(),
                ];
                let rows = sorted
                    .iter()
                    .map(|t| {
                        vec![
                            format!("@{}", t.username),
                            format_bytes(t.total_bytes),
                            t.file_count.to_string(),
                            format_bytes(t.posts_bytes),
                            format_bytes(t.reels_bytes),
                            format_bytes(t.stories_bytes),
                            t.comments_count.to_string(),
                        ]
                    })
                    .collect::<Vec<_>>();
                print!("{}", render_responsive(&ctx.out, &cols, &rows));
            }
            Ok(())
        }
        StorageCmd::Export { target, out } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let dest = out.unwrap_or_else(|| {
                ctx.cfg
                    .default_export_path(&format!("instalogger_{}.zip", t.username))
            });
            let pb = byte_bar(
                &ctx.out,
                None,
                &format!("{} @{}", loc(l, "İxrac edilir:", "Exporting", "Экспорт", "Dışa aktarılıyor:"), t.username),
            );
            let bytes = with_auth(ctx, || {
                let pb_ref = pb.clone();
                let dest_ref = dest.clone();
                let tid = t.id.clone();
                async move {
                    ctx.api
                        .export_target_zip(&tid, &dest_ref, |written, total| {
                            if let Some(len) = total {
                                pb_ref.set_length(len);
                            }
                            pb_ref.set_position(written);
                        })
                        .await
                }
            })
            .await;
            pb.finish_and_clear();
            let written = bytes?;
            if ctx.out.json {
                ctx.out
                    .print_json(&json!({ "saved_to": dest, "bytes": written }));
            } else {
                ctx.out.ok(&format!(
                    "{} {:?} ({})",
                    loc(l, "Arxiv ixrac edildi:", "Archive exported to", "Архив сохранён в", "Arşiv dışa aktarıldı:"),
                    dest,
                    format_bytes(written)
                ));
            }
            Ok(())
        }
        StorageCmd::Cleanup { scope, target, yes } => {
            let target_id = if let Some(ref u) = target {
                Some(with_auth(ctx, || ctx.api.resolve_target(u)).await?.id)
            } else {
                None
            };
            let label = match target.as_deref() {
                Some(u) => format!(
                    "{} '{}' (@{})?",
                    loc(l, "Təmizlənsin:", "Clean", "Очистить", "Temizlensin mi:"),
                    scope,
                    u.trim_start_matches('@')
                ),
                None => format!(
                    "{} '{}'?",
                    loc(l, "Yaddaş təmizliyi icra edilsin:", "Run storage cleanup", "Выполнить очистку хранилища", "Depolama temizliği çalıştırılsın mı:"),
                    scope
                ),
            };
            let confirmed = prompt::confirm(&label, yes, ctx.out.non_interactive)
                .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            if !confirmed {
                return Ok(());
            }
            let resp =
                with_auth(ctx, || ctx.api.cleanup_storage(&scope, target_id.as_deref())).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!(
                    "{}: '{}'",
                    loc(l, "Yaddaş təmizliyi tamamlandı", "Storage cleanup completed", "Очистка хранилища завершена", "Depolama temizliği tamamlandı"),
                    scope
                ));
            }
            Ok(())
        }
        StorageCmd::Engines { reset } => {
            if reset {
                let resp = with_auth(ctx, || ctx.api.reset_providers()).await?;
                if ctx.out.json {
                    ctx.out.print_json(&resp);
                } else {
                    ctx.out.ok(loc(l, "Yükləmə mühərriklərinin gözləmə müddəti sıfırlandı.", "Download engine cooldowns reset.", "Паузы движков загрузки сброшены.", "İndirme motoru beklemeleri sıfırlandı."));
                }
                return Ok(());
            }
            let list = with_auth(ctx, || ctx.api.list_providers()).await?;
            if ctx.out.json {
                ctx.out.print_json(&json!({ "engines": list }));
                return Ok(());
            }
            ctx.out.section(loc(l, "Yükləmə Mühərrikləri", "Download Engines", "Движки загрузки", "İndirme Motorları"));
            let cols = vec![
                Column::new(loc(l, "Mühərrik", "Engine", "Движок", "Motor"), 16, 1),
                Column::new(loc(l, "Sağlamlıq", "Health", "Состояние", "Durum"), 10, 1),
                Column::new("OK", 6, 1).right(),
                Column::new(loc(l, "Xəta", "Fail", "Ошибки", "Hata"), 6, 1).right(),
                Column::new(loc(l, "Son Problem", "Last Issue", "Последняя ошибка", "Son Sorun"), 28, 2),
            ];
            let rows = list
                .iter()
                .map(|p| {
                    vec![
                        human_provider_name(&p.provider_id).to_string(),
                        p.status.clone(),
                        p.success_count.to_string(),
                        p.failure_count.to_string(),
                        p.last_error.clone().unwrap_or_else(|| "-".to_string()),
                    ]
                })
                .collect::<Vec<_>>();
            print!("{}", render_responsive(&ctx.out, &cols, &rows));
            Ok(())
        }
    }
}
