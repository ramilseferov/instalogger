use anyhow::{anyhow, bail, Context, Result};
use serde::Serialize;
use std::fs::{self, OpenOptions};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

use crate::api::ApiClient;
use crate::config::{ensure_private_dir, home_dir, instalogger_dir, CliConfig};

#[derive(Debug, Clone, Serialize)]
pub struct DaemonRuntimeInfo {
    pub running: bool,
    pub pid: Option<u32>,
    pub healthy: bool,
    pub version: Option<String>,
    pub host: String,
    pub binary_path: Option<String>,
    pub project_dir: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
pub struct DoctorCheck {
    pub name: String,
    pub ok: bool,
    pub detail: String,
}

pub fn home_bin_dir() -> PathBuf {
    instalogger_dir().join("bin")
}

pub fn home_pid_path() -> PathBuf {
    instalogger_dir().join("daemon.pid")
}

pub fn legacy_pid_path(project_dir: Option<&Path>) -> Option<PathBuf> {
    project_dir.map(|p| p.join("run").join("instalogger.pid"))
}

pub fn home_web_dist_dir() -> PathBuf {
    instalogger_dir().join("web").join("dist")
}

pub fn is_android_shared_storage(path: &Path) -> bool {
    let s = path.to_string_lossy();
    s.starts_with("/storage/")
        || s.starts_with("/sdcard/")
        || s.starts_with("/mnt/sdcard/")
        || s.starts_with("/mnt/runtime/")
}

pub fn has_npm() -> bool {
    Command::new("npm")
        .arg("--version")
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status()
        .map(|s| s.success())
        .unwrap_or(false)
}

pub fn find_web_dist(project_dir: Option<&Path>) -> Option<PathBuf> {
    if let Some(p) = project_dir {
        let d = p.join("web").join("dist");
        if d.join("index.html").is_file() {
            return Some(d);
        }
    }
    let home_d = home_web_dist_dir();
    if home_d.join("index.html").is_file() {
        return Some(home_d);
    }
    None
}

pub fn cargo_target_dir() -> PathBuf {
    if let Ok(existing) = std::env::var("CARGO_TARGET_DIR") {
        if !existing.trim().is_empty() {
            return PathBuf::from(existing);
        }
    }
    instalogger_dir().join("cargo-target")
}

pub fn find_backend_binary(project_dir: Option<&Path>) -> Option<PathBuf> {
    let mut candidates = vec![home_bin_dir().join("instalogger_backend")];
    if let Ok(prefix) = std::env::var("PREFIX") {
        candidates.push(PathBuf::from(prefix).join("bin").join("instalogger_backend"));
    }
    let target = cargo_target_dir();
    candidates.push(target.join("release").join("instalogger_backend"));
    candidates.push(target.join("debug").join("instalogger_backend"));
    if let Some(p) = project_dir {
        candidates.push(p.join("backend/target/release/instalogger_backend"));
        candidates.push(p.join("backend/target/debug/instalogger_backend"));
    }
    candidates.into_iter().find(|p| is_executable(p))
}

fn is_executable(path: &Path) -> bool {
    let Ok(meta) = fs::metadata(path) else {
        return false;
    };
    if !meta.is_file() {
        return false;
    }
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        (meta.permissions().mode() & 0o111) != 0
    }
    #[cfg(not(unix))]
    {
        true
    }
}

pub fn is_pid_alive(pid: u32) -> bool {
    if pid == 0 {
        return false;
    }
    #[cfg(unix)]
    {
        // SAFETY: kill(pid, 0) only probes process existence without sending a signal.
        let rc = unsafe { libc::kill(pid as libc::pid_t, 0) };
        if rc == 0 {
            return true;
        }
        let err = std::io::Error::last_os_error();
        err.raw_os_error() == Some(libc::EPERM)
    }
    #[cfg(not(unix))]
    {
        Command::new("tasklist")
            .args(["/FI", &format!("PID eq {}", pid)])
            .output()
            .map(|o| String::from_utf8_lossy(&o.stdout).contains(&pid.to_string()))
            .unwrap_or(false)
    }
}

