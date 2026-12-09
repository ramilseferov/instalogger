use anyhow::Result;
use chrono::{DateTime, Utc};
use rand::Rng;
use serde::{Deserialize, Serialize};
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::broadcast;
use tracing::{error, info};

use crate::db::Database;
use crate::downloads::DownloadManager;
use crate::models::{ArchivedMedia, Target};
use crate::notify::Notifier;
use crate::worker::WorkerBridge;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ProfileSnapshot {
    pub id: String,
    pub username: String,
    pub full_name: String,
    pub biography: String,
    pub is_private: bool,
    pub followed_by_viewer: bool,
    pub media_count: i64,
    #[serde(default)]
    pub followers_count: i64,
    #[serde(default)]
    pub following_count: i64,
    #[serde(default)]
    pub latest_story_at: i64,
    pub profile_pic_url: String,
    #[serde(default)]
    pub profile_pic_path: Option<String>,
    #[serde(default)]
    pub avatar_hash: Option<String>,
    #[serde(default)]
    pub profile_hash: Option<String>,
}

pub fn format_notification(lang: &str, event: &str, username: &str, detail: &str) -> (String, String) {
    let norm = lang.trim().to_lowercase();
    let primary = norm.split(['-', '_']).next().unwrap_or("en");
    let code = match primary {
        "az" | "tr" | "en" | "ru" | "es" | "zh" | "de" | "fr" => primary,
        _ => "en",
    };
    match (code, event) {
        ("en", "account_opened") => (format!("@{} is now public", username), "Account switched from private to public. Archiving started.".to_string()),
        ("ru", "account_opened") => (format!("@{} стал открытым", username), "Аккаунт перешел из закрытого в открытый. Архивация запущена.".to_string()),
        ("tr", "account_opened") => (format!("@{} artık herkese açık", username), "Hesap gizliden herkese açık duruma geçti. Arşivleme başlatıldı.".to_string()),
        ("es", "account_opened") => (format!("@{} ahora es pública", username), "La cuenta pasó de privada a pública. Se inició el archivado.".to_string()),
        ("zh", "account_opened") => (format!("@{} 已转为公开账户", username), "账户已从私密切换为公开，已开始归档。".to_string()),
        ("de", "account_opened") => (format!("@{} ist jetzt öffentlich", username), "Konto von privat auf öffentlich gewechselt. Archivierung gestartet.".to_string()),
        ("fr", "account_opened") => (format!("@{} est maintenant public", username), "Le compte est passé de privé à public. Archivage démarré.".to_string()),
        (_, "account_opened") => (format!("@{} açıq oldu", username), "Hesab gizlidən açıq statusa keçdi. Arxivləşdirmə başladıldı.".to_string()),

        ("en", "account_closed") => (format!("@{} is now private", username), "Account switched to private. Existing archive remains preserved.".to_string()),
        ("ru", "account_closed") => (format!("@{} стал закрытым", username), "Аккаунт перешел в закрытый режим. Архив сохранен.".to_string()),
        ("tr", "account_closed") => (format!("@{} artık gizli", username), "Hesap gizli duruma geçti. Mevcut arşiv korunuyor.".to_string()),
        ("es", "account_closed") => (format!("@{} ahora es privada", username), "La cuenta cambió a privada. El archivo existente se conserva.".to_string()),
        ("zh", "account_closed") => (format!("@{} 已转为私密账户", username), "账户已切换为私密，现有归档已保留。".to_string()),
        ("de", "account_closed") => (format!("@{} ist jetzt privat", username), "Konto ist nun privat. Bestehendes Archiv bleibt erhalten.".to_string()),
        ("fr", "account_closed") => (format!("@{} est maintenant privé", username), "Le compte est passé en privé. L'archive existante est conservée.".to_string()),
        (_, "account_closed") => (format!("@{} gizli oldu", username), "Hesab gizli statusa keçdi. Mövcud arxiv qorunur.".to_string()),

        ("en", "avatar_change") => (format!("@{} updated profile photo", username), "New profile photo archived locally.".to_string()),
        ("ru", "avatar_change") => (format!("@{} обновил фото профиля", username), "Новое фото профиля сохранено в архив.".to_string()),
        ("tr", "avatar_change") => (format!("@{} profil fotoğrafını güncelledi", username), "Yeni profil fotoğrafı yerel arşive kaydedildi.".to_string()),
        ("es", "avatar_change") => (format!("@{} actualizó su foto de perfil", username), "Nueva foto de perfil archivada localmente.".to_string()),
        ("zh", "avatar_change") => (format!("@{} 更新了头像", username), "新头像已本地归档。".to_string()),
        ("de", "avatar_change") => (format!("@{} hat das Profilbild geändert", username), "Neues Profilbild lokal archiviert.".to_string()),
        ("fr", "avatar_change") => (format!("@{} a changé sa photo de profil", username), "Nouvelle photo de profil archivée localement.".to_string()),
        (_, "avatar_change") => (format!("@{} profil şəklini yenilədi", username), "Yeni profil şəkli lokal arxivə saxlanıldı.".to_string()),

        ("en", "followers_change") => (format!("@{} followers changed ({})", username, detail), "Follower count update recorded.".to_string()),
        ("ru", "followers_change") => (format!("@{} подписчики изменились ({})", username, detail), "Изменение числа подписчиков зафиксировано.".to_string()),
        ("tr", "followers_change") => (format!("@{} takipçi sayısı değişti ({})", username, detail), "Takipçi değişikliği kaydedildi.".to_string()),
        ("es", "followers_change") => (format!("@{} seguidores cambiaron ({})", username, detail), "Actualización de seguidores registrada.".to_string()),
        ("zh", "followers_change") => (format!("@{} 粉丝数变化 ({})", username, detail), "已记录粉丝数变化。".to_string()),
        ("de", "followers_change") => (format!("@{} Follower geändert ({})", username, detail), "Änderung der Followerzahl erfasst.".to_string()),
        ("fr", "followers_change") => (format!("@{} abonnés modifiés ({})", username, detail), "Variation du nombre d'abonnés enregistrée.".to_string()),
        (_, "followers_change") => (format!("@{} izləyici sayı dəyişdi ({})", username, detail), "İzləyici dəyişikliyi qeydə alındı.".to_string()),

        ("en", "post_vanished") => (format!("@{} deleted a post", username), detail.to_string()),
        ("ru", "post_vanished") => (format!("@{} удалил публикацию", username), detail.to_string()),
        ("tr", "post_vanished") => (format!("@{} bir gönderiyi sildi", username), detail.to_string()),
        ("es", "post_vanished") => (format!("@{} eliminó una publicación", username), detail.to_string()),
        ("zh", "post_vanished") => (format!("@{} 删除了一条帖子", username), detail.to_string()),
        ("de", "post_vanished") => (format!("@{} hat einen Beitrag gelöscht", username), detail.to_string()),
        ("fr", "post_vanished") => (format!("@{} a supprimé une publication", username), detail.to_string()),
        (_, "post_vanished") => (format!("@{} paylaşım sildi", username), detail.to_string()),

        ("en", "repost_added") => (
            format!("@{} shared a repost", username),
            if detail.is_empty() { "New repost indexed.".to_string() } else { format!("Reposted from {} — saved to repost index.", detail) },
        ),
        ("ru", "repost_added") => (
            format!("@{} сделал(а) репост", username),
            if detail.is_empty() { "Новый репост проиндексирован.".to_string() } else { format!("Репост от {} добавлен в архив репостов.", detail) },
        ),
        ("tr", "repost_added") => (
            format!("@{} yeni repost paylaştı", username),
            if detail.is_empty() { "Yeni repost dizine eklendi.".to_string() } else { format!("{} gönderisi repost listesine eklendi.", detail) },
        ),
        ("es", "repost_added") => (
            format!("@{} compartió un repost", username),
            if detail.is_empty() { "Nuevo repost indexado.".to_string() } else { format!("Repost de {} guardado en el índice.", detail) },
        ),
        ("zh", "repost_added") => (
            format!("@{} 转发了新内容", username),
            if detail.is_empty() { "已索引新的转发。".to_string() } else { format!("来自 {} 的转发已记录。", detail) },
        ),
        ("de", "repost_added") => (
            format!("@{} hat einen Repost geteilt", username),
            if detail.is_empty() { "Neuer Repost indiziert.".to_string() } else { format!("Repost von {} im Index gespeichert.", detail) },
        ),
        ("fr", "repost_added") => (
            format!("@{} a partagé un repost", username),
            if detail.is_empty() { "Nouveau repost indexé.".to_string() } else { format!("Repost de {} ajouté à l'index.", detail) },
        ),
        (_, "repost_added") => (
            format!("@{} yeni repost paylaşdı", username),
            if detail.is_empty() { "Yeni repost siyahıya əlavə olundu.".to_string() } else { format!("{} paylaşımı repost siyahısına əlavə olundu.", detail) },
        ),

        ("en", "repost_vanished") => (
            format!("@{} removed a repost", username),
            if detail.is_empty() { "A repost was taken back and kept in history.".to_string() } else { format!("Repost from {} was taken back. Preserved in history.", detail) },
        ),
        ("ru", "repost_vanished") => (
            format!("@{} удалил(а) репост", username),
            if detail.is_empty() { "Репост был снят и сохранён в истории.".to_string() } else { format!("Репост от {} снят с профиля. Запись сохранена.", detail) },
        ),
        ("tr", "repost_vanished") => (
            format!("@{} repostu geri aldı", username),
            if detail.is_empty() { "Repost profilden kaldırıldı ve geçmişte saklandı.".to_string() } else { format!("{} repostu kaldırıldı. Geçmişte korunuyor.", detail) },
        ),
        ("es", "repost_vanished") => (
            format!("@{} eliminó un repost", username),
            if detail.is_empty() { "Se retiró un repost y se conservó en el historial.".to_string() } else { format!("El repost de {} fue retirado. Conservado en el historial.", detail) },
        ),
        ("zh", "repost_vanished") => (
            format!("@{} 取消了一条转发", username),
            if detail.is_empty() { "转发已移除并保留在历史记录中。".to_string() } else { format!("来自 {} 的转发已移除，已保留记录。", detail) },
        ),
        ("de", "repost_vanished") => (
            format!("@{} hat einen Repost entfernt", username),
            if detail.is_empty() { "Ein Repost wurde entfernt und im Verlauf gesichert.".to_string() } else { format!("Repost von {} entfernt. Im Verlauf erhalten.", detail) },
        ),
        ("fr", "repost_vanished") => (
            format!("@{} a retiré un repost", username),
            if detail.is_empty() { "Un repost a été retiré et conservé dans l'historique.".to_string() } else { format!("Le repost de {} a été retiré. Conservé dans l'historique.", detail) },
        ),
        (_, "repost_vanished") => (
            format!("@{} repostu geri götürdü", username),
            if detail.is_empty() { "Repost profildən silindi və tarixçədə saxlanıldı.".to_string() } else { format!("{} repostu profildən silindi. Tarixçədə qorunub saxlanıldı.", detail) },
        ),

        ("en", "follower_gained") => (format!("@{} gained follower @{}", username, detail), "New follower detected.".to_string()),
        ("ru", "follower_gained") => (format!("Новый подписчик @{}: @{}", username, detail), "Зафиксирован новый подписчик.".to_string()),
        ("tr", "follower_gained") => (format!("@{} yeni takipçi: @{}", username, detail), "Yeni takipçi tespit edildi.".to_string()),
        ("es", "follower_gained") => (format!("@{} ganó seguidor @{}", username, detail), "Nuevo seguidor detectado.".to_string()),
        ("zh", "follower_gained") => (format!("@{} 新增粉丝 @{}", username, detail), "检测到新粉丝。".to_string()),
        ("de", "follower_gained") => (format!("@{} neuer Follower @{}", username, detail), "Neuer Follower erkannt.".to_string()),
        ("fr", "follower_gained") => (format!("@{} nouvel abonné @{}", username, detail), "Nouvel abonné détecté.".to_string()),
        (_, "follower_gained") => (format!("@{} yeni izləyici: @{}", username, detail), "Yeni izləyici qeydə alındı.".to_string()),

        ("en", "follower_lost") => (format!("@{} lost follower @{}", username, detail), "User unfollowed this profile.".to_string()),
        ("ru", "follower_lost") => (format!("Отписка от @{}: @{}", username, detail), "Пользователь отписался от профиля.".to_string()),
        ("tr", "follower_lost") => (format!("@{} takipçi kaybetti: @{}", username, detail), "Kullanıcı takipten çıktı.".to_string()),
        ("es", "follower_lost") => (format!("@{} perdió seguidor @{}", username, detail), "El usuario dejó de seguir este perfil.".to_string()),
        ("zh", "follower_lost") => (format!("@{} 流失粉丝 @{}", username, detail), "该用户已取消关注。".to_string()),
        ("de", "follower_lost") => (format!("@{} verlor Follower @{}", username, detail), "Nutzer folgt diesem Profil nicht mehr.".to_string()),
        ("fr", "follower_lost") => (format!("@{} a perdu l'abonné @{}", username, detail), "Cet utilisateur s'est désabonné.".to_string()),
        (_, "follower_lost") => (format!("@{} izləyici itirdi: @{}", username, detail), "İstifadəçi izləmədən çıxdı.".to_string()),

        ("en", "following_gained") => (format!("@{} followed @{}", username, detail), "Profile started following a new account.".to_string()),
        ("ru", "following_gained") => (format!("@{} подписался на @{}", username, detail), "Добавлена новая подписка.".to_string()),
        ("tr", "following_gained") => (format!("@{} takip etmeye başladı: @{}", username, detail), "Yeni takip edilen hesap kaydedildi.".to_string()),
        ("es", "following_gained") => (format!("@{} empezó a seguir a @{}", username, detail), "El perfil siguió una nueva cuenta.".to_string()),
        ("zh", "following_gained") => (format!("@{} 关注了 @{}", username, detail), "已记录新的关注账户。".to_string()),
        ("de", "following_gained") => (format!("@{} folgt jetzt @{}", username, detail), "Neues abonniertes Konto erfasst.".to_string()),
        ("fr", "following_gained") => (format!("@{} suit désormais @{}", username, detail), "Nouvel abonnement détecté.".to_string()),
        (_, "following_gained") => (format!("@{} izləməyə başladı: @{}", username, detail), "Yeni izlənilən hesab qeydə alındı.".to_string()),

        ("en", "following_lost") => (format!("@{} unfollowed @{}", username, detail), "Profile stopped following an account.".to_string()),
        ("ru", "following_lost") => (format!("@{} отписался от @{}", username, detail), "Подписка удалена.".to_string()),
        ("tr", "following_lost") => (format!("@{} takipten çıkardı: @{}", username, detail), "Takip edilen hesap çıkarıldı.".to_string()),
        ("es", "following_lost") => (format!("@{} dejó de seguir a @{}", username, detail), "El perfil dejó de seguir una cuenta.".to_string()),
        ("zh", "following_lost") => (format!("@{} 取消关注了 @{}", username, detail), "已移除关注账户。".to_string()),
        ("de", "following_lost") => (format!("@{} entfolgte @{}", username, detail), "Konto wird nicht mehr abonniert.".to_string()),
        ("fr", "following_lost") => (format!("@{} ne suit plus @{}", username, detail), "Abonnement retiré.".to_string()),
        (_, "following_lost") => (format!("@{} izləmədən çıxardı: @{}", username, detail), "İzlənilən hesab çıxarıldı.".to_string()),

        ("en", "story_added") => (format!("@{} posted a new story", username), if detail.is_empty() { "New story archived locally.".to_string() } else { detail.to_string() }),
        ("ru", "story_added") => (format!("@{} опубликовал историю", username), if detail.is_empty() { "Новая история сохранена в архив.".to_string() } else { detail.to_string() }),
        ("tr", "story_added") => (format!("@{} yeni hikaye paylaştı", username), if detail.is_empty() { "Yeni hikaye otomatik arşivlendi.".to_string() } else { detail.to_string() }),
        ("es", "story_added") => (format!("@{} publicó una nueva historia", username), if detail.is_empty() { "Nueva historia archivada localmente.".to_string() } else { detail.to_string() }),
        ("zh", "story_added") => (format!("@{} 发布了新快拍", username), if detail.is_empty() { "新快拍已自动本地归档。".to_string() } else { detail.to_string() }),
        ("de", "story_added") => (format!("@{} hat eine neue Story gepostet", username), if detail.is_empty() { "Neue Story lokal archiviert.".to_string() } else { detail.to_string() }),
        ("fr", "story_added") => (format!("@{} a publié une nouvelle story", username), if detail.is_empty() { "Nouvelle story archivée localement.".to_string() } else { detail.to_string() }),
        (_, "story_added") => (format!("@{} yeni hekayə paylaşdı", username), if detail.is_empty() { "Yeni hekayə avtomatik arxivləşdirildi.".to_string() } else { detail.to_string() }),

        ("en", "story_vanished") => (format!("@{} deleted a story", username), if detail.is_empty() { "Story was deleted before 24h expiry. Archive preserved.".to_string() } else { detail.to_string() }),
        ("ru", "story_vanished") => (format!("@{} удалил историю", username), if detail.is_empty() { "История удалена до истечения 24ч. Архив сохранен.".to_string() } else { detail.to_string() }),
        ("tr", "story_vanished") => (format!("@{} hikayeyi sildi", username), if detail.is_empty() { "Hikaye 24 saat dolmadan silindi. Arşiv korunuyor.".to_string() } else { detail.to_string() }),
        ("es", "story_vanished") => (format!("@{} eliminó una historia", username), if detail.is_empty() { "Historia eliminada antes de 24h. Archivo conservado.".to_string() } else { detail.to_string() }),
        ("zh", "story_vanished") => (format!("@{} 删除了快拍", username), if detail.is_empty() { "快拍在24小时前被删除，归档已保留。".to_string() } else { detail.to_string() }),
        ("de", "story_vanished") => (format!("@{} hat eine Story gelöscht", username), if detail.is_empty() { "Story vor Ablauf von 24h gelöscht. Archiv erhalten.".to_string() } else { detail.to_string() }),
        ("fr", "story_vanished") => (format!("@{} a supprimé une story", username), if detail.is_empty() { "Story supprimée avant 24h. Archive conservée.".to_string() } else { detail.to_string() }),
        (_, "story_vanished") => (format!("@{} hekayəni sildi", username), if detail.is_empty() { "Hekayə 24 saat dolmadan silindi. Arxiv qorunur.".to_string() } else { detail.to_string() }),

        ("en", "highlight_added") => (format!("@{} added highlight {}", username, detail), "Highlight cover and media archived locally.".to_string()),
        ("ru", "highlight_added") => (format!("@{} добавил актуальное {}", username, detail), "Актуальное сохранено в локальный архив.".to_string()),
        ("tr", "highlight_added") => (format!("@{} yeni öne çıkan ekledi: {}", username, detail), "Öne çıkan ve içindeki hikayeler arşivlendi.".to_string()),
        ("es", "highlight_added") => (format!("@{} añadió destacada {}", username, detail), "Portada y contenido archivados localmente.".to_string()),
        ("zh", "highlight_added") => (format!("@{} 添加了精选集 {}", username, detail), "精选集封面与内容已本地归档。".to_string()),
        ("de", "highlight_added") => (format!("@{} fügte Highlight {} hinzu", username, detail), "Highlight-Cover und Medien lokal archiviert.".to_string()),
        ("fr", "highlight_added") => (format!("@{} a ajouté à la une {}", username, detail), "Couverture et médias archivés localement.".to_string()),
        (_, "highlight_added") => (format!("@{} yeni highlight əlavə etdi: {}", username, detail), "Highlight və daxilindəki hekayələr arxivləşdirildi.".to_string()),

        ("en", "highlight_vanished") => (format!("@{} removed highlight {}", username, detail), "Archived highlight copy remains preserved locally.".to_string()),
        ("ru", "highlight_vanished") => (format!("@{} удалил актуальное {}", username, detail), "Архивная копия актуального сохранена.".to_string()),
        ("tr", "highlight_vanished") => (format!("@{} öne çıkanı sildi: {}", username, detail), "Silinen öne çıkan kopyası arşivde korunuyor.".to_string()),
        ("es", "highlight_vanished") => (format!("@{} eliminó destacada {}", username, detail), "La copia archivada se conserva localmente.".to_string()),
        ("zh", "highlight_vanished") => (format!("@{} 删除了精选集 {}", username, detail), "本地归档副本已保留。".to_string()),
        ("de", "highlight_vanished") => (format!("@{} entfernte Highlight {}", username, detail), "Archivierte Kopie bleibt lokal erhalten.".to_string()),
        ("fr", "highlight_vanished") => (format!("@{} a supprimé à la une {}", username, detail), "La copie archivée reste conservée localement.".to_string()),
        (_, "highlight_vanished") => (format!("@{} highlight sildi: {}", username, detail), "Silinmiş highlight nüsxəsi arxivdə qorunur.".to_string()),

        ("en", "bio_change") => (format!("@{} updated bio", username), if detail.is_empty() { "Profile biography changed.".to_string() } else { detail.to_string() }),
        ("ru", "bio_change") => (format!("@{} обновил био", username), if detail.is_empty() { "Описание профиля изменилось.".to_string() } else { detail.to_string() }),
        ("tr", "bio_change") => (format!("@{} biyografiyi güncelledi", username), if detail.is_empty() { "Profil biyografisi değişti.".to_string() } else { detail.to_string() }),
        ("es", "bio_change") => (format!("@{} actualizó su biografía", username), if detail.is_empty() { "La biografía del perfil cambió.".to_string() } else { detail.to_string() }),
        ("zh", "bio_change") => (format!("@{} 更新了简介", username), if detail.is_empty() { "个人简介已更新。".to_string() } else { detail.to_string() }),
        ("de", "bio_change") => (format!("@{} hat die Bio geändert", username), if detail.is_empty() { "Profilbeschreibung wurde aktualisiert.".to_string() } else { detail.to_string() }),
        ("fr", "bio_change") => (format!("@{} a modifié sa bio", username), if detail.is_empty() { "La biographie du profil a changé.".to_string() } else { detail.to_string() }),
        (_, "bio_change") => (format!("@{} biosunu yenilədi", username), if detail.is_empty() { "Profil biosu dəyişdi.".to_string() } else { detail.to_string() }),

        ("en", "full_name_change") => (format!("@{} changed display name", username), if detail.is_empty() { "Profile display name updated.".to_string() } else { detail.to_string() }),
        ("ru", "full_name_change") => (format!("@{} изменил имя", username), if detail.is_empty() { "Имя профиля обновлено.".to_string() } else { detail.to_string() }),
        ("tr", "full_name_change") => (format!("@{} adını değiştirdi", username), if detail.is_empty() { "Profil adı güncellendi.".to_string() } else { detail.to_string() }),
        ("es", "full_name_change") => (format!("@{} cambió su nombre", username), if detail.is_empty() { "Nombre del perfil actualizado.".to_string() } else { detail.to_string() }),
        ("zh", "full_name_change") => (format!("@{} 更改了昵称", username), if detail.is_empty() { "个人名称已更新。".to_string() } else { detail.to_string() }),
        ("de", "full_name_change") => (format!("@{} hat den Namen geändert", username), if detail.is_empty() { "Profilname wurde aktualisiert.".to_string() } else { detail.to_string() }),
        ("fr", "full_name_change") => (format!("@{} a changé son nom", username), if detail.is_empty() { "Nom du profil mis à jour.".to_string() } else { detail.to_string() }),
        (_, "full_name_change") => (format!("@{} adını dəyişdi", username), if detail.is_empty() { "Profil adı yeniləndi.".to_string() } else { detail.to_string() }),

        ("en", "username_change") => (format!("@{} changed username", username), if detail.is_empty() { "Account handle was renamed.".to_string() } else { detail.to_string() }),
        ("ru", "username_change") => (format!("@{} сменил юзернейм", username), if detail.is_empty() { "Имя пользователя изменилось.".to_string() } else { detail.to_string() }),
        ("tr", "username_change") => (format!("@{} kullanıcı adını değiştirdi", username), if detail.is_empty() { "Hesap kullanıcı adı yenilendi.".to_string() } else { detail.to_string() }),
        ("es", "username_change") => (format!("@{} cambió su usuario", username), if detail.is_empty() { "Se cambió el nombre de usuario.".to_string() } else { detail.to_string() }),
        ("zh", "username_change") => (format!("@{} 更改了用户名", username), if detail.is_empty() { "账号用户名已变更。".to_string() } else { detail.to_string() }),
        ("de", "username_change") => (format!("@{} hat den Benutzernamen geändert", username), if detail.is_empty() { "Benutzername wurde geändert.".to_string() } else { detail.to_string() }),
        ("fr", "username_change") => (format!("@{} a changé de nom d'utilisateur", username), if detail.is_empty() { "L'identifiant du compte a changé.".to_string() } else { detail.to_string() }),
        (_, "username_change") => (format!("@{} istifadəçi adını dəyişdi", username), if detail.is_empty() { "Hesabın istifadəçi adı dəyişdirildi.".to_string() } else { detail.to_string() }),

        ("en", "following_change") => (format!("@{} following changed ({})", username, detail), "Following count update recorded.".to_string()),
        ("ru", "following_change") => (format!("@{} подписки изменились ({})", username, detail), "Изменение числа подписок зафиксировано.".to_string()),
        ("tr", "following_change") => (format!("@{} takip edilen sayısı değişti ({})", username, detail), "Takip edilen değişikliği kaydedildi.".to_string()),
        ("es", "following_change") => (format!("@{} seguidos cambiaron ({})", username, detail), "Actualización de seguidos registrada.".to_string()),
        ("zh", "following_change") => (format!("@{} 关注数变化 ({})", username, detail), "已记录关注数变化。".to_string()),
        ("de", "following_change") => (format!("@{} Gefolgt geändert ({})", username, detail), "Änderung der gefolgten Konten erfasst.".to_string()),
        ("fr", "following_change") => (format!("@{} abonnements modifiés ({})", username, detail), "Variation des abonnements enregistrée.".to_string()),
        (_, "following_change") => (format!("@{} izlədikləri dəyişdi ({})", username, detail), "İzlənilən sayı dəyişikliyi qeydə alındı.".to_string()),

        ("en", "post_added") => (format!("@{} shared a new post", username), if detail.is_empty() { "New post archived locally.".to_string() } else { detail.to_string() }),
        ("ru", "post_added") => (format!("@{} опубликовал новый пост", username), if detail.is_empty() { "Новая публикация сохранена в архив.".to_string() } else { detail.to_string() }),
        ("tr", "post_added") => (format!("@{} yeni gönderi paylaştı", username), if detail.is_empty() { "Yeni gönderi otomatik arşivlendi.".to_string() } else { detail.to_string() }),
        ("es", "post_added") => (format!("@{} publicó un nuevo post", username), if detail.is_empty() { "Nueva publicación archivada localmente.".to_string() } else { detail.to_string() }),
        ("zh", "post_added") => (format!("@{} 发布了新帖子", username), if detail.is_empty() { "新帖子已自动本地归档。".to_string() } else { detail.to_string() }),
        ("de", "post_added") => (format!("@{} hat einen neuen Beitrag geteilt", username), if detail.is_empty() { "Neuer Beitrag lokal archiviert.".to_string() } else { detail.to_string() }),
        ("fr", "post_added") => (format!("@{} a publié un nouveau post", username), if detail.is_empty() { "Nouvelle publication archivée localement.".to_string() } else { detail.to_string() }),
        (_, "post_added") => (format!("@{} yeni paylaşım etdi", username), if detail.is_empty() { "Yeni paylaşım avtomatik arxivləşdirildi.".to_string() } else { detail.to_string() }),

        ("en", "post_count_change") => (format!("@{} posts changed ({})", username, detail), "Timeline post count updated.".to_string()),
        ("ru", "post_count_change") => (format!("@{} публикации изменились ({})", username, detail), "Количество публикаций обновлено.".to_string()),
        ("tr", "post_count_change") => (format!("@{} gönderi sayısı değişti ({})", username, detail), "Profil gönderi sayısı güncellendi.".to_string()),
        ("es", "post_count_change") => (format!("@{} publicaciones cambiaron ({})", username, detail), "Número de publicaciones actualizado.".to_string()),
        ("zh", "post_count_change") => (format!("@{} 帖子数变化 ({})", username, detail), "主页帖子数已更新。".to_string()),
        ("de", "post_count_change") => (format!("@{} Beiträge geändert ({})", username, detail), "Beitragsanzahl aktualisiert.".to_string()),
        ("fr", "post_count_change") => (format!("@{} publications modifiées ({})", username, detail), "Nombre de publications mis à jour.".to_string()),
        (_, _) => (format!("@{} paylaşım sayı dəyişdi ({})", username, detail), "Profil paylaşım sayı yeniləndi.".to_string()),
    }
}

