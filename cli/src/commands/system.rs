use clap::CommandFactory;
use clap_complete::{generate, Shell};
use serde_json::json;
use std::process::Command as SysCommand;
use tokio::sync::mpsc;

use crate::api::ws::{spawn_ws_listener, WsEvent};
use crate::api::ApiError;
use crate::cli::Cli;
use crate::commands::{with_auth, AppCtx};
use crate::daemon;
use crate::i18n::{loc, tr, Key};
use crate::output::format_speed;
use crate::output::progress::spinner;
use crate::theme::render_cli_banner;

pub async fn run_start(ctx: &AppCtx, foreground: bool) -> Result<(), ApiError> {
    let l = ctx.lang;
    let sp = if foreground {
        indicatif::ProgressBar::hidden()
    } else {
        spinner(&ctx.out, loc(l, "InstaLogger servisi başladılır...", "Starting InstaLogger service...", "Запуск службы InstaLogger...", "InstaLogger servisi başlatılıyor..."))
    };
    let res = daemon::start_daemon(&ctx.cfg, &ctx.api, foreground).await;
    sp.finish_and_clear();
    let pid = res.map_err(|e| ApiError::Server(e.to_string()))?;
    if ctx.out.json {
        ctx.out
            .print_json(&json!({ "status": "ok", "pid": pid, "host": ctx.api.base_url() }));
    } else {
        ctx.out.ok(&format!(
            "{} (PID {}) · {}",
            loc(l, "InstaLogger servisi işləyir", "InstaLogger service running", "Служба InstaLogger работает", "InstaLogger servisi çalışıyor"),
            pid,
            ctx.api.base_url()
        ));
    }
    Ok(())
}

pub async fn run_stop(ctx: &AppCtx) -> Result<(), ApiError> {
    let l = ctx.lang;
    let stopped = daemon::stop_daemon(&ctx.cfg)
        .await
        .map_err(|e| ApiError::Server(e.to_string()))?;
    if ctx.out.json {
        ctx.out.print_json(&json!({ "status": "ok", "stopped": stopped }));
    } else if stopped {
        ctx.out.ok(loc(l, "InstaLogger servisi dayandırıldı.", "InstaLogger service stopped.", "Служба InstaLogger остановлена.", "InstaLogger servisi durduruldu."));
    } else {
        ctx.out.warn(loc(l, "InstaLogger servisi işləmir.", "InstaLogger service is not running.", "Служба InstaLogger не запущена.", "InstaLogger servisi çalışmıyor."));
    }
    Ok(())
}

pub async fn run_restart(ctx: &AppCtx) -> Result<(), ApiError> {
    let _ = daemon::stop_daemon(&ctx.cfg).await;
    run_start(ctx, false).await
}