pub fn read_running_pid(project_dir: Option<&Path>) -> Option<u32> {
    let mut paths = Vec::new();
    if let Some(leg) = legacy_pid_path(project_dir) {
        paths.push(leg);
    }
    paths.push(home_pid_path());
    for p in paths {
        if let Ok(raw) = fs::read_to_string(&p) {
            if let Ok(pid) = raw.trim().parse::<u32>() {
                if is_pid_alive(pid) {
                    return Some(pid);
                }
            }
        }
    }
    // Fallback probe via pgrep if daemon was launched outside PID files
    #[cfg(unix)]
    {
        if let Ok(out) = Command::new("pgrep").args(["-f", "instalogger_backend"]).output() {
            if out.status.success() {
                for line in String::from_utf8_lossy(&out.stdout).lines() {
                    if let Ok(pid) = line.trim().parse::<u32>() {
                        if pid != std::process::id() && is_pid_alive(pid) {
                            return Some(pid);
                        }
                    }
                }
            }
        }
    }
    None
}

fn write_pid_files(project_dir: Option<&Path>, pid: u32) {
    let _ = ensure_private_dir(&instalogger_dir());
    let _ = fs::write(home_pid_path(), pid.to_string());
    if let Some(leg) = legacy_pid_path(project_dir) {
        if let Some(parent) = leg.parent() {
            let _ = fs::create_dir_all(parent);
        }
        let _ = fs::write(leg, pid.to_string());
    }
}

fn clear_pid_files(project_dir: Option<&Path>) {
    let _ = fs::remove_file(home_pid_path());
    if let Some(leg) = legacy_pid_path(project_dir) {
        let _ = fs::remove_file(leg);
    }
}

pub async fn inspect_runtime(cfg: &CliConfig, api: &ApiClient) -> DaemonRuntimeInfo {
    let project_dir = cfg.resolve_project_dir();
    let pid = read_running_pid(project_dir.as_deref());
    let health = api.health().await.ok();
    DaemonRuntimeInfo {
        running: pid.is_some() || health.is_some(),
        pid,
        healthy: health.is_some(),
        version: health.map(|h| h.version),
        host: api.base_url().to_string(),
        binary_path: find_backend_binary(project_dir.as_deref())
            .map(|p| p.to_string_lossy().to_string()),
        project_dir: project_dir.map(|p| p.to_string_lossy().to_string()),
    }
}

pub async fn start_daemon(cfg: &CliConfig, api: &ApiClient, foreground: bool) -> Result<u32> {
    let project_dir = cfg.resolve_project_dir().ok_or_else(|| {
        anyhow!("InstaLogger project directory not found. Run from the repo folder or set INSTALOGGER_HOME.")
    })?;
    if !foreground {
        if let Some(pid) = read_running_pid(Some(&project_dir)) {
            if api.health().await.is_ok() {
                return Ok(pid);
            }
        }
    }

    let bin = find_backend_binary(Some(&project_dir)).ok_or_else(|| {
        anyhow!("Backend binary not compiled yet. Run `instalogger build --backend` first.")
    })?;

    for sub in ["data", "sessions", "logs", "run"] {
        let _ = fs::create_dir_all(project_dir.join(sub));
    }

    // Optional Termux wake-lock
    if std::env::var_os("TERMUX_VERSION").is_some() {
        let _ = Command::new("termux-wake-lock")
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .status();
    }

    let mut cmd = Command::new(&bin);
    cmd.current_dir(&project_dir);

    if foreground {
        let status = cmd.status().context("run instalogger_backend foreground")?;
        if !status.success() {
            bail!("Backend exited with status {}", status);
        }
        return Ok(std::process::id());
    }

    let log_file = OpenOptions::new()
        .create(true)
        .append(true)
        .open(project_dir.join("logs").join("instalogger.log"))
        .context("open daemon log file")?;
    let log_err = log_file.try_clone()?;

    cmd.stdin(Stdio::null())
        .stdout(Stdio::from(log_file))
        .stderr(Stdio::from(log_err));

    #[cfg(unix)]
    {
        use std::os::unix::process::CommandExt;
        cmd.process_group(0);
    }

    let child = cmd.spawn().with_context(|| format!("spawn {:?}", bin))?;
    let pid = child.id();
    write_pid_files(Some(&project_dir), pid);

    // Wait up to 10 seconds for /api/health
    let deadline = Instant::now() + Duration::from_secs(10);
    while Instant::now() < deadline {
        if !is_pid_alive(pid) {
            clear_pid_files(Some(&project_dir));
            bail!("Service exited during startup. Check `instalogger logs`.");
        }
        if api.health().await.is_ok() {
            return Ok(pid);
        }
        tokio::time::sleep(Duration::from_millis(250)).await;
    }
    Ok(pid)
}

