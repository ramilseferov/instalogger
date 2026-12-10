use chrono::Utc;
use serde_json::json;

use crate::api::ApiError;
use crate::auth_store::write_secret_file;
use crate::cli::BackupCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::loc;

pub async fn run(ctx: &AppCtx, action: BackupCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
    match action {
        BackupCmd::Export {
            format,
            scope,
            include_secrets,
            out,
        } => {
            let fmt = format.to_ascii_lowercase();
            let body = with_auth(ctx, || {
                ctx.api.export_backup(
                    &fmt,
                    &scope,
                    include_secrets,
                    ctx.lang.code(),
                    ctx.cfg.theme.as_str(),
                )
            })
            .await?;

            let stamp = Utc::now().format("%Y%m%d-%H%M");
            let ext = if fmt == "csv" { "csv" } else { "json" };
            let default_name = format!("instalogger-{}-{}.{}", scope, stamp, ext);
            let dest = out.unwrap_or_else(|| ctx.cfg.default_export_path(&default_name));

            if include_secrets {
                write_secret_file(&dest, &body)
                    .map_err(|e| ApiError::Server(format!("Write {:?}: {}", dest, e)))?;
            } else {
                std::fs::write(&dest, &body)
                    .map_err(|e| ApiError::Server(format!("Write {:?}: {}", dest, e)))?;
            }

            if ctx.out.json {
                ctx.out.print_json(&json!({
                    "saved_to": dest,
                    "format": fmt,
                    "scope": scope,
                    "bytes": body.len(),
                    "includes_secrets": include_secrets
                }));
            } else {
                ctx.out.ok(&format!(
                    "{} {:?} ({} {})",
                    loc(l, "Ehtiyat nüsxə ixrac edildi:", "Backup exported to", "Резервная копия сохранена в", "Yedek dışa aktarıldı:"),
                    dest,
                    body.len(),
                    loc(l, "bayt", "bytes", "байт", "bayt")
                ));
            }
            Ok(())
        }
        BackupCmd::Import {
            file,
            conflict,
            no_targets,
            no_settings,
            no_rules,
            include_secrets,
        } => {
            let content = std::fs::read_to_string(&file)
                .map_err(|e| ApiError::BadRequest(format!("Cannot read {:?}: {}", file, e)))?;
            let format = if file
                .extension()
                .and_then(|s| s.to_str())
                .is_some_and(|e| e.eq_ignore_ascii_case("csv"))
            {
                "csv"
            } else {
                "json"
            };
            let report = with_auth(ctx, || {
                ctx.api.import_backup(
                    format,
                    &content,
                    !no_targets,
                    !no_settings,
                    !no_rules,
                    &conflict,
                    include_secrets,
                )
            })
            .await?;

            if ctx.out.json {
                ctx.out.print_json(&report);
                return Ok(());
            }
            ctx.out.section(loc(l, "Ehtiyat Nüsxə Bərpa Edildi", "Backup Restored", "Резервная копия восстановлена", "Yedek Geri Yüklendi"));
            ctx.out.kv(loc(l, "Əlavə Edilən Profillər", "Added Profiles", "Добавлено профилей", "Eklenen Profiller"), &report.added_targets.to_string());
            ctx.out.kv(loc(l, "Yenilənən Profillər", "Updated Profiles", "Обновлено профилей", "Güncellenen Profiller"), &report.updated_targets.to_string());
            ctx.out.kv(loc(l, "Ötürülən Profillər", "Skipped Profiles", "Пропущено профилей", "Atlanan Profiller"), &report.skipped_targets.to_string());
            ctx.out.kv(loc(l, "Tətbiq Edilən Ayarlar", "Settings Applied", "Применено настроек", "Uygulanan Ayarlar"), &report.imported_settings.to_string());
            ctx.out.kv(loc(l, "Tətbiq Edilən Qaydalar", "Rules Applied", "Применено правил", "Uygulanan Kurallar"), &report.imported_rules.to_string());
            for w in &report.warnings {
                ctx.out.warn(w);
            }
            Ok(())
        }
    }
}
