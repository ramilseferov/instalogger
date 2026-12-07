use indicatif::{ProgressBar, ProgressDrawTarget, ProgressStyle};
use std::time::Duration;

use crate::output::OutputCtx;

pub fn spinner(ctx: &OutputCtx, message: &str) -> ProgressBar {
    if ctx.json || ctx.quiet || !ctx.caps.is_tty {
        return ProgressBar::hidden();
    }
    let pb = ProgressBar::with_draw_target(None, ProgressDrawTarget::stderr());
    let tpl = if ctx.caps.unicode {
        "{spinner:.cyan} {msg}"
    } else {
        "{spinner} {msg}"
    };
    pb.set_style(
        ProgressStyle::with_template(tpl)
            .unwrap_or_else(|_| ProgressStyle::default_spinner())
            .tick_strings(if ctx.caps.unicode {
                &["⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏", "✓"]
            } else {
                &["|", "/", "-", "\\", "OK"]
            }),
    );
    pb.set_message(message.to_string());
    pb.enable_steady_tick(Duration::from_millis(90));
    pb
}

pub fn byte_bar(ctx: &OutputCtx, total: Option<u64>, label: &str) -> ProgressBar {
    if ctx.json || ctx.quiet || !ctx.caps.is_tty {
        return ProgressBar::hidden();
    }
    let pb = match total {
        Some(len) if len > 0 => ProgressBar::new(len),
        _ => ProgressBar::new_spinner(),
    };
    pb.set_draw_target(ProgressDrawTarget::stderr());
    let chars = if ctx.caps.unicode { "█▓░" } else { "#>-" };
    let style = if total.is_some_and(|l| l > 0) {
        ProgressStyle::with_template(
            "{msg} [{bar:24.cyan/dim}] {bytes}/{total_bytes} ({bytes_per_sec})",
        )
        .unwrap_or_else(|_| ProgressStyle::default_bar())
        .progress_chars(chars)
    } else {
        ProgressStyle::with_template("{spinner:.cyan} {msg} {bytes} ({bytes_per_sec})")
            .unwrap_or_else(|_| ProgressStyle::default_spinner())
    };
    pb.set_style(style);
    pb.set_message(label.to_string());
    pb
}