pub async fn run_status(ctx: &AppCtx) -> Result<(), ApiError> {
    let rt = daemon::inspect_runtime(&ctx.cfg, &ctx.api).await;
    let auth = ctx.api.auth_status().await.ok();
    let targets = if auth.as_ref().is_some_and(|a| !a.locked) {
        ctx.api.list_targets().await.ok()
    } else {
        None
    };
    let dl = if auth.as_ref().is_some_and(|a| !a.locked) {
        ctx.api.list_downloads().await.ok()
    } else {
        None
    };

    if ctx.out.json {
        ctx.out.print_json(&json!({
            "runtime": rt,
            "auth": auth,
            "targets_count": targets.as_ref().map(|t| t.len()),
            "downloads_summary": dl.as_ref().map(|d| &d.summary),
        }));
        return Ok(());
    }

    let state_word = if rt.healthy {
        format!(
            "{} {} · {}",
            if ctx.out.caps.unicode { "●" } else { "[LIVE]" },
            tr(ctx.lang, Key::StatusLive),
            ctx.api.base_url()
        )
    } else {
        format!(
            "{} {} · {}",
            if ctx.out.caps.unicode { "○" } else { "[OFF]" },
            tr(ctx.lang, Key::StatusOffline),
            ctx.api.base_url()
        )
    };
    let vault_lock = match &auth {
        Some(a) => format!(
            "{} · PIN {}",
            if a.vault_isolated {
                tr(ctx.lang, Key::VaultProtected)
            } else {
                tr(ctx.lang, Key::VaultStandard)
            },
            if !a.enabled {
                tr(ctx.lang, Key::Disabled).to_string()
            } else if a.locked {
                format!("{} ({}m)", tr(ctx.lang, Key::StatusLocked), a.timeout_minutes)
            } else {
                format!("{} ({}m)", tr(ctx.lang, Key::Enabled), a.timeout_minutes)
            }
        ),
        None => tr(ctx.lang, Key::DaemonNotRunning).to_string(),
    };
    let l = ctx.lang;
    let queue_line = match (&targets, &dl) {
        (Some(t), Some(d)) => format!(
            "{} {} · {} {} · {} {} · {}",
            t.len(),
            loc(l, "profil", "profiles", "проф.", "profil"),
            d.summary.active,
            tr(l, Key::Active).to_ascii_lowercase(),
            d.summary.queued,
            tr(l, Key::Queued).to_ascii_lowercase(),
            format_speed(d.summary.total_speed_bps)
        ),
        _ if auth.as_ref().is_some_and(|a| a.locked) => {
            tr(l, Key::AuthRequiredHint).to_string()
        }
        _ => String::new(),
    };

    let meta = vec![
        format!(
            "INSTALOGGER  v{}",
            rt.version
                .as_deref()
                .unwrap_or(env!("CARGO_PKG_VERSION"))
        ),
        tr(l, Key::AppTagline).to_string(),
        state_word,
        vault_lock,
        queue_line,
    ];
    print!("{}", render_cli_banner(&ctx.out.caps, ctx.out.width, &meta));
    if let Some(pid) = rt.pid {
        ctx.out.kv(loc(l, "Proses ID", "Process ID", "ID процесса", "İşlem ID"), &pid.to_string());
    }
    Ok(())
}

pub async fn run_doctor(ctx: &AppCtx) -> Result<(), ApiError> {
    let l = ctx.lang;
    let checks = daemon::run_doctor(&ctx.cfg, &ctx.api).await;
    if ctx.out.json {
        ctx.out.print_json(&json!({ "checks": checks }));
        return Ok(());
    }
    let meta = vec![
        format!("INSTALOGGER  v{}", env!("CARGO_PKG_VERSION")),
        loc(l, "Sistem Diaqnostikası", "System Diagnostics", "Диагностика системы", "Sistem Tanılama").to_string(),
    ];
    print!("{}", render_cli_banner(&ctx.out.caps, ctx.out.width, &meta));
    ctx.out.section(loc(l, "Mühit Yoxlamaları", "Environment Checks", "Проверки окружения", "Ortam Kontrolleri"));
    for c in checks {
        if c.ok {
            ctx.out.ok(&format!("{:<20} {}", c.name, c.detail));
        } else {
            ctx.out.warn(&format!("{:<20} {}", c.name, c.detail));
        }
    }
    Ok(())
}

