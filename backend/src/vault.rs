use std::fs;
use std::path::{Component, Path, PathBuf};
use tracing::{info, warn};

/// Returns true when the given path resides on Android shared/public external storage
/// where MediaStore indexes images/videos into the device Gallery and file managers can open them.
pub fn is_android_shared_storage(path: &Path) -> bool {
    let s = path.to_string_lossy();
    s.starts_with("/storage/")
        || s.starts_with("/sdcard/")
        || s.starts_with("/mnt/sdcard/")
        || s.starts_with("/mnt/runtime/")
}

/// Resolves the physical root directory where all archived media, avatars, repost caches,
/// and comment media caches are stored.
///
/// Priority:
/// 1. `INSTALOGGER_ARCHIVES_DIR` environment variable (explicit override)
/// 2. If running from Android shared storage (`/storage/emulated/0/...`) and `HOME` is set
///    (Termux app-private directory `/data/data/com.termux/files/home`), automatically isolate
///    archives into `$HOME/.instalogger/vault/archives` (mode 0700, invisible to Gallery & File Managers).
/// 3. Relative `./archives` directory (hardened with `0700` + `.nomedia`).
pub fn archives_root() -> PathBuf {
    if let Ok(override_dir) = std::env::var("INSTALOGGER_ARCHIVES_DIR") {
        let trimmed = override_dir.trim();
        if !trimmed.is_empty() {
            return PathBuf::from(trimmed);
        }
    }

    if let Ok(cwd) = std::env::current_dir() {
        if is_android_shared_storage(&cwd) {
            if let Ok(home) = std::env::var("HOME") {
                let home_trimmed = home.trim();
                if !home_trimmed.is_empty() && !is_android_shared_storage(Path::new(home_trimmed)) {
                    return PathBuf::from(home_trimmed)
                        .join(".instalogger")
                        .join("vault")
                        .join("archives");
                }
            }
        }
    }

    PathBuf::from("archives")
}

/// Returns true if archives are physically stored outside Android shared external storage.
pub fn is_vault_isolated() -> bool {
    let root = archives_root();
    if root.is_absolute() {
        return !is_android_shared_storage(&root);
    }
    std::env::current_dir()
        .map(|cwd| !is_android_shared_storage(&cwd.join(&root)))
        .unwrap_or(false)
}

/// Ensures a directory exists with owner-only permissions (`0700` on Unix) and contains a
/// `.nomedia` marker so Android MediaStore never indexes any media inside it.
pub fn ensure_private_dir(dir: &Path) {
    let _ = fs::create_dir_all(dir);
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = fs::set_permissions(dir, fs::Permissions::from_mode(0o700));
    }
    let nomedia = dir.join(".nomedia");
    if !nomedia.exists() {
        let _ = fs::OpenOptions::new()
            .create(true)
            .write(true)
            .open(&nomedia);
    }
}

/// Ensures `.nomedia` exists in `dir` and all nested subdirectories.
pub fn ensure_nomedia_recursive(dir: &Path) {
    ensure_private_dir(dir);
    if let Ok(entries) = fs::read_dir(dir) {
        for entry in entries.flatten() {
            let p = entry.path();
            if p.is_dir() {
                ensure_nomedia_recursive(&p);
            }
        }
    }
}

/// Resolves a logical archive path (such as `"archives/12345/posts/abc.jpg"` or
/// `"/archives/12345/posts/abc.jpg"` or `"_repost_cache/abc.mp4"`) to its physical path
/// inside [`archives_root()`]. Rejects path traversal components (`..`, root prefixes).
pub fn resolve_archive_path(logical_rel: &str) -> Option<PathBuf> {
    let trimmed = logical_rel.trim().trim_start_matches('/');
    let stripped = trimmed.strip_prefix("archives/").unwrap_or(trimmed);
    if stripped.is_empty() {
        return None;
    }

    let mut clean = PathBuf::new();
    for comp in Path::new(stripped).components() {
        match comp {
            Component::Normal(part) => clean.push(part),
            Component::CurDir => {}
            Component::ParentDir | Component::RootDir | Component::Prefix(_) => return None,
        }
    }

    if clean.as_os_str().is_empty() {
        return None;
    }

    Some(archives_root().join(clean))
}

pub fn sanitize_id(id: &str) -> String {
    id.replace('/', "").replace('\\', "").replace("..", "")
}

pub fn target_dir(target_id: &str) -> PathBuf {
    archives_root().join(sanitize_id(target_id))
}

pub fn repost_cache_dir() -> PathBuf {
    archives_root().join("_repost_cache")
}

pub fn comment_cache_dir() -> PathBuf {
    archives_root().join("_comment_media_cache")
}

