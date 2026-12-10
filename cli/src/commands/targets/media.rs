use serde_json::json;

use crate::api::ApiError;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{loc, tr, Key};
use crate::output::table::{render_responsive, Column};
use crate::output::{format_bytes, format_relative_time};
use crate::theme::ColorTier;
use crate::tui::media_viewer;

pub(super) async fn cmd_avatars(
    ctx: &AppCtx,
    target: String,
    rm: Option<String>,
) -> Result<(), ApiError> {
    let l = ctx.lang;
    let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
    if let Some(filename) = rm {
        let resp = with_auth(ctx, || ctx.api.delete_target_avatar(&t.id, &filename)).await?;
        if ctx.out.json {
            ctx.out.print_json(&resp);
        } else {
            ctx.out.ok(&format!("{} {}", loc(l, "Avatar silindi:", "Deleted avatar", "Аватар удалён:", "Avatar silindi:"), filename));
        }
        return Ok(());
    }
    let avatars = with_auth(ctx, || ctx.api.get_target_avatars(&t.id)).await?;
    if ctx.out.json {
        ctx.out.print_json(&json!({ "avatars": avatars }));
        return Ok(());
    }
    ctx.out.section(&format!("{} · @{}", tr(l, Key::TabAvatars), t.username));
    for av in avatars {
        let name = av.rsplit('/').next().unwrap_or(&av);
        println!("  {}", name);
    }
    Ok(())
}

pub(super) async fn cmd_media(
    ctx: &AppCtx,
    target: String,
    media_type: Option<String>,
    assets: Option<String>,
    rm: Option<String>,
) -> Result<(), ApiError> {
    let l = ctx.lang;
    let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
    if let Some(mid) = rm {
        let resp = with_auth(ctx, || ctx.api.delete_media_item(&t.id, &mid)).await?;
        if ctx.out.json {
            ctx.out.print_json(&resp);
        } else {
            let freed = resp
                .get("freed_bytes")
                .and_then(|v| v.as_u64())
                .unwrap_or(0);
            ctx.out.ok(&format!(
                "{} {} ({}: {})",
                loc(l, "Media silindi:", "Deleted media", "Медиа удалено:", "Medya silindi:"),
                mid,
                loc(l, "azad edildi", "freed", "освобождено", "boşaltıldı"),
                format_bytes(freed)
            ));
        }
        return Ok(());
    }
    if let Some(mid) = assets {
        let list = with_auth(ctx, || ctx.api.list_media_assets(&t.id, &mid)).await?;
        if ctx.out.json {
            ctx.out.print_json(&json!({ "assets": list }));
            return Ok(());
        }
        let cols = vec![
            Column::new("#", 3, 1),
            Column::new(loc(l, "Növ", "Type", "Тип", "Tür"), 8, 1),
            Column::new(loc(l, "Ölçü", "Size", "Размер", "Boyut"), 10, 1).right(),
            Column::new(loc(l, "Fayl", "File", "Файл", "Dosya"), 28, 2),
        ];
        let rows = list
            .iter()
            .map(|a| {
                vec![
                    a.position.to_string(),
                    a.media_type.clone(),
                    format_bytes(a.file_size_bytes.max(0) as u64),
                    a.relative_file_path.clone(),
                ]
            })
            .collect::<Vec<_>>();
        print!("{}", render_responsive(&ctx.out, &cols, &rows));
        return Ok(());
    }
    let items =
        with_auth(ctx, || ctx.api.list_target_media(&t.id, media_type.as_deref())).await?;
    if ctx.out.json {
        ctx.out.print_json(&json!({ "items": items }));
        return Ok(());
    }
    if items.is_empty() {
        ctx.out.warn(tr(l, Key::EmptyMedia));
        return Ok(());
    }
    let cols = vec![
        Column::new("ID", 16, 1),
        Column::new(loc(l, "Növ", "Type", "Тип", "Tür"), 9, 1),
        Column::new(tr(l, Key::Status), 10, 1),
        Column::new(loc(l, "Ölçü", "Size", "Размер", "Boyut"), 9, 2).right(),
        Column::new(loc(l, "Paylaşılıb", "Posted", "Опубл.", "Paylaşıldı"), 8, 2).right(),
        Column::new(loc(l, "Açıqlama", "Caption", "Описание", "Açıklama"), 24, 3),
    ];
    let rows = items
        .iter()
        .map(|m| {
            let st = if m.is_vanished {
                format!("{} ({})", m.download_status, tr(l, Key::LblVanished))
            } else {
                m.download_status.clone()
            };
            vec![
                m.id.clone(),
                m.media_type.clone(),
                st,
                format_bytes(m.file_size_bytes.max(0) as u64),
                format_relative_time(Some(&m.posted_at)),
                m.caption.clone().unwrap_or_default().replace('\n', " "),
            ]
        })
        .collect::<Vec<_>>();
    print!("{}", render_responsive(&ctx.out, &cols, &rows));
    Ok(())
}