pub async fn run_update(ctx: &AppCtx, check_only: bool) -> Result<(), ApiError> {
    let l = ctx.lang;
    if check_only {
        let sp = spinner(&ctx.out, loc(l, "Ən son buraxılış yoxlanır...", "Checking latest release...", "Проверка обновлений...", "En son sürüm kontrol ediliyor..."));
        let info = with_auth(ctx, || ctx.api.check_updates(true)).await;
        sp.finish_and_clear();
        let info = info?;
        if ctx.out.json {
            ctx.out.print_json(&info);
            return Ok(());
        }
        ctx.out.section(loc(l, "Yeniləmə Yoxlaması", "Update Check", "Проверка обновлений", "Güncelleme Kontrolü"));
        ctx.out.kv(
            loc(l, "Cari", "Current", "Текущая", "Mevcut"),
            &format!("v{} (b{})", info.current_version, info.current_version_code),
        );
        ctx.out.kv(
            loc(l, "Ən Son", "Latest", "Последняя", "En Son"),
            &format!("{} (b{})", info.latest_tag, info.latest_version_code),
        );
        ctx.out.kv(
            tr(l, Key::Status),
            if info.update_available {
                loc(l, "Yeniləmə mövcuddur", "Update available", "Доступно обновление", "Güncelleme mevcut")
            } else {
                loc(l, "Ən son versiyadır", "Up to date", "Актуальная версия", "Güncel")
            },
        );
        return Ok(());
    }

    let project_dir = ctx.cfg.resolve_project_dir().ok_or_else(|| {
        ApiError::BadRequest(
            loc(l, "Layihə qovluğu tapılmadı. Repo kökündən icra edin.", "Project directory not found. Run from repo root.", "Каталог проекта не найден. Запустите из корня репозитория.", "Proje klasörü bulunamadı. Repo kökünden çalıştırın.").into(),
        )
    })?;
    let pull = SysCommand::new("git")
        .args(["pull", "--ff-only"])
        .current_dir(&project_dir)
        .status()
        .map_err(|e| ApiError::Server(e.to_string()))?;
    if !pull.success() {
        return Err(ApiError::Server("git pull --ff-only failed".into()));
    }
    let web_ready = daemon::has_npm();
    if !web_ready && !ctx.out.json {
        ctx.out.warn(loc(
            l,
            "npm tapılmadı — Web Panel yığımı ötürülür. Node.js quraşdırın (`pkg install nodejs`) və `instalogger build --web` icra edin.",
            "npm not found — skipping Web Dashboard build. Install Node.js (`pkg install nodejs`) and run `instalogger build --web`.",
            "npm не найден — сборка веб-панели пропущена. Установите Node.js (`pkg install nodejs`) и выполните `instalogger build --web`.",
            "npm bulunamadı — Web Panel derlemesi atlanıyor. Node.js kurun (`pkg install nodejs`) ve `instalogger build --web` çalıştırın.",
        ));
    }
    daemon::build_binaries(&ctx.cfg, true, true, web_ready)
        .map_err(|e| ApiError::Server(e.to_string()))?;
    let _ = daemon::install_path_symlink();
    run_restart(ctx).await
}

pub async fn run_build(
    ctx: &AppCtx,
    backend: bool,
    cli: bool,
    web: bool,
) -> Result<(), ApiError> {
    let l = ctx.lang;
    let (b, c, w) = if !backend && !cli && !web {
        let npm_ok = daemon::has_npm();
        if !npm_ok && !ctx.out.json {
            ctx.out.warn(loc(
                l,
                "npm tapılmadı — Web Panel yığımı ötürülür. Node.js quraşdırın (`pkg install nodejs`) və `instalogger build --web` icra edin.",
                "npm not found — skipping Web Dashboard build. Install Node.js (`pkg install nodejs`) and run `instalogger build --web`.",
                "npm не найден — сборка веб-панели пропущена. Установите Node.js (`pkg install nodejs`) и выполните `instalogger build --web`.",
                "npm bulunamadı — Web Panel derlemesi atlanıyor. Node.js kurun (`pkg install nodejs`) ve `instalogger build --web` çalıştırın.",
            ));
        }
        (true, true, npm_ok)
    } else {
        (backend, cli, web)
    };
    daemon::build_binaries(&ctx.cfg, b, c, w)
        .map_err(|e| ApiError::Server(e.to_string()))?;
    if ctx.out.json {
        ctx.out.print_json(&json!({ "status": "ok", "backend": b, "cli": c, "web": w }));
    } else {
        ctx.out.ok(loc(
            l,
            "Yığım tamamlandı və ~/.instalogger/bin qovluğuna quraşdırıldı",
            "Build completed and installed into ~/.instalogger/bin",
            "Сборка завершена и установлена в ~/.instalogger/bin",
            "Derleme tamamlandı ve ~/.instalogger/bin dizinine kuruldu",
        ));
    }
    Ok(())
}

