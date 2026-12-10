use crate::api::dto::{ArchivedMedia, Target};
use crate::i18n::loc;
use crate::tui::media_viewer::{self, MediaSlide, MediaViewerKind, MediaViewerState};

use super::{App, BgResult, Modal};

impl App {
    pub(in crate::tui::app) fn open_media_viewer_for_media(
        &mut self,
        target: &Target,
        m: &ArchivedMedia,
    ) {
        let slide = MediaSlide {
            label: m.id.clone(),
            media_type: m.media_type.clone(),
            relative_path: m.relative_file_path.clone(),
            file_size_bytes: m.file_size_bytes.max(0) as u64,
            cdn_url: m.cdn_url.clone(),
        };
        let is_post_like = matches!(
            m.media_type.to_ascii_lowercase().as_str(),
            "post" | "reel" | "carousel" | "image" | "video"
        );
        let state = MediaViewerState {
            kind: MediaViewerKind::Media,
            target_id: target.id.clone(),
            target_username: target.username.clone(),
            item_id: m.id.clone(),
            shortcode: if is_post_like { Some(m.id.clone()) } else { None },
            title: format!(
                "{} ({})",
                loc(self.lang, "Media", "Media", "Медиа", "Medya"),
                m.media_type
            ),
            media_type: m.media_type.clone(),
            caption: m.caption.clone().unwrap_or_default(),
            status: m.download_status.clone(),
            is_vanished: m.is_vanished,
            posted_at: m.posted_at.clone(),
            slides: vec![slide],
            slide_idx: 0,
            preview_lines: Vec::new(),
            preview_loading: true,
            preview_error: None,
            image_dims: None,
            resolved_local_path: None,
            cached_bytes: None,
        };
        self.spawn_load_slide_preview(&state, true);
        self.modal = Some(Modal::MediaViewer(state));
    }

    pub(in crate::tui::app) fn open_media_viewer_for_avatar(
        &mut self,
        target: &Target,
        avatar_rel: &str,
    ) {
        let fname = avatar_rel.rsplit('/').next().unwrap_or(avatar_rel).to_string();
        let slide = MediaSlide {
            label: fname.clone(),
            media_type: "avatar".to_string(),
            relative_path: avatar_rel.to_string(),
            file_size_bytes: 0,
            cdn_url: String::new(),
        };
        let state = MediaViewerState {
            kind: MediaViewerKind::Avatar,
            target_id: target.id.clone(),
            target_username: target.username.clone(),
            item_id: fname.clone(),
            shortcode: None,
            title: format!(
                "{} · {}",
                loc(self.lang, "Avatar", "Avatar", "Аватар", "Avatar"),
                fname
            ),
            media_type: "avatar".to_string(),
            caption: String::new(),
            status: "archived".to_string(),
            is_vanished: false,
            posted_at: String::new(),
            slides: vec![slide],
            slide_idx: 0,
            preview_lines: Vec::new(),
            preview_loading: true,
            preview_error: None,
            image_dims: None,
            resolved_local_path: None,
            cached_bytes: None,
        };
        self.spawn_load_slide_preview(&state, false);
        self.modal = Some(Modal::MediaViewer(state));
    }

