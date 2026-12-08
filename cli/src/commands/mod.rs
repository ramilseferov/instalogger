pub mod auth;
pub mod backup;
pub mod comments;
pub mod downloads;
pub mod followers;
pub mod gateway;
pub mod logs;
pub mod net;
pub mod notifications;
pub mod reposts;
pub mod session;
pub mod settings;
pub mod storage;
pub mod system;
pub mod targets;
pub mod trackers;

use std::future::Future;
use std::io::IsTerminal;

use crate::api::{ApiClient, ApiError};
use crate::config::{CliConfig, Lang};
use crate::i18n::{tr, Key};
use crate::output::prompt;
use crate::output::OutputCtx;

pub struct AppCtx {
    pub cfg: CliConfig,
    pub lang: Lang,
    pub api: ApiClient,
    pub out: OutputCtx,
}

/// Runs an authenticated API operation; if 401 occurs, tries env PIN or interactive masked PIN unlock once.
pub async fn with_auth<T, F, Fut>(ctx: &AppCtx, mut f: F) -> Result<T, ApiError>
where
    F: FnMut() -> Fut,
    Fut: Future<Output = Result<T, ApiError>>,
{
    match f().await {
        Err(ApiError::AuthRequired) => {
            if ctx.api.try_env_auto_unlock().await {
                return f().await;
            }
            if ctx.out.non_interactive || !std::io::stdin().is_terminal() {
                return Err(ApiError::AuthRequired);
            }
            let prompt_lbl = tr(ctx.lang, Key::LockEnterPin);
            let pin = prompt::read_secret(prompt_lbl, '•')
                .map_err(|_| ApiError::AuthRequired)?;
            ctx.api.auth_unlock(pin.trim()).await?;
            f().await
        }
        other => other,
    }
}

pub fn map_api_err(ctx: &AppCtx, err: &ApiError) -> i32 {
    match err {
        ApiError::Offline(_) => ctx.out.err(tr(ctx.lang, Key::DaemonNotRunning)),
        ApiError::AuthRequired => ctx.out.err(tr(ctx.lang, Key::AuthRequiredHint)),
        ApiError::RateLimited => ctx.out.err(tr(ctx.lang, Key::LockRateLimited)),
        other => ctx.out.err(&other.to_string()),
    }
    err.exit_code()
}
