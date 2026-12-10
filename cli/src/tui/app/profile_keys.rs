use crossterm::event::{KeyCode, KeyEvent};
use serde_json::json;
use std::collections::{HashMap, HashSet};

use crate::api::dto::Target;
use crate::i18n::{loc, tr, Key};
use crate::tui::media_viewer;

use super::{
    nav_list, App, BgResult, ConfirmAction, InputAction, Modal, ProfileTab, Screen, ToastKind,
    Workspace,
};

impl App {
    pub(in crate::tui::app) fn handle_profile_detail_key(&mut self, key: KeyEvent) {
        match key.code {
            KeyCode::Esc | KeyCode::Backspace => {
                self.screen = Screen::Main;
                return;
            }
            KeyCode::Char('q') => {
                self.should_quit = true;
                return;
            }
            KeyCode::Tab | KeyCode::Right => {
                self.detail_tab = self.detail_tab.next();
                return;
            }
            KeyCode::BackTab | KeyCode::Left => {
                self.detail_tab = self.detail_tab.prev();
                return;
            }
            KeyCode::Char('R') => {
                if let Some(t) = self.detail_target.clone() {
                    self.load_profile_detail(t);
                }
                return;
            }
            KeyCode::Char('C') => {
                if let Some(t) = self.detail_target.clone() {
                    self.open_account_card(t, false);
                }
                return;
            }
            KeyCode::Char('v') if self.detail_tab != ProfileTab::Activity => {
                if let Some(t) = self.detail_target.clone() {
                    self.open_account_card(t, false);
                }
                return;
            }
            _ => {}
        }

        let Some(target) = self.detail_target.clone() else {
            return;
        };

        match self.detail_tab {
            ProfileTab::Overview => self.key_detail_overview(key.code, target),
            ProfileTab::Media => self.key_detail_media(key.code, target),
            ProfileTab::Avatars => self.key_detail_avatars(key.code, target),
            ProfileTab::Followers => self.key_detail_followers(key.code, target),
            ProfileTab::Comments => self.key_detail_comments(key.code, target),
            ProfileTab::Reposts => self.key_detail_reposts(key.code, target),
            ProfileTab::Timeline => self.key_detail_timeline(key.code, target),
            ProfileTab::Activity => self.key_detail_activity(key.code),
            ProfileTab::Policies => self.key_detail_policies(key.code, target),
        }
    }

    fn key_detail_overview(&mut self, code: KeyCode, target: Target) {
        match code {
            KeyCode::Char('[') => {
                self.detail_range_idx = (self.detail_range_idx + 3) % 4;
                self.load_profile_detail(target);
            }
            KeyCode::Char(']') => {
                self.detail_range_idx = (self.detail_range_idx + 1) % 4;
                self.load_profile_detail(target);
            }
            KeyCode::Char('m') => self.detail_chart_mode = (self.detail_chart_mode + 1) % 3,
            KeyCode::Char('c') => {
                let (api, tx, l) = (self.api.clone(), self.bg_tx.clone(), self.lang);
                tokio::spawn(async move {
                    if api.check_target_now(&target.id).await.is_ok() {
                        let _ = tx
                            .send(BgResult::Toast(
                                ToastKind::Ok,
                                format!(
                                    "{} @{}",
                                    loc(l, "Yoxlanıldı:", "Checked", "Проверено:", "Kontrol edildi:"),
                                    target.username
                                ),
                            ))
                            .await;
                        let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                    }
                });
            }
            KeyCode::Char('s') => {
                let (api, tx, l) = (self.api.clone(), self.bg_tx.clone(), self.lang);
                tokio::spawn(async move {
                    if api.sync_target_media(&target.id).await.is_ok() {
                        let _ = tx
                            .send(BgResult::Toast(
                                ToastKind::Ok,
                                format!(
                                    "{} @{}",
                                    loc(
                                        l,
                                        "Media sinxronizasiyası başladı:",
                                        "Media sync started for",
                                        "Синхронизация медиа запущена для",
                                        "Medya eşitleme başladı:",
                                    ),
                                    target.username
                                ),
                            ))
                            .await;
                    }
                });
            }
            _ => {}
        }
    }