fn dhash_hamming(a: &str, b: &str) -> Option<u32> {
    let ha = a.strip_prefix("dhash:")?;
    let hb = b.strip_prefix("dhash:")?;
    let va = u64::from_str_radix(ha, 16).ok()?;
    let vb = u64::from_str_radix(hb, 16).ok()?;
    Some((va ^ vb).count_ones())
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DetectedChange {
    pub event_type: String,
    pub old_value: String,
    pub new_value: String,
}

pub fn detect_changes(old: &Target, new: &ProfileSnapshot) -> Vec<DetectedChange> {
    let mut changes = Vec::new();

    // First-ever check or completely unhydrated placeholder target: hydrate silently without bogus events
    let old_unhydrated = old.last_checked_at.is_none()
        || (old.followers_count == 0
            && old.following_count == 0
            && old.media_count == 0
            && old.full_name.trim().is_empty()
            && old.biography.trim().is_empty());
    if old_unhydrated {
        return changes;
    }

    let is_minimal_fallback = new.id.starts_with("usr_");
    let old_was_fallback = old.id.starts_with("usr_");

    if old.is_private != new.is_private && !is_minimal_fallback {
        changes.push(DetectedChange {
            event_type: "privacy_change".to_string(),
            old_value: old.is_private.to_string(),
            new_value: new.is_private.to_string(),
        });
    }

    let old_user_norm = old.username.trim();
    let new_user_norm = new.username.trim();
    if !old_user_norm.is_empty()
        && !new_user_norm.is_empty()
        && !old_user_norm.eq_ignore_ascii_case(new_user_norm)
    {
        changes.push(DetectedChange {
            event_type: "username_change".to_string(),
            old_value: old.username.clone(),
            new_value: new.username.clone(),
        });
    }

    let old_name = old.full_name.trim();
    let new_name = new.full_name.trim();
    if !old_name.is_empty()
        && old_name != new_name
        && (!new_name.is_empty() || !is_minimal_fallback)
    {
        changes.push(DetectedChange {
            event_type: "full_name_change".to_string(),
            old_value: old_name.to_string(),
            new_value: new_name.to_string(),
        });
    }

    let old_bio = old.biography.replace("\r\n", "\n");
    let new_bio = new.biography.replace("\r\n", "\n");
    let old_bio_trim = old_bio.trim();
    let new_bio_trim = new_bio.trim();
    let bio_hydrating_from_incomplete = old_bio_trim.is_empty()
        && (old_was_fallback || old_name.is_empty() || old.profile_pic_path.is_none());
    if old_bio_trim != new_bio_trim
        && !bio_hydrating_from_incomplete
        && !(is_minimal_fallback && new_bio_trim.is_empty())
    {
        changes.push(DetectedChange {
            event_type: "bio_change".to_string(),
            old_value: old_bio_trim.to_string(),
            new_value: new_bio_trim.to_string(),
        });
    }

    if old.media_count > 0
        && new.media_count > 0
        && old.media_count != new.media_count
        && !is_minimal_fallback
    {
        changes.push(DetectedChange {
            event_type: "post_count_change".to_string(),
            old_value: old.media_count.to_string(),
            new_value: new.media_count.to_string(),
        });
    }

    if !is_minimal_fallback
        && old.followers_count > 0
        && new.followers_count > 0
        && old.followers_count != new.followers_count
    {
        changes.push(DetectedChange {
            event_type: "followers_change".to_string(),
            old_value: old.followers_count.to_string(),
            new_value: new.followers_count.to_string(),
        });
    }

    if !is_minimal_fallback
        && old.following_count > 0
        && new.following_count > 0
        && old.following_count != new.following_count
    {
        changes.push(DetectedChange {
            event_type: "following_change".to_string(),
            old_value: old.following_count.to_string(),
            new_value: new.following_count.to_string(),
        });
    }

    // Visual perceptual hash check for avatar (immune to CDN URL rotation / JPEG re-encoding)
    let avatar_truly_changed = match (&old.avatar_hash, &new.avatar_hash) {
        (Some(oh), Some(nh)) if oh != nh => {
            if let Some(dist) = dhash_hamming(oh, nh) {
                dist > 8
            } else if oh.starts_with("dhash:") != nh.starts_with("dhash:") {
                // One-time migration from legacy SHA-256 to dHash: do not fire a false positive
                false
            } else {
                true
            }
        }
        _ => false,
    };

    if avatar_truly_changed {
        changes.push(DetectedChange {
            event_type: "avatar_change".to_string(),
            old_value: old.profile_pic_path.clone().or_else(|| old.avatar_hash.clone()).unwrap_or_default(),
            new_value: new.profile_pic_path.clone().or_else(|| new.avatar_hash.clone()).unwrap_or_default(),
        });
    }

    changes
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MetricKind {
    Followers,
    Following,
    Media,
}

impl MetricKind {
    fn key_suffix(self) -> &'static str {
        match self {
            Self::Followers => "followers",
            Self::Following => "following",
            Self::Media => "media",
        }
    }
}

pub fn required_confirmations_for_metric(kind: MetricKind, old_val: i64, new_val: i64) -> Option<u32> {
    if old_val <= 0 || new_val == old_val {
        return None;
    }
    let delta = (new_val - old_val).abs();
    match kind {
        MetricKind::Followers => {
            if new_val <= 0 || (old_val >= 100 && new_val * 2 < old_val) {
                return Some(3);
            }
            if old_val >= 100 && ((delta >= 25 && delta * 100 >= old_val * 5) || delta >= 150) {
                return Some(2);
            }
            None
        }
        MetricKind::Following => {
            if (new_val <= 0 && old_val >= 5) || (old_val >= 10 && new_val * 2 < old_val) {
                return Some(3);
            }
            if old_val >= 20 && delta >= 20 {
                return Some(2);
            }
            None
        }
        MetricKind::Media => {
            if new_val <= 0 && old_val >= 2 {
                return Some(3);
            }
            if old_val >= 2 && new_val < old_val {
                return Some(2);
            }
            None
        }
    }
}

pub fn stabilize_metric_value(
    pending_map: &mut std::collections::HashMap<String, (i64, u32)>,
    key: &str,
    old_val: i64,
    new_val: i64,
    kind: MetricKind,
) -> (i64, bool) {
    let Some(required) = required_confirmations_for_metric(kind, old_val, new_val) else {
        pending_map.remove(key);
        return (new_val, false);
    };

    let matches_previous = |prev_candidate: i64| -> bool {
        if new_val == 0 && prev_candidate == 0 {
            return true;
        }
        if (prev_candidate - old_val).signum() != (new_val - old_val).signum() {
            return false;
        }
        let tolerance = (prev_candidate.abs() * 15 / 100).max(20);
        (new_val - prev_candidate).abs() <= tolerance
    };

    let hits = match pending_map.get(key).copied() {
        Some((prev_cand, prev_hits)) if matches_previous(prev_cand) => prev_hits.saturating_add(1),
        _ => 1,
    };

    if hits >= required {
        pending_map.remove(key);
        (new_val, false)
    } else {
        pending_map.insert(key.to_string(), (new_val, hits));
        (old_val, true)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum PostLiveStatus {
    Alive,
    ConfirmedDeleted,
    Inconclusive,
}

#[derive(Clone)]
pub struct Scheduler {
    pub db: Database,
    pub notify: Arc<Notifier>,
    pub worker: Arc<WorkerBridge>,
    pub downloads: Arc<DownloadManager>,
    pub events_tx: broadcast::Sender<String>,
    pub repost_miss_streaks: Arc<std::sync::Mutex<std::collections::HashMap<String, u32>>>,
    pending_metrics: Arc<std::sync::Mutex<std::collections::HashMap<String, (i64, u32)>>>,
    post_vanish_strikes: Arc<std::sync::Mutex<std::collections::HashMap<String, u32>>>,
}

impl Scheduler {
    pub fn new(
        db: Database,
        notify: Arc<Notifier>,
        worker: Arc<WorkerBridge>,
    ) -> (Self, broadcast::Receiver<String>) {
        let (tx, rx) = broadcast::channel(200);
        let downloads = DownloadManager::new(db.clone(), Arc::clone(&worker), tx.clone());
        (
            Self {
                db,
                notify,
                worker,
                downloads,
                events_tx: tx,
                repost_miss_streaks: Arc::new(std::sync::Mutex::new(std::collections::HashMap::new())),
                pending_metrics: Arc::new(std::sync::Mutex::new(std::collections::HashMap::new())),
                post_vanish_strikes: Arc::new(std::sync::Mutex::new(std::collections::HashMap::new())),
            },
            rx,
        )
    }

    pub fn clear_target_backoff(&self, target_id: &str) {
        let prefix = format!("{}:", target_id);
        if let Ok(mut streaks) = self.repost_miss_streaks.lock() {
            streaks.retain(|k, _| !k.starts_with(&prefix) && k != target_id);
        }
        if let Ok(mut metrics) = self.pending_metrics.lock() {
            metrics.retain(|k, _| !k.starts_with(&prefix));
        }
        if let Ok(mut vanish) = self.post_vanish_strikes.lock() {
            vanish.retain(|k, _| !k.starts_with(&prefix));
        }
    }

    fn stabilize_snapshot(&self, target: &Target, snapshot: &mut ProfileSnapshot) {
        if target.last_checked_at.is_none() {
            return;
        }
        let mut guard = self
            .pending_metrics
            .lock()
            .unwrap_or_else(|e| e.into_inner());

        let metrics: [(MetricKind, i64, &mut i64); 3] = [
            (MetricKind::Followers, target.followers_count, &mut snapshot.followers_count),
            (MetricKind::Following, target.following_count, &mut snapshot.following_count),
            (MetricKind::Media, target.media_count, &mut snapshot.media_count),
        ];

        for (kind, old_val, slot) in metrics {
            let raw_val = *slot;
            let key = format!("{}:{}", target.id, kind.key_suffix());
            let (stabilized, held) = stabilize_metric_value(&mut guard, &key, old_val, raw_val, kind);
            if held {
                info!(
                    "Metric guard(@{}) {}: {} -> {} held pending confirmation",
                    target.username,
                    kind.key_suffix(),
                    old_val,
                    raw_val
                );
                *slot = stabilized;
            }
        }
    }

    fn is_gateway_operational_for(&self, target_policy: &str, feature: &str) -> bool {
        let norm_policy = target_policy.trim().to_ascii_lowercase();
        let global_mode = self
            .db
            .get_setting("relay_api_mode")
            .ok()
            .flatten()
            .unwrap_or_else(|| "fallback".to_string())
            .trim()
            .to_ascii_lowercase();
        let effective_mode = match norm_policy.as_str() {
            "off" | "disabled" => "off",
            "fallback" => "fallback",
            "priority" | "primary" => "priority",
            _ => global_mode.as_str(),
        };
        if effective_mode == "off" {
            return false;
        }
        let feat_key = format!("relay_feat_{}", feature);
        let feat_enabled = self
            .db
            .get_setting(&feat_key)
            .ok()
            .flatten()
            .map(|v| !v.eq_ignore_ascii_case("false") && v != "0")
            .unwrap_or(true);
        if !feat_enabled {
            return false;
        }
        if let Ok(Some(raw_keys)) = self.db.get_setting("relay_api_keys_json") {
            if let Ok(arr) = serde_json::from_str::<Vec<serde_json::Value>>(&raw_keys) {
                let now_ts = Utc::now().timestamp();
                let has_active = arr.iter().any(|slot| {
                    let enabled = slot.get("enabled").and_then(|v| v.as_bool()).unwrap_or(true);
                    let exhausted = slot.get("exhausted").and_then(|v| v.as_bool()).unwrap_or(false);
                    let cooldown = slot.get("cooldown_until").and_then(|v| v.as_i64()).unwrap_or(0);
                    let key_ok = slot
                        .get("key")
                        .and_then(|v| v.as_str())
                        .map(|k| !k.trim().is_empty())
                        .unwrap_or(false);
                    enabled && !exhausted && cooldown <= now_ts && key_ok
                });
                if has_active {
                    return true;
                }
            }
        }
        self.db
            .get_setting("relay_api_key")
            .ok()
            .flatten()
            .map(|k| !k.trim().is_empty())
            .unwrap_or(false)
    }

    pub async fn check_target(&self, target: &Target) -> Result<()> {
        info!("Checking target: @{}", target.username);

        let sess_owned = crate::api::targets::resolve_target_session_file(target);
        let session_path = sess_owned.as_deref();
        let gw_policy = Some(target.api_gateway_policy.as_str());

        let mut snapshot = match self
            .worker
            .check_profile(&target.username, session_path, gw_policy)
            .await
        {
            Ok(s) => s,
            Err(e) => {
                error!("Failed to check @{}: {}", target.username, e);
                return Err(e);
            }
        };

        self.stabilize_snapshot(target, &mut snapshot);

        let changes = detect_changes(target, &snapshot);
        let mut target_updated = target.clone();
        target_updated.last_checked_at = Some(Utc::now());

        for c in &changes {
            info!(
                "Change detected for @{}: {} ({} -> {})",
                target.username, c.event_type, c.old_value, c.new_value
            );
            self.db
                .log_change(&target.id, &c.event_type, &c.old_value, &c.new_value)?;

            let event_msg = serde_json::json!({
                "type": "change_detected",
                "target_id": target.id,
                "username": target.username,
                "event": c.event_type,
                "old": c.old_value,
                "new": c.new_value
            });
            let _ = self.events_tx.send(event_msg.to_string());
        }

        let notif_lang = self
            .db
            .get_setting("notification_language")
            .ok()
            .flatten()
            .unwrap_or_else(|| "en".to_string());

        // Record follower / following / media count time-series snapshot
        if snapshot.followers_count > 0 || snapshot.following_count > 0 || snapshot.media_count > 0 {
            let eff_followers = if snapshot.followers_count > 0 { snapshot.followers_count } else { target.followers_count };
            let eff_following = if snapshot.following_count > 0 { snapshot.following_count } else { target.following_count };
            let eff_media = if snapshot.media_count > 0 { snapshot.media_count } else { target.media_count };
            let _ = self.db.record_follower_history(&target.id, eff_followers, eff_following, eff_media);
        }

        // State transitions
        let account_opened = target.is_private && !snapshot.is_private;
        let account_closed = !target.is_private && snapshot.is_private;
        let mut archive_triggered = false;

        if account_opened {
            target_updated.last_status_change_at = Some(Utc::now());
            let (title, body) = format_notification(&notif_lang, "account_opened", &target.username, "");
            self.notify.send_event(&target.id, &target.username, "account_opened", &title, &body, true).await?;
            let _ = self.trigger_full_archive(&target.username, &target.id, session_path, gw_policy).await;
            let _ = self.sync_target_reposts(&target_updated, true).await;
            archive_triggered = true;
        } else if account_closed {
            target_updated.last_status_change_at = Some(Utc::now());
            let (title, body) = format_notification(&notif_lang, "account_closed", &target.username, "");
            self.notify.send_event(&target.id, &target.username, "account_closed", &title, &body, false).await?;
        } else if snapshot.is_private && snapshot.followed_by_viewer {
            let _ = self.trigger_full_archive(&target.username, &target.id, session_path, gw_policy).await;
            let _ = self.sync_target_reposts(&target_updated, false).await;
            archive_triggered = true;
        }

        let has_avatar_change = changes.iter().any(|c| c.event_type == "avatar_change");
        if has_avatar_change {
            let (title, body) = format_notification(&notif_lang, "avatar_change", &target.username, "");
            let _ = self
                .notify
                .send_event_with_media(
                    &target.id,
                    &target.username,
                    "avatar_change",
                    &title,
                    &body,
                    false,
                    target_updated.profile_pic_path.as_deref(),
                    Some("avatar"),
                    target_updated.avatar_hash.as_deref(),
                )
                .await;
        }

        if let Some(bc) = changes.iter().find(|c| c.event_type == "bio_change") {
            let snippet: String = bc.new_value.replace('\n', " ").chars().take(120).collect();
            let (title, body) = format_notification(&notif_lang, "bio_change", &target.username, snippet.trim());
            let _ = self.notify.send_event(&target.id, &target.username, "bio_change", &title, &body, false).await;
        }

        if let Some(nc) = changes.iter().find(|c| c.event_type == "full_name_change") {
            let detail = format!("{} → {}", nc.old_value, nc.new_value);
            let (title, body) = format_notification(&notif_lang, "full_name_change", &target.username, &detail);
            let _ = self.notify.send_event(&target.id, &target.username, "full_name_change", &title, &body, false).await;
        }

        if let Some(uc) = changes.iter().find(|c| c.event_type == "username_change") {
            let detail = format!("@{} → @{}", uc.old_value, uc.new_value);
            let (title, body) = format_notification(&notif_lang, "username_change", &target.username, &detail);
            let _ = self.notify.send_event(&target.id, &target.username, "username_change", &title, &body, true).await;
        }

        if let Some(fgc) = changes.iter().find(|c| c.event_type == "following_change") {
            let old_n = fgc.old_value.parse::<i64>().unwrap_or(0);
            let new_n = fgc.new_value.parse::<i64>().unwrap_or(0);
            let diff = new_n - old_n;
            let detail = if diff > 0 { format!("+{}", diff) } else { diff.to_string() };
            let (title, body) = format_notification(&notif_lang, "following_change", &target.username, &detail);
            let _ = self.notify.send_event(&target.id, &target.username, "following_change", &title, &body, false).await;
        }

        if let Some(fc) = changes.iter().find(|c| c.event_type == "followers_change") {
            let old_n = fc.old_value.parse::<i64>().unwrap_or(0);
            let new_n = fc.new_value.parse::<i64>().unwrap_or(0);
            let policy = self.resolve_pool_policy(&target.id);
            let pool_state_key = format!("target_pool_state:{}", target.id);
            let pool_state: crate::pool::PoolMetricState = self
                .db
                .get_setting(&pool_state_key)
                .ok()
                .flatten()
                .and_then(|raw| serde_json::from_str(&raw).ok())
                .unwrap_or_default();
            let now_ms = Utc::now().timestamp_millis();
            let eval = crate::pool::evaluate_change(&pool_state, old_n, new_n, &policy, now_ms);
            if let Ok(serialized) = serde_json::to_string(&eval.updated_state) {
                let _ = self.db.set_setting(&pool_state_key, &serialized);
            }
            if eval.should_dispatch_notification {
                let diff = if eval.net_delta != 0 { eval.net_delta } else { new_n - old_n };
                let detail = if diff > 0 { format!("+{}", diff) } else { diff.to_string() };
                let ev_type = if eval.action == crate::pool::PoolAction::FlushSpike {
                    "follower_spike"
                } else {
                    "followers_change"
                };
                let (title, body) = format_notification(&notif_lang, "followers_change", &target.username, &detail);
                let high_prio = eval.action == crate::pool::PoolAction::FlushSpike;
                let _ = self.notify.send_event(&target.id, &target.username, ev_type, &title, &body, high_prio).await;
            }
        }

        let post_count_grew = snapshot.media_count > target.media_count;
        let post_count_dropped = snapshot.media_count > 0 && snapshot.media_count < target.media_count;
        let story_grew = snapshot.latest_story_at > target.latest_story_at && snapshot.latest_story_at > 0;
        let followers_changed = target.followers_count > 0 && snapshot.followers_count > 0 && target.followers_count != snapshot.followers_count;
        let following_changed = target.following_count > 0 && snapshot.following_count > 0 && target.following_count != snapshot.following_count;
        if let Some(pc) = changes.iter().find(|c| c.event_type == "post_count_change") {
            let old_n = pc.old_value.parse::<i64>().unwrap_or(0);
            let new_n = pc.new_value.parse::<i64>().unwrap_or(0);
            let diff = new_n - old_n;
            let detail = if diff > 0 { format!("+{}", diff) } else { diff.to_string() };
            let (title, body) = format_notification(&notif_lang, "post_count_change", &target.username, &detail);
            let _ = self.notify.send_event(&target.id, &target.username, "post_count_change", &title, &body, false).await;
        }

        let is_minimal_fallback = snapshot.id.starts_with("usr_");
        target_updated.username = snapshot.username;
        if !snapshot.full_name.is_empty() || !is_minimal_fallback {
            target_updated.full_name = snapshot.full_name;
        }
        if !snapshot.biography.is_empty() || !is_minimal_fallback {
            target_updated.biography = snapshot.biography;
        }
        target_updated.is_private = snapshot.is_private;
        target_updated.followed_by_viewer = snapshot.followed_by_viewer;
        target_updated.media_count = if snapshot.media_count > 0 { snapshot.media_count } else { target_updated.media_count };
        target_updated.followers_count = if snapshot.followers_count > 0 { snapshot.followers_count } else { target_updated.followers_count };
        target_updated.following_count = if snapshot.following_count > 0 { snapshot.following_count } else { target_updated.following_count };
        target_updated.latest_story_at = if snapshot.latest_story_at > 0 { snapshot.latest_story_at } else { target_updated.latest_story_at };
        target_updated.profile_pic_path = snapshot
            .profile_pic_path
            .clone()
            .or(target_updated.profile_pic_path);
        target_updated.avatar_hash = snapshot.avatar_hash.clone().or(target_updated.avatar_hash);
        target_updated.profile_hash = snapshot.profile_hash.clone().or(target_updated.profile_hash);

        // Ensure the target's own `archives/<target.id>/profile/` directory always holds the archived avatar
        // (covers ID mismatch between usr_<handle> and numeric pk, as well as Python CDN fetch fallback).
        if let Some(ensured_rel) = self
            .ensure_target_avatar_archived(
                &target_updated.id,
                target_updated.profile_pic_path.as_deref(),
                &snapshot.profile_pic_url,
            )
            .await
        {
            target_updated.profile_pic_path = Some(ensured_rel);
        }

        self.db.update_target_profile(&target_updated)?;

        // Backfill posts, stories & highlights for public accounts when archive is incomplete or new content appeared
        if !archive_triggered && (!target_updated.is_private || target_updated.followed_by_viewer) {
            let local_post_count = self
                .db
                .list_media_by_target(&target_updated.id, None)
                .map(|m| {
                    m.iter()
                        .filter(|x| x.media_type == "post" || x.media_type == "reel")
                        .count() as i64
                })
                .unwrap_or(0);
            let max_limit = self
                .db
                .get_setting("max_posts_sync_limit")
                .ok()
                .flatten()
                .and_then(|v| v.parse::<i64>().ok())
                .unwrap_or(50);
            let expected_target_posts = if max_limit > 0 {
                target_updated.media_count.min(max_limit)
            } else {
                target_updated.media_count
            };
            let story_sync_key = format!("last_story_hl_sync:{}", target_updated.id);
            let last_story_sync_ts = self
                .db
                .get_setting(&story_sync_key)
                .ok()
                .flatten()
                .and_then(|v| v.parse::<i64>().ok())
                .unwrap_or(0);
            let now_ts = Utc::now().timestamp();
            let story_sync_due = now_ts - last_story_sync_ts >= 300;
            let needs_backfill = (expected_target_posts > 0 && local_post_count == 0)
                || post_count_grew
                || post_count_dropped
                || story_grew
                || story_sync_due;
            if needs_backfill {
                let _ = self.db.set_setting(&story_sync_key, &now_ts.to_string());
                let _ = self
                    .trigger_full_archive(&target_updated.username, &target_updated.id, session_path, gw_policy)
                    .await;
            }
            // Metadata-only periodic repost indexing (throttled internally to 30m)
            let _ = self.sync_target_reposts(&target_updated, false).await;
        }

        // Sync followers & following lists when session OR gateway audience is operational
        let can_sync_audience = session_path.is_some()
            || self.is_gateway_operational_for(&target_updated.api_gateway_policy, "audience");
        if can_sync_audience && (!target_updated.is_private || target_updated.followed_by_viewer) {
            let local_followers = self
                .db
                .list_relationships(&target_updated.id, "followers")
                .map(|v| v.len())
                .unwrap_or(0);
            let local_following = self
                .db
                .list_relationships(&target_updated.id, "following")
                .map(|v| v.len())
                .unwrap_or(0);
            if followers_changed
                || following_changed
                || (target_updated.followers_count > 0 && local_followers == 0)
                || (target_updated.following_count > 0 && local_following == 0)
            {
                let _ = self
                    .sync_relationships(&target_updated.id, &target_updated.username, session_path, gw_policy)
                    .await;
            }
        }
        Ok(())
    }

    fn build_shielded_http_client(
        &self,
        scope: &str,
        timeout_secs: u64,
        follow_redirects: bool,
    ) -> Option<reqwest::Client> {
        let mut builder = reqwest::Client::builder()
            .timeout(Duration::from_secs(timeout_secs))
            .no_proxy()
            .user_agent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
        if !follow_redirects {
            builder = builder.redirect(reqwest::redirect::Policy::none());
        }
        if let Some(ref shield) = self.worker.network_shield {
            match shield.effective_route_uri(scope) {
                Ok(Some(proxy_uri)) => {
                    builder = builder.proxy(reqwest::Proxy::all(&proxy_uri).ok()?);
                }
                Ok(None) => {}
                Err(_) => return None,
            }
        }
        builder.build().ok()
    }

    async fn ensure_target_avatar_archived(
        &self,
        target_id: &str,
        snapshot_rel_path: Option<&str>,
        profile_pic_url: &str,
    ) -> Option<String> {
        let safe_id = crate::vault::sanitize_id(target_id);
        let profile_dir = crate::vault::target_dir(target_id).join("profile");
        crate::vault::ensure_private_dir(&profile_dir);

        let has_existing_avatar = std::fs::read_dir(&profile_dir)
            .ok()
            .map(|rd| {
                rd.flatten().any(|e| {
                    let n = e.file_name().to_string_lossy().to_string();
                    n.starts_with("avatar_") && n.ends_with(".jpg")
                })
            })
            .unwrap_or(false);

        if let Some(rel) = snapshot_rel_path {
            let expected_prefix = format!("archives/{}/profile/", safe_id);
            if !rel.starts_with(&expected_prefix) {
                if let Some(src_fs) = crate::vault::resolve_archive_path(rel) {
                    if src_fs.is_file() {
                        let fname = src_fs
                            .file_name()
                            .and_then(|s| s.to_str())
                            .filter(|s| s.starts_with("avatar_") && s.ends_with(".jpg"))
                            .map(|s| s.to_string())
                            .unwrap_or_else(|| {
                                format!("avatar_{}.jpg", Utc::now().format("%Y-%m-%d_%H-%M-%S"))
                            });
                        let dest = profile_dir.join(&fname);
                        let cur = profile_dir.join("avatar_current.jpg");
                        if std::fs::copy(&src_fs, &dest).is_ok() {
                            let _ = std::fs::copy(&src_fs, &cur);
                            return Some(format!("archives/{}/profile/{}", safe_id, fname));
                        }
                    }
                }
            } else if has_existing_avatar {
                return Some(rel.to_string());
            }
        }

        if has_existing_avatar {
            return snapshot_rel_path.map(|s| s.to_string());
        }

        let clean_url = profile_pic_url.trim();
        if !clean_url.starts_with("https://") && !clean_url.starts_with("http://") {
            return None;
        }
        let client = self.build_shielded_http_client("media_downloads", 15, true)?;
        let resp = client.get(clean_url).send().await.ok()?;
        if !resp.status().is_success() {
            return None;
        }
        let bytes = resp.bytes().await.ok()?;
        if bytes.len() < 128 {
            return None;
        }
        let fname = format!("avatar_{}.jpg", Utc::now().format("%Y-%m-%d_%H-%M-%S"));
        let hist_path = profile_dir.join(&fname);
        let cur_path = profile_dir.join("avatar_current.jpg");
        if std::fs::write(&hist_path, &bytes).is_ok() {
            let _ = std::fs::write(&cur_path, &bytes);
            crate::api::dev_logs::push_dev_log(
                "I",
                "Avatar",
                &format!("Archived profile photo fallback for {} ({} bytes)", safe_id, bytes.len()),
            );
            return Some(format!("archives/{}/profile/{}", safe_id, fname));
        }
        None
    }

    async fn verify_post_live_status(&self, shortcode: &str) -> PostLiveStatus {
        let clean_code = shortcode.trim();
        if clean_code.is_empty()
            || !clean_code
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-')
        {
            return PostLiveStatus::Inconclusive;
        }

        let Some(client) = self.build_shielded_http_client("instagram_api", 10, false) else {
            return PostLiveStatus::Inconclusive;
        };

        for url in [
            format!("https://www.instagram.com/p/{}/embed/captioned/", clean_code),
            format!("https://www.instagram.com/p/{}/", clean_code),
        ] {
            let Ok(resp) = client
                .get(&url)
                .header("Accept", "text/html,application/xhtml+xml")
                .header("Accept-Language", "en-US,en;q=0.9")
                .send()
                .await
            else {
                continue;
            };
            let status = resp.status().as_u16();
            if status == 404 || status == 410 {
                return PostLiveStatus::ConfirmedDeleted;
            }
            if status == 429 || (300..400).contains(&status) {
                continue;
            }
            if status == 200 {
                let body = resp.text().await.unwrap_or_default();
                let low = body.to_ascii_lowercase();
                if low.contains("sorry, this page isn't available")
                    || low.contains("sorry, this page isn&#039;t available")
                    || low.contains("page not found")
                    || low.contains("media may have been removed")
                    || low.contains("the link you followed may be broken")
                {
                    return PostLiveStatus::ConfirmedDeleted;
                }
                if body.contains(clean_code)
                    || low.contains("shortcode_media")
                    || low.contains("embedmedia")
                    || low.contains("og:image")
                {
                    return PostLiveStatus::Alive;
                }
            }
        }
        PostLiveStatus::Inconclusive
    }

    async fn reconcile_vanished_posts(
        &self,
        target_id: &str,
        username: &str,
        blitz: &crate::worker::BlitzResult,
        existing_media: &[ArchivedMedia],
        max_posts_limit: i64,
    ) {
        let discovered_post_ids: std::collections::HashSet<&str> = blitz
            .items
            .iter()
            .filter(|x| x.media_type == "post" || x.media_type == "reel")
            .map(|x| x.id.as_str())
            .collect();

        {
            let mut strikes = self
                .post_vanish_strikes
                .lock()
                .unwrap_or_else(|e| e.into_inner());
            for seen_id in &discovered_post_ids {
                strikes.remove(&format!("{}:{}", target_id, seen_id));
            }
        }

        let reported_media_count = blitz
            .profile
            .as_ref()
            .map(|p| p.media_count)
            .filter(|&c| c > 0)
            .unwrap_or_else(|| {
                self.db
                    .get_target(target_id)
                    .ok()
                    .flatten()
                    .map(|t| t.media_count)
                    .unwrap_or(0)
            });

        let has_complete_snapshot = blitz.posts_authoritative
            && !discovered_post_ids.is_empty()
            && reported_media_count > 0
            && (max_posts_limit == 0 || reported_media_count <= max_posts_limit)
            && (discovered_post_ids.len() as i64) >= reported_media_count;
        if !has_complete_snapshot {
            return;
        }

        let active_posts: Vec<&ArchivedMedia> = existing_media
            .iter()
            .filter(|m| (m.media_type == "post" || m.media_type == "reel") && !m.is_vanished)
            .collect();
        let missing_posts: Vec<&ArchivedMedia> = active_posts
            .iter()
            .copied()
            .filter(|item| !discovered_post_ids.contains(item.id.as_str()))
            .collect();
        if missing_posts.is_empty() {
            return;
        }

        let looks_like_truncation = missing_posts.len() > 3
            && missing_posts.len() * 100 >= active_posts.len().max(1) * 30
            && reported_media_count >= active_posts.len() as i64;
        if looks_like_truncation {
            info!(
                "Suppressed bulk post_vanished for @{} (missing={}, active={}, reported={})",
                username,
                missing_posts.len(),
                active_posts.len(),
                reported_media_count
            );
            return;
        }

        let notif_lang = self
            .db
            .get_setting("notification_language")
            .ok()
            .flatten()
            .unwrap_or_else(|| "en".to_string());
        let media_count_dropped = reported_media_count < active_posts.len() as i64;

        for old_item in missing_posts {
            let strike_key = format!("{}:{}", target_id, old_item.id);
            let strikes = {
                let mut map = self
                    .post_vanish_strikes
                    .lock()
                    .unwrap_or_else(|e| e.into_inner());
                let entry = map.entry(strike_key.clone()).or_insert(0);
                *entry += 1;
                *entry
            };
            if strikes < 2 {
                continue;
            }

            let shortcode = old_item
                .id
                .strip_prefix("post_")
                .or_else(|| old_item.id.strip_prefix("reel_"))
                .unwrap_or(&old_item.id);

            match self.verify_post_live_status(shortcode).await {
                PostLiveStatus::Alive => {
                    self.post_vanish_strikes
                        .lock()
                        .unwrap_or_else(|e| e.into_inner())
                        .remove(&strike_key);
                    info!(
                        "Post /p/{} for @{} verified alive — suppressed post_vanished",
                        shortcode, username
                    );
                    continue;
                }
                PostLiveStatus::Inconclusive => {
                    if strikes < 3 || !media_count_dropped {
                        continue;
                    }
                }
                PostLiveStatus::ConfirmedDeleted => {}
            }

            self.post_vanish_strikes
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .remove(&strike_key);

            let _ = self.db.mark_media_vanished(&old_item.id);
            let caption_snippet: String = old_item
                .caption
                .as_deref()
                .unwrap_or("")
                .replace('\n', " ")
                .chars()
                .take(90)
                .collect();
            let detail = if caption_snippet.trim().is_empty() {
                format!("/p/{}", shortcode)
            } else {
                format!("/p/{} — {}", shortcode, caption_snippet.trim())
            };
            let old_meta = format!("{}|{}", shortcode, old_item.relative_file_path);
            let _ = self.db.log_change(target_id, "post_vanished", &old_meta, &detail);
            let (title, body) = format_notification(&notif_lang, "post_vanished", username, &detail);
            let thumb = if !old_item.relative_file_path.trim().is_empty() {
                Some(old_item.relative_file_path.as_str())
            } else if !old_item.cdn_url.trim().is_empty() {
                Some(old_item.cdn_url.as_str())
            } else {
                None
            };
            let mtype = if old_item.relative_file_path.to_ascii_lowercase().ends_with(".mp4") || old_item.media_type == "reel" {
                "video"
            } else {
                old_item.media_type.as_str()
            };
            let _ = self
                .notify
                .send_event_with_media(
                    target_id,
                    username,
                    "post_vanished",
                    &title,
                    &body,
                    true,
                    thumb,
                    Some(mtype),
                    Some(&old_item.id),
                )
                .await;
            let msg = serde_json::json!({
                "type": "change_detected",
                "target_id": target_id,
                "username": username,
                "event": "post_vanished",
                "old": old_meta,
                "new": detail
            });
            let _ = self.events_tx.send(msg.to_string());
        }
    }

    pub fn resolve_pool_policy(&self, target_id: &str) -> crate::pool::PoolPolicy {
        let get_bool = |k: &str, def: bool| -> bool {
            self.db
                .get_setting(k)
                .ok()
                .flatten()
                .map(|v| v == "true")
                .unwrap_or(def)
        };
        let get_i64 = |k: &str, def: i64| -> i64 {
            self.db
                .get_setting(k)
                .ok()
                .flatten()
                .and_then(|v| v.parse::<i64>().ok())
                .unwrap_or(def)
        };
        let get_f64 = |k: &str, def: f64| -> f64 {
            self.db
                .get_setting(k)
                .ok()
                .flatten()
                .and_then(|v| v.parse::<f64>().ok())
                .unwrap_or(def)
        };

        let mut policy = crate::pool::PoolPolicy {
            mode: crate::pool::PoolMode::parse(
                &self.db.get_setting("pool_mode").ok().flatten().unwrap_or_default(),
            ),
            fixed_threshold: get_i64("pool_fixed_threshold", 50),
            percent_threshold: get_f64("pool_percent_threshold", 0.5),
            digest_window_minutes: get_i64("pool_digest_minutes", 0),
            cooldown_minutes: get_i64("pool_cooldown_minutes", 0),
            anti_flicker_enabled: get_bool("pool_anti_flicker", true),
            spike_alert_enabled: get_bool("pool_spike_alert", true),
            spike_multiplier: 3.0,
            suppress_minor_logs: get_bool("pool_suppress_logs", true),
        };

        if let Ok(Some(raw)) = self.db.get_setting(&format!("target_pool:{}", target_id)) {
            if let Ok(v) = serde_json::from_str::<serde_json::Value>(&raw) {
                let ov = v.get("override_mode").and_then(|x| x.as_str()).unwrap_or("GLOBAL");
                if ov != "GLOBAL" {
                    policy.mode = crate::pool::PoolMode::parse(ov);
                    if let Some(t) = v.get("custom_threshold").and_then(|x| x.as_i64()) {
                        policy.fixed_threshold = t.max(1);
                    }
                    if let Some(p) = v.get("custom_percent").and_then(|x| x.as_f64()) {
                        policy.percent_threshold = p.clamp(0.01, 100.0);
                    }
                    if let Some(d) = v.get("custom_digest_minutes").and_then(|x| x.as_i64()) {
                        if d >= 0 {
                            policy.digest_window_minutes = d;
                        }
                    }
                    if let Some(c) = v.get("custom_cooldown_minutes").and_then(|x| x.as_i64()) {
                        if c >= 0 {
                            policy.cooldown_minutes = c;
                        }
                    }
                }
            }
        }
        policy
    }

    pub async fn sync_relationships(
        &self,
        target_id: &str,
        username: &str,
        session_path: Option<&str>,
        gateway_policy: Option<&str>,
    ) -> Result<(usize, usize)> {
        let res = self
            .worker
            .fetch_relationships(username, Some(target_id), session_path, 500, gateway_policy)
            .await?;

        let guard_enabled = self
            .db
            .get_setting("list_completeness_guard")
            .ok()
            .flatten()
            .map(|v| v != "false")
            .unwrap_or(true);
        let notif_lang = self
            .db
            .get_setting("notification_language")
            .ok()
            .flatten()
            .unwrap_or_else(|| "en".to_string());
        let target_opt = self.db.get_target(target_id).ok().flatten();

        let process_kind = |kind: &str,
                                fresh: &[crate::models::RelationshipUser],
                                reported_total: i64|
         -> Vec<(String, crate::models::RelationshipUser)> {
            if fresh.is_empty() {
                return Vec::new();
            }
            let old_users = self
                .db
                .list_relationships(target_id, kind)
                .unwrap_or_default();
            let _ = self.db.replace_relationships(target_id, kind, fresh);

            if old_users.is_empty() {
                return Vec::new();
            }
            let min_complete = ((reported_total as f64) * 0.85).ceil() as usize;
            let complete = if !guard_enabled {
                true
            } else if reported_total <= 0 {
                old_users.len() <= 20
            } else {
                reported_total <= 50 || fresh.len() >= min_complete
            };
            if !complete {
                return Vec::new();
            }

            let old_set: std::collections::HashSet<String> =
                old_users.iter().map(|u| u.username.to_lowercase()).collect();
            let new_set: std::collections::HashSet<String> =
                fresh.iter().map(|u| u.username.to_lowercase()).collect();

            let gain_event = if kind == "followers" { "follower_gained" } else { "following_gained" };
            let loss_event = if kind == "followers" { "follower_lost" } else { "following_lost" };
            let mut events = Vec::new();
            for u in fresh {
                if !old_set.contains(&u.username.to_lowercase()) {
                    let _ = self.db.insert_follower_audit(target_id, gain_event, u);
                    let _ = self.db.log_change(target_id, gain_event, "", &format!("@{}", u.username));
                    events.push((gain_event.to_string(), u.clone()));
                }
            }
            for u in &old_users {
                if !new_set.contains(&u.username.to_lowercase()) {
                    let _ = self.db.insert_follower_audit(target_id, loss_event, u);
                    let _ = self.db.log_change(target_id, loss_event, &format!("@{}", u.username), "");
                    events.push((loss_event.to_string(), u.clone()));
                }
            }
            events
        };

        let reported_followers = target_opt.as_ref().map(|t| t.followers_count).unwrap_or(0);
        let reported_following = target_opt.as_ref().map(|t| t.following_count).unwrap_or(0);
        let mut emitted = process_kind("followers", &res.followers, reported_followers);
        emitted.extend(process_kind("following", &res.following, reported_following));

        for (ev, u) in emitted {
            let (title, body) = format_notification(&notif_lang, &ev, username, &u.username);
            let _ = self.notify.send_event(target_id, username, &ev, &title, &body, false).await;
            let msg = serde_json::json!({
                "type": "change_detected",
                "target_id": target_id,
                "username": username,
                "event": ev,
                "old": "",
                "new": format!("@{}", u.username)
            });
            let _ = self.events_tx.send(msg.to_string());
        }

        Ok((res.followers.len(), res.following.len()))
    }

    pub async fn trigger_full_archive(
        &self,
        username: &str,
        target_id: &str,
        session_path: Option<&str>,
        gateway_policy: Option<&str>,
    ) -> Result<()> {
        info!("Initiating Full Archive for @{} ({})", username, target_id);
        self.downloads.mark_archiving(target_id, true);

        let out_path = crate::vault::target_dir(target_id);
        crate::vault::ensure_private_dir(&out_path);
        let out_dir = out_path.to_string_lossy().to_string();
        if !out_path.exists() {
            self.downloads.mark_archiving(target_id, false);
            return Err(anyhow::anyhow!("Failed to initialize archive directory {:?}", out_path));
        }

        let max_posts_limit = self
            .db
            .get_setting("max_posts_sync_limit")
            .ok()
            .flatten()
            .and_then(|v| v.parse::<i64>().ok())
            .unwrap_or(50);

        let blitz = match self
            .worker
            .archive_blitz(username, &out_dir, session_path, max_posts_limit, gateway_policy)
            .await
        {
            Ok(b) => b,
            Err(e) => {
                self.downloads.mark_archiving(target_id, false);
                return Err(e);
            }
        };

        // Snapshot previously archived active posts/reels before upserting so we can identify exact vanished posts
        let existing_media = self
            .db
            .list_media_by_target(target_id, None)
            .unwrap_or_default();

        let safe_tid = crate::vault::sanitize_id(target_id);
        for item in &blitz.items {
            let default_ext = if item.media_type == "reel" { "mp4" } else { "jpg" };
            let normalized_rel = item
                .relative_file_path
                .as_deref()
                .and_then(|raw| {
                    let trimmed = raw.trim().trim_start_matches('/');
                    let rest = trimmed.strip_prefix("archives/")?;
                    let (_, tail) = rest.split_once('/')?;
                    (!tail.is_empty()).then(|| format!("archives/{}/{}", safe_tid, tail))
                })
                .unwrap_or_else(|| {
                    format!("archives/{}/{}s/{}.{}", safe_tid, item.media_type, item.shortcode, default_ext)
                });
            let media = ArchivedMedia {
                id: item.id.clone(),
                target_id: target_id.to_string(),
                media_type: item.media_type.clone(),
                highlight_title: item.highlight_title.clone(),
                caption: Some(item.caption.clone()),
                cdn_url: item.cdn_url.clone(),
                relative_file_path: normalized_rel,
                file_size_bytes: 0,
                posted_at: DateTime::from_timestamp(item.posted_at, 0).unwrap_or_else(Utc::now),
                download_status: "pending".to_string(),
                downloaded_at: None,
                is_vanished: false,
                vanished_at: None,
            };
            let _ = self.db.upsert_media(&media);
            if !item.slides.is_empty() {
                let assets: Vec<crate::models::MediaAsset> = item
                    .slides
                    .iter()
                    .map(|sl| crate::models::MediaAsset {
                        id: format!("{}_slide_{}", item.id, sl.position),
                        media_id: item.id.clone(),
                        target_id: target_id.to_string(),
                        position: sl.position,
                        media_type: sl.media_type.clone(),
                        cdn_url: sl.cdn_url.clone(),
                        relative_file_path: String::new(),
                        file_size_bytes: 0,
                    })
                    .collect();
                let _ = self.db.upsert_media_assets(&assets);
            }
        }

        self.reconcile_vanished_posts(target_id, username, &blitz, &existing_media, max_posts_limit)
            .await;

        // Story & Highlight Addition + Deletion Detection (Archive Preserved!)
        {
            let notif_lang = self
                .db
                .get_setting("notification_language")
                .ok()
                .flatten()
                .unwrap_or_else(|| "en".to_string());
            let existing_ids: std::collections::HashSet<String> =
                existing_media.iter().map(|m| m.id.clone()).collect();
            let had_baseline = !existing_media.is_empty();
            let had_post_baseline = existing_media
                .iter()
                .any(|m| m.media_type == "post" || m.media_type == "reel");

            // 0. Newly added posts / reels
            let new_posts: Vec<&crate::worker::BlitzItem> = blitz
                .items
                .iter()
                .filter(|x| (x.media_type == "post" || x.media_type == "reel") && !existing_ids.contains(&x.id))
                .collect();
            if had_post_baseline && !new_posts.is_empty() {
                if new_posts.len() <= 5 {
                    for post in &new_posts {
                        let snippet: String = post.caption.replace('\n', " ").chars().take(90).collect();
                        let detail = if snippet.trim().is_empty() {
                            format!("/p/{}", post.shortcode)
                        } else {
                            format!("/p/{} — {}", post.shortcode, snippet.trim())
                        };
                        let _ = self.db.log_change(target_id, "post_added", "", &detail);
                        let (title, body) = format_notification(&notif_lang, "post_added", username, &detail);
                        let thumb = post
                            .relative_file_path
                            .as_deref()
                            .filter(|s| !s.trim().is_empty())
                            .or_else(|| if !post.cdn_url.trim().is_empty() { Some(post.cdn_url.as_str()) } else { None });
                        let mtype = if post.media_type == "reel"
                            || post
                                .relative_file_path
                                .as_deref()
                                .map(|p| p.to_ascii_lowercase().ends_with(".mp4"))
                                .unwrap_or(false)
                        {
                            "video"
                        } else {
                            post.media_type.as_str()
                        };
                        let _ = self
                            .notify
                            .send_event_with_media(
                                target_id,
                                username,
                                "post_added",
                                &title,
                                &body,
                                false,
                                thumb,
                                Some(mtype),
                                Some(&post.id),
                            )
                            .await;
                        let msg = serde_json::json!({
                            "type": "change_detected",
                            "target_id": target_id,
                            "username": username,
                            "event": "post_added",
                            "old": "",
                            "new": detail
                        });
                        let _ = self.events_tx.send(msg.to_string());
                    }
                } else {
                    let detail = format!("+{} posts", new_posts.len());
                    let _ = self.db.log_change(target_id, "post_added", "", &detail);
                    let (title, body) = format_notification(&notif_lang, "post_added", username, &detail);
                    let first_post = new_posts.first();
                    let thumb = first_post.and_then(|p| {
                        p.relative_file_path
                            .as_deref()
                            .filter(|s| !s.trim().is_empty())
                            .or_else(|| if !p.cdn_url.trim().is_empty() { Some(p.cdn_url.as_str()) } else { None })
                    });
                    let _ = self
                        .notify
                        .send_event_with_media(
                            target_id,
                            username,
                            "post_added",
                            &title,
                            &body,
                            false,
                            thumb,
                            first_post.map(|p| p.media_type.as_str()),
                            first_post.map(|p| p.id.as_str()),
                        )
                        .await;
                    let msg = serde_json::json!({
                        "type": "change_detected",
                        "target_id": target_id,
                        "username": username,
                        "event": "post_added",
                        "old": "",
                        "new": detail
                    });
                    let _ = self.events_tx.send(msg.to_string());
                }
            }

            // 1. Newly added active stories
            let new_stories: Vec<&crate::worker::BlitzItem> = blitz
                .items
                .iter()
                .filter(|x| x.media_type == "story" && !existing_ids.contains(&x.id))
                .collect();
            if had_baseline && !new_stories.is_empty() {
                let detail = if new_stories.len() == 1 {
                    format!("+1 story ({})", new_stories[0].shortcode)
                } else {
                    format!("+{} stories", new_stories.len())
                };
                let _ = self.db.log_change(target_id, "story_added", "", &detail);
                let (title, body) = format_notification(&notif_lang, "story_added", username, &detail);
                let first_story = new_stories.first();
                let thumb = first_story.and_then(|s| {
                    s.relative_file_path
                        .as_deref()
                        .filter(|v| !v.trim().is_empty())
                        .or_else(|| if !s.cdn_url.trim().is_empty() { Some(s.cdn_url.as_str()) } else { None })
                });
                let _ = self
                    .notify
                    .send_event_with_media(
                        target_id,
                        username,
                        "story_added",
                        &title,
                        &body,
                        false,
                        thumb,
                        Some("story"),
                        first_story.map(|s| s.id.as_str()),
                    )
                    .await;
                let msg = serde_json::json!({
                    "type": "change_detected",
                    "target_id": target_id,
                    "username": username,
                    "event": "story_added",
                    "old": "",
                    "new": detail
                });
                let _ = self.events_tx.send(msg.to_string());
            }

            // 2. Early-deleted stories (disappeared before 23.5h expiry across 3 consecutive authoritative scans,
            //    and NOT contradicted by profile.latest_story_at indicating active stories)
            if blitz.stories_authoritative {
                static STORY_VANISH_STRIKES: std::sync::OnceLock<std::sync::Mutex<std::collections::HashMap<String, u32>>> =
                    std::sync::OnceLock::new();
                let strikes_map = STORY_VANISH_STRIKES.get_or_init(|| std::sync::Mutex::new(std::collections::HashMap::new()));

                let live_story_ids: std::collections::HashSet<String> = blitz
                    .items
                    .iter()
                    .filter(|x| x.media_type == "story")
                    .map(|x| x.id.clone())
                    .collect();
                let now_utc = Utc::now();
                let now_ts = now_utc.timestamp();
                let profile_latest_story = blitz
                    .profile
                    .as_ref()
                    .map(|p| if p.latest_story_at > 10_000_000_000 { p.latest_story_at / 1000 } else { p.latest_story_at })
                    .unwrap_or(0);
                let profile_has_active_story = profile_latest_story > 0 && (now_ts - profile_latest_story) >= 0 && (now_ts - profile_latest_story) < 86400;
                let contradicted_empty = live_story_ids.is_empty() && profile_has_active_story;

                if let Ok(mut guard) = strikes_map.lock() {
                    for live_id in &live_story_ids {
                        guard.remove(live_id);
                    }
                }

                if !contradicted_empty {
                    let expiry_window_secs = 23 * 3600 + 1800; // 23.5h so normal 24h expiry is NOT misclassified as deleted
                    for old_story in existing_media.iter().filter(|m| m.media_type == "story" && !m.is_vanished) {
                        let age_secs = now_utc.signed_duration_since(old_story.posted_at).num_seconds();
                        if age_secs >= 0 && age_secs < expiry_window_secs && !live_story_ids.contains(&old_story.id) {
                            let confirmed = if let Ok(mut guard) = strikes_map.lock() {
                                let cnt = guard.entry(old_story.id.clone()).or_insert(0);
                                *cnt += 1;
                                if *cnt >= 3 {
                                    guard.remove(&old_story.id);
                                    true
                                } else {
                                    false
                                }
                            } else {
                                false
                            };
                            if !confirmed {
                                continue;
                            }
                            let _ = self.db.mark_media_vanished(&old_story.id);
                            let detail = format!("Story {} ({})", old_story.id.trim_start_matches("story_"), old_story.posted_at.format("%d.%m %H:%M"));
                            let _ = self.db.log_change(target_id, "story_vanished", &old_story.id, &detail);
                            let (title, body) = format_notification(&notif_lang, "story_vanished", username, &detail);
                            let thumb = if !old_story.relative_file_path.trim().is_empty() {
                                Some(old_story.relative_file_path.as_str())
                            } else if !old_story.cdn_url.trim().is_empty() {
                                Some(old_story.cdn_url.as_str())
                            } else {
                                None
                            };
                            let _ = self
                                .notify
                                .send_event_with_media(
                                    target_id,
                                    username,
                                    "story_vanished",
                                    &title,
                                    &body,
                                    true,
                                    thumb,
                                    Some("story"),
                                    Some(&old_story.id),
                                )
                                .await;
                            let msg = serde_json::json!({
                                "type": "change_detected",
                                "target_id": target_id,
                                "username": username,
                                "event": "story_vanished",
                                "old": old_story.id,
                                "new": detail
                            });
                            let _ = self.events_tx.send(msg.to_string());
                        }
                    }
                }
            }

            // 3. Newly added highlight items (grouped by highlight title)
            let existing_hl_count = existing_media.iter().filter(|m| m.media_type == "highlight").count();
            if had_baseline && existing_hl_count > 0 {
                let mut added_hl_titles: std::collections::BTreeMap<String, usize> = std::collections::BTreeMap::new();
                for item in blitz.items.iter().filter(|x| x.media_type == "highlight" && !existing_ids.contains(&x.id)) {
                    let t = item.highlight_title.clone().unwrap_or_else(|| "Highlight".to_string());
                    *added_hl_titles.entry(t).or_insert(0) += 1;
                }
                for (hl_title, cnt) in added_hl_titles {
                    let detail = format!("{} (+{})", hl_title, cnt);
                    let _ = self.db.log_change(target_id, "highlight_added", "", &detail);
                    let (title, body) = format_notification(&notif_lang, "highlight_added", username, &detail);
                    let _ = self
                        .notify
                        .send_event(target_id, username, "highlight_added", &title, &body, false)
                        .await;
                    let msg = serde_json::json!({
                        "type": "change_detected",
                        "target_id": target_id,
                        "username": username,
                        "event": "highlight_added",
                        "old": "",
                        "new": detail
                    });
                    let _ = self.events_tx.send(msg.to_string());
                }
            }

            // 4. Deleted highlight items / trays (when authoritative)
            if blitz.highlights_authoritative {
                let live_hl_ids: std::collections::HashSet<String> = blitz
                    .items
                    .iter()
                    .filter(|x| x.media_type == "highlight")
                    .map(|x| x.id.clone())
                    .collect();
                let mut vanished_hl_titles: std::collections::BTreeMap<String, usize> = std::collections::BTreeMap::new();
                for old_hl in existing_media.iter().filter(|m| m.media_type == "highlight" && !m.is_vanished) {
                    if !live_hl_ids.contains(&old_hl.id) {
                        let _ = self.db.mark_media_vanished(&old_hl.id);
                        let t = old_hl.highlight_title.clone().unwrap_or_else(|| "Highlight".to_string());
                        *vanished_hl_titles.entry(t).or_insert(0) += 1;
                    }
                }
                for (hl_title, cnt) in vanished_hl_titles {
                    let detail = format!("{} (-{})", hl_title, cnt);
                    let _ = self.db.log_change(target_id, "highlight_vanished", &hl_title, &detail);
                    let (title, body) = format_notification(&notif_lang, "highlight_vanished", username, &detail);
                    let _ = self
                        .notify
                        .send_event(target_id, username, "highlight_vanished", &title, &body, true)
                        .await;
                    let msg = serde_json::json!({
                        "type": "change_detected",
                        "target_id": target_id,
                        "username": username,
                        "event": "highlight_vanished",
                        "old": hl_title,
                        "new": detail
                    });
                    let _ = self.events_tx.send(msg.to_string());
                }
            }
        }

        if !blitz.items.is_empty() {
            let discovered_posts = blitz
                .items
                .iter()
                .filter(|x| x.media_type == "post" || x.media_type == "reel")
                .count() as i64;
            if let Ok(Some(mut current_target)) = self.db.get_target(target_id) {
                if current_target.media_count == 0 || current_target.media_count < discovered_posts {
                    current_target.media_count = discovered_posts;
                    let _ = self.db.update_target_profile(&current_target);
                }
            }
            let discovered_msg = serde_json::json!({
                "type": "media_discovered",
                "target_id": target_id,
                "count": blitz.items.len()
            });
            let _ = self.events_tx.send(discovered_msg.to_string());
        }

        // Dump payload for audit
        let blitz_json_path = format!("{}/blitz_items.json", out_dir);
        let blitz_payload = serde_json::json!({
            "target_id": target_id,
            "items": blitz.items
        });
        let _ = std::fs::write(&blitz_json_path, blitz_payload.to_string());

        let auto_download = self
            .db
            .get_setting("auto_download_media")
            .ok()
            .flatten()
            .map(|v| v != "false")
            .unwrap_or(true);

        if auto_download && !blitz.items.is_empty() {
            self.downloads.enqueue_batch(target_id, username, &blitz.items);
        }

        self.downloads.mark_archiving(target_id, false);
        Ok(())
    }

    pub async fn sync_target_reposts(&self, target: &Target, force: bool) -> Result<usize> {
        let enabled = self
            .db
            .get_setting("reposts_enabled")
            .ok()
            .flatten()
            .map(|v| v != "false")
            .unwrap_or(true);
        if !enabled && !force {
            return Ok(0);
        }

        // Skip silently when private & not followed by viewer
        if target.is_private && !target.followed_by_viewer {
            return Ok(0);
        }

        // Throttle automatic background repost scans to every 30 minutes unless forced
        let sync_key = format!("last_reposts_sync:{}", target.id);
        let now_ts = Utc::now().timestamp();
        if !force {
            let last_ts = self
                .db
                .get_setting(&sync_key)
                .ok()
                .flatten()
                .and_then(|v| v.parse::<i64>().ok())
                .unwrap_or(0);
            if now_ts - last_ts < 1800 {
                return Ok(0);
            }
        }

        let sess_owned = crate::api::targets::resolve_target_session_file(target);
        let session_path = sess_owned.as_deref();

        let fetched = self
            .worker
            .fetch_reposts(
                &target.username,
                session_path,
                60,
                Some(target.api_gateway_policy.as_str()),
            )
            .await?;

        if fetched.is_private || fetched.status != "ok" {
            return Ok(0);
        }

        let _ = self.db.set_setting(&sync_key, &now_ts.to_string());

        let existing = self.db.list_reposts_by_target(&target.id).unwrap_or_default();
        let existing_map: std::collections::HashMap<String, crate::models::RepostRecord> =
            existing.into_iter().map(|r| (r.id.clone(), r)).collect();
        let had_baseline = !existing_map.is_empty();

        let notify_new = self
            .db
            .get_setting("reposts_notify_new")
            .ok()
            .flatten()
            .map(|v| v != "false")
            .unwrap_or(true);
        let notify_vanished = self
            .db
            .get_setting("reposts_notify_vanished")
            .ok()
            .flatten()
            .map(|v| v != "false")
            .unwrap_or(true);
        let notif_lang = self
            .db
            .get_setting("notification_language")
            .ok()
            .flatten()
            .unwrap_or_else(|| "en".to_string());

        let mut seen_ids = std::collections::HashSet::new();
        let clean_user = target.username.trim().trim_start_matches('@').to_lowercase();

        for item in &fetched.items {
            let rid = format!("{}:{}", target.id, item.original_shortcode);
            seen_ids.insert(rid.clone());

            let prev = existing_map.get(&rid);
            let is_new = prev.is_none();
            let was_vanished = prev.map(|p| p.is_vanished).unwrap_or(false);

            let record = crate::models::RepostRecord {
                id: rid.clone(),
                target_id: target.id.clone(),
                target_username: clean_user.clone(),
                original_shortcode: item.original_shortcode.clone(),
                original_media_id: item.original_media_id.clone(),
                original_author_username: item.original_author_username.clone(),
                original_author_full_name: item.original_author_full_name.clone(),
                media_type: if item.media_type.is_empty() {
                    "image".to_string()
                } else {
                    item.media_type.clone()
                },
                caption: item.caption.clone(),
                thumbnail_url: item.thumbnail_url.clone(),
                is_own_post: item.is_own_post
                    || (!item.original_author_username.is_empty()
                        && item.original_author_username.eq_ignore_ascii_case(&clean_user)),
                reposted_at: if item.reposted_at > 0 { item.reposted_at } else { now_ts },
                first_seen_at: prev.map(|p| p.first_seen_at).unwrap_or(now_ts),
                last_seen_at: now_ts,
                is_vanished: false,
                vanished_at: None,
                cache_relative_path: prev.and_then(|p| p.cache_relative_path.clone()),
                cache_size_bytes: prev.map(|p| p.cache_size_bytes).unwrap_or(0),
                last_accessed_at: prev.and_then(|p| p.last_accessed_at),
            };
            if let Ok(mut streaks) = self.repost_miss_streaks.lock() {
                streaks.remove(&rid);
            }
            let _ = self.db.upsert_repost(&record);

            if (is_new && had_baseline) || was_vanished {
                let author_label = if !record.original_author_username.is_empty() {
                    format!("@{}", record.original_author_username)
                } else {
                    format!("/p/{}", record.original_shortcode)
                };
                let _ = self.db.add_change_log(
                    &target.id,
                    "repost_added",
                    "",
                    &author_label,
                );
                if notify_new {
                    let (title, body) = format_notification(&notif_lang, "repost_added", &target.username, &author_label);
                    let thumb = record
                        .cache_relative_path
                        .as_deref()
                        .filter(|s| !s.trim().is_empty())
                        .or_else(|| if !record.thumbnail_url.trim().is_empty() { Some(record.thumbnail_url.as_str()) } else { None });
                    let _ = self
                        .notify
                        .send_event_with_media(
                            &target.id,
                            &target.username,
                            "repost_added",
                            &title,
                            &body,
                            false,
                            thumb,
                            Some(&record.media_type),
                            Some(&record.original_shortcode),
                        )
                        .await;
                }
            }
        }

        // Hardened authoritative vanished detection:
        // Requires authoritative + no more pages + below fetch cap + non-empty or confirmed empty +
        // mass-drop guard + 3 consecutive authoritative misses before firing vanished alert.
        let can_evaluate_vanished = fetched.authoritative
            && !fetched.has_more_pages
            && had_baseline
            && fetched.items.len() < 60
            && (!seen_ids.is_empty() || fetched.confirmed_empty);

        if can_evaluate_vanished {
            let active_existing: Vec<(&String, &crate::models::RepostRecord)> = existing_map
                .iter()
                .filter(|(_, p)| !p.is_vanished)
                .collect();
            let missing_candidates: Vec<(&String, &crate::models::RepostRecord)> = active_existing
                .iter()
                .copied()
                .filter(|(rid, _)| !seen_ids.contains(*rid))
                .collect();

            let is_mass_drop_anomaly = active_existing.len() >= 3
                && missing_candidates.len() * 2 > active_existing.len()
                && !fetched.confirmed_empty;

            if !is_mass_drop_anomaly {
                let mut confirmed_vanished: Vec<(&String, &crate::models::RepostRecord)> = Vec::new();
                if let Ok(mut streaks) = self.repost_miss_streaks.lock() {
                    for (rid, prev) in missing_candidates {
                        let next_streak = streaks.get(rid).copied().unwrap_or(0) + 1;
                        if next_streak >= 3 {
                            streaks.remove(rid);
                            confirmed_vanished.push((rid, prev));
                        } else {
                            streaks.insert(rid.clone(), next_streak);
                        }
                    }
                }

                for (rid, prev) in confirmed_vanished {
                    let _ = self.db.mark_repost_vanished(rid, now_ts);
                    let author_label = if !prev.original_author_username.is_empty() {
                        format!("@{}", prev.original_author_username)
                    } else {
                        format!("/p/{}", prev.original_shortcode)
                    };
                    let _ = self.db.add_change_log(
                        &target.id,
                        "repost_vanished",
                        &author_label,
                        "removed",
                    );
                    if notify_vanished {
                        let (title, body) = format_notification(
                            &notif_lang,
                            "repost_vanished",
                            &target.username,
                            &author_label,
                        );
                        let thumb = prev
                            .cache_relative_path
                            .as_deref()
                            .filter(|s| !s.trim().is_empty())
                            .or_else(|| if !prev.thumbnail_url.trim().is_empty() { Some(prev.thumbnail_url.as_str()) } else { None });
                        let _ = self
                            .notify
                            .send_event_with_media(
                                &target.id,
                                &target.username,
                                "repost_vanished",
                                &title,
                                &body,
                                true,
                                thumb,
                                Some(&prev.media_type),
                                Some(&prev.original_shortcode),
                            )
                            .await;
                    }
                    let msg = serde_json::json!({
                        "type": "repost_vanished",
                        "target_id": target.id,
                        "repost_id": rid,
                    });
                    let _ = self.events_tx.send(msg.to_string());
                }
            }
        }

        Ok(fetched.items.len())
    }

    pub fn start_loop(self: Arc<Self>) {
        tokio::spawn(async move {
            info!("Scheduler background loop started.");
            loop {
                let targets = match self.db.list_targets() {
                    Ok(t) => t,
                    Err(e) => {
                        error!("Failed to fetch targets in loop: {}", e);
                        tokio::time::sleep(Duration::from_secs(10)).await;
                        continue;
                    }
                };

                for target in targets {
                    if target.status != "active" {
                        continue;
                    }

                    let base_interval = if target.turbo_mode {
                        45
                    } else {
                        target.check_interval_seconds
                    };

                    // Add organic jitter ±15-30 seconds
                    let jitter: i64 = rand::thread_rng().gen_range(-15..=15);
                    let interval = (base_interval + jitter).max(20) as u64;

                    let should_check = match target.last_checked_at {
                        None => true,
                        Some(last) => {
                            let elapsed = Utc::now().signed_duration_since(last).num_seconds();
                            elapsed >= interval as i64
                        }
                    };

                    if should_check {
                        if let Err(e) = self.check_target(&target).await {
                            error!("Error checking @{}: {}", target.username, e);
                        }
                    }
                }

                tokio::time::sleep(Duration::from_secs(5)).await;
            }
        });
    }
}
