use crate::api::ApiError;
use crate::cli::AuthCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{tr, Key};
use crate::output::prompt;

pub async fn run(ctx: &AppCtx, action: AuthCmd) -> Result<(), ApiError> {
    match action {
        AuthCmd::Status => {
            let st = ctx.api.auth_status().await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
                return Ok(());
            }
            ctx.out.section("PIN Lock & Vault");
            ctx.out.kv(
                "PIN Lock",
                if st.enabled {
                    tr(ctx.lang, Key::Enabled)
                } else {
                    tr(ctx.lang, Key::Disabled)
                },
            );
            ctx.out.kv(
                "Session State",
                if st.locked {
                    tr(ctx.lang, Key::StatusLocked)
                } else {
                    "Unlocked"
                },
            );
            ctx.out.kv("Auto-Lock Timeout", &format!("{} min", st.timeout_minutes));
            ctx.out.kv(
                "Archive Vault",
                if st.vault_isolated {
                    tr(ctx.lang, Key::VaultProtected)
                } else {
                    tr(ctx.lang, Key::VaultStandard)
                },
            );
            Ok(())
        }
        AuthCmd::Unlock => {
            let pin = if let Some(p) = crate::auth_store::read_env_pin_if_available() {
                p
            } else {
                prompt::read_secret(tr(ctx.lang, Key::LockEnterPin), '•')
                    .map_err(|e| ApiError::BadRequest(e.to_string()))?
            };
            let resp = ctx.api.auth_unlock(pin.trim()).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!(
                    "Unlocked (session valid for {} min)",
                    resp.timeout_minutes
                ));
            }
            Ok(())
        }
        AuthCmd::Lock => {
            let res = ctx.api.auth_lock().await;
            if ctx.out.json {
                ctx.out.print_json(&serde_json::json!({"status": "ok", "locked": true}));
            } else {
                ctx.out.ok("Dashboard locked and local session cleared.");
            }
            let _ = res;
            Ok(())
        }
        AuthCmd::Setup { timeout, lock_now } => {
            let status = ctx.api.auth_status().await?;
            let current_pin = if status.enabled {
                let p = prompt::read_secret("Current PIN", '•')
                    .map_err(|e| ApiError::BadRequest(e.to_string()))?;
                Some(p)
            } else {
                None
            };
            let new_pin = prompt::read_secret("New PIN (4-12 digits)", '•')
                .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            let confirm_pin = prompt::read_secret("Confirm PIN", '•')
                .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            if new_pin.trim() != confirm_pin.trim() {
                return Err(ApiError::BadRequest("PIN confirmation does not match".into()));
            }
            let resp = with_auth(ctx, || {
                ctx.api
                    .auth_setup(new_pin.trim(), current_pin.as_deref(), timeout, lock_now)
            })
            .await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else if lock_now {
                ctx.out.ok("PIN updated and dashboard locked.");
            } else {
                ctx.out.ok(&format!(
                    "PIN updated (auto-lock: {} min)",
                    resp.timeout_minutes
                ));
            }
            Ok(())
        }
        AuthCmd::Disable => {
            let cur = prompt::read_secret("Current PIN", '•')
                .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            let resp = with_auth(ctx, || ctx.api.auth_disable(cur.trim())).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok("PIN lock disabled.");
            }
            Ok(())
        }
        AuthCmd::Timeout { minutes } => {
            if !(1..=1440).contains(&minutes) {
                return Err(ApiError::BadRequest(
                    "Timeout must be between 1 and 1440 minutes".into(),
                ));
            }
            let resp = with_auth(ctx, || ctx.api.auth_timeout(minutes)).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!("Auto-lock timeout set to {} min", minutes));
            }
            Ok(())
        }
    }
}
