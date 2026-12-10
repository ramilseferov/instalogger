use indicatif::{MultiProgress, ProgressBar, ProgressStyle};
use std::collections::HashMap;
use std::time::Duration;

use crate::api::ApiError;
use crate::cli::DownloadsCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{loc, tr, Key};
use crate::output::table::{render_responsive, Column};
use crate::output::{format_bytes, format_speed, human_provider_name, render_bar};

pub async fn run(ctx: &AppCtx, action: DownloadsCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
    match action {
        DownloadsCmd::Ls { status } => {
            let snap = with_auth(ctx, || ctx.api.list_downloads()).await?;
            if ctx.out.json {
                ctx.out.print_json(&snap);
                return Ok(());
            }
            let s = &snap.summary;
            let state_tag = if s.paused_all {
                loc(l, " · HAMISI DAYANDIRILIB", " · ALL PAUSED", " · ВСЕ НА ПАУЗЕ", " · TÜMÜ DURAKLATILDI")
            } else {
                ""
            };
            ctx.out.section(&format!(
                "{} · {}: {} · {}: {} · {}: {} · {}: {} · {} · {}: {}{}",
                tr(l, Key::NavDownloads),
                tr(l, Key::Active),
                s.active,
                tr(l, Key::Queued),
                s.queued,
                tr(l, Key::Completed),
                s.completed,
                tr(l, Key::Failed),
                s.failed,
                format_speed(s.total_speed_bps),
                loc(l, "İşçilər", "Workers", "Потоки", "İşçiler"),
                s.workers,
                state_tag
            ));

            let filter = status.to_ascii_lowercase();
            let items: Vec<_> = snap
                .items
                .iter()
                .filter(|d| match filter.as_str() {
                    "all" => true,
                    "active" => d.status == "downloading",
                    other => d.status.eq_ignore_ascii_case(other),
                })
                .collect();

            if items.is_empty() {
                ctx.out.warn(tr(l, Key::EmptyDownloads));
                return Ok(());
            }

            let cols = vec![
                Column::new(loc(l, "Element", "Item", "Элемент", "Öğe"), 22, 1),
                Column::new(loc(l, "Növ", "Type", "Тип", "Tür"), 8, 2),
                Column::new(loc(l, "İrəliləyiş", "Progress", "Прогресс", "İlerleme"), 18, 1),
                Column::new(loc(l, "Sürət", "Speed", "Скорость", "Hız"), 10, 2).right(),
                Column::new(loc(l, "Ölçü", "Size", "Размер", "Boyut"), 9, 2).right(),
                Column::new(loc(l, "Mühərrik", "Engine", "Движок", "Motor"), 12, 3),
                Column::new("ID", 14, 3),
            ];
            let rows = items
                .iter()
                .map(|d| {
                    let bar_w = if ctx.out.width >= 90 { 12 } else { 8 };
                    let prog = match d.status.as_str() {
                        "downloading" => format!(
                            "{} {:>3}%",
                            render_bar(d.progress as f64 / 100.0, bar_w, ctx.out.caps.unicode),
                            d.progress
                        ),
                        "completed" => tr(ctx.lang, Key::Completed).to_string(),
                        "queued" => tr(ctx.lang, Key::Queued).to_string(),
                        "paused" => tr(ctx.lang, Key::Paused).to_string(),
                        "cancelled" => tr(ctx.lang, Key::Cancelled).to_string(),
                        "failed" => format!(
                            "{}: {}",
                            tr(ctx.lang, Key::Failed),
                            d.error.as_deref().unwrap_or("error")
                        ),
                        other => other.to_string(),
                    };
                    vec![
                        format!("@{} · {}", d.username, d.shortcode),
                        d.media_type.clone(),
                        prog,
                        format_speed(d.speed_bps),
                        format_bytes(d.file_size_bytes.max(0) as u64),
                        d.provider
                            .as_deref()
                            .map(human_provider_name)
                            .unwrap_or("-")
                            .to_string(),
                        d.id.clone(),
                    ]
                })
                .collect::<Vec<_>>();
            print!("{}", render_responsive(&ctx.out, &cols, &rows));
            Ok(())
        }
        DownloadsCmd::Watch => watch_live(ctx, false).await,
        DownloadsCmd::Pause { id, all } => {
            let path = if all {
                "/api/downloads/pause-all".to_string()
            } else if let Some(item_id) = id {
                format!("/api/downloads/{}/pause", item_id)
            } else {
                return Err(ApiError::BadRequest(
                    loc(l, "Yükləmə ID-si göstərin və ya --all əlavə edin", "Specify a download ID or pass --all", "Укажите ID загрузки или --all", "Bir indirme ID'si belirtin veya --all kullanın").into(),
                ));
            };
            let resp = with_auth(ctx, || ctx.api.download_action(&path)).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(if all {
                    loc(l, "Bütün yükləmələr dayandırıldı.", "Paused all downloads.", "Все загрузки приостановлены.", "Tüm indirmeler duraklatıldı.")
                } else {
                    loc(l, "Yükləmə dayandırıldı.", "Download paused.", "Загрузка приостановлена.", "İndirme duraklatıldı.")
                });
            }
            Ok(())
        }
        DownloadsCmd::Resume { id, all } => {
            let path = if all {
                "/api/downloads/resume-all".to_string()
            } else if let Some(item_id) = id {
                format!("/api/downloads/{}/resume", item_id)
            } else {
                return Err(ApiError::BadRequest(
                    loc(l, "Yükləmə ID-si göstərin və ya --all əlavə edin", "Specify a download ID or pass --all", "Укажите ID загрузки или --all", "Bir indirme ID'si belirtin veya --all kullanın").into(),
                ));
            };
            let resp = with_auth(ctx, || ctx.api.download_action(&path)).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(if all {
                    loc(l, "Bütün yükləmələr davam etdirilir.", "Resumed all downloads.", "Все загрузки возобновлены.", "Tüm indirmeler sürdürülüyor.")
                } else {
                    loc(l, "Yükləmə davam etdirilir.", "Download resumed.", "Загрузка возобновлена.", "İndirme sürdürülüyor.")
                });
            }
            Ok(())
        }
        DownloadsCmd::Cancel { id } => {
            let path = format!("/api/downloads/{}/cancel", id);
            let resp = with_auth(ctx, || ctx.api.download_action(&path)).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(loc(l, "Yükləmə ləğv edildi.", "Download cancelled.", "Загрузка отменена.", "İndirme iptal edildi."));
            }
            Ok(())
        }
        DownloadsCmd::Retry { id } => {
            let path = format!("/api/downloads/{}/retry", id);
            let resp = with_auth(ctx, || ctx.api.download_action(&path)).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(loc(l, "Yükləmə yenidən növbəyə qoyuldu.", "Download re-queued.", "Загрузка повторно поставлена в очередь.", "İndirme tekrar sıraya alındı."));
            }
            Ok(())
        }
        DownloadsCmd::Clear => {
            let resp = with_auth(ctx, || {
                ctx.api.download_action("/api/downloads/clear-completed")
            })
            .await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(loc(l, "Tamamlanmış yükləmələr təmizləndi.", "Cleared completed downloads.", "Завершённые загрузки очищены.", "Tamamlanan indirmeler temizlendi."));
            }
            Ok(())
        }
    }
}

