use crossterm::event::{KeyCode, KeyEvent, KeyModifiers};
use serde_json::json;

use crate::i18n::{loc, t_gateway_mode, t_on_off, t_target_status, tr, Key};

use super::super::{
    nav_list, App, BgResult, ConfirmAction, InputAction, Modal, ProfileTab, ToastKind, Workspace,
};

impl App {
    pub(super) fn key_profiles(&mut self, key: KeyEvent) {
        let len = self.filtered_targets().len();
        if nav_list(&mut self.targets_selected, len, key.code) {
            return;
        }
        let l = self.lang;
        match key.code {
            KeyCode::Char('/') => {
                self.modal = Some(Modal::Input {
                    title: loc(l, "Profillərdə Axtar", "Search Profiles", "Поиск профилей", "Profillerde Ara").into(),
                    hint: loc(
                        l,
                        "İstifadəçi adı və ya ad ilə filtr (təmizləmək üçün boş buraxın)",
                        "Filter by username or full name (empty to clear)",
                        "Фильтр по логину или имени (пусто — сброс)",
                        "Kullanıcı adı veya isimle filtrele (temizlemek için boş bırak)",
                    )
                    .into(),
                    value: self.targets_filter.clone(),
                    masked: false,
                    action: InputAction::SearchList,
                });
            }
            KeyCode::Char('f') => {
                self.targets_status_filter = (self.targets_status_filter + 1) % 6;
                self.targets_selected = 0;
            }
            KeyCode::Enter => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    self.detail_tab = ProfileTab::Overview;
                    self.load_profile_detail(t);
                }
            }
            KeyCode::Char('v') | KeyCode::Char('C') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    self.open_account_card(t, false);
                }
            }
            KeyCode::Char('a') => {
                self.modal = Some(Modal::Input {
                    title: loc(l, "Profil Əlavə Et", "Add Profile", "Добавить профиль", "Profil Ekle").into(),
                    hint: loc(
                        l,
                        "Instagram istifadəçi adını daxil edin (@ olmadan)",
                        "Enter Instagram username (without @)",
                        "Введите логин Instagram (без @)",
                        "Instagram kullanıcı adını girin (@ olmadan)",
                    )
                    .into(),
                    value: String::new(),
                    masked: false,
                    action: InputAction::AddProfile,
                });
            }
            KeyCode::Char('d') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    self.modal = Some(Modal::Confirm {
                        title: tr(l, Key::ConfirmDeleteTitle).into(),
                        message: format!(
                            "{} @{}?",
                            loc(
                                l,
                                "İzləmə dayandırılsın və silinsin:",
                                "Stop monitoring and remove",
                                "Остановить мониторинг и удалить",
                                "Takip durdurulsun ve kaldırılsın mı:",
                            ),
                            t.username
                        ),
                        action: ConfirmAction::DeleteTarget {
                            id: t.id,
                            username: t.username,
                        },
                    });
                }
            }
            KeyCode::Char('c') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    self.toast(
                        ToastKind::Info,
                        format!(
                            "{} @{}...",
                            loc(l, "Yoxlanılır:", "Checking", "Проверка", "Kontrol ediliyor:"),
                            t.username
                        ),
                    );
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        match api.check_target_now(&t.id).await {
                            Ok(_) => {
                                let _ = tx
                                    .send(BgResult::Toast(
                                        ToastKind::Ok,
                                        format!(
                                            "{} @{}",
                                            loc(l, "Yoxlandı:", "Checked", "Проверен", "Kontrol edildi:"),
                                            t.username
                                        ),
                                    ))
                                    .await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Char('s') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        match api.sync_target_media(&t.id).await {
                            Ok(_) => {
                                let _ = tx
                                    .send(BgResult::Toast(
                                        ToastKind::Ok,
                                        format!(
                                            "{} @{}",
                                            loc(
                                                l,
                                                "Media sinxronizasiyası başladı:",
                                                "Media sync started for",
                                                "Синхронизация медиа запущена:",
                                                "Medya eşitleme başladı:",
                                            ),
                                            t.username
                                        ),
                                    ))
                                    .await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Downloads)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Char('p') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    let next = if t.status == "paused" { "active" } else { "paused" };
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        if api.set_target_status(&t.id, next).await.is_ok() {
                            let _ = tx
                                .send(BgResult::Toast(
                                    ToastKind::Ok,
                                    format!("@{} -> {}", t.username, t_target_status(l, next)),
                                ))
                                .await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        }
                    });
                }
            }
            KeyCode::Char('t') => {
                if let Some(t) = self.filtered_targets().get(self.targets_selected).copied().cloned() {
                    let next = !t.turbo_mode;
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        if api.set_target_turbo(&t.id, next).await.is_ok() {
                            let _ = tx
                                .send(BgResult::Toast(
                                    ToastKind::Ok,
                                    format!("@{} {}: {}", t.username, tr(l, Key::Turbo), t_on_off(l, next)),
                                ))
                                .await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        }
                    });
                }
            }
            _ => {}
        }
    }

    pub(super) fn key_downloads(&mut self, key: KeyEvent) {
        let len = self.filtered_downloads().len();
        let l = self.lang;
        match key.code {
            KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                self.downloads_selected = (self.downloads_selected + 1).min(len - 1);
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.downloads_selected = self.downloads_selected.saturating_sub(1);
            }
            KeyCode::Char('f') => {
                self.download_filter = self.download_filter.next();
                self.downloads_selected = 0;
            }
            KeyCode::Char('p') => {
                if let Some(item) = self.filtered_downloads().get(self.downloads_selected).copied().cloned() {
                    let path = if item.status == "paused" {
                        format!("/api/downloads/{}/resume", item.id)
                    } else {
                        format!("/api/downloads/{}/pause", item.id)
                    };
                    self.spawn_download_action(
                        path,
                        loc(
                            l,
                            "Endirmə vəziyyəti yeniləndi",
                            "Updated download state",
                            "Статус загрузки обновлён",
                            "İndirme durumu güncellendi",
                        ),
                    );
                }
            }
            KeyCode::Char('P') => {
                let (path, msg) = if self.downloads.summary.paused_all {
                    (
                        "/api/downloads/resume-all",
                        loc(
                            l,
                            "Bütün endirmələr davam edir",
                            "Resumed all downloads",
                            "Все загрузки возобновлены",
                            "Tüm indirmeler devam ediyor",
                        ),
                    )
                } else {
                    (
                        "/api/downloads/pause-all",
                        loc(
                            l,
                            "Bütün endirmələr dayandırıldı",
                            "Paused all downloads",
                            "Все загрузки на паузе",
                            "Tüm indirmeler duraklatıldı",
                        ),
                    )
                };
                self.spawn_download_action(path.into(), msg);
            }
            KeyCode::Char('r') => {
                if let Some(item) = self.filtered_downloads().get(self.downloads_selected).copied().cloned() {
                    self.spawn_download_action(
                        format!("/api/downloads/{}/retry", item.id),
                        loc(
                            l,
                            "Endirmə yenidən növbəyə salındı",
                            "Download re-queued",
                            "Загрузка возвращена в очередь",
                            "İndirme yeniden sıraya alındı",
                        ),
                    );
                }
            }
            KeyCode::Char('x') => {
                if let Some(item) = self.filtered_downloads().get(self.downloads_selected).copied().cloned() {
                    self.spawn_download_action(
                        format!("/api/downloads/{}/cancel", item.id),
                        loc(
                            l,
                            "Endirmə ləğv edildi",
                            "Download cancelled",
                            "Загрузка отменена",
                            "İndirme iptal edildi",
                        ),
                    );
                }
            }
            KeyCode::Char('c') => {
                self.spawn_download_action(
                    "/api/downloads/clear-completed".into(),
                    loc(
                        l,
                        "Tamamlanan endirmələr təmizləndi",
                        "Cleared completed downloads",
                        "Завершённые загрузки очищены",
                        "Tamamlanan indirmeler temizlendi",
                    ),
                );
            }
            KeyCode::Char('+') | KeyCode::Char('=') => {
                let next = (self.downloads.summary.workers as i64 + 1).clamp(1, 10);
                self.spawn_update_setting(
                    "download_workers",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetDownloadWorkers), next),
                );
            }
            KeyCode::Char('-') => {
                let next = (self.downloads.summary.workers as i64 - 1).clamp(1, 10);
                self.spawn_update_setting(
                    "download_workers",
                    json!(next),
                    format!("{}: {}", tr(l, Key::SetDownloadWorkers), next),
                );
            }
            _ => {}
        }
    }

    pub(super) fn key_alerts(&mut self, key: KeyEvent) {
        let l = self.lang;
        if key.code == KeyCode::Char('g') {
            self.notif_rules_mode = !self.notif_rules_mode;
            return;
        }
        if self.notif_rules_mode {
            let len = self.notif_rules.len();
            match key.code {
                KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                    self.rules_selected = (self.rules_selected + 1).min(len - 1);
                }
                KeyCode::Up | KeyCode::Char('k') => {
                    self.rules_selected = self.rules_selected.saturating_sub(1);
                }
                KeyCode::Char(' ') => self.toggle_rule_field(0),
                KeyCode::Char('p') => self.toggle_rule_field(1),
                KeyCode::Char('b') => self.toggle_rule_field(2),
                KeyCode::Char('v') => self.toggle_rule_field(3),
                KeyCode::Char('m') => self.toggle_rule_field(4),
                KeyCode::Char('s') => self.toggle_rule_field(5),
                KeyCode::Char('f') => self.toggle_rule_field(6),
                KeyCode::Char('h') => {
                    if let Some(r) = self.notif_rules.get(self.rules_selected).cloned() {
                        let cur = match (&r.quiet_start, &r.quiet_end) {
                            (Some(a), Some(b)) => format!("{}-{}", a, b),
                            _ => String::new(),
                        };
                        self.modal = Some(Modal::Input {
                            title: loc(l, "Səssiz Saatlar", "Quiet Hours", "Тихие часы", "Sessiz Saatler").into(),
                            hint: loc(
                                l,
                                "HH:MM-HH:MM (məs. 23:00-07:00), təmizləmək üçün boş buraxın",
                                "Format HH:MM-HH:MM (e.g. 23:00-07:00), or empty to clear",
                                "Формат HH:MM-HH:MM (напр. 23:00-07:00), пусто — очистить",
                                "HH:MM-HH:MM (örn. 23:00-07:00), temizlemek için boş bırakın",
                            )
                            .into(),
                            value: cur,
                            masked: false,
                            action: InputAction::EditQuietHours(r.scope_key),
                        });
                    }
                }
                _ => {}
            }
            return;
        }

        let len = self.filtered_notifications().len();
        match key.code {
            KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                self.notif_selected = (self.notif_selected + 1).min(len - 1);
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.notif_selected = self.notif_selected.saturating_sub(1);
            }
            KeyCode::Char('u') => {
                self.notif_unread_only = !self.notif_unread_only;
                self.notif_selected = 0;
            }
            KeyCode::Char('M') | KeyCode::Char('a')
                if !key.modifiers.contains(KeyModifiers::CONTROL) =>
            {
                self.mark_all_alerts_read();
            }
            KeyCode::Char('m') if key.modifiers.contains(KeyModifiers::SHIFT) => {
                self.mark_all_alerts_read();
            }
            KeyCode::Enter | KeyCode::Char('o') => {
                if let Some(n) = self.filtered_notifications().get(self.notif_selected).copied().cloned() {
                    self.open_notification_interactive(n);
                }
            }
            KeyCode::Char('m') => {
                if let Some(n) = self.filtered_notifications().get(self.notif_selected).copied().cloned() {
                    if let Some(item) = self.notifications.notifications.iter_mut().find(|x| x.id == n.id) {
                        if !item.is_read {
                            item.is_read = true;
                            self.notifications.unread_count = self.notifications.unread_count.saturating_sub(1);
                        }
                    }
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        match api.mark_notification_read(n.id).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                            }
                            Err(e) => {
                                let _ = tx
                                    .send(BgResult::Toast(
                                        ToastKind::Err,
                                        format!("{}: {}", tr(l, Key::Failed), e),
                                    ))
                                    .await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Char('d') => {
                if let Some(n) = self.filtered_notifications().get(self.notif_selected).copied().cloned() {
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        match api.delete_notification(n.id).await {
                            Ok(_) => {
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                            }
                            Err(e) => {
                                let _ = tx
                                    .send(BgResult::Toast(
                                        ToastKind::Err,
                                        format!(
                                            "{}: {}",
                                            loc(l, "Silinmə xətası", "Delete failed", "Ошибка удаления", "Silme hatası"),
                                            e
                                        ),
                                    ))
                                    .await;
                            }
                        }
                    });
                }
            }
            KeyCode::Char('C') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(l, Key::ConfirmDeleteTitle).into(),
                    message: loc(
                        l,
                        "Bütün bildirişlər təmizlənsin?",
                        "Clear all notifications?",
                        "Очистить все уведомления?",
                        "Tüm bildirimler temizlensin mi?",
                    )
                    .into(),
                    action: ConfirmAction::ClearNotifications,
                });
            }
            KeyCode::Char('c') if key.modifiers.contains(KeyModifiers::SHIFT) => {
                self.modal = Some(Modal::Confirm {
                    title: tr(l, Key::ConfirmDeleteTitle).into(),
                    message: loc(
                        l,
                        "Bütün bildirişlər təmizlənsin?",
                        "Clear all notifications?",
                        "Очистить все уведомления?",
                        "Tüm bildirimler temizlensin mi?",
                    )
                    .into(),
                    action: ConfirmAction::ClearNotifications,
                });
            }
            _ => {}
        }
    }

    fn mark_all_alerts_read(&mut self) {
        let l = self.lang;
        for item in &mut self.notifications.notifications {
            item.is_read = true;
        }
        self.notifications.unread_count = 0;
        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
        tokio::spawn(async move {
            match api.mark_all_notifications_read().await {
                Ok(_) => {
                    let _ = tx
                        .send(BgResult::Toast(
                            ToastKind::Ok,
                            loc(
                                l,
                                "Bütün bildirişlər oxunmuş işarələndi",
                                "All alerts marked read",
                                "Все уведомления отмечены прочитанными",
                                "Tüm bildirimler okundu işaretlendi",
                            )
                            .into(),
                        ))
                        .await;
                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                }
                Err(e) => {
                    let _ = tx
                        .send(BgResult::Toast(
                            ToastKind::Err,
                            format!("{}: {}", tr(l, Key::Failed), e),
                        ))
                        .await;
                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
                }
            }
        });
    }

    fn toggle_rule_field(&mut self, field: usize) {
        let l = self.lang;
        let Some(mut rule) = self.notif_rules.get(self.rules_selected).cloned() else {
            return;
        };
        match field {
            0 => rule.enabled = !rule.enabled,
            1 => rule.privacy_change = !rule.privacy_change,
            2 => rule.bio_change = !rule.bio_change,
            3 => rule.avatar_change = !rule.avatar_change,
            4 => {
                rule.post_count_change = !rule.post_count_change;
                rule.post_vanished = rule.post_count_change;
            }
            5 => rule.story_added = !rule.story_added,
            6 => {
                rule.followers_change = !rule.followers_change;
                rule.following_change = rule.followers_change;
            }
            _ => {}
        }
        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
        tokio::spawn(async move {
            if api.upsert_notification_rule(&rule).await.is_ok() {
                let _ = tx
                    .send(BgResult::Toast(
                        ToastKind::Ok,
                        loc(l, "Qayda yeniləndi", "Rule updated", "Правило обновлено", "Kural güncellendi").into(),
                    ))
                    .await;
                let _ = tx.send(BgResult::NeedRefresh(Workspace::Alerts)).await;
            }
        });
    }

    pub(super) fn key_trackers(&mut self, key: KeyEvent) {
        let len = self.trackers.len();
        let l = self.lang;
        match key.code {
            KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                self.trackers_selected = (self.trackers_selected + 1).min(len - 1);
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.trackers_selected = self.trackers_selected.saturating_sub(1);
            }
            KeyCode::Char('a') => {
                self.modal = Some(Modal::Input {
                    title: loc(
                        l,
                        "Şərh İzləyicisi Əlavə Et",
                        "Add Comment Tracker",
                        "Добавить трекер комментатора",
                        "Yorum Takipçisi Ekle",
                    )
                    .into(),
                    hint: loc(
                        l,
                        "Şərh yazanın istifadəçi adı (istəyə bağlı: ad | qeyd)",
                        "Commenter username (optional: username | note)",
                        "Логин комментатора (опц.: логин | заметка)",
                        "Yorum yapanın kullanıcı adı (isteğe bağlı: ad | not)",
                    )
                    .into(),
                    value: String::new(),
                    masked: false,
                    action: InputAction::AddTracker,
                });
            }
            KeyCode::Char(' ') => {
                if let Some(item) = self.trackers.get(self.trackers_selected).cloned() {
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        if api.toggle_comment_tracker(item.id, !item.enabled).await.is_ok() {
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Trackers)).await;
                        }
                    });
                }
            }
            KeyCode::Char('d') => {
                if let Some(item) = self.trackers.get(self.trackers_selected).cloned() {
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        if api.delete_comment_tracker(item.id).await.is_ok() {
                            let _ = tx
                                .send(BgResult::Toast(
                                    ToastKind::Ok,
                                    loc(
                                        l,
                                        "İzləyici silindi",
                                        "Tracker removed",
                                        "Трекер удалён",
                                        "Takipçi kaldırıldı",
                                    )
                                    .into(),
                                ))
                                .await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Trackers)).await;
                        }
                    });
                }
            }
            _ => {}
        }
    }

    pub(super) fn key_gateway(&mut self, key: KeyEvent) {
        let len = self.gateway.keys.len();
        let l = self.lang;
        match key.code {
            KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                self.gateway_selected = (self.gateway_selected + 1).min(len - 1);
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.gateway_selected = self.gateway_selected.saturating_sub(1);
            }
            KeyCode::Char('a') => {
                self.modal = Some(Modal::Input {
                    title: loc(
                        l,
                        "Bulud API Açarı Əlavə Et",
                        "Add Cloud API Key",
                        "Добавить ключ облачного API",
                        "Bulut API Anahtarı Ekle",
                    )
                    .into(),
                    hint: loc(
                        l,
                        "API açarını yapışdırın (prefiks avtomatik tanınır və ya provayder:açar məs. apish:...)",
                        "Paste API key (auto-detects prefix, or provider:key e.g. apish:...)",
                        "Вставьте API-ключ (автоопределение префикса или provider:key напр. apish:...)",
                        "API anahtarını yapıştırın (ön ek otomatik algılanır veya sağlayıcı:anahtar örn. apish:...)",
                    )
                    .into(),
                    value: String::new(),
                    masked: true,
                    action: InputAction::AddGatewayKey,
                });
            }
            KeyCode::Char('m') => {
                let next = match self.gateway.mode.as_str() {
                    "off" => "fallback",
                    "fallback" => "priority",
                    _ => "off",
                };
                self.spawn_gateway_update(
                    json!({ "mode": next }),
                    format!(
                        "{}: {}",
                        loc(l, "Yönləndirmə rejimi", "Routing mode", "Режим маршрутизации", "Yönlendirme modu"),
                        t_gateway_mode(l, next)
                    ),
                );
            }
            KeyCode::Char('u') => {
                self.modal = Some(Modal::Input {
                    title: loc(
                        l,
                        "Fərdi Gateway Ünvanı",
                        "Custom Gateway Endpoint URL",
                        "Свой адрес Gateway",
                        "Özel Gateway Uç Noktası",
                    )
                    .into(),
                    hint: loc(
                        l,
                        "Öz API servisinizin HTTPS ünvanı (boş buraxın = təmizlə)",
                        "HTTPS URL of your own API service (leave empty to clear)",
                        "HTTPS URL вашего API-сервиса (оставьте пустым для очистки)",
                        "Kendi API servisinizin HTTPS adresi (temizlemek için boş bırakın)",
                    )
                    .into(),
                    value: self.gateway.base_url.clone(),
                    masked: false,
                    action: InputAction::EditGatewayUrl,
                });
            }
            KeyCode::Char('D') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    let cur = if k.daily_limit > 0 {
                        k.daily_limit.to_string()
                    } else {
                        String::new()
                    };
                    self.modal = Some(Modal::Input {
                        title: format!(
                            "{} · {}",
                            loc(
                                l,
                                "Gündəlik Sorğu Limiti",
                                "Daily Request Limit",
                                "Дневной лимит запросов",
                                "Günlük İstek Limiti",
                            ),
                            k.label
                        ),
                        hint: loc(
                            l,
                            "0 və ya boş = limitsiz (məs. 500 — hər gün UTC 00:00-da sıfırlanır)",
                            "0 or empty = unlimited (e.g. 500 — resets daily at 00:00 UTC)",
                            "0 или пусто = без лимита (напр. 500 — сброс в 00:00 UTC)",
                            "0 veya boş = sınırsız (örn. 500 — her gün 00:00 UTC'de sıfırlanır)",
                        )
                        .into(),
                        value: cur,
                        masked: false,
                        action: InputAction::EditGatewayDailyLimit(k.id),
                    });
                }
            }
            KeyCode::Char(' ') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    self.spawn_gateway_update(
                        json!({ "toggle_pause_key_id": k.id }),
                        format!(
                            "{}: {}",
                            loc(l, "Dəyişdirildi", "Toggled", "Переключено", "Değiştirildi"),
                            k.label
                        ),
                    );
                }
            }
            KeyCode::Char('p') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    let next = match k.plan.as_str() {
                        "free" => "pro",
                        "pro" => "ultra",
                        "ultra" => "mega",
                        _ => "free",
                    };
                    self.spawn_gateway_update(
                        json!({ "update_key_plan": { "id": k.id, "plan": next } }),
                        format!(
                            "{} {} -> {}",
                            k.label,
                            loc(l, "plan", "plan", "план", "plan"),
                            next
                        ),
                    );
                }
            }
            KeyCode::Char('+') | KeyCode::Char('=') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    let next = (k.priority + 10).clamp(0, 100);
                    self.spawn_gateway_update(
                        json!({ "update_key_priority": { "id": k.id, "priority": next } }),
                        format!(
                            "{} {} -> {}",
                            k.label,
                            loc(l, "prioritet", "priority", "приоритет", "öncelik"),
                            next
                        ),
                    );
                }
            }
            KeyCode::Char('-') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    let next = (k.priority - 10).clamp(0, 100);
                    self.spawn_gateway_update(
                        json!({ "update_key_priority": { "id": k.id, "priority": next } }),
                        format!(
                            "{} {} -> {}",
                            k.label,
                            loc(l, "prioritet", "priority", "приоритет", "öncelik"),
                            next
                        ),
                    );
                }
            }
            KeyCode::Char('b') => {
                self.toast(
                    ToastKind::Info,
                    loc(
                        l,
                        "Canlı balanslar yenilənir (0 kredit)...",
                        "Syncing live balances (0-credit)...",
                        "Синхронизация балансов (0 кредитов)...",
                        "Canlı bakiyeler eşitleniyor (0 kredi)...",
                    ),
                );
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    match api.sync_gateway_quotas(None).await {
                        Ok(resp) => {
                            let _ = tx.send(BgResult::GatewayQuotasSynced(resp)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            KeyCode::Char('z') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    self.spawn_gateway_update(
                        json!({ "reset_key_id": k.id }),
                        format!(
                            "{}: {}",
                            loc(l, "Kvota sıfırlandı", "Reset quota for", "Сброс квоты", "Kota sıfırlandı"),
                            k.label
                        ),
                    );
                }
            }
            KeyCode::Char('Z') => {
                self.spawn_gateway_update(
                    json!({ "reset_usage": true }),
                    loc(
                        l,
                        "Bütün açar kvotaları sıfırlandı",
                        "Reset all key quotas",
                        "Квоты всех ключей сброшены",
                        "Tüm anahtar kotaları sıfırlandı",
                    )
                    .into(),
                );
            }
            KeyCode::Char('d') => {
                if let Some(k) = self.gateway.keys.get(self.gateway_selected).cloned() {
                    self.modal = Some(Modal::Confirm {
                        title: tr(l, Key::ConfirmDeleteTitle).into(),
                        message: format!(
                            "{} {} ({})?",
                            loc(l, "API açarı silinsin:", "Remove API key", "Удалить API-ключ", "API anahtarı silinsin mi:"),
                            k.label,
                            k.key_masked
                        ),
                        action: ConfirmAction::DeleteGatewayKey(k.id),
                    });
                }
            }
            KeyCode::Char('t') | KeyCode::Char('T') => {
                let live_probe = key.code == KeyCode::Char('T');
                self.toast(
                    ToastKind::Info,
                    if live_probe {
                        loc(
                            l,
                            "Canlı Bulud API profil yoxlaması aparılır...",
                            "Running live Cloud API profile probe...",
                            "Выполняется живая проверка профиля API...",
                            "Canlı Bulut API profil testi yapılıyor...",
                        )
                    } else {
                        loc(
                            l,
                            "Bulud API bağlantısı yoxlanılır (0-kredit)...",
                            "Testing Cloud API connection (0-credit where supported)...",
                            "Проверка подключения к API (0 кредитов)...",
                            "Bulut API bağlantısı test ediliyor (0 kredi)...",
                        )
                    },
                );
                let key_id = self.gateway.keys.get(self.gateway_selected).map(|k| k.id.clone());
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    match api.test_gateway(None, key_id.as_deref(), live_probe).await {
                        Ok((rep, gw)) => {
                            let _ = tx.send(BgResult::GatewayTested(rep, gw)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            KeyCode::Char('S') => {
                let v = !self.gateway.features.stories;
                self.spawn_gateway_update(
                    json!({ "features": { "stories": v } }),
                    format!(
                        "{}: {}",
                        loc(l, "Hekayələr", "Stories", "Истории", "Hikayeler"),
                        t_on_off(l, v)
                    ),
                );
            }
            KeyCode::Char('C') => {
                let v = !self.gateway.features.comments;
                self.spawn_gateway_update(
                    json!({ "features": { "comments": v } }),
                    format!("{}: {}", tr(l, Key::TabComments), t_on_off(l, v)),
                );
            }
            KeyCode::Char('P') => {
                let v = !self.gateway.features.profiles;
                self.spawn_gateway_update(
                    json!({ "features": { "profiles": v } }),
                    format!("{}: {}", tr(l, Key::NavProfiles), t_on_off(l, v)),
                );
            }
            KeyCode::Char('O') => {
                let v = !self.gateway.features.posts;
                self.spawn_gateway_update(
                    json!({ "features": { "posts": v } }),
                    format!("{}: {}", tr(l, Key::LblPosts), t_on_off(l, v)),
                );
            }
            KeyCode::Char('A') => {
                let v = !self.gateway.features.audience;
                self.spawn_gateway_update(
                    json!({ "features": { "audience": v } }),
                    format!(
                        "{}: {}",
                        loc(l, "Auditoriya", "Audience", "Аудитория", "Kitle"),
                        t_on_off(l, v)
                    ),
                );
            }
            _ => {}
        }
    }

    fn spawn_gateway_update(&self, payload: serde_json::Value, ok_msg: String) {
        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
        tokio::spawn(async move {
            match api.update_gateway(payload).await {
                Ok(gw) => {
                    let _ = tx.send(BgResult::Gateway(gw)).await;
                    let _ = tx.send(BgResult::Toast(ToastKind::Ok, ok_msg)).await;
                }
                Err(e) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                }
            }
        });
    }

    pub(super) fn key_account(&mut self, key: KeyEvent) {
        let l = self.lang;
        match key.code {
            KeyCode::Char('s') => {
                self.modal = Some(Modal::Input {
                    title: loc(
                        l,
                        "Instagram Sessiyasını Bağla",
                        "Link Instagram Session",
                        "Привязать сессию Instagram",
                        "Instagram Oturumunu Bağla",
                    )
                    .into(),
                    hint: loc(
                        l,
                        "Sessiya kuki JSON və ya Cookie başlığını yapışdırın (gizli)",
                        "Paste session cookie JSON or Cookie header (masked)",
                        "Вставьте JSON cookie или заголовок Cookie (скрыто)",
                        "Oturum çerezi JSON veya Cookie başlığını yapıştırın (gizli)",
                    )
                    .into(),
                    value: String::new(),
                    masked: true,
                    action: InputAction::SetSessionCookie,
                });
            }
            KeyCode::Char('x') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(l, Key::ConfirmDeleteTitle).into(),
                    message: loc(
                        l,
                        "Saxlanmış Instagram sessiya kukisi ayrılsın?",
                        "Unlink saved Instagram session cookie?",
                        "Отвязать сохранённый cookie сессии Instagram?",
                        "Kayıtlı Instagram oturum çerezi ayrılsın mı?",
                    )
                    .into(),
                    action: ConfirmAction::ClearSession,
                });
            }
            KeyCode::Char('p') => {
                if self.auth.enabled {
                    self.modal = Some(Modal::Input {
                        title: loc(
                            l,
                            "PIN Dəyişdir (Addım 1/2)",
                            "Change PIN (Step 1/2)",
                            "Смена PIN (Шаг 1/2)",
                            "PIN Değiştir (Adım 1/2)",
                        )
                        .into(),
                        hint: loc(
                            l,
                            "Cari PIN-i daxil edin",
                            "Enter current PIN",
                            "Введите текущий PIN",
                            "Mevcut PIN'i girin",
                        )
                        .into(),
                        value: String::new(),
                        masked: true,
                        action: InputAction::SetupPin { step_current: None },
                    });
                } else {
                    self.modal = Some(Modal::Input {
                        title: loc(
                            l,
                            "PIN Kilidini Aktivləşdir",
                            "Enable PIN Lock",
                            "Включить PIN-блокировку",
                            "PIN Kilidini Etkinleştir",
                        )
                        .into(),
                        hint: loc(
                            l,
                            "Yeni 4-12 rəqəmli PIN daxil edin",
                            "Enter new 4-12 digit PIN",
                            "Введите новый PIN (4-12 цифр)",
                            "Yeni 4-12 haneli PIN girin",
                        )
                        .into(),
                        value: String::new(),
                        masked: true,
                        action: InputAction::SetupPin {
                            step_current: Some(String::new()),
                        },
                    });
                }
            }
            KeyCode::Char('t') => {
                self.modal = Some(Modal::Input {
                    title: loc(
                        l,
                        "Avto-Kilid Vaxtı",
                        "Auto-Lock Timeout",
                        "Таймаут автоблокировки",
                        "Oto-Kilit Süresi",
                    )
                    .into(),
                    hint: loc(
                        l,
                        "Kilidlənməzdən əvvəl hərəkətsizlik dəqiqəsi (1-1440)",
                        "Minutes of inactivity before lock (1-1440)",
                        "Минут бездействия до блокировки (1-1440)",
                        "Kilitlemeden önce hareketsizlik dakikası (1-1440)",
                    )
                    .into(),
                    value: self.auth.timeout_minutes.to_string(),
                    masked: false,
                    action: InputAction::SetPinTimeout,
                });
            }
            KeyCode::Char('d') if self.auth.enabled => {
                self.modal = Some(Modal::Input {
                    title: loc(
                        l,
                        "PIN Kilidini Söndür",
                        "Disable PIN Lock",
                        "Отключить PIN-блокировку",
                        "PIN Kilidini Kapat",
                    )
                    .into(),
                    hint: loc(
                        l,
                        "Kilidi söndürmək üçün cari PIN-i daxil edin",
                        "Enter current PIN to disable lock",
                        "Введите текущий PIN для отключения",
                        "Kilidi kapatmak için mevcut PIN'i girin",
                    )
                    .into(),
                    value: String::new(),
                    masked: true,
                    action: InputAction::DisablePin,
                });
            }
            _ => {}
        }
    }

    pub(super) fn key_storage(&mut self, key: KeyEvent) {
        let len = self.storage.targets.len();
        let l = self.lang;
        match key.code {
            KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                self.storage_selected = (self.storage_selected + 1).min(len - 1);
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.storage_selected = self.storage_selected.saturating_sub(1);
            }
            KeyCode::Char('z') => {
                if let Some(t) = self.storage.targets.get(self.storage_selected).cloned() {
                    let fname = format!("instalogger_{}.zip", t.username);
                    self.prompt_or_run_export(
                        format!(
                            "{} · @{}",
                            loc(l, "ZIP İxracı", "Export ZIP", "Экспорт ZIP", "ZIP Dışa Aktar"),
                            t.username
                        ),
                        &fname,
                        InputAction::ExportZipPath {
                            target_id: t.target_id,
                            username: t.username,
                        },
                    );
                }
            }
            KeyCode::Char('l') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(l, Key::ConfirmDeleteTitle).into(),
                    message: loc(
                        l,
                        "İşləmə və diaqnostika log faylları təmizlənsin?",
                        "Clear runtime & diagnostic log files?",
                        "Очистить файлы диагностических логов?",
                        "Çalışma ve tanılama log dosyaları temizlensin mi?",
                    )
                    .into(),
                    action: ConfirmAction::CleanupStorage {
                        scope: "logs".into(),
                        target_id: None,
                    },
                });
            }
            KeyCode::Char('o') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(l, Key::ConfirmDeleteTitle).into(),
                    message: loc(
                        l,
                        "Artıq arxiv qovluqları silinsin?",
                        "Remove orphan archive folders?",
                        "Удалить бесхозные папки архивов?",
                        "Artık arşiv klasörleri silinsin mi?",
                    )
                    .into(),
                    action: ConfirmAction::CleanupStorage {
                        scope: "orphans".into(),
                        target_id: None,
                    },
                });
            }
            KeyCode::Char('c') => {
                self.modal = Some(Modal::Confirm {
                    title: tr(l, Key::ConfirmDeleteTitle).into(),
                    message: loc(
                        l,
                        "Repost keşi təmizlənsin?",
                        "Clear repost cache?",
                        "Очистить кэш репостов?",
                        "Repost önbelleği temizlensin mi?",
                    )
                    .into(),
                    action: ConfirmAction::ClearRepostCache,
                });
            }
            KeyCode::Char('m') => {
                if let Some(t) = self.storage.targets.get(self.storage_selected).cloned() {
                    self.modal = Some(Modal::Confirm {
                        title: tr(l, Key::ConfirmDeleteTitle).into(),
                        message: format!(
                            "{} @{}?",
                            loc(
                                l,
                                "Bütün arxivlənmiş media təmizlənsin:",
                                "Clear all archived media for",
                                "Очистить всё архивное медиа для",
                                "Tüm arşivlenen medya temizlensin mi:",
                            ),
                            t.username
                        ),
                        action: ConfirmAction::CleanupStorage {
                            scope: "target_media".into(),
                            target_id: Some(t.target_id),
                        },
                    });
                }
            }
            _ => {}
        }
    }

    pub(super) fn key_backup(&mut self, key: KeyEvent) {
        let l = self.lang;
        match key.code {
            KeyCode::Down | KeyCode::Char('j') => {
                self.backup_cursor = (self.backup_cursor + 1).min(4);
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.backup_cursor = self.backup_cursor.saturating_sub(1);
            }
            KeyCode::Enter => {
                let stamp = chrono::Utc::now().format("%Y%m%d-%H%M");
                match self.backup_cursor {
                    0 => self.prompt_or_run_export(
                        tr(l, Key::BackupFullJson).into(),
                        &format!("instalogger-backup-{}.json", stamp),
                        InputAction::ExportBackupPath {
                            format: "json".into(),
                            scope: "full".into(),
                            include_secrets: false,
                        },
                    ),
                    1 => self.prompt_or_run_export(
                        tr(l, Key::BackupTargetsJson).into(),
                        &format!("instalogger-targets-{}.json", stamp),
                        InputAction::ExportBackupPath {
                            format: "json".into(),
                            scope: "targets".into(),
                            include_secrets: false,
                        },
                    ),
                    2 => self.prompt_or_run_export(
                        tr(l, Key::BackupTargetsCsv).into(),
                        &format!("instalogger-targets-{}.csv", stamp),
                        InputAction::ExportBackupPath {
                            format: "csv".into(),
                            scope: "targets".into(),
                            include_secrets: false,
                        },
                    ),
                    3 => {
                        self.modal = Some(Modal::Input {
                            title: tr(l, Key::BackupRestoreMerge).into(),
                            hint: loc(
                                l,
                                ".json və ya .csv ehtiyat nüsxə faylının yolu",
                                "Path to .json or .csv backup file",
                                "Путь к файлу резервной копии .json или .csv",
                                ".json veya .csv yedek dosyasının yolu",
                            )
                            .into(),
                            value: String::new(),
                            masked: false,
                            action: InputAction::ImportBackupPath {
                                conflict_mode: "merge".into(),
                            },
                        });
                    }
                    _ => {
                        self.modal = Some(Modal::Input {
                            title: tr(l, Key::BackupRestoreSkip).into(),
                            hint: loc(
                                l,
                                ".json və ya .csv ehtiyat nüsxə faylının yolu",
                                "Path to .json or .csv backup file",
                                "Путь к файлу резервной копии .json или .csv",
                                ".json veya .csv yedek dosyasının yolu",
                            )
                            .into(),
                            value: String::new(),
                            masked: false,
                            action: InputAction::ImportBackupPath {
                                conflict_mode: "skip".into(),
                            },
                        });
                    }
                }
            }
            _ => {}
        }
    }
}