pub(super) async fn cmd_open(
    ctx: &AppCtx,
    target: String,
    media_id: String,
    no_native: bool,
) -> Result<(), ApiError> {
    let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
    let items = with_auth(ctx, || ctx.api.list_target_media(&t.id, None)).await?;
    let q = media_id.trim();

    let matched = items.iter().find(|m| m.id == q).or_else(|| {
        items
            .iter()
            .find(|m| m.id.starts_with(q) || m.relative_file_path.ends_with(q))
    });

    let (rel_path, media_type, size_bytes, caption, posted_at, vanished, label) =
        if let Some(m) = matched {
            (
                m.relative_file_path.clone(),
                m.media_type.clone(),
                m.file_size_bytes.max(0) as u64,
                m.caption.clone().unwrap_or_default(),
                m.posted_at.clone(),
                m.is_vanished,
                m.id.clone(),
            )
        } else {
            let avatars = with_auth(ctx, || ctx.api.get_target_avatars(&t.id)).await?;
            let av = avatars
                .into_iter()
                .find(|a| a == q || a.ends_with(q) || a.rsplit('/').next() == Some(q))
                .ok_or_else(|| {
                    ApiError::NotFound(format!(
                        "Media or avatar '{}' not found for @{}",
                        q, t.username
                    ))
                })?;
            let fname = av.rsplit('/').next().unwrap_or(&av).to_string();
            (av, "avatar".to_string(), 0, String::new(), String::new(), false, fname)
        };

    let local_file = media_viewer::find_local_archive_file(&rel_path);
    let bytes = if let Some(ref lp) = local_file {
        std::fs::read(lp).ok()
    } else if !rel_path.is_empty() {
        with_auth(ctx, || ctx.api.download_archive_bytes(&rel_path))
            .await
            .ok()
    } else {
        None
    };

    let fname_hint = rel_path
        .rsplit('/')
        .next()
        .filter(|s| !s.is_empty())
        .unwrap_or(&label);

    if ctx.out.json {
        ctx.out.print_json(&json!({
            "target": t.username,
            "media_id": label,
            "media_type": media_type,
            "relative_file_path": rel_path,
            "local_path": local_file.as_ref().map(|p| p.display().to_string()),
            "bytes": bytes.as_ref().map(|b| b.len()).unwrap_or(0),
            "is_vanished": vanished
        }));
        if !no_native {
            let _ = media_viewer::open_in_native_viewer(
                local_file.as_deref(),
                bytes.as_deref(),
                fname_hint,
            );
        }
        return Ok(());
    }

    let l = ctx.lang;
    ctx.out.section(&format!("{} · @{} · {}", loc(l, "Media", "Media", "Медиа", "Medya"), t.username, label));
    let is_vid = media_viewer::is_video_hint(&media_type, &rel_path);
    if !is_vid {
        if let Some(ref raw) = bytes {
            let max_w = ctx.out.width.saturating_sub(6).clamp(16, 68);
            let truecolor = matches!(ctx.out.caps.color, ColorTier::Truecolor);
            if let Ok((art, (pw, ph))) =
                media_viewer::render_image_ansi(raw, max_w, 20, ctx.out.caps.unicode, truecolor)
            {
                print!("{}", art);
                ctx.out.kv(loc(l, "Görüntü Ölçüsü", "Resolution", "Разрешение", "Çözünürlük"), &format!("{}x{}", pw, ph));
            }
        }
    }
    ctx.out.kv(loc(l, "Növ", "Type", "Тип", "Tür"), &media_type);
    ctx.out.kv(
        loc(l, "Ölçü", "Size", "Размер", "Boyut"),
        &format_bytes(bytes.as_ref().map(|b| b.len() as u64).unwrap_or(size_bytes)),
    );
    if vanished {
        ctx.out.kv(
            tr(l, Key::Status),
            loc(l, "İTMİŞ (arxivdə qorunub)", "VANISHED (preserved in archive)", "ИСЧЕЗЛО (сохранено в архиве)", "KAYBOLDU (arşivde korundu)"),
        );
    }
    if !posted_at.is_empty() {
        ctx.out.kv(loc(l, "Paylaşılıb", "Posted", "Опубл.", "Paylaşıldı"), &posted_at);
    }
    if !caption.trim().is_empty() {
        ctx.out.kv(loc(l, "Açıqlama", "Caption", "Описание", "Açıklama"), &caption.replace('\n', " "));
    }
    if !no_native {
        match media_viewer::open_in_native_viewer(
            local_file.as_deref(),
            bytes.as_deref(),
            fname_hint,
        ) {
            Ok(msg) => ctx.out.ok(&msg),
            Err(err) => ctx.out.warn(&err),
        }
    }
    Ok(())
}
