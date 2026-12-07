use std::path::PathBuf;
use std::process::Command;
use std::sync::Arc;

use instalogger_backend::api::create_router;
use instalogger_backend::db::Database;
use instalogger_backend::notify::Notifier;
use instalogger_backend::scheduler::Scheduler;
use instalogger_backend::worker::WorkerBridge;

async fn spawn_test_server() -> (String, tempfile::TempDir, tokio::task::JoinHandle<()>) {
    let dir = tempfile::tempdir().expect("tempdir");
    let db_path = dir.path().join("test.db");
    let db = Database::init(db_path.to_str().unwrap()).expect("db init");
    let notify = Arc::new(Notifier::new(db.clone()));
    let worker = Arc::new(WorkerBridge::new(PathBuf::from("engine/worker.py")));
    let (sched_raw, _) = Scheduler::new(db.clone(), notify, worker);
    let app = create_router(db, Arc::new(sched_raw));

    let listener = tokio::net::TcpListener::bind("127.0.0.1:0")
        .await
        .expect("bind");
    let addr = listener.local_addr().unwrap();
    let handle = tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (format!("http://{}", addr), dir, handle)
}

fn cli_bin() -> &'static str {
    env!("CARGO_BIN_EXE_instalogger")
}

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn end_to_end_cli_json_and_pin_auth_flow() {
    let (host, tmp_home, server) = spawn_test_server().await;

    // 1. status --json works cleanly against live test server
    let out = Command::new(cli_bin())
        .args(["--host", &host, "--json", "--non-interactive", "status"])
        .env("HOME", tmp_home.path())
        .output()
        .expect("run status");
    assert!(out.status.success(), "stderr: {}", String::from_utf8_lossy(&out.stderr));
    let v: serde_json::Value = serde_json::from_slice(&out.stdout).expect("valid json");
    assert_eq!(v["runtime"]["healthy"], true);

    // 2. downloads ls --json returns structured queue snapshot
    let out = Command::new(cli_bin())
        .args(["--host", &host, "--json", "--non-interactive", "downloads", "ls"])
        .env("HOME", tmp_home.path())
        .output()
        .expect("run downloads");
    assert!(out.status.success());
    let dl: serde_json::Value = serde_json::from_slice(&out.stdout).expect("valid json");
    assert!(dl["items"].is_array());
    assert!(dl["summary"].is_object());

    // 3. gateway keys add via --stdin + status --json + keys ls --json
    let mut child = Command::new(cli_bin())
        .args([
            "--host",
            &host,
            "--json",
            "--non-interactive",
            "gateway",
            "keys",
            "add",
            "--label",
            "TestKey",
            "--plan",
            "pro",
            "--stdin",
        ])
        .env("HOME", tmp_home.path())
        .stdin(std::process::Stdio::piped())
        .stdout(std::process::Stdio::piped())
        .stderr(std::process::Stdio::piped())
        .spawn()
        .expect("spawn gateway add");
    {
        use std::io::Write;
        child
            .stdin
            .as_mut()
            .unwrap()
            .write_all(b"sk_test_9988776655\n")
            .unwrap();
    }
    let add_out = child.wait_with_output().expect("wait gateway add");
    assert!(
        add_out.status.success(),
        "stderr: {}",
        String::from_utf8_lossy(&add_out.stderr)
    );
    let gw: serde_json::Value = serde_json::from_slice(&add_out.stdout).expect("valid json");
    assert_eq!(gw["active_key_count"], 1);
    assert_eq!(gw["keys"][0]["key_masked"], "••••6655");

    // 4. trackers add + ls + rm round-trip
    let out = Command::new(cli_bin())
        .args([
            "--host",
            &host,
            "--json",
            "--non-interactive",
            "trackers",
            "add",
            "watcher_demo",
            "--note",
            "vip",
        ])
        .env("HOME", tmp_home.path())
        .output()
        .expect("add tracker");
    assert!(out.status.success());

    let out = Command::new(cli_bin())
        .args(["--host", &host, "--json", "--non-interactive", "trackers", "ls"])
        .env("HOME", tmp_home.path())
        .output()
        .expect("ls trackers");
    assert!(out.status.success());
    let trs: serde_json::Value = serde_json::from_slice(&out.stdout).expect("valid json");
    assert_eq!(trs["trackers"].as_array().unwrap().len(), 1);

    // 5. notification rules ls --json + backup export --format json
    let out = Command::new(cli_bin())
        .args([
            "--host",
            &host,
            "--json",
            "--non-interactive",
            "notifications",
            "rules",
            "ls",
        ])
        .env("HOME", tmp_home.path())
        .output()
        .expect("rules ls");
    assert!(out.status.success());
    let rules: serde_json::Value = serde_json::from_slice(&out.stdout).expect("valid json");
    assert!(!rules["rules"].as_array().unwrap().is_empty());

    let backup_file = tmp_home.path().join("backup.json");
    let out = Command::new(cli_bin())
        .args([
            "--host",
            &host,
            "--json",
            "--non-interactive",
            "backup",
            "export",
            "--out",
            backup_file.to_str().unwrap(),
        ])
        .env("HOME", tmp_home.path())
        .output()
        .expect("backup export");
    assert!(out.status.success());
    assert!(backup_file.is_file());

    // 6. Enable PIN directly via API -> verify non-interactive CLI returns exit code 3 (AuthRequired),
    // then unlock via INSTALOGGER_PIN_FILE -> succeeds with exit code 0!
    let client = reqwest::Client::new();
    let setup_resp = client
        .post(format!("{}/api/auth/setup", host))
        .json(&serde_json::json!({ "pin": "2580", "lock_immediately": true }))
        .send()
        .await
        .unwrap();
    assert!(setup_resp.status().is_success());

    let locked_out = Command::new(cli_bin())
        .args(["--host", &host, "--json", "--non-interactive", "targets", "ls"])
        .env("HOME", tmp_home.path())
        .env_remove("INSTALOGGER_PIN")
        .env_remove("INSTALOGGER_PIN_FILE")
        .env_remove("INSTALOGGER_TOKEN")
        .output()
        .expect("locked targets ls");
    assert_eq!(locked_out.status.code(), Some(3));

    let pin_file = tmp_home.path().join("pin.txt");
    std::fs::write(&pin_file, "2580\n").unwrap();
    let unlocked_out = Command::new(cli_bin())
        .args(["--host", &host, "--json", "--non-interactive", "targets", "ls"])
        .env("HOME", tmp_home.path())
        .env("INSTALOGGER_PIN_FILE", &pin_file)
        .output()
        .expect("unlocked targets ls");
    assert!(
        unlocked_out.status.success(),
        "stderr: {}",
        String::from_utf8_lossy(&unlocked_out.stderr)
    );

    server.abort();
}