pub fn run_install(ctx: &AppCtx) -> Result<(), ApiError> {
    let l = ctx.lang;
    let link = daemon::install_path_symlink().map_err(|e| ApiError::Server(e.to_string()))?;
    if ctx.out.json {
        ctx.out.print_json(&json!({ "installed_at": link }));
    } else {
        ctx.out.ok(&format!(
            "{} {:?}",
            loc(l, "`instalogger` quraşdırıldı:", "Installed `instalogger` at", "`instalogger` установлен в", "`instalogger` kuruldu:"),
            link
        ));
    }
    Ok(())
}

pub fn run_completions(shell: Shell) {
    let mut cmd = Cli::command();
    generate(shell, &mut cmd, "instalogger", &mut std::io::stdout());
}

pub async fn run_events(ctx: &AppCtx, filter: Option<String>) -> Result<(), ApiError> {
    let l = ctx.lang;
    // Ensure auth is valid before opening WebSocket
    let _ = with_auth(ctx, || ctx.api.list_downloads()).await?;
    let (tx, mut rx) = mpsc::channel(256);
    let handle = spawn_ws_listener(ctx.api.clone(), tx);
    if !ctx.out.json {
        ctx.out.ok(&format!(
            "{} {}",
            loc(l, "Canlı hadisələr dinlənilir:", "Listening to live events on", "Прослушивание событий на", "Canlı olaylar dinleniyor:"),
            ctx.api.base_url()
        ));
    }
    loop {
        tokio::select! {
            ev = rx.recv() => {
                let Some(ev) = ev else { break };
                let (kind, summary) = match &ev {
                    WsEvent::Connected => ("ws_connected", "Connected".to_string()),
                    WsEvent::Disconnected => ("ws_disconnected", "Reconnecting...".to_string()),
                    WsEvent::DownloadUpdate { target_id, summary } => (
                        "download_update",
                        format!(
                            "target={} active={} queued={} done={} speed={}",
                            target_id, summary.active, summary.queued, summary.completed, format_speed(summary.total_speed_bps)
                        ),
                    ),
                    WsEvent::ArchiveState { target_id, active } => (
                        if *active { "archive_started" } else { "archive_completed" },
                        format!("target={}", target_id),
                    ),
                    WsEvent::ChangeDetected { raw } => ("change_detected", raw.to_string()),
                    WsEvent::MediaEvent { kind, target_id } => (kind.as_str(), format!("target={}", target_id)),
                    WsEvent::RepostVanished { raw } => ("repost_vanished", raw.to_string()),
                    WsEvent::Notification(n) => ("notification", format!("@{}: {} — {}", n.username, n.title, n.body)),
                    WsEvent::DevLog(e) => ("dev_log", format!("[{}] [{}] {}", e.level, e.tag, e.message)),
                    WsEvent::NetworkShieldUpdated(st) => (
                        "network_shield_updated",
                        format!(
                            "mode={} route={} tor={}({}%) blocked={}",
                            st.config.mode,
                            st.active_route_label,
                            st.tor.state,
                            st.tor.bootstrap_percent,
                            st.kill_switch_blocking
                        ),
                    ),
                    WsEvent::Other(v) => ("event", v.to_string()),
                };
                if let Some(ref f) = filter {
                    if !kind.contains(f.as_str()) { continue; }
                }
                if ctx.out.json {
                    println!("{}", json!({ "type": kind, "detail": summary }));
                } else {
                    println!("  [{:<18}] {}", kind, summary);
                }
            }
            _ = tokio::signal::ctrl_c() => break,
        }
    }
    handle.abort();
    Ok(())
}
