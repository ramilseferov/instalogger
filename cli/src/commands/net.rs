use std::path::PathBuf;
use std::process::Command;

use crate::api::dto::NetworkShieldStatus;
use crate::api::ApiError;
use crate::cli::{NetCmd, NetProxyCmd, NetTorCmd};
use crate::commands::{with_auth, AppCtx};
use crate::output::progress::spinner;
use crate::output::table::{render_responsive, Column};

pub async fn run(ctx: &AppCtx, action: NetCmd) -> Result<(), ApiError> {
    match action {
        NetCmd::Status => {
            let st = with_auth(ctx, || ctx.api.get_network_status()).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else {
                print_shield_status(ctx, &st);
            }
            Ok(())
        }
        NetCmd::Mode { mode } => {
            let norm = mode.trim().to_lowercase();
            if !matches!(norm.as_str(), "direct" | "tor" | "proxy" | "smart") {
                return Err(ApiError::BadRequest(
                    "Invalid mode. Use: direct | tor | proxy | smart".into(),
                ));
            }
            let current = with_auth(ctx, || ctx.api.get_network_status()).await?;
            let mut cfg = current.config;
            cfg.mode = norm.clone();
            let st = with_auth(ctx, || ctx.api.update_network_config(&cfg)).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else if st.config.mode == "tor" && st.tor.state == "error" {
                let reason = st
                    .tor
                    .error_message
                    .as_deref()
                    .filter(|m| !m.trim().is_empty())
                    .unwrap_or("Tor failed to start");
                ctx.out.err(&format!("Network Shield set to Tor, but Tor failed: {}", reason));
                if !st.tor_binary_installed {
                    ctx.out.info("Install Tor with `instalogger net tor setup`, or configure external Tor with `instalogger net tor source external --host 127.0.0.1 --port 9050`.");
                }
            } else {
                ctx.out.ok(&format!(
                    "Network Shield mode: {} (route: {})",
                    st.config.mode, st.active_route_label
                ));
            }
            Ok(())
        }
        NetCmd::Rotate => {
            let sp = spinner(&ctx.out, "Rotating Network Shield exit IP...");
            let (probe, st) = with_auth(ctx, || ctx.api.rotate_network_ip()).await?;
            sp.finish_and_clear();
            if ctx.out.json {
                ctx.out.print_json(&serde_json::json!({ "probe": probe, "status": st }));
            } else if probe.ok {
                let ip = probe.exit_ip.unwrap_or_else(|| "—".into());
                let cc = probe.exit_country.unwrap_or_default();
                ctx.out.ok(&format!(
                    "Rotated -> {} ({} {}) · {}ms",
                    probe.route_label, ip, cc, probe.latency_ms
                ));
            } else {
                ctx.out.warn(&format!(
                    "Rotation completed but probe failed: {}",
                    probe.error_message.unwrap_or_else(|| "unreachable".into())
                ));
            }
            Ok(())
        }
        NetCmd::Test => {
            let sp = spinner(&ctx.out, "Testing active Network Shield route...");
            let (probe, st) = with_auth(ctx, || ctx.api.test_network_route()).await?;
            sp.finish_and_clear();
            if ctx.out.json {
                ctx.out.print_json(&serde_json::json!({ "probe": probe, "status": st }));
            } else if probe.ok {
                let ip = probe.exit_ip.unwrap_or_else(|| "—".into());
                let cc = probe.exit_country.unwrap_or_default();
                ctx.out.ok(&format!(
                    "Route OK: {} · IP {} {} · {}ms",
                    probe.route_label, ip, cc, probe.latency_ms
                ));
            } else {
                ctx.out.err(&format!(
                    "Route test failed ({}): {}",
                    probe.route_label,
                    probe.error_message.unwrap_or_else(|| "unreachable".into())
                ));
            }
            Ok(())
        }
        NetCmd::Killswitch { state } => {
            let current = with_auth(ctx, || ctx.api.get_network_status()).await?;
            let mut cfg = current.config;
            cfg.kill_switch_enabled = state.as_bool();
            let st = with_auth(ctx, || ctx.api.update_network_config(&cfg)).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else {
                ctx.out.ok(&format!(
                    "Kill-Switch: {}",
                    if st.config.kill_switch_enabled { "ON" } else { "OFF" }
                ));
            }
            Ok(())
        }
        NetCmd::Scope {
            api,
            media,
            gateway,
            sticky,
            auto_rotate,
        } => {
            let current = with_auth(ctx, || ctx.api.get_network_status()).await?;
            let mut cfg = current.config;
            if let Some(v) = api {
                cfg.routing_scope.instagram_api = v;
            }
            if let Some(v) = media {
                cfg.routing_scope.media_downloads = v;
            }
            if let Some(v) = gateway {
                cfg.routing_scope.gateway_and_updates = v;
            }
            if let Some(v) = sticky {
                cfg.sticky_session_protection = v;
            }
            if let Some(v) = auto_rotate {
                cfg.auto_rotate_on_rate_limit = v;
            }
            let st = with_auth(ctx, || ctx.api.update_network_config(&cfg)).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else {
                ctx.out.ok("Updated Network Shield traffic scope & protection settings.");
            }
            Ok(())
        }
        NetCmd::Proxy { action } => run_proxy(ctx, action).await,
        NetCmd::Tor { action } => run_tor(ctx, action).await,
    }
}