    pub(in crate::tui::app) fn spawn_load_slide_preview(
        &self,
        state: &MediaViewerState,
        fetch_carousel_assets: bool,
    ) {
        let api = self.api.clone();
        let tx = self.bg_tx.clone();
        let target_id = state.target_id.clone();
        let item_id = state.item_id.clone();
        let slide_idx = state.slide_idx;
        let current_slide = state.current_slide().cloned();
        let state_slide_count_gt_one = state.slides.len() > 1;
        let kind = state.kind;
        let l = self.lang;

        tokio::spawn(async move {
            let mut extra_slides: Option<Vec<MediaSlide>> = None;
            let primary_fallback = current_slide.clone();
            let mut active_slide = current_slide;
            let mut is_carousel = state_slide_count_gt_one;

            if fetch_carousel_assets && kind == MediaViewerKind::Media {
                if let Ok(assets) = api.list_media_assets(&target_id, &item_id).await {
                    if assets.len() > 1 {
                        is_carousel = true;
                        let mapped: Vec<MediaSlide> = assets
                            .into_iter()
                            .map(|a| {
                                let use_primary = a.position == 0 && a.relative_file_path.is_empty();
                                let rel = if use_primary {
                                    primary_fallback
                                        .as_ref()
                                        .map(|p| p.relative_path.clone())
                                        .unwrap_or_default()
                                } else {
                                    a.relative_file_path
                                };
                                let size = if a.file_size_bytes > 0 {
                                    a.file_size_bytes as u64
                                } else if use_primary {
                                    primary_fallback.as_ref().map(|p| p.file_size_bytes).unwrap_or(0)
                                } else {
                                    0
                                };
                                MediaSlide {
                                    label: format!(
                                        "{} {}",
                                        loc(l, "Slayd", "Slide", "Слайд", "Slayt"),
                                        a.position + 1
                                    ),
                                    media_type: a.media_type,
                                    relative_path: rel,
                                    file_size_bytes: size,
                                    cdn_url: a.cdn_url,
                                }
                            })
                            .collect();
                        if let Some(s) = mapped.get(slide_idx).cloned() {
                            active_slide = Some(s);
                        }
                        extra_slides = Some(mapped);
                    }
                }
            }

            let Some(slide) = active_slide else {
                let _ = tx
                    .send(BgResult::MediaPreviewReady {
                        item_id,
                        slide_idx,
                        slides: extra_slides,
                        bytes: None,
                        local_path: None,
                        error: Some(
                            loc(
                                l,
                                "Bu elementlə bağlı media faylı yoxdur",
                                "No media file associated with this item",
                                "С этим элементом не связан медиафайл",
                                "Bu öğeyle ilişkili medya dosyası yok",
                            )
                            .into(),
                        ),
                    })
                    .await;
                return;
            };

            let local_path = media_viewer::find_local_archive_file(&slide.relative_path);
            if media_viewer::is_video_hint(&slide.media_type, &slide.relative_path) {
                let _ = tx
                    .send(BgResult::MediaPreviewReady {
                        item_id,
                        slide_idx,
                        slides: extra_slides,
                        bytes: None,
                        local_path,
                        error: None,
                    })
                    .await;
                return;
            }

            let mut bytes = if let Some(ref lp) = local_path {
                std::fs::read(lp).ok()
            } else if !slide.relative_path.is_empty() {
                api.download_archive_bytes(&slide.relative_path).await.ok()
            } else {
                None
            };

            if bytes.is_none() && kind == MediaViewerKind::Media && is_carousel {
                bytes = api
                    .download_media_asset_bytes(&target_id, &item_id, slide_idx)
                    .await
                    .ok();
            }

            if bytes.is_none() && slide_idx == 0 {
                if let Some(ref primary) = primary_fallback {
                    if let Some(lp) = media_viewer::find_local_archive_file(&primary.relative_path) {
                        bytes = std::fs::read(lp).ok();
                    } else if !primary.relative_path.is_empty() {
                        bytes = api.download_archive_bytes(&primary.relative_path).await.ok();
                    }
                }
            }

            let error = bytes.is_none().then(|| {
                loc(
                    l,
                    "Şəkil hələ yüklənməyib ([o] basın və ya medianı sinxronizasiya edin)",
                    "Image not downloaded yet (press [o] or sync media)",
                    "Изображение ещё не загружено (нажмите [o] или синхронизируйте медиа)",
                    "Görsel henüz indirilmedi ([o] basın veya medyayı eşitleyin)",
                )
                .into()
            });
            let _ = tx
                .send(BgResult::MediaPreviewReady {
                    item_id,
                    slide_idx,
                    slides: extra_slides,
                    bytes,
                    local_path,
                    error,
                })
                .await;
        });
    }
}