    fn key_detail_media(&mut self, code: KeyCode, target: Target) {
        let len = self.filtered_detail_media().len();
        if nav_list(&mut self.detail_media_sel, len, code) {
            return;
        }
        match code {
            KeyCode::Char('f') => {
                self.detail_media_filter = (self.detail_media_filter + 1) % 6;
                self.detail_media_sel = 0;
            }
            KeyCode::Char('/') => {
                let l = self.lang;
                self.modal = Some(Modal::Input {
                    title: loc(l, "Media Axtarışı", "Search Media", "Поиск медиа", "Medya Ara").into(),
                    hint: loc(
                        l,
                        "Qısa kod, ID və ya açıqlama üzrə filtrlə (boş = təmizlə)",
                        "Filter by shortcode, ID, or caption (empty to clear)",
                        "Фильтр по shortcode, ID или описанию (пусто — сброс)",
                        "Kısa kod, ID veya açıklamaya göre filtrele (boş = temizle)",
                    )
                    .into(),
                    value: self.detail_media_search.clone(),
                    masked: false,
                    action: InputAction::SearchMedia,
                });
            }
            KeyCode::Enter => {
                if let Some(m) = self.filtered_detail_media().get(self.detail_media_sel).copied().cloned() {
                    self.open_media_viewer_for_media(&target, &m);
                }
            }
            KeyCode::Char('d') => {
                if let Some(m) = self.filtered_detail_media().get(self.detail_media_sel).copied().cloned() {
                    let l = self.lang;
                    self.modal = Some(Modal::Confirm {
                        title: tr(l, Key::ConfirmDeleteTitle).into(),
                        message: format!(
                            "{} {}?",
                            loc(
                                l,
                                "Arxivlənmiş media silinsin:",
                                "Delete archived media",
                                "Удалить архивированное медиа",
                                "Arşivlenen medya silinsin mi:",
                            ),
                            m.id
                        ),
                        action: ConfirmAction::DeleteMedia {
                            target_id: target.id,
                            media_id: m.id,
                        },
                    });
                }
            }
            _ => {}
        }
    }