pub async fn stop_daemon(cfg: &CliConfig) -> Result<bool> {
    let project_dir = cfg.resolve_project_dir();
    let Some(pid) = read_running_pid(project_dir.as_deref()) else {
        clear_pid_files(project_dir.as_deref());
        return Ok(false);
    };

    #[cfg(unix)]
    {
        unsafe {
            let _ = libc::kill(pid as libc::pid_t, libc::SIGTERM);
        }
    }
    #[cfg(not(unix))]
    {
        let _ = Command::new("taskkill")
            .args(["/PID", &pid.to_string()])
            .status();
    }

    let deadline = Instant::now() + Duration::from_secs(5);
    while Instant::now() < deadline {
        if !is_pid_alive(pid) {
            break;
        }
        tokio::time::sleep(Duration::from_millis(150)).await;
    }

    if is_pid_alive(pid) {
        #[cfg(unix)]
        unsafe {
            let _ = libc::kill(pid as libc::pid_t, libc::SIGKILL);
        }
        #[cfg(not(unix))]
        {
            let _ = Command::new("taskkill")
                .args(["/F", "/PID", &pid.to_string()])
                .status();
        }
    }

    clear_pid_files(project_dir.as_deref());

    if std::env::var_os("TERMUX_VERSION").is_some() {
        let _ = Command::new("termux-wake-unlock")
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .status();
    }

    Ok(true)
}

pub fn build_binaries(
    cfg: &CliConfig,
    build_backend: bool,
    build_cli: bool,
    build_web: bool,
) -> Result<()> {
    let project_dir = cfg.resolve_project_dir().ok_or_else(|| {
        anyhow!("Project directory not found. Run from the repo root or set INSTALOGGER_HOME.")
    })?;
    let target_dir = cargo_target_dir();
    ensure_private_dir(&home_bin_dir())?;

    if build_web && project_dir.join("web/package.json").is_file() {
        build_web_bundle(&project_dir)?;
    }

    let mut pkg_args: Vec<&str> = vec!["build", "--release"];
    if build_backend && !build_cli {
        pkg_args.extend(["-p", "instalogger_backend"]);
    } else if build_cli && !build_backend {
        pkg_args.extend(["-p", "instalogger_cli"]);
    } else if build_backend && build_cli {
        pkg_args.push("--workspace");
    }

    if build_backend || build_cli {
        let status = Command::new("cargo")
            .args(&pkg_args)
            .env("CARGO_TARGET_DIR", &target_dir)
            .current_dir(&project_dir)
            .status()
            .context("run cargo build --release")?;
        if !status.success() {
            bail!("Cargo release build failed");
        }
    }

    let release_dir = target_dir.join("release");
    if build_backend {
        let src = release_dir.join("instalogger_backend");
        if src.is_file() {
            install_binary_atomic(&src, &home_bin_dir().join("instalogger_backend"))?;
        }
    }
    if build_cli {
        let src = release_dir.join("instalogger");
        if src.is_file() {
            install_binary_atomic(&src, &home_bin_dir().join("instalogger"))?;
        }
    }

    // Persist discovered project_dir so `instalogger` works from anywhere
    let mut updated = cfg.clone();
    updated.project_dir = project_dir.to_string_lossy().to_string();
    let _ = updated.save();
    Ok(())
}

