mod api;
mod auth_store;
mod cli;
mod commands;
mod config;
mod daemon;
mod i18n;
mod output;
mod theme;
mod tui;

use clap::Parser;
use std::io::IsTerminal;

use api::ApiClient;
use cli::{Cli, Command, StorageCmd, TargetsCmd};
use commands::{map_api_err, AppCtx};
use config::CliConfig;
use output::OutputCtx;
use theme::{ColorPref, TerminalCaps};

#[tokio::main]
async fn main() {
    let args = Cli::parse();
    let cfg = CliConfig::load();
    let host = cfg.resolve_host(args.host.as_deref());
    let lang = cfg.resolve_lang(args.lang.as_deref());
    let color_pref = if args.no_color {
        ColorPref::Never
    } else {
        args.color.into()
    };
    let caps = TerminalCaps::detect(color_pref, args.ascii || cfg.ascii_only, cfg.theme);
    let out = OutputCtx::new(args.json, args.quiet, args.non_interactive, caps);
    let api = ApiClient::new(&host);

    let ctx = AppCtx { cfg, lang, api, out };

    let exit_code = match args.command {
        None => {
            if std::io::stdout().is_terminal() && std::io::stdin().is_terminal() && !args.json {
                match tui::run_tui(ctx).await {
                    Ok(_) => 0,
                    Err(e) => {
                        eprintln!("TUI error: {}", e);
                        1
                    }
                }
            } else {
                match commands::system::run_status(&ctx).await {
                    Ok(_) => 0,
                    Err(e) => map_api_err(&ctx, &e),
                }
            }
        }
        Some(Command::Tui) => match tui::run_tui(ctx).await {
            Ok(_) => 0,
            Err(e) => {
                eprintln!("TUI error: {}", e);
                1
            }
        },
        Some(cmd) => match dispatch(&ctx, cmd).await {
            Ok(_) => 0,
            Err(e) => map_api_err(&ctx, &e),
        },
    };

    std::process::exit(exit_code);
}

