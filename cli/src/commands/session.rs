use serde_json::json;

use crate::api::ApiError;
use crate::auth_store::write_secret_file;
use crate::cli::SessionCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{tr, Key};
use crate::output::prompt;

pub async fn run(ctx: &AppCtx, action: SessionCmd) -> Result<(), ApiError> {
    match action {
        SessionCmd::Status => {
            let s = with_auth(ctx, || ctx.api.get_settings()).await?;
            if ctx.out.json {
                ctx.out
                    .print_json(&json!({ "connected": s.has_session_cookie }));
                return Ok(());
            }
            ctx.out.section("Instagram Session");
            ctx.out.kv(
                "Status",
                if s.has_session_cookie {
                    tr(ctx.lang, Key::Connected)
                } else {
                    tr(ctx.lang, Key::NotLinked)
                },
            );
            Ok(())
        }
        SessionCmd::Set { from_file, stdin } => {
            let cookie = prompt::read_secret_source(
                "Instagram session cookie (JSON or header)",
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
                ctx.out.ok("Instagram session cookie saved securely.");
            }
            Ok(())
        }
        SessionCmd::Export { out, raw } => {
            let cookie = with_auth(ctx, || ctx.api.export_session_cookie()).await?;
            if cookie.is_empty() {
                if ctx.out.json {
                    ctx.out.print_json(&json!({ "connected": false, "cookie": "" }));
                } else {
                    ctx.out.warn("No Instagram session cookie is linked.");
                }
                return Ok(());
            }
            if let Some(path) = out {
                write_secret_file(&path, &cookie)
                    .map_err(|e| ApiError::Server(e.to_string()))?;
                if ctx.out.json {
                    ctx.out.print_json(&json!({ "saved_to": path }));
                } else {
                    ctx.out.ok(&format!("Session exported to {:?} (mode 0600)", path));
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
                ctx.out.kv("Session", &mask_cookie(&cookie));
                ctx.out.warn("Masked for safety. Pass --out <file> or --raw to reveal.");
            }
            Ok(())
        }
        SessionCmd::Clear { yes } => {
            let confirmed = prompt::confirm(
                "Unlink saved Instagram session cookie?",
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
                ctx.out.ok("Instagram session cleared.");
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