fn copy_dir_filtered(src: &Path, dst: &Path, skip_names: &[&str]) -> Result<()> {
    fs::create_dir_all(dst).with_context(|| format!("create dir {:?}", dst))?;
    for entry in fs::read_dir(src).with_context(|| format!("read dir {:?}", src))? {
        let entry = entry?;
        let name = entry.file_name();
        let name_str = name.to_string_lossy();
        if skip_names.iter().any(|skip| *skip == name_str.as_ref()) {
            continue;
        }
        let src_path = entry.path();
        let dst_path = dst.join(&name);
        let ft = entry.file_type()?;
        if ft.is_dir() {
            copy_dir_filtered(&src_path, &dst_path, skip_names)?;
        } else if ft.is_file() {
            fs::copy(&src_path, &dst_path)
                .with_context(|| format!("copy {:?} -> {:?}", src_path, dst_path))?;
        }
    }
    Ok(())
}

fn needs_npm_install(work_dir: &Path) -> bool {
    let nm_dir = work_dir.join("node_modules");
    if !nm_dir.is_dir() {
        return true;
    }
    let marker = nm_dir.join(".package-lock.json");
    let Ok(marker_mtime) = fs::metadata(&marker).and_then(|m| m.modified()) else {
        return true;
    };
    for manifest in ["package.json", "package-lock.json"] {
        if let Ok(mtime) = fs::metadata(work_dir.join(manifest)).and_then(|m| m.modified()) {
            if mtime > marker_mtime {
                return true;
            }
        }
    }
    false
}

pub fn build_web_bundle(project_dir: &Path) -> Result<PathBuf> {
    let web_src = project_dir.join("web");
    if !web_src.join("package.json").is_file() {
        bail!("Web project not found at {:?}", web_src);
    }
    if !has_npm() {
        bail!("npm not found. Install Node.js (e.g. `pkg install nodejs` on Termux) and run `instalogger build --web`.");
    }

    // Android shared storage (/storage/emulated/0) forbids symlinks and execution in node_modules/.bin.
    // Stage the web build inside $HOME/.instalogger/web-build when running on shared storage.
    let work_dir = if is_android_shared_storage(project_dir) {
        let stage = instalogger_dir().join("web-build");
        fs::create_dir_all(&stage).context("create web-build staging dir")?;
        for sub in ["src", "public"] {
            let target_sub = stage.join(sub);
            if target_sub.exists() {
                let _ = fs::remove_dir_all(&target_sub);
            }
        }
        copy_dir_filtered(&web_src, &stage, &["node_modules", "dist", ".git"])?;
        stage
    } else {
        web_src.clone()
    };

    if needs_npm_install(&work_dir) {
        let status = Command::new("npm")
            .args(["install", "--no-audit", "--no-fund"])
            .current_dir(&work_dir)
            .status()
            .context("run npm install")?;
        if !status.success() {
            bail!("npm install failed in {:?}", work_dir);
        }
    }

    let status = Command::new("npm")
        .args(["run", "build"])
        .current_dir(&work_dir)
        .status()
        .context("run npm run build")?;
    if !status.success() {
        bail!("Web build failed in {:?}", work_dir);
    }

    let built_dist = work_dir.join("dist");
    if !built_dist.join("index.html").is_file() {
        bail!("Web build completed without dist/index.html");
    }

    let home_dist = home_web_dist_dir();
    if home_dist.exists() {
        let _ = fs::remove_dir_all(&home_dist);
    }
    copy_dir_filtered(&built_dist, &home_dist, &[])?;

    if work_dir != web_src {
        let proj_dist = web_src.join("dist");
        if proj_dist.exists() {
            let _ = fs::remove_dir_all(&proj_dist);
        }
        let _ = copy_dir_filtered(&built_dist, &proj_dist, &[]);
    }

    Ok(home_dist)
}

fn install_binary_atomic(src: &Path, dst: &Path) -> Result<()> {
    let tmp = dst.with_extension("tmp");
    fs::copy(src, &tmp).with_context(|| format!("copy {:?} -> {:?}", src, tmp))?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        fs::set_permissions(&tmp, fs::Permissions::from_mode(0o755))?;
    }
    fs::rename(&tmp, dst).with_context(|| format!("install {:?}", dst))?;
    Ok(())
}