async fn dispatch(ctx: &AppCtx, cmd: Command) -> Result<(), api::ApiError> {
    match cmd {
        Command::Tui => Ok(()),
        Command::Start { foreground } => commands::system::run_start(ctx, foreground).await,
        Command::Stop => commands::system::run_stop(ctx).await,
        Command::Restart => commands::system::run_restart(ctx).await,
        Command::Status => commands::system::run_status(ctx).await,
        Command::Doctor => commands::system::run_doctor(ctx).await,
        Command::Update { check } => commands::system::run_update(ctx, check).await,
        Command::Build { backend, cli, web } => {
            commands::system::run_build(ctx, backend, cli, web).await
        }
        Command::Install => commands::system::run_install(ctx),
        Command::Completions { shell } => {
            commands::system::run_completions(shell);
            Ok(())
        }
        Command::Events { filter } => commands::system::run_events(ctx, filter).await,
        Command::Auth { action } => commands::auth::run(ctx, action).await,
        Command::Session { action } => commands::session::run(ctx, action).await,
        Command::Targets { action } => commands::targets::run(ctx, action).await,
        Command::Downloads { action } => commands::downloads::run(ctx, action).await,
        Command::Notifications { action } => commands::notifications::run(ctx, action).await,
        Command::Followers { action } => commands::followers::run(ctx, action).await,
        Command::Comments { action } => commands::comments::run(ctx, action).await,
        Command::Trackers { action } => commands::trackers::run(ctx, action).await,
        Command::Reposts { action } => commands::reposts::run(ctx, action).await,
        Command::Gateway { action } => commands::gateway::run(ctx, action).await,
        Command::Net { action } => commands::net::run(ctx, action).await,
        Command::Storage { action } => commands::storage::run(ctx, action).await,
        Command::Backup { action } => commands::backup::run(ctx, action).await,
        Command::Settings { action } => commands::settings::run(ctx, action).await,
        Command::Logs { action } => commands::logs::run(ctx, action).await,

        // Legacy muscle-memory aliases
        Command::Add { username, turbo } => {
            commands::targets::run(ctx, TargetsCmd::Add { username, turbo }).await
        }
        Command::Remove { target, yes } => {
            commands::targets::run(ctx, TargetsCmd::Rm { target, yes }).await
        }
        Command::Check { target, all } => {
            commands::targets::run(ctx, TargetsCmd::Check { target, all }).await
        }
        Command::Sync { target, watch } => {
            commands::targets::run(ctx, TargetsCmd::Sync { target, watch }).await
        }
        Command::Providers { reset } => {
            commands::storage::run(ctx, StorageCmd::Engines { reset }).await
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use ratatui::backend::TestBackend;
    use ratatui::layout::Rect;
    use ratatui::Terminal;
    use tokio::sync::mpsc;

    #[test]
    fn breakpoints_classify_mobile_ssh_and_desktop() {
        assert_eq!(tui::layout::Breakpoint::classify(Rect::new(0, 0, 36, 12)), tui::layout::Breakpoint::Micro);
        assert_eq!(tui::layout::Breakpoint::classify(Rect::new(0, 0, 48, 22)), tui::layout::Breakpoint::Compact);
        assert_eq!(tui::layout::Breakpoint::classify(Rect::new(0, 0, 80, 24)), tui::layout::Breakpoint::Medium);
        assert_eq!(tui::layout::Breakpoint::classify(Rect::new(0, 0, 120, 34)), tui::layout::Breakpoint::Wide);
    }

    #[test]
    fn logo_adapts_cleanly_to_width_and_ascii_mode() {
        let caps_uni = TerminalCaps {
            color: theme::ColorTier::Truecolor,
            unicode: true,
            is_tty: true,
            polarity: config::ThemePolarity::Auto,
        };
        let caps_ascii = TerminalCaps {
            color: theme::ColorTier::Plain,
            unicode: false,
            is_tty: false,
            polarity: config::ThemePolarity::Auto,
        };
        assert_eq!(theme::LogoSize::for_width(80), theme::LogoSize::Full);
        assert_eq!(theme::LogoSize::for_width(55), theme::LogoSize::Compact);
        assert_eq!(theme::LogoSize::for_width(42), theme::LogoSize::Mini);

        let full = theme::render_cli_banner(&caps_uni, 80, &["INSTALOGGER".into()]);
        assert!(full.contains("INSTALOGGER"));
        assert!(full.contains('▀'));
        assert!(full.contains("38;2;"));
        assert!(full.contains("48;2;"));

        let plain = theme::render_cli_banner(&caps_ascii, 80, &["INSTALOGGER".into()]);
        assert!(plain.contains("(@)"));
        assert!(!plain.contains("\x1b["));
    }

    #[test]
    fn responsive_table_switches_to_cards_below_65_cols() {
        let caps = TerminalCaps {
            color: theme::ColorTier::Plain,
            unicode: true,
            is_tty: false,
            polarity: config::ThemePolarity::Auto,
        };
        let mut ctx = OutputCtx::new(false, false, true, caps);
        let cols = vec![
            output::table::Column::new("Profile", 12, 1),
            output::table::Column::new("Status", 8, 1),
            output::table::Column::new("Followers", 9, 1).right(),
        ];
        let rows = vec![vec!["@azerbaijan_əöüğş".into(), "Active".into(), "12.4K".into()]];

        ctx.width = 48;
        let compact = output::table::render_responsive(&ctx, &cols, &rows);
        assert!(compact.contains("Status: Active"));

        ctx.width = 110;
        let wide = output::table::render_responsive(&ctx, &cols, &rows);
        assert!(wide.contains("Profile"));
        assert!(wide.contains("@azerbaijan_əöüğş"));
    }

    #[test]
    fn tui_renders_all_workspaces_without_panic_or_jargon_at_compact_and_wide() {
        let caps = TerminalCaps {
            color: theme::ColorTier::Truecolor,
            unicode: true,
            is_tty: true,
            polarity: config::ThemePolarity::Dark,
        };
        let (tx, _rx) = mpsc::channel(16);
        let mut app = tui::app::App::new(
            CliConfig::default(),
            config::Lang::Az,
            ApiClient::new("http://127.0.0.1:3000"),
            caps,
            tx,
        );
        app.screen = tui::app::Screen::Main;
        app.targets.push(api::dto::Target {
            id: "123".into(),
            username: "demo_profile".into(),
            full_name: "Demo İstifadəçi".into(),
            status: "active".into(),
            followers_count: 1450,
            media_count: 42,
            check_interval_seconds: 300,
            ..Default::default()
        });
        app.downloads.items.push(api::dto::DownloadItem {
            id: "dl_1".into(),
            username: "demo_profile".into(),
            shortcode: "C9xK2pL".into(),
            media_type: "reel".into(),
            status: "downloading".into(),
            progress: 64,
            speed_bps: 2_100_000,
            ..Default::default()
        });
        app.downloads.summary.active = 1;
        app.downloads.summary.workers = 4;

        for (w, h) in [(36u16, 12u16), (46, 22), (80, 24), (120, 34)] {
            for ws in tui::app::Workspace::ALL {
                app.workspace = ws;
                let backend = TestBackend::new(w, h);
                let mut term = Terminal::new(backend).unwrap();
                term.draw(|f| tui::views::render(f, &app)).unwrap();

                let buf = term.backend().buffer();
                let mut text = String::new();
                for cell in buf.content() {
                    text.push_str(cell.symbol());
                }
                for banned in ["AES-256", "SQLite WAL", "ProviderId", "SHA-256"] {
                    assert!(
                        !text.contains(banned),
                        "Jargon leaked in {:?} at {}x{}: {}",
                        ws, w, h, banned
                    );
                }
            }
        }
    }

    #[test]
    fn i18n_covers_all_four_languages() {
        for lang in [config::Lang::Az, config::Lang::En, config::Lang::Ru, config::Lang::Tr] {
            for key in [
                i18n::Key::AppTagline,
                i18n::Key::NavProfiles,
                i18n::Key::NavDownloads,
                i18n::Key::NavAlerts,
                i18n::Key::NavGateway,
                i18n::Key::LockTitle,
                i18n::Key::OfflineTitle,
                i18n::Key::VaultProtected,
            ] {
                assert!(!i18n::tr(lang, key).trim().is_empty());
            }
        }
    }

    #[cfg(unix)]
    #[test]
    fn secret_file_enforces_0600_permissions() {
        use std::os::unix::fs::PermissionsExt;
        let tmp = tempfile::tempdir().unwrap();
        let path = tmp.path().join("tok.json");
        auth_store::write_secret_file(&path, "{\"token\":\"abc\"}").unwrap();
        let mode = std::fs::metadata(&path).unwrap().permissions().mode() & 0o777;
        assert_eq!(mode, 0o600);
    }
}
