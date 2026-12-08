use serde_json::json;

use super::super::{App, BgResult, ConfirmAction, ToastKind, Workspace};

impl App {
    pub(super) fn exec_confirm(&mut self, action: ConfirmAction) {
        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
        match action {
            ConfirmAction::DeleteTarget { id, username } => {
                tokio::spawn(async move {
                    match api.delete_target(&id).await {
                        Ok(_) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, format!("Removed @{}", username))).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            ConfirmAction::DeleteMedia { target_id, media_id } => {
                tokio::spawn(async move {
                    if api.delete_media_item(&target_id, &media_id).await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Media deleted".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                    }
                });
            }
            ConfirmAction::DeleteAvatar { target_id, filename } => {
                tokio::spawn(async move {
                    if api.delete_target_avatar(&target_id, &filename).await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Avatar deleted".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                    }
                });
            }
            ConfirmAction::ClearNotifications => {
                tokio::spawn(async move {
                    if api.clear_notifications().await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Notifications cleared".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                    }
                });
            }
            ConfirmAction::ClearSession => {
                tokio::spawn(async move {
                    if api.update_settings(json!({ "clear_session_cookie": true })).await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Instagram session unlinked".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Account)).await;
                    }
                });
            }
            ConfirmAction::DeleteGatewayKey(kid) => {
                tokio::spawn(async move {
                    if let Ok(gw) = api.update_gateway(json!({ "remove_key_id": kid })).await {
                        let _ = tx.send(BgResult::Gateway(gw)).await;
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "API key removed".into())).await;
                    }
                });
            }
            ConfirmAction::DeleteShieldProxy(pid) => {
                tokio::spawn(async move {
                    match api.delete_network_proxy(&pid).await {
                        Ok(st) => {
                            let _ = tx.send(BgResult::Shield(st)).await;
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Proxy removed".into())).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            ConfirmAction::ClearRepostCache => {
                tokio::spawn(async move {
                    if api.clear_repost_cache().await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Repost cache cleared".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Storage)).await;
                    }
                });
            }
            ConfirmAction::CleanupStorage { scope, target_id } => {
                tokio::spawn(async move {
                    match api.cleanup_storage(&scope, target_id.as_deref()).await {
                        Ok(v) => {
                            let freed = v.get("freed_bytes").and_then(|x| x.as_u64()).unwrap_or(0);
                            let msg = if freed > 0 {
                                format!("Cleaned {} ({} freed)", scope, crate::output::format_bytes(freed))
                            } else {
                                format!("Cleaned {}", scope)
                            };
                            let _ = tx.send(BgResult::Toast(ToastKind::Ok, msg)).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Storage)).await;
                            if scope == "logs" {
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::System)).await;
                            }
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            ConfirmAction::ClearLogs => {
                tokio::spawn(async move {
                    if api.clear_dev_logs().await.is_ok() {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, "Logs cleared".into())).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::System)).await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Storage)).await;
                    }
                });
            }
        }
    }
}