pub fn install_path_symlink() -> Result<PathBuf> {
    let bin = home_bin_dir().join("instalogger");
    if !bin.is_file() {
        bail!("Compiled CLI not found at {:?}. Run `instalogger build --cli` first.", bin);
    }
    let target_dir = if let Ok(prefix) = std::env::var("PREFIX") {
        PathBuf::from(prefix).join("bin")
    } else {
        home_dir().join(".local").join("bin")
    };
    fs::create_dir_all(&target_dir)?;
    let link_path = target_dir.join("instalogger");
    let _ = fs::remove_file(&link_path);
    #[cfg(unix)]
    {
        std::os::unix::fs::symlink(&bin, &link_path)?;
    }
    #[cfg(not(unix))]
    {
        fs::copy(&bin, &link_path)?;
    }
    Ok(link_path)
}

pub async fn run_doctor(cfg: &CliConfig, api: &ApiClient) -> Vec<DoctorCheck> {
    let mut checks = Vec::new();
    let project_dir = cfg.resolve_project_dir();
    checks.push(DoctorCheck {
        name: "Project Root".into(),
        ok: project_dir.is_some(),
        detail: project_dir
            .as_ref()
            .map(|p| p.to_string_lossy().to_string())
            .unwrap_or_else(|| "Not detected".into()),
    });

    let backend_bin = find_backend_binary(project_dir.as_deref());
    checks.push(DoctorCheck {
        name: "Backend Binary".into(),
        ok: backend_bin.is_some(),
        detail: backend_bin
            .map(|p| p.to_string_lossy().to_string())
            .unwrap_or_else(|| "Missing (run `instalogger build`)".into()),
    });

    let cli_bin = home_bin_dir().join("instalogger");
    checks.push(DoctorCheck {
        name: "CLI Binary".into(),
        ok: is_executable(&cli_bin),
        detail: if is_executable(&cli_bin) {
            cli_bin.to_string_lossy().to_string()
        } else {
            "Not installed in ~/.instalogger/bin".into()
        },
    });

    let web_dist = find_web_dist(project_dir.as_deref());
    checks.push(DoctorCheck {
        name: "Web Dashboard".into(),
        ok: web_dist.is_some(),
        detail: web_dist
            .map(|p| p.to_string_lossy().to_string())
            .unwrap_or_else(|| "Missing (run `instalogger build --web`)".into()),
    });

    for (label, cmd_name, arg) in [
        ("Rust Toolchain", "cargo", "--version"),
        ("Node.js / npm", "npm", "--version"),
        ("Python Worker", "python3", "--version"),
        ("Video Engine", "yt-dlp", "--version"),
    ] {
        let res = Command::new(cmd_name).arg(arg).output();
        let (ok, detail) = match res {
            Ok(o) if o.status.success() => (
                true,
                String::from_utf8_lossy(&o.stdout)
                    .lines()
                    .next()
                    .unwrap_or("ok")
                    .trim()
                    .to_string(),
            ),
            _ => (false, "Not installed".into()),
        };
        checks.push(DoctorCheck {
            name: label.into(),
            ok,
            detail,
        });
    }

    match api.health().await {
        Ok(h) => checks.push(DoctorCheck {
            name: "Background Service".into(),
            ok: true,
            detail: format!("Live · v{} ({})", h.version, api.base_url()),
        }),
        Err(_) => checks.push(DoctorCheck {
            name: "Background Service".into(),
            ok: false,
            detail: format!("Offline ({})", api.base_url()),
        }),
    }

    if let Ok(auth) = api.auth_status().await {
        checks.push(DoctorCheck {
            name: "Archive Vault".into(),
            ok: true,
            detail: if auth.vault_isolated {
                "Protected Private Vault".into()
            } else {
                "Standard Local Archive".into()
            },
        });
        checks.push(DoctorCheck {
            name: "PIN Lock".into(),
            ok: true,
            detail: if auth.enabled {
                format!(
                    "Enabled ({} min, {})",
                    auth.timeout_minutes,
                    if auth.locked { "locked" } else { "unlocked" }
                )
            } else {
                "Disabled".into()
            },
        });
    }

    checks
}
