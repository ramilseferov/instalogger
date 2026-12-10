use crate::api::ApiError;
use crate::cli::AuthCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{loc, tr, Key};
use crate::output::prompt;

pub async fn run(ctx: &AppCtx, action: AuthCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
    match action {
        AuthCmd::Status => {
            let st = ctx.api.auth_status().await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
                return Ok(());
            }
            ctx.out.section(loc(l, "PIN Kilidi və Xəzinə", "PIN Lock & Vault", "PIN-блокировка и хранилище", "PIN Kilidi ve Kasa"));
            ctx.out.kv(
                loc(l, "PIN Kilidi", "PIN Lock", "PIN-блокировка", "PIN Kilidi"),
                if st.enabled { tr(l, Key::Enabled) } else { tr(l, Key::Disabled) },
            );
            ctx.out.kv(
                loc(l, "Sessiya Vəziyyəti", "Session State", "Состояние сессии", "Oturum Durumu"),
                if st.locked {
                    tr(l, Key::StatusLocked)
                } else {
                    loc(l, "Açıq", "Unlocked", "Разблокировано", "Açık")
                },
            );
            ctx.out.kv(
                loc(l, "Avtomatik Kilid", "Auto-Lock Timeout", "Автоблокировка", "Otomatik Kilit"),
                &format!("{} {}", st.timeout_minutes, loc(l, "dəq", "min", "мин", "dk")),
            );
            ctx.out.kv(
                loc(l, "Arxiv Xəzinəsi", "Archive Vault", "Хранилище архива", "Arşiv Kasası"),
                if st.vault_isolated { tr(l, Key::VaultProtected) } else { tr(l, Key::VaultStandard) },
            );
            Ok(())
        }
        AuthCmd::Unlock => {
            let pin = if let Some(p) = crate::auth_store::read_env_pin_if_available() {
                p
            } else {
                prompt::read_secret(tr(l, Key::LockEnterPin), '•')
                    .map_err(|e| ApiError::BadRequest(e.to_string()))?
            };
            let resp = ctx.api.auth_unlock(pin.trim()).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!(
                    "{} ({} {})",
                    loc(l, "Kilid açıldı — sessiya müddəti:", "Unlocked — session valid for", "Разблокировано — сессия на", "Kilit açıldı — oturum süresi:"),
                    resp.timeout_minutes,
                    loc(l, "dəq", "min", "мин", "dk")
                ));
            }
            Ok(())
        }
        AuthCmd::Lock => {
            let res = ctx.api.auth_lock().await;
            if ctx.out.json {
                ctx.out.print_json(&serde_json::json!({"status": "ok", "locked": true}));
            } else {
                ctx.out.ok(loc(
                    l,
                    "Panel kilidləndi və lokal sessiya təmizləndi.",
                    "Dashboard locked and local session cleared.",
                    "Панель заблокирована, локальная сессия очищена.",
                    "Panel kilitlendi ve yerel oturum temizlendi.",
                ));
            }
            let _ = res;
            Ok(())
        }
        AuthCmd::Setup { timeout, lock_now } => {
            let status = ctx.api.auth_status().await?;
            let current_pin = if status.enabled {
                let p = prompt::read_secret(loc(l, "Cari PIN", "Current PIN", "Текущий PIN", "Mevcut PIN"), '•')
                    .map_err(|e| ApiError::BadRequest(e.to_string()))?;
                Some(p)
            } else {
                None
            };
            let new_pin = prompt::read_secret(
                loc(l, "Yeni PIN (4-12 rəqəm)", "New PIN (4-12 digits)", "Новый PIN (4-12 цифр)", "Yeni PIN (4-12 rakam)"),
                '•',
            )
            .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            let confirm_pin = prompt::read_secret(
                loc(l, "PIN-i təsdiqlə", "Confirm PIN", "Подтвердите PIN", "PIN'i onayla"),
                '•',
            )
            .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            if new_pin.trim() != confirm_pin.trim() {
                return Err(ApiError::BadRequest(
                    loc(l, "PIN təsdiqi uyğun gəlmir", "PIN confirmation does not match", "Подтверждение PIN не совпадает", "PIN doğrulaması eşleşmiyor").into(),
                ));
            }
            let resp = with_auth(ctx, || {
                ctx.api
                    .auth_setup(new_pin.trim(), current_pin.as_deref(), timeout, lock_now)
            })
            .await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else if lock_now {
                ctx.out.ok(loc(
                    l,
                    "PIN yeniləndi və panel kilidləndi.",
                    "PIN updated and dashboard locked.",
                    "PIN обновлён, панель заблокирована.",
                    "PIN güncellendi ve panel kilitlendi.",
                ));
            } else {
                ctx.out.ok(&format!(
                    "{} ({} {})",
                    loc(l, "PIN yeniləndi — avtomatik kilid:", "PIN updated — auto-lock:", "PIN обновлён — автоблокировка:", "PIN güncellendi — otomatik kilit:"),
                    resp.timeout_minutes,
                    loc(l, "dəq", "min", "мин", "dk")
                ));
            }
            Ok(())
        }
        AuthCmd::Disable => {
            let cur = prompt::read_secret(loc(l, "Cari PIN", "Current PIN", "Текущий PIN", "Mevcut PIN"), '•')
                .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            let resp = with_auth(ctx, || ctx.api.auth_disable(cur.trim())).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(loc(l, "PIN kilidi söndürüldü.", "PIN lock disabled.", "PIN-блокировка отключена.", "PIN kilidi kapatıldı."));
            }
            Ok(())
        }
        AuthCmd::Timeout { minutes } => {
            if !(1..=1440).contains(&minutes) {
                return Err(ApiError::BadRequest(
                    loc(
                        l,
                        "Müddət 1 ilə 1440 dəqiqə arasında olmalıdır",
                        "Timeout must be between 1 and 1440 minutes",
                        "Интервал должен быть от 1 до 1440 минут",
                        "Süre 1 ile 1440 dakika arasında olmalıdır",
                    )
                    .into(),
                ));
            }
            let resp = with_auth(ctx, || ctx.api.auth_timeout(minutes)).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!(
                    "{}: {} {}",
                    loc(l, "Avtomatik kilid müddəti təyin edildi", "Auto-lock timeout set to", "Автоблокировка установлена на", "Otomatik kilit süresi ayarlandı"),
                    minutes,
                    loc(l, "dəq", "min", "мин", "dk")
                ));
            }
            Ok(())
        }
    }
}
