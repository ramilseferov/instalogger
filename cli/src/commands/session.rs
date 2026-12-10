use serde_json::json;

use crate::api::ApiError;
use crate::auth_store::write_secret_file;
use crate::cli::SessionCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{loc, tr, Key};
use crate::output::prompt;

pub async fn run(ctx: &AppCtx, action: SessionCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
    match action {
        SessionCmd::Status => {
            let s = with_auth(ctx, || ctx.api.get_settings()).await?;
            if ctx.out.json {
                ctx.out
                    .print_json(&json!({ "connected": s.has_session_cookie }));
                return Ok(());
            }
            ctx.out.section(loc(l, "Instagram Sessiyası", "Instagram Session", "Сессия Instagram", "Instagram Oturumu"));
            ctx.out.kv(
                tr(l, Key::Status),
                if s.has_session_cookie { tr(l, Key::Connected) } else { tr(l, Key::NotLinked) },
            );
            Ok(())
        }
        SessionCmd::Set { from_file, stdin } => {
            let cookie = prompt::read_secret_source(
                loc(l, "Instagram sessiya kukisi (JSON və ya header)", "Instagram session cookie (JSON or header)", "Cookie сессии Instagram (JSON или заголовок)", "Instagram oturum çerezi (JSON veya başlık)"),
                from_file.as_deref(),
                stdin,
                ctx.out.non_interactive,
            )
            .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            let resp = with_auth(ctx, || {
                ctx.api.update_settings(json!({ "session_cookie": cookie }))
            })
            .await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(loc(l, "Instagram sessiya kukisi təhlükəsiz şəkildə saxlanıldı.", "Instagram session cookie saved securely.", "Cookie сессии Instagram надёжно сохранён.", "Instagram oturum çerezi güvenli şekilde kaydedildi."));
            }
            Ok(())
        }
        SessionCmd::Export { out, raw } => {
            let cookie = with_auth(ctx, || ctx.api.export_session_cookie()).await?;
            if cookie.is_empty() {
                if ctx.out.json {
                    ctx.out.print_json(&json!({ "connected": false, "cookie": "" }));
                } else {
                    ctx.out.warn(loc(l, "Bağlı Instagram sessiya kukisi yoxdur.", "No Instagram session cookie is linked.", "Сессия Instagram не подключена.", "Bağlı Instagram oturum çerezi yok."));
                }
                return Ok(());
            }
            if let Some(path) = out {
                write_secret_file(&path, &cookie)
                    .map_err(|e| ApiError::Server(e.to_string()))?;
                if ctx.out.json {
                    ctx.out.print_json(&json!({ "saved_to": path }));
                } else {
                    ctx.out.ok(&format!(
                        "{} {:?} (0600)",
                        loc(l, "Sessiya ixrac edildi:", "Session exported to", "Сессия сохранена в", "Oturum dışa aktarıldı:"),
                        path
                    ));
                }
                return Ok(());
            }
            if ctx.out.json {
                ctx.out.print_json(&json!({
                    "connected": true,
                    "cookie": if raw { cookie } else { mask_cookie(&cookie) }
                }));
            } else if raw {
                println!("{}", cookie);
            } else {
                ctx.out.kv(loc(l, "Sessiya", "Session", "Сессия", "Oturum"), &mask_cookie(&cookie));
                ctx.out.warn(loc(l, "Təhlükəsizlik üçün gizlədilib. Göstərmək üçün --out <fayl> və ya --raw əlavə edin.", "Masked for safety. Pass --out <file> or --raw to reveal.", "Скрыто для безопасности. Укажите --out <файл> или --raw.", "Güvenlik için maskelendi. Görmek için --out <dosya> veya --raw kullanın."));
            }
            Ok(())
        }
        SessionCmd::Clear { yes } => {
            let confirmed = prompt::confirm(
                loc(l, "Saxlanılmış Instagram sessiya kukisi silinsin?", "Unlink saved Instagram session cookie?", "Отвязать сохранённую сессию Instagram?", "Kayıtlı Instagram oturum çerezi kaldırılsın mı?"),
                yes,
                ctx.out.non_interactive,
            )
            .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            if !confirmed {
                return Ok(());
            }
            let resp = with_auth(ctx, || {
                ctx.api
                    .update_settings(json!({ "clear_session_cookie": true }))
            })
            .await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(loc(l, "Instagram sessiyası təmizləndi.", "Instagram session cleared.", "Сессия Instagram очищена.", "Instagram oturumu temizlendi."));
            }
            Ok(())
        }
    }
}

fn mask_cookie(raw: &str) -> String {
    let chars: Vec<char> = raw.chars().collect();
    if chars.len() <= 12 {
        return "••••••••".to_string();
    }
    let head: String = chars[..4].iter().collect();
    let tail: String = chars[chars.len() - 4..].iter().collect();
    format!("{}••••••••{} ({} chars)", head, tail, chars.len())
}