/// Live `indicatif` multi-progress download monitor for CLI mode (`downloads watch` / `targets sync --watch`).
pub async fn watch_live(ctx: &AppCtx, exit_when_idle: bool) -> Result<(), ApiError> {
    let mp = MultiProgress::new();
    let header_pb = mp.add(ProgressBar::new_spinner());
    header_pb.set_style(
        ProgressStyle::with_template("{spinner:.cyan} {msg}")
            .unwrap_or_else(|_| ProgressStyle::default_spinner()),
    );
    header_pb.enable_steady_tick(Duration::from_millis(120));

    let mut bars: HashMap<String, ProgressBar> = HashMap::new();
    let mut idle_ticks = 0u32;
    let bar_chars = if ctx.out.caps.unicode { "█▓░" } else { "#>-" };

    loop {
        let snap = with_auth(ctx, || ctx.api.list_downloads()).await?;
        if ctx.out.json {
            ctx.out.print_json(&snap);
        } else {
            let l = ctx.lang;
            let s = &snap.summary;
            header_pb.set_message(format!(
                "{} · {}: {} · {}: {} · {}: {} · {}: {} · {} · {}: {}",
                tr(l, Key::NavDownloads),
                tr(l, Key::Active),
                s.active,
                tr(l, Key::Queued),
                s.queued,
                tr(l, Key::Completed),
                s.completed,
                tr(l, Key::Failed),
                s.failed,
                format_speed(s.total_speed_bps),
                loc(l, "İşçilər", "Workers", "Потоки", "İşçiler"),
                s.workers
            ));

            for item in &snap.items {
                if !matches!(
                    item.status.as_str(),
                    "downloading" | "queued" | "completed" | "failed"
                ) {
                    continue;
                }
                let pb = bars.entry(item.id.clone()).or_insert_with(|| {
                    let b = mp.add(ProgressBar::new(100));
                    b.set_style(
                        ProgressStyle::with_template(
                            "  {prefix:<24} [{bar:18.cyan/dim}] {pos:>3}% {msg}",
                        )
                        .unwrap_or_else(|_| ProgressStyle::default_bar())
                        .progress_chars(bar_chars),
                    );
                    b.set_prefix(format!("@{} {}", item.username, item.shortcode));
                    b
                });
                pb.set_position(item.progress as u64);
                match item.status.as_str() {
                    "downloading" => {
                        pb.set_message(format!(
                            "{} · {}",
                            item.media_type,
                            format_speed(item.speed_bps)
                        ));
                    }
                    "queued" => pb.set_message(tr(l, Key::Queued).to_string()),
                    "completed" => {
                        pb.finish_with_message(format!(
                            "{} ({})",
                            tr(l, Key::Completed),
                            format_bytes(item.file_size_bytes.max(0) as u64)
                        ));
                    }
                    "failed" => {
                        pb.abandon_with_message(format!(
                            "{}: {}",
                            tr(l, Key::Failed),
                            item.error.as_deref().unwrap_or("error")
                        ));
                    }
                    _ => {}
                }
            }
        }

        let busy = snap.summary.active > 0
            || snap.summary.queued > 0
            || !snap.archiving_targets.is_empty();
        if exit_when_idle {
            if busy {
                idle_ticks = 0;
            } else {
                idle_ticks += 1;
                if idle_ticks >= 3 {
                    header_pb.finish_with_message(loc(
                        ctx.lang,
                        "Növbədəki bütün yükləmələr tamamlandı.",
                        "All queued downloads finished.",
                        "Все загрузки в очереди завершены.",
                        "Sıradaki tüm indirmeler tamamlandı.",
                    ));
                    break;
                }
            }
        }

        tokio::select! {
            _ = tokio::time::sleep(Duration::from_millis(750)) => {}
            _ = tokio::signal::ctrl_c() => {
                header_pb.finish_and_clear();
                break;
            }
        }
    }
    Ok(())
}