    fn key_detail_avatars(&mut self, code: KeyCode, target: Target) {
        if nav_list(&mut self.detail_avatars_sel, self.detail_avatars.len(), code) {
            return;
        }
        match code {
            KeyCode::Enter => {
                if let Some(av) = self.detail_avatars.get(self.detail_avatars_sel).cloned() {
                    self.open_media_viewer_for_avatar(&target, &av);
                }
            }
            KeyCode::Char('c') => {
                let l = self.lang;
                self.toast(
                    ToastKind::Info,
                    format!(
                        "@{} — {}",
                        target.username,
                        loc(
                            l,
                            "yoxlanılır və profil şəkli arxivlənir...",
                            "checking & archiving profile photo...",
                            "проверка и архивация фото профиля...",
                            "kontrol ediliyor ve profil fotoğrafı arşivleniyor...",
                        )
                    ),
                );
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    match api.check_target_now(&target.id).await {
                        Ok(_) => {
                            let _ = tx
                                .send(BgResult::Toast(
                                    ToastKind::Ok,
                                    format!(
                                        "@{} — {}",
                                        target.username,
                                        loc(
                                            l,
                                            "yoxlanıldı, avatarlar yeniləndi",
                                            "checked — avatars refreshed",
                                            "проверено — аватары обновлены",
                                            "kontrol edildi — avatarlar yenilendi",
                                        )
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
            KeyCode::Char('d') => {
                if let Some(av) = self.detail_avatars.get(self.detail_avatars_sel).cloned() {
                    let fname = av.rsplit('/').next().unwrap_or(&av).to_string();
                    let l = self.lang;
                    self.modal = Some(Modal::Confirm {
                        title: tr(l, Key::ConfirmDeleteTitle).into(),
                        message: format!(
                            "{} {}?",
                            loc(l, "Avatar silinsin:", "Delete avatar", "Удалить аватар", "Avatar silinsin mi:"),
                            fname
                        ),
                        action: ConfirmAction::DeleteAvatar {
                            target_id: target.id,
                            filename: fname,
                        },
                    });
                }
            }
            _ => {}
        }
    }

    fn key_detail_followers(&mut self, code: KeyCode, target: Target) {
        let len = match self.detail_rels_kind {
            0 => self.filtered_detail_followers().len(),
            1 => self.filtered_detail_following().len(),
            _ => self.filtered_detail_audits().len(),
        };
        if nav_list(&mut self.detail_rels_sel, len, code) {
            return;
        }
        match code {
            KeyCode::Char('f') => {
                self.detail_rels_kind = (self.detail_rels_kind + 1) % 3;
                self.detail_rels_sel = 0;
            }
            KeyCode::Char('/') => {
                let l = self.lang;
                self.modal = Some(Modal::Input {
                    title: loc(l, "Auditoriya Axtarışı", "Search Audience", "Поиск аудитории", "Kitle Ara").into(),
                    hint: loc(
                        l,
                        "İstifadəçi adı, ad və ya audit hadisəsi üzrə filtrlə (boş = təmizlə)",
                        "Filter username, full name, or audit event (empty to clear)",
                        "Фильтр по логину, имени или событию аудита (пусто — сброс)",
                        "Kullanıcı adı, ad veya denetim olayına göre filtrele (boş = temizle)",
                    )
                    .into(),
                    value: self.detail_rels_search.clone(),
                    masked: false,
                    action: InputAction::SearchFollowers,
                });
            }
            KeyCode::Char('s') => {
                let l = self.lang;
                self.toast(
                    ToastKind::Info,
                    format!(
                        "{} @{}...",
                        loc(
                            l,
                            "İzləyicilər sinxronizasiya edilir:",
                            "Syncing followers for",
                            "Синхронизация подписчиков",
                            "Takipçiler eşitleniyor:",
                        ),
                        target.username
                    ),
                );
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    match api.sync_relationships(&target.id).await {
                        Ok(_) => {
                            let _ = tx
                                .send(BgResult::Toast(
                                    ToastKind::Ok,
                                    loc(
                                        l,
                                        "İzləyicilər sinxronizasiya edildi",
                                        "Followers synced",
                                        "Подписчики синхронизированы",
                                        "Takipçiler eşitlendi",
                                    )
                                    .into(),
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
            _ => {}
        }
    }

    fn key_detail_comments(&mut self, code: KeyCode, target: Target) {
        let len = self.filtered_detail_comments().len();
        if nav_list(&mut self.detail_comments_sel, len, code) {
            return;
        }
        match code {
            KeyCode::Char('f') => {
                self.detail_comments_filter = (self.detail_comments_filter + 1) % 4;
                self.detail_comments_sel = 0;
            }
            KeyCode::Char('/') => {
                let l = self.lang;
                self.modal = Some(Modal::Input {
                    title: loc(l, "Şərh Axtarışı", "Search Comments", "Поиск комментариев", "Yorum Ara").into(),
                    hint: loc(
                        l,
                        "Müəllif, mətn və ya post qısa kodu üzrə filtrlə (boş = təmizlə)",
                        "Filter by author, text, or post shortcode (empty to clear)",
                        "Фильтр по автору, тексту или коду поста (пусто — сброс)",
                        "Yazar, metin veya gönderi kısa koduna göre filtrele (boş = temizle)",
                    )
                    .into(),
                    value: self.detail_comments_search.clone(),
                    masked: false,
                    action: InputAction::SearchComments,
                });
            }
            KeyCode::Char('p') => {
                let l = self.lang;
                let comments_word = loc(l, "şərh", "comments", "комм.", "yorum");
                let mut counts = HashMap::<String, usize>::new();
                for c in &self.detail_comments {
                    *counts.entry(c.post_id.clone()).or_insert(0) += 1;
                }
                let mut items: Vec<(Option<String>, String)> = vec![(
                    None,
                    format!(
                        "{} ({} {})",
                        loc(l, "Bütün Arxivlənmiş Postlar", "All Archived Posts", "Все архивные посты", "Tüm Arşivlenen Gönderiler"),
                        self.detail_comments.len(),
                        comments_word
                    ),
                )];
                let mut seen = HashSet::new();
                for m in &self.detail_media {
                    let mt = m.media_type.to_ascii_lowercase();
                    if matches!(mt.as_str(), "post" | "reel" | "carousel" | "image" | "video")
                        && seen.insert(m.id.clone())
                    {
                        let n = counts.get(&m.id).copied().unwrap_or(0);
                        let cap: String = m
                            .caption
                            .as_deref()
                            .unwrap_or("")
                            .replace('\n', " ")
                            .chars()
                            .take(34)
                            .collect();
                        items.push((Some(m.id.clone()), format!("/p/{}  ({} {})  {}", m.id, n, comments_word, cap)));
                    }
                }
                for (pid, n) in counts {
                    if seen.insert(pid.clone()) {
                        items.push((Some(pid.clone()), format!("/p/{}  ({} {})", pid, n, comments_word)));
                    }
                }
                let selected = self
                    .detail_comments_post_filter
                    .as_ref()
                    .and_then(|cur| items.iter().position(|(sc, _)| sc.as_deref() == Some(cur.as_str())))
                    .unwrap_or(0);
                self.modal = Some(Modal::PostPicker {
                    target_id: target.id,
                    items,
                    selected,
                });
            }
            KeyCode::Char('s') => {
                let l = self.lang;
                let default_sc = self
                    .detail_comments_post_filter
                    .clone()
                    .or_else(|| {
                        self.filtered_detail_comments()
                            .get(self.detail_comments_sel)
                            .map(|c| c.post_id.clone())
                    })
                    .unwrap_or_else(|| self.detail_comments_shortcode.clone());
                self.modal = Some(Modal::Input {
                    title: loc(
                        l,
                        "Post Şərhlərini Yüklə / Sinxronizasiya Et",
                        "Load / Sync Post Comments",
                        "Загрузить / синхронизировать комментарии",
                        "Gönderi Yorumlarını Yükle / Eşitle",
                    )
                    .into(),
                    hint: loc(
                        l,
                        "Post qısa kodunu daxil edin (məs. C9xK2pL)",
                        "Enter post shortcode (e.g. C9xK2pL)",
                        "Введите shortcode поста (напр. C9xK2pL)",
                        "Gönderi kısa kodunu girin (örn. C9xK2pL)",
                    )
                    .into(),
                    value: default_sc,
                    masked: false,
                    action: InputAction::SyncCommentShortcode(target.id),
                });
            }
            KeyCode::Char('A') => {
                let (api, tx, l) = (self.api.clone(), self.bg_tx.clone(), self.lang);
                tokio::spawn(async move {
                    match api.archive_all_comments(&target.id, None, None).await {
                        Ok(job) => {
                            let _ = tx
                                .send(BgResult::Toast(
                                    ToastKind::Ok,
                                    format!(
                                        "{} ({} {})",
                                        loc(
                                            l,
                                            "Toplu şərh arxivi başladı",
                                            "Batch comment archive started",
                                            "Пакетный архив комментариев запущен",
                                            "Toplu yorum arşivi başladı",
                                        ),
                                        job.total_posts,
                                        loc(l, "post", "posts", "пост.", "gönderi")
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
            KeyCode::Char('X') => {
                let (api, tx, l) = (self.api.clone(), self.bg_tx.clone(), self.lang);
                tokio::spawn(async move {
                    let _ = api.cancel_comment_archive(&target.id).await;
                    let _ = tx
                        .send(BgResult::Toast(
                            ToastKind::Warn,
                            loc(
                                l,
                                "Toplu şərh arxivi ləğv edildi",
                                "Batch comment archive cancelled",
                                "Пакетный архив комментариев отменён",
                                "Toplu yorum arşivi iptal edildi",
                            )
                            .into(),
                        ))
                        .await;
                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                });
            }
            KeyCode::Char('t') => {
                if let Some(username) = self
                    .filtered_detail_comments()
                    .get(self.detail_comments_sel)
                    .map(|c| c.author_username.clone())
                {
                    let (api, tx, l) = (self.api.clone(), self.bg_tx.clone(), self.lang);
                    tokio::spawn(async move {
                        match api
                            .add_comment_tracker(
                                &username,
                                Some(&target.id),
                                Some(&format!("Added from @{} comments", target.username)),
                            )
                            .await
                        {
                            Ok(_) => {
                                let _ = tx
                                    .send(BgResult::Toast(
                                        ToastKind::Ok,
                                        format!(
                                            "{} @{}",
                                            loc(
                                                l,
                                                "Şərhçi izlənir:",
                                                "Tracking commenter",
                                                "Отслеживание комментатора",
                                                "Yorumcu takip ediliyor:",
                                            ),
                                            username
                                        ),
                                    ))
                                    .await;
                                let _ = tx.send(BgResult::NeedRefresh(Workspace::Trackers)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Char('e') => {
                let l = self.lang;
                let sc = self.detail_comments_post_filter.clone();
                let default_file = match sc.as_deref() {
                    Some(code) => format!("comments_{}_{}.json", target.username, code),
                    None => format!("comments_{}_all.json", target.username),
                };
                self.prompt_or_run_export(
                    loc(
                        l,
                        "Şərhləri İxrac Et (.json, .csv, .txt, .md)",
                        "Export Comments (.json, .csv, .txt, .md)",
                        "Экспорт комментариев (.json, .csv, .txt, .md)",
                        "Yorumları Dışa Aktar (.json, .csv, .txt, .md)",
                    )
                    .into(),
                    &default_file,
                    InputAction::ExportCommentsPath {
                        target_id: target.id,
                        shortcode: sc,
                    },
                );
            }
            KeyCode::Enter => {
                if let Some(c) = self.filtered_detail_comments().get(self.detail_comments_sel).copied().cloned() {
                    let l = self.lang;
                    let mut lines = vec![
                        format!("{}: @{} ({})", loc(l, "Müəllif", "Author", "Автор", "Yazar"), c.author_username, c.author_full_name),
                        format!("{}: /p/{}", loc(l, "Post", "Post", "Пост", "Gönderi"), c.post_id),
                        format!("ID: {}", c.id),
                        format!(
                            "{}: {}",
                            tr(l, Key::Status),
                            if c.is_deleted {
                                loc(l, "SİLİNMİŞ", "DELETED", "УДАЛЁН", "SİLİNDİ")
                            } else {
                                loc(l, "Aktiv", "Live", "Активен", "Aktif")
                            }
                        ),
                        format!(
                            "{}: {}   {}: {}",
                            loc(l, "Bəyənmə", "Likes", "Лайки", "Beğeni"),
                            c.like_count,
                            tr(l, Key::LblReplies),
                            c.reply_count
                        ),
                        format!("{}: {}", loc(l, "Tarix", "Created", "Создан", "Oluşturuldu"), c.created_at),
                    ];
                    if let Some(ref parent) = c.parent_comment_id {
                        lines.push(format!("{}: {}", loc(l, "Cavab verilən", "Reply To", "Ответ на", "Yanıtlanan"), parent));
                    }
                    if let Some(ref del) = c.deleted_at {
                        lines.push(format!("{}: {}", loc(l, "Silinmə tarixi", "DeletedAt", "Удалён", "Silinme tarihi"), del));
                    }
                    if let Some(ref mt) = c.media_type {
                        if !mt.is_empty() {
                            lines.push(format!("{}: {}", loc(l, "Media", "Media", "Медиа", "Medya"), mt));
                        }
                    }
                    if let Some(ref mu) = c.media_url {
                        if !mu.is_empty() {
                            lines.push(format!("Media URL: {}", mu));
                        }
                    }
                    lines.push(String::new());
                    lines.push(format!("{}:", loc(l, "Mətn", "Text", "Текст", "Metin")));
                    lines.push(c.text);
                    self.modal = Some(Modal::DetailViewer {
                        title: format!("{} · @{}", loc(l, "Şərh", "Comment", "Комментарий", "Yorum"), c.author_username),
                        lines,
                        scroll: 0,
                    });
                }
            }
            _ => {}
        }
    }

    fn key_detail_reposts(&mut self, code: KeyCode, target: Target) {
        if nav_list(&mut self.detail_reposts_sel, self.detail_reposts.len(), code) {
            return;
        }
        match code {
            KeyCode::Char('s') => {
                let l = self.lang;
                self.toast(
                    ToastKind::Info,
                    loc(
                        l,
                        "Repostlar sinxronizasiya edilir...",
                        "Syncing reposts...",
                        "Синхронизация репостов...",
                        "Repostlar eşitleniyor...",
                    ),
                );
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    match api.sync_reposts(&target.id).await {
                        Ok(_) => {
                            let _ = tx
                                .send(BgResult::Toast(
                                    ToastKind::Ok,
                                    loc(
                                        l,
                                        "Repostlar sinxronizasiya edildi",
                                        "Reposts synced",
                                        "Репосты синхронизированы",
                                        "Repostlar eşitlendi",
                                    )
                                    .into(),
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
            KeyCode::Char('o') | KeyCode::Enter => {
                if let Some(rp) = self.detail_reposts.get(self.detail_reposts_sel).cloned() {
                    let l = self.lang;
                    self.toast(
                        ToastKind::Info,
                        format!(
                            "{} {}...",
                            loc(l, "Repost açılır:", "Opening repost", "Открытие репоста", "Repost açılıyor:"),
                            rp.original_shortcode
                        ),
                    );
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        match api.open_repost(&target.id, &rp.id).await {
                            Ok(v) => {
                                let src = v.get("source").and_then(|s| s.as_str()).unwrap_or("resolved").to_string();
                                let rel = v
                                    .get("relative_file_path")
                                    .or_else(|| v.get("file_path"))
                                    .or_else(|| v.get("path"))
                                    .or_else(|| v.get("media_url"))
                                    .and_then(|s| s.as_str())
                                    .unwrap_or("")
                                    .to_string();
                                let mt = v.get("media_type").and_then(|s| s.as_str()).unwrap_or(&rp.media_type).to_string();
                                let cap = v.get("caption").and_then(|s| s.as_str()).unwrap_or(&rp.caption).to_string();
                                let local_path = media_viewer::find_local_archive_file(&rel);
                                let bytes = if media_viewer::is_video_hint(&mt, &rel) {
                                    None
                                } else if let Some(ref lp) = local_path {
                                    std::fs::read(lp).ok()
                                } else if !rel.is_empty() && !rel.starts_with("http") {
                                    api.download_archive_bytes(&rel).await.ok()
                                } else {
                                    None
                                };
                                let _ = tx
                                    .send(BgResult::RepostOpened {
                                        repost: rp,
                                        relative_path: rel,
                                        media_type: mt,
                                        caption: cap,
                                        bytes,
                                        local_path,
                                        source: src,
                                    })
                                    .await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            _ => {}
        }
    }

    fn key_detail_timeline(&mut self, code: KeyCode, target: Target) {
        if nav_list(&mut self.detail_logs_sel, self.detail_logs.len(), code) {
            return;
        }
        if code == KeyCode::Enter {
            if let Some(log) = self.detail_logs.get(self.detail_logs_sel) {
                let l = self.lang;
                let lines = vec![
                    format!("{}: @{}", loc(l, "Profil", "Profile", "Профиль", "Profil"), target.username),
                    format!("{}: {}", loc(l, "Hadisə", "Event", "Событие", "Olay"), log.event_type),
                    format!("{}: {}", loc(l, "Vaxt", "Timestamp", "Время", "Zaman"), log.timestamp),
                    String::new(),
                    format!("{}:", loc(l, "Əvvəl", "Before", "До", "Önce")),
                    if log.old_value.is_empty() { "—".into() } else { log.old_value.clone() },
                    String::new(),
                    format!("{}:", loc(l, "Sonra", "After", "После", "Sonra")),
                    if log.new_value.is_empty() { "—".into() } else { log.new_value.clone() },
                ];
                self.modal = Some(Modal::DetailViewer {
                    title: format!("{} · {}", tr(l, Key::TabTimeline), log.event_type),
                    lines,
                    scroll: 0,
                });
            }
        }
    }

    fn key_detail_activity(&mut self, code: KeyCode) {
        match code {
            KeyCode::Char('[') => {
                self.detail_activity_range_idx = (self.detail_activity_range_idx + 3) % 4;
                self.refresh_detail_activity();
            }
            KeyCode::Char(']') => {
                self.detail_activity_range_idx = (self.detail_activity_range_idx + 1) % 4;
                self.refresh_detail_activity();
            }
            KeyCode::Char('f') => {
                self.detail_activity_cat_idx = (self.detail_activity_cat_idx + 1) % 5;
                self.refresh_detail_activity();
            }
            KeyCode::Char('v') | KeyCode::Char('m') => {
                self.detail_activity_calendar = !self.detail_activity_calendar;
            }
            _ => {}
        }
    }

    fn key_detail_policies(&mut self, code: KeyCode, target: Target) {
        match code {
            KeyCode::Down | KeyCode::Char('j') => self.detail_policy_sel = (self.detail_policy_sel + 1).min(5),
            KeyCode::Up | KeyCode::Char('k') => self.detail_policy_sel = self.detail_policy_sel.saturating_sub(1),
            KeyCode::Enter | KeyCode::Char(' ') => {
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                match self.detail_policy_sel {
                    0 => {
                        let next = if target.status == "paused" { "active" } else { "paused" };
                        tokio::spawn(async move {
                            let _ = api.set_target_status(&target.id, next).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        });
                    }
                    1 => {
                        let next = !target.turbo_mode;
                        tokio::spawn(async move {
                            let _ = api.set_target_turbo(&target.id, next).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        });
                    }
                    2 => {
                        let l = self.lang;
                        self.modal = Some(Modal::Input {
                            title: format!("{} · @{}", tr(l, Key::LblInterval), target.username),
                            hint: loc(
                                l,
                                "Yoxlamalar arası saniyə (30 - 86400)",
                                "Seconds between checks (30 - 86400)",
                                "Секунд между проверками (30 - 86400)",
                                "Kontroller arası saniye (30 - 86400)",
                            )
                            .into(),
                            value: target.check_interval_seconds.to_string(),
                            masked: false,
                            action: InputAction::SetTargetInterval(target.id),
                        });
                    }
                    3 => {
                        let next = match target.session_policy.as_str() {
                            "auto" => "use_session",
                            "use_session" => "no_session",
                            _ => "auto",
                        };
                        tokio::spawn(async move {
                            let _ = api.set_target_policies(&target.id, Some(next), None).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        });
                    }
                    4 => {
                        let next = match target.api_gateway_policy.as_str() {
                            "global" => "fallback",
                            "fallback" => "priority",
                            "priority" => "off",
                            _ => "global",
                        };
                        tokio::spawn(async move {
                            let _ = api.set_target_policies(&target.id, None, Some(next)).await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        });
                    }
                    _ => {
                        let next = match self.detail_pool.override_mode.as_str() {
                            "GLOBAL" => "OFF",
                            "OFF" => "FIXED_COUNT",
                            "FIXED_COUNT" => "PERCENTAGE",
                            "PERCENTAGE" => "AUTO_ADAPTIVE",
                            _ => "GLOBAL",
                        };
                        let p = self.detail_pool.clone();
                        tokio::spawn(async move {
                            let _ = api
                                .update_target_pool(
                                    &target.id,
                                    json!({
                                        "override_mode": next,
                                        "custom_threshold": p.custom_threshold,
                                        "custom_percent": p.custom_percent,
                                        "custom_digest_minutes": p.custom_digest_minutes,
                                        "custom_cooldown_minutes": p.custom_cooldown_minutes
                                    }),
                                )
                                .await;
                            let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                        });
                    }
                }
            }
            KeyCode::Char('f') => {
                let (api, tx, l) = (self.api.clone(), self.bg_tx.clone(), self.lang);
                tokio::spawn(async move {
                    let _ = api.flush_target_pool(&target.id).await;
                    let _ = tx
                        .send(BgResult::Toast(
                            ToastKind::Ok,
                            loc(
                                l,
                                "İzləyici hovuzu boşaldıldı",
                                "Follower pool flushed",
                                "Пул подписчиков сброшен",
                                "Takipçi havuzu boşaltıldı",
                            )
                            .into(),
                        ))
                        .await;
                    let _ = tx.send(BgResult::NeedRefresh(Workspace::Profiles)).await;
                });
            }
            _ => {}
        }
    }
}
