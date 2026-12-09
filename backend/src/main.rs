use anyhow::Result;
use instalogger_backend::api::create_router_with_shield;
use instalogger_backend::db::Database;
use instalogger_backend::network::NetworkShieldService;
use instalogger_backend::notify::Notifier;
use instalogger_backend::scheduler::Scheduler;
use instalogger_backend::worker::WorkerBridge;
use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::Arc;
use tracing::info;
use tracing_subscriber::{layer::SubscriberExt, util::SubscriberInitExt};

#[tokio::main]
async fn main() -> Result<()> {
    tracing_subscriber::registry()
        .with(tracing_subscriber::EnvFilter::try_from_default_env().unwrap_or_else(|_| "info".into()))
        .with(tracing_subscriber::fmt::layer())
        .with(instalogger_backend::api::dev_logs::DevLogTracingLayer)
        .init();

    info!("Starting InstaLogger Daemon...");

    // Create storage directories & initialize private archive vault
    let _ = std::fs::create_dir_all("data");
    let _ = std::fs::create_dir_all("sessions");
    let _ = std::fs::create_dir_all("logs");
    let (vault_root, migrated_files) = instalogger_backend::vault::initialize_and_migrate();
    info!(
        "Archive vault ready at {:?} (isolated={}, migrated={})",
        vault_root,
        instalogger_backend::vault::is_vault_isolated(),
        migrated_files
    );

    let db_path = "data/instalogger.db";
    let db = Database::init(db_path)?;
    info!("SQLite database initialized at {}", db_path);

    let saved_log_max = db
        .get_setting("log_max_entries")
        .ok()
        .flatten()
        .and_then(|v| v.parse::<usize>().ok());
    let saved_log_min = db.get_setting("log_min_level").ok().flatten();
    instalogger_backend::api::dev_logs::configure(saved_log_max, saved_log_min.as_deref());

    if db.get_setting("dashboard_pin_hash")?.unwrap_or_default().is_empty() {
        if let Some(pin_env) = std::env::var_os("INSTALOGGER_PIN") {
            let pin = pin_env.to_string_lossy();
            if !pin.trim().is_empty() {
                instalogger_backend::api::auth::initialize_pin(&db, pin.trim())?;
                info!("Dashboard PIN initialized from INSTALOGGER_PIN.");
            }
        } else if let Some(path) = std::env::var_os("INSTALOGGER_PIN_FILE") {
            if let Ok(pin) = std::fs::read_to_string(path) {
                if !pin.trim().is_empty() {
                    instalogger_backend::api::auth::initialize_pin(&db, pin.trim())?;
                    info!("Dashboard PIN initialized from INSTALOGGER_PIN_FILE.");
                }
            }
        }
    }

    let network_shield = NetworkShieldService::new(db.clone());

    let notify = Arc::new(Notifier::new(db.clone()));
    let worker_script = PathBuf::from("engine/worker.py");
    let worker = Arc::new(
        WorkerBridge::new(worker_script).with_network_shield(network_shield.clone()),
    );

    let (scheduler_raw, _) = Scheduler::new(db.clone(), notify, worker);
    let scheduler = Arc::new(scheduler_raw);

    scheduler.clone().start_loop();

    // Axum router
    let app = create_router_with_shield(db, scheduler, network_shield);

    let host_str = std::env::var("INSTALOGGER_HOST").unwrap_or_else(|_| "127.0.0.1".to_string());
    let port: u16 = std::env::var("INSTALOGGER_PORT")
        .ok()
        .and_then(|p| p.parse().ok())
        .unwrap_or(3000);
    let addr: SocketAddr = format!("{}:{}", host_str, port)
        .parse()
        .unwrap_or_else(|_| SocketAddr::from(([127, 0, 0, 1], 3000)));
    info!("InstaLogger Web Dashboard & API listening on http://{}", addr);

    let listener = tokio::net::TcpListener::bind(addr).await?;
    if host_str == "127.0.0.1" {
        let v6_addr = SocketAddr::from((std::net::Ipv6Addr::LOCALHOST, port));
        if let Ok(v6_listener) = tokio::net::TcpListener::bind(v6_addr).await {
            let v6_app = app.clone();
            info!("InstaLogger Web Dashboard & API also listening on http://{}", v6_addr);
            tokio::spawn(async move {
                let _ = axum::serve(v6_listener, v6_app).await;
            });
        }
    }
    axum::serve(listener, app).await?;

    Ok(())
}