async fn run_proxy(ctx: &AppCtx, action: NetProxyCmd) -> Result<(), ApiError> {
    match action {
        NetProxyCmd::Ls => {
            let st = with_auth(ctx, || ctx.api.get_network_status()).await?;
            if ctx.out.json {
                ctx.out.print_json(&serde_json::json!({
                    "proxies": st.proxies,
                    "active_proxy_id": st.active_proxy_id
                }));
                return Ok(());
            }
            print_proxies_table(ctx, &st);
            Ok(())
        }
        NetProxyCmd::Add { uri } => {
            let v = with_auth(ctx, || ctx.api.add_network_proxies(&uri)).await?;
            if ctx.out.json {
                ctx.out.print_json(&v);
            } else {
                let count = v.get("added_count").and_then(|c| c.as_u64()).unwrap_or(0);
                if count > 0 {
                    ctx.out.ok(&format!("Added {} proxy node(s) to encrypted pool.", count));
                } else {
                    ctx.out.err("Invalid proxy URI format. Expected socks5h://[user:pass@]host:port or host:port.");
                }
            }
            Ok(())
        }
        NetProxyCmd::Import { file } => {
            let content = std::fs::read_to_string(&file).map_err(|e| {
                ApiError::BadRequest(format!("Cannot read {}: {}", file.display(), e))
            })?;
            let v = with_auth(ctx, || ctx.api.add_network_proxies(&content)).await?;
            if ctx.out.json {
                ctx.out.print_json(&v);
            } else {
                let count = v.get("added_count").and_then(|c| c.as_u64()).unwrap_or(0);
                let errs = v
                    .get("errors")
                    .and_then(|e| e.as_array())
                    .map(|a| a.len())
                    .unwrap_or(0);
                ctx.out.ok(&format!(
                    "Imported {} proxy node(s) ({} invalid lines skipped).",
                    count, errs
                ));
            }
            Ok(())
        }
        NetProxyCmd::Toggle { id } => {
            let st = with_auth(ctx, || ctx.api.toggle_network_proxy(&id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else {
                ctx.out.ok(&format!("Toggled proxy {}.", id));
            }
            Ok(())
        }
        NetProxyCmd::Select { id } => {
            let st = with_auth(ctx, || ctx.api.select_network_proxy(&id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else {
                ctx.out.ok(&format!("Selected active proxy {}.", id));
            }
            Ok(())
        }
        NetProxyCmd::Test { id } => {
            let sp = spinner(&ctx.out, &format!("Testing proxy {}...", id));
            let (probe, st) = with_auth(ctx, || ctx.api.test_network_proxy(&id)).await?;
            sp.finish_and_clear();
            if ctx.out.json {
                ctx.out.print_json(&serde_json::json!({ "probe": probe, "status": st }));
            } else if probe.ok {
                ctx.out.ok(&format!(
                    "Proxy OK: {} {} · {}ms",
                    probe.exit_ip.unwrap_or_default(),
                    probe.exit_country.unwrap_or_default(),
                    probe.latency_ms
                ));
            } else {
                ctx.out.err(&format!(
                    "Proxy offline: {}",
                    probe.error_message.unwrap_or_else(|| "timeout".into())
                ));
            }
            Ok(())
        }
        NetProxyCmd::Rm { id } => {
            let st = with_auth(ctx, || ctx.api.delete_network_proxy(&id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else {
                ctx.out.ok(&format!("Removed proxy {}.", id));
            }
            Ok(())
        }
    }
}

async fn run_tor(ctx: &AppCtx, action: NetTorCmd) -> Result<(), ApiError> {
    match action {
        NetTorCmd::Setup => {
            let is_termux = std::env::var("PREFIX")
                .map(|p| p.contains("com.termux"))
                .unwrap_or(false)
                || PathBuf::from("/data/data/com.termux/files/usr/bin/pkg").exists();

            if is_termux {
                ctx.out.info("Detected Termux environment — installing tor package...");
                let status = Command::new("pkg")
                    .args(["install", "-y", "tor"])
                    .status()
                    .map_err(|e| ApiError::Server(format!("Failed to invoke pkg: {}", e)))?;
                if status.success() {
                    ctx.out.ok("Tor installed successfully. Start with: instalogger net mode tor");
                } else {
                    ctx.out.err("Termux pkg install tor failed. Run `pkg update && pkg install tor` manually.");
                }
            } else {
                ctx.out.info("Install Tor using your system package manager:");
                println!("  • Debian/Ubuntu: sudo apt install -y tor obfs4proxy");
                println!("  • Arch Linux:    sudo pacman -S tor");
                println!("  • macOS:         brew install tor");
                println!("  • Termux:        pkg install -y tor");
            }
            Ok(())
        }
        NetTorCmd::Start => {
            let sp = spinner(&ctx.out, "Starting isolated Tor engine...");
            let st = with_auth(ctx, || ctx.api.start_network_tor()).await?;
            sp.finish_and_clear();
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else if st.tor.state == "error" {
                ctx.out.err(
                    st.tor
                        .error_message
                        .as_deref()
                        .unwrap_or("Failed to start Tor"),
                );
            } else {
                ctx.out.ok(&format!(
                    "Tor {}: {} ({}% · {}:{})",
                    st.tor.state,
                    st.tor.summary,
                    st.tor.bootstrap_percent,
                    st.tor.socks_host,
                    st.tor.socks_port
                ));
            }
            Ok(())
        }
        NetTorCmd::Stop => {
            let st = with_auth(ctx, || ctx.api.stop_network_tor()).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else {
                ctx.out.ok("Isolated Tor engine stopped.");
            }
            Ok(())
        }
        NetTorCmd::Source { source, host, port } => {
            let norm = source.trim().to_lowercase();
            if !matches!(norm.as_str(), "embedded" | "external") {
                return Err(ApiError::BadRequest(
                    "Invalid Tor source. Use: embedded | external".into(),
                ));
            }
            let current = with_auth(ctx, || ctx.api.get_network_status()).await?;
            let mut cfg = current.config;
            cfg.tor_engine_source = norm;
            if let Some(h) = host {
                cfg.external_tor_host = h;
            }
            if let Some(p) = port {
                cfg.external_tor_port = p;
            }
            let st = with_auth(ctx, || ctx.api.update_network_config(&cfg)).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else {
                ctx.out.ok(&format!(
                    "Tor source: {} ({}:{})",
                    st.config.tor_engine_source,
                    st.config.external_tor_host,
                    st.config.external_tor_port
                ));
            }
            Ok(())
        }
        NetTorCmd::Bridges { mode, line } => {
            let norm = mode.trim().to_lowercase();
            if !matches!(norm.as_str(), "none" | "snowflake" | "obfs4") {
                return Err(ApiError::BadRequest(
                    "Invalid bridge mode. Use: none | snowflake | obfs4".into(),
                ));
            }
            let current = with_auth(ctx, || ctx.api.get_network_status()).await?;
            let mut cfg = current.config;
            cfg.tor_bridge_mode = norm;
            if !line.is_empty() {
                cfg.custom_bridge_lines = line;
            }
            let st = with_auth(ctx, || ctx.api.update_network_config(&cfg)).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else {
                ctx.out.ok(&format!(
                    "Tor bridge mode: {} ({} custom bridge lines)",
                    st.config.tor_bridge_mode,
                    st.config.custom_bridge_lines.len()
                ));
            }
            Ok(())
        }
    }
}

fn print_shield_status(ctx: &AppCtx, st: &NetworkShieldStatus) {
    ctx.out.header("Network Shield (App-Scoped Tor & Proxy)");
    let state_label = if st.kill_switch_blocking {
        "BLOCKED (Kill-Switch)"
    } else if st.config.mode == "direct" {
        "Direct (Unproxied)"
    } else {
        "Protected"
    };
    let exit_str = match (&st.exit_ip, &st.exit_country) {
        (Some(ip), Some(cc)) if !cc.is_empty() => format!("{} ({})", ip, cc),
        (Some(ip), _) => ip.clone(),
        _ => "—".to_string(),
    };
    let lat = if st.latency_ms > 0 {
        format!("{} ms", st.latency_ms)
    } else {
        "—".to_string()
    };

    ctx.out.kv("Status", state_label);
    ctx.out.kv("Mode", &st.config.mode);
    ctx.out.kv("Active Route", &st.active_route_label);
    ctx.out.kv("Exit IP", &exit_str);
    ctx.out.kv("Latency", &lat);
    ctx.out.kv(
        "Tor Engine",
        &format!(
            "{} ({} · {}% · bridges={})",
            st.config.tor_engine_source,
            st.tor.state,
            st.tor.bootstrap_percent,
            st.config.tor_bridge_mode
        ),
    );
    ctx.out.kv(
        "Protections",
        &format!(
            "Kill-Switch={} · Auto-Rotate={} · Sticky-Session={}",
            if st.config.kill_switch_enabled { "ON" } else { "OFF" },
            if st.config.auto_rotate_on_rate_limit { "ON" } else { "OFF" },
            if st.config.sticky_session_protection { "ON" } else { "OFF" },
        ),
    );
    ctx.out.kv(
        "Traffic Scope",
        &format!(
            "API={} · Media={} · Gateway={}",
            if st.config.routing_scope.instagram_api { "Shield" } else { "Direct" },
            if st.config.routing_scope.media_downloads { "Shield" } else { "Direct" },
            if st.config.routing_scope.gateway_and_updates { "Shield" } else { "Direct" },
        ),
    );
    ctx.out.kv(
        "Proxy Pool",
        &format!(
            "{} healthy / {} total · {} rotations",
            st.healthy_proxy_count,
            st.proxies.len(),
            st.total_rotations
        ),
    );
    if !st.proxies.is_empty() {
        println!();
        print_proxies_table(ctx, st);
    }
}

fn print_proxies_table(ctx: &AppCtx, st: &NetworkShieldStatus) {
    if st.proxies.is_empty() {
        ctx.out.info("No proxies in pool. Add with: instalogger net proxy add <uri>");
        return;
    }
    let cols = vec![
        Column::new("ID", 14, 1),
        Column::new("Endpoint", 26, 1),
        Column::new("Status", 10, 1),
        Column::new("Latency", 8, 2).right(),
        Column::new("Exit", 16, 2),
    ];
    let rows: Vec<Vec<String>> = st
        .proxies
        .iter()
        .map(|p| {
            let active_mark = if st.active_proxy_id.as_deref() == Some(p.id.as_str()) {
                "* "
            } else {
                ""
            };
            let status_txt = if !p.enabled {
                "disabled".to_string()
            } else {
                p.status.clone()
            };
            let lat = if p.latency_ms > 0 {
                format!("{}ms", p.latency_ms)
            } else {
                "—".into()
            };
            let exit = match (&p.exit_ip, &p.exit_country) {
                (Some(ip), Some(cc)) if !cc.is_empty() => format!("{} {}", ip, cc),
                (Some(ip), _) => ip.clone(),
                _ => "—".into(),
            };
            vec![
                format!("{}{}", active_mark, p.id),
                p.safe_uri.clone(),
                status_txt,
                lat,
                exit,
            ]
        })
        .collect();
    println!("{}", render_responsive(&ctx.out, &cols, &rows));
}