fn copy_and_remove_tree(src: &Path, dst: &Path) -> usize {
    let mut moved = 0usize;
    ensure_private_dir(dst);

    let Ok(entries) = fs::read_dir(src) else {
        return 0;
    };

    for entry in entries.flatten() {
        let name = entry.file_name();
        if name == ".nomedia" {
            continue;
        }
        let src_path = entry.path();
        let dst_path = dst.join(&name);

        if src_path.is_dir() {
            moved += copy_and_remove_tree(&src_path, &dst_path);
            let _ = fs::remove_dir(&src_path);
        } else if src_path.is_file() {
            if let Some(parent) = dst_path.parent() {
                ensure_private_dir(parent);
            }
            let copy_ok = if dst_path.exists() {
                // Keep destination if already migrated with matching size; otherwise overwrite
                let src_len = fs::metadata(&src_path).map(|m| m.len()).unwrap_or(0);
                let dst_len = fs::metadata(&dst_path).map(|m| m.len()).unwrap_or(0);
                if src_len == dst_len && dst_len > 0 {
                    true
                } else {
                    fs::copy(&src_path, &dst_path).is_ok()
                }
            } else {
                fs::copy(&src_path, &dst_path).is_ok()
            };

            if copy_ok {
                #[cfg(unix)]
                {
                    use std::os::unix::fs::PermissionsExt;
                    let _ = fs::set_permissions(&dst_path, fs::Permissions::from_mode(0o600));
                }
                if let Err(e) = fs::remove_file(&src_path) {
                    warn!("Failed to remove migrated public archive file {:?}: {}", src_path, e);
                } else {
                    moved += 1;
                }
            } else {
                warn!("Failed to copy {:?} to private vault {:?}", src_path, dst_path);
            }
        }
    }

    moved
}

/// Initializes the private archive vault on daemon startup, drops `.nomedia` markers
/// recursively, and migrates any legacy media files out of public `./archives/` into
/// the isolated app-private vault so Android Gallery and File Managers cannot access them.
pub fn initialize_and_migrate() -> (PathBuf, usize) {
    let root = archives_root();
    if let Some(parent) = root.parent() {
        if !parent.as_os_str().is_empty() {
            let _ = fs::create_dir_all(parent);
            #[cfg(unix)]
            {
                use std::os::unix::fs::PermissionsExt;
                let _ = fs::set_permissions(parent, fs::Permissions::from_mode(0o700));
            }
        }
    }
    ensure_nomedia_recursive(&root);

    let mut migrated = 0usize;
    let legacy_public = PathBuf::from("archives");
    let same_dir = match (fs::canonicalize(&legacy_public), fs::canonicalize(&root)) {
        (Ok(a), Ok(b)) => a == b,
        _ => legacy_public == root,
    };

    if !same_dir && legacy_public.exists() {
        migrated = copy_and_remove_tree(&legacy_public, &root);
        // Ensure .nomedia exists in legacy directory so Android MediaStore drops any cached thumbnails
        let _ = fs::OpenOptions::new()
            .create(true)
            .write(true)
            .open(legacy_public.join(".nomedia"));
        if migrated > 0 {
            info!(
                "Migrated {} legacy public archive file(s) from ./archives into private vault {:?}",
                migrated, root
            );
        }
    }

    // Re-ensure .nomedia everywhere inside vault after migration
    ensure_nomedia_recursive(&root);
    (root, migrated)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resolve_archive_path_rejects_traversal() {
        assert!(resolve_archive_path("../etc/passwd").is_none());
        assert!(resolve_archive_path("archives/../../secret.txt").is_none());
        assert!(resolve_archive_path("").is_none());
        assert!(resolve_archive_path("/").is_none());
    }

    #[test]
    fn resolve_archive_path_normalizes_prefix() {
        let p1 = resolve_archive_path("archives/12345/posts/abc.jpg").unwrap();
        let p2 = resolve_archive_path("/archives/12345/posts/abc.jpg").unwrap();
        let p3 = resolve_archive_path("12345/posts/abc.jpg").unwrap();
        assert_eq!(p1, p2);
        assert_eq!(p2, p3);
        assert!(p1.ends_with(Path::new("12345").join("posts").join("abc.jpg")));
    }

    #[test]
    fn shared_storage_detection_works() {
        assert!(is_android_shared_storage(Path::new("/storage/emulated/0/instalogger")));
        assert!(is_android_shared_storage(Path::new("/sdcard/instalogger")));
        assert!(!is_android_shared_storage(Path::new("/data/data/com.termux/files/home/.instalogger/vault")));
        assert!(!is_android_shared_storage(Path::new("/home/ubuntu/instalogger")));
    }

    #[test]
    fn migrate_moves_files_and_drops_nomedia() {
        let base = std::env::temp_dir().join(format!("instalogger_vault_test_{}", std::process::id()));
        let src = base.join("public_archives");
        let dst = base.join("private_vault");
        let _ = fs::remove_dir_all(&base);

        fs::create_dir_all(src.join("999/posts")).unwrap();
        fs::write(src.join("999/posts/photo.jpg"), b"fakejpegdata").unwrap();

        let moved = copy_and_remove_tree(&src, &dst);
        assert_eq!(moved, 1);
        assert!(!src.join("999/posts/photo.jpg").exists());
        assert_eq!(fs::read(dst.join("999/posts/photo.jpg")).unwrap(), b"fakejpegdata");
        assert!(dst.join(".nomedia").exists());
        assert!(dst.join("999/.nomedia").exists());
        assert!(dst.join("999/posts/.nomedia").exists());

        let _ = fs::remove_dir_all(&base);
    }
}
