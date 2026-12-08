pub mod app;
pub mod layout;
pub mod media_viewer;
pub mod views;
pub mod widgets;

use anyhow::Result;
use crossterm::event::{Event, EventStream};
use crossterm::execute;
use crossterm::terminal::{
    disable_raw_mode, enable_raw_mode, EnterAlternateScreen, LeaveAlternateScreen,
};
use futures_util::StreamExt;
use ratatui::backend::CrosstermBackend;
use ratatui::Terminal;
use std::io;
use std::time::Duration;
use tokio::sync::mpsc;

use crate::api::ws::spawn_ws_listener;
use crate::commands::AppCtx;
use app::{App, BgResult};

fn restore_terminal() {
    let _ = disable_raw_mode();
    let _ = execute!(io::stdout(), LeaveAlternateScreen);
}

pub async fn run_tui(ctx: AppCtx) -> Result<()> {
    // Install panic hook so terminal is ALWAYS restored cleanly on unexpected panics
    let orig_hook = std::panic::take_hook();
    std::panic::set_hook(Box::new(move |info| {
        restore_terminal();
        orig_hook(info);
    }));

    enable_raw_mode()?;
    let mut stdout = io::stdout();
    execute!(stdout, EnterAlternateScreen)?;
    let backend = CrosstermBackend::new(stdout);
    let mut terminal = Terminal::new(backend)?;
    terminal.clear()?;

    let (ws_tx, mut ws_rx) = mpsc::channel(256);
    let (bg_tx, mut bg_rx) = mpsc::channel::<BgResult>(128);

    let mut app = App::new(ctx.cfg, ctx.lang, ctx.api.clone(), ctx.out.caps, bg_tx);
    app.bootstrap().await;
    while crossterm::event::poll(Duration::ZERO).unwrap_or(false) {
        let _ = crossterm::event::read();
    }
    let mut ws_handle = if app.is_live_unlocked() {
        Some(spawn_ws_listener(app.api.clone(), ws_tx.clone()))
    } else {
        None
    };

    let mut events = EventStream::new();
    let mut tick_interval = tokio::time::interval(Duration::from_millis(250));
    tick_interval.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);

    let mut last_view_sig = (
        app.screen,
        app.workspace,
        app.detail_tab,
        app.system_tab,
        app.notif_rules_mode,
        app.modal.is_some(),
    );

    loop {
        let cur_view_sig = (
            app.screen,
            app.workspace,
            app.detail_tab,
            app.system_tab,
            app.notif_rules_mode,
            app.modal.is_some(),
        );
        if app.needs_full_clear || cur_view_sig != last_view_sig {
            terminal.clear()?;
            app.needs_full_clear = false;
            last_view_sig = cur_view_sig;
        }

        terminal.draw(|f| views::render(f, &app))?;
        if app.should_quit {
            break;
        }

        // Start/stop WS listener dynamically as lock/offline state transitions
        if app.is_live_unlocked() && ws_handle.is_none() {
            ws_handle = Some(spawn_ws_listener(app.api.clone(), ws_tx.clone()));
        } else if !app.is_live_unlocked() {
            if let Some(h) = ws_handle.take() {
                h.abort();
            }
        }

        tokio::select! {
            maybe_ev = events.next() => {
                match maybe_ev {
                    Some(Ok(Event::Key(key))) => {
                        app.on_key(key).await;
                    }
                    Some(Ok(Event::Paste(text))) => {
                        app.on_paste(&text);
                    }
                    Some(Ok(Event::Resize(_, _))) => {
                        app.needs_full_clear = true;
                    }
                    Some(Err(_)) | None => break,
                    _ => {}
                }
            }
            maybe_ws = ws_rx.recv() => {
                if let Some(ws_ev) = maybe_ws {
                    app.on_ws_event(ws_ev);
                }
            }
            maybe_bg = bg_rx.recv() => {
                if let Some(res) = maybe_bg {
                    app.on_bg_result(res);
                }
            }
            _ = tick_interval.tick() => {
                app.on_tick().await;
            }
        }
    }

    if let Some(h) = ws_handle {
        h.abort();
    }
    restore_terminal();
    Ok(())
}
