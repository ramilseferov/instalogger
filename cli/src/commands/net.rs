use std::path::PathBuf;
use std::process::Command;

use crate::api::dto::NetworkShieldStatus;
use crate::api::ApiError;
use crate::cli::{NetCmd, NetProxyCmd, NetTorCmd};
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{loc, t_proxy_status, t_shield_mode, t_tor_state, tr, Key};
use crate::output::progress::spinner;
use crate::output::table::{render_responsive, Column};

pub async fn run(ctx: &AppCtx, action: NetCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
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
                    loc(
                        l,
                        "Yanlış rejim. İstifadə edin: direct | tor | proxy | smart",
                        "Invalid mode. Use: direct | tor | proxy | smart",
                        "Неверный режим. Используйте: direct | tor | proxy | smart",
                        "Geçersiz mod. Kullanım: direct | tor | proxy | smart",
                    )
                    .into(),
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
                    .unwrap_or(loc(l, "Tor başlamadı", "Tor failed to start", "Не удалось запустить Tor", "Tor başlatılamadı"));
                ctx.out.err(&format!(
                    "{}: {}",
                    loc(l, "Şəbəkə Qalxanı Tor seçildi, lakin Tor xətası", "Network Shield set to Tor, but Tor failed", "Режим Tor задан, но ошибка Tor", "Ağ Kalkanı Tor seçildi ancak Tor hatası"),
                    reason
                ));
                if !st.tor_binary_installed {
                    ctx.out.info(loc(
                        l,
                        "Tor quraşdırmaq üçün `instalogger net tor setup`, və ya xarici Tor üçün `instalogger net tor source external --host 127.0.0.1 --port 9050` icra edin.",
                        "Install Tor with `instalogger net tor setup`, or configure external Tor with `instalogger net tor source external --host 127.0.0.1 --port 9050`.",
                        "Установите Tor (`instalogger net tor setup`) или настройте внешний Tor (`instalogger net tor source external --host 127.0.0.1 --port 9050`).",
                        "Tor kurmak için `instalogger net tor setup`, harici Tor için `instalogger net tor source external --host 127.0.0.1 --port 9050` çalıştırın.",
                    ));
                }
            } else {
                ctx.out.ok(&format!(
                    "{}: {} ({}: {})",
                    tr(l, Key::ShieldMode),
                    t_shield_mode(l, &st.config.mode),
                    loc(l, "marşrut", "route", "маршрут", "rota"),
                    st.active_route_label
                ));
            }
            Ok(())
        }
        NetCmd::Rotate => {
            let sp = spinner(
                &ctx.out,
                loc(l, "Şəbəkə Qalxanı çıxış IP-si dəyişdirilir...", "Rotating Network Shield exit IP...", "Смена выходного IP Сетевого щита...", "Ağ Kalkanı çıkış IP'si değiştiriliyor..."),
            );
            let (probe, st) = with_auth(ctx, || ctx.api.rotate_network_ip()).await?;
            sp.finish_and_clear();
            if ctx.out.json {
                ctx.out.print_json(&serde_json::json!({ "probe": probe, "status": st }));
            } else if probe.ok {
                let ip = probe.exit_ip.unwrap_or_else(|| "—".into());
                let cc = probe.exit_country.unwrap_or_default();
                ctx.out.ok(&format!(
                    "{} -> {} ({} {}) · {}ms",
                    loc(l, "Dəyişdirildi", "Rotated", "Обновлено", "Değiştirildi"),
                    probe.route_label,
                    ip,
                    cc,
                    probe.latency_ms
                ));
            } else {
                ctx.out.warn(&format!(
                    "{}: {}",
                    loc(l, "Rotasiya bitdi, lakin test uğursuz oldu", "Rotation completed but probe failed", "Ротация выполнена, но проверка не удалась", "Rotasyon bitti ancak test başarısız"),
                    probe.error_message.unwrap_or_else(|| loc(l, "əlçatan deyil", "unreachable", "недоступно", "ulaşılamıyor").into())
                ));
            }
            Ok(())
        }
        NetCmd::Test => {
            let sp = spinner(
                &ctx.out,
                loc(l, "Aktiv Şəbəkə Qalxanı marşrutu yoxlanır...", "Testing active Network Shield route...", "Проверка активного маршрута Сетевого щита...", "Aktif Ağ Kalkanı rotası test ediliyor..."),
            );
            let (probe, st) = with_auth(ctx, || ctx.api.test_network_route()).await?;
            sp.finish_and_clear();
            if ctx.out.json {
                ctx.out.print_json(&serde_json::json!({ "probe": probe, "status": st }));
            } else if probe.ok {
                let ip = probe.exit_ip.unwrap_or_else(|| "—".into());
                let cc = probe.exit_country.unwrap_or_default();
                ctx.out.ok(&format!(
                    "{}: {} · IP {} {} · {}ms",
                    loc(l, "Marşrut OK", "Route OK", "Маршрут OK", "Rota OK"),
                    probe.route_label,
                    ip,
                    cc,
                    probe.latency_ms
                ));
            } else {
                ctx.out.err(&format!(
                    "{} ({}): {}",
                    loc(l, "Marşrut testi uğursuz oldu", "Route test failed", "Проверка маршрута не удалась", "Rota testi başarısız"),
                    probe.route_label,
                    probe.error_message.unwrap_or_else(|| loc(l, "əlçatan deyil", "unreachable", "недоступно", "ulaşılamıyor").into())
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
                    "{}: {}",
                    tr(l, Key::ShieldKillSwitch),
                    if st.config.kill_switch_enabled { tr(l, Key::Enabled) } else { tr(l, Key::Disabled) }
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
                ctx.out.ok(loc(
                    l,
                    "Şəbəkə Qalxanı trafik əhatəsi və qoruma ayarları yeniləndi.",
                    "Updated Network Shield traffic scope & protection settings.",
                    "Настройки области трафика и защиты Сетевого щита обновлены.",
                    "Ağ Kalkanı trafik kapsamı ve koruma ayarları güncellendi.",
                ));
            }
            Ok(())
        }
        NetCmd::Proxy { action } => run_proxy(ctx, action).await,
        NetCmd::Tor { action } => run_tor(ctx, action).await,
    }
}

async fn run_proxy(ctx: &AppCtx, action: NetProxyCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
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
                    ctx.out.ok(&format!(
                        "{}: {}",
                        loc(l, "Şifrələnmiş hovuza əlavə edilən proksi sayı", "Added proxy node(s) to encrypted pool", "Добавлено прокси в зашифрованный пул", "Şifreli havuza eklenen proxy sayısı"),
                        count
                    ));
                } else {
                    ctx.out.err(loc(
                        l,
                        "Yanlış proksi URI formatı. Gözlənilir: socks5h://[user:pass@]host:port və ya host:port.",
                        "Invalid proxy URI format. Expected socks5h://[user:pass@]host:port or host:port.",
                        "Неверный формат URI прокси. Ожидается socks5h://[user:pass@]host:port или host:port.",
                        "Geçersiz proxy URI biçimi. Beklenen: socks5h://[user:pass@]host:port veya host:port.",
                    ));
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
                    "{}: {} ({}: {})",
                    loc(l, "İdxal edilən proksi", "Imported proxies", "Импортировано прокси", "İçe aktarılan proxy"),
                    count,
                    loc(l, "ötürülən yanlış sətir", "invalid lines skipped", "пропущено неверных строк", "atlanan geçersiz satır"),
                    errs
                ));
            }
            Ok(())
        }
        NetProxyCmd::Toggle { id } => {
            let st = with_auth(ctx, || ctx.api.toggle_network_proxy(&id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else {
                ctx.out.ok(&format!(
                    "{}: {}",
                    loc(l, "Proksi dəyişdirildi", "Toggled proxy", "Переключён прокси", "Proxy değiştirildi"),
                    id
                ));
            }
            Ok(())
        }
        NetProxyCmd::Select { id } => {
            let st = with_auth(ctx, || ctx.api.select_network_proxy(&id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else {
                ctx.out.ok(&format!(
                    "{}: {}",
                    loc(l, "Aktiv proksi seçildi", "Selected active proxy", "Выбран активный прокси", "Aktif proxy seçildi"),
                    id
                ));
            }
            Ok(())
        }
        NetProxyCmd::Test { id } => {
            let sp = spinner(
                &ctx.out,
                &format!("{} {}...", loc(l, "Proksi yoxlanır:", "Testing proxy", "Проверка прокси", "Proxy test ediliyor:"), id),
            );
            let (probe, st) = with_auth(ctx, || ctx.api.test_network_proxy(&id)).await?;
            sp.finish_and_clear();
            if ctx.out.json {
                ctx.out.print_json(&serde_json::json!({ "probe": probe, "status": st }));
            } else if probe.ok {
                ctx.out.ok(&format!(
                    "{}: {} {} · {}ms",
                    loc(l, "Proksi OK", "Proxy OK", "Прокси OK", "Proxy OK"),
                    probe.exit_ip.unwrap_or_default(),
                    probe.exit_country.unwrap_or_default(),
                    probe.latency_ms
                ));
            } else {
                ctx.out.err(&format!(
                    "{}: {}",
                    loc(l, "Proksi oflayndır", "Proxy offline", "Прокси недоступен", "Proxy çevrimdışı"),
                    probe.error_message.unwrap_or_else(|| loc(l, "vaxt aşımı", "timeout", "таймаут", "zaman aşımı").into())
                ));
            }
            Ok(())
        }
        NetProxyCmd::Rm { id } => {
            let st = with_auth(ctx, || ctx.api.delete_network_proxy(&id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else {
                ctx.out.ok(&format!(
                    "{}: {}",
                    loc(l, "Proksi silindi", "Removed proxy", "Прокси удалён", "Proxy silindi"),
                    id
                ));
            }
            Ok(())
        }
    }
}

async fn run_tor(ctx: &AppCtx, action: NetTorCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
    match action {
        NetTorCmd::Setup => {
            let is_termux = std::env::var("PREFIX")
                .map(|p| p.contains("com.termux"))
                .unwrap_or(false)
                || PathBuf::from("/data/data/com.termux/files/usr/bin/pkg").exists();

            if is_termux {
                ctx.out.info(loc(l, "Termux mühiti aşkarlandı — tor paketi quraşdırılır...", "Detected Termux environment — installing tor package...", "Обнаружен Termux — установка пакета tor...", "Termux ortamı algılandı — tor paketi kuruluyor..."));
                let status = Command::new("pkg")
                    .args(["install", "-y", "tor"])
                    .status()
                    .map_err(|e| ApiError::Server(format!("Failed to invoke pkg: {}", e)))?;
                if status.success() {
                    ctx.out.ok(loc(l, "Tor uğurla quraşdırıldı. Başlatmaq üçün: instalogger net mode tor", "Tor installed successfully. Start with: instalogger net mode tor", "Tor успешно установлен. Запуск: instalogger net mode tor", "Tor başarıyla kuruldu. Başlatmak için: instalogger net mode tor"));
                } else {
                    ctx.out.err(loc(l, "Termux `pkg install tor` uğursuz oldu. Əl ilə `pkg update && pkg install tor` icra edin.", "Termux pkg install tor failed. Run `pkg update && pkg install tor` manually.", "Ошибка pkg install tor в Termux. Выполните `pkg update && pkg install tor` вручную.", "Termux pkg install tor başarısız. Elle `pkg update && pkg install tor` çalıştırın."));
                }
            } else {
                ctx.out.info(loc(l, "Sistem paket meneceri ilə Tor quraşdırın:", "Install Tor using your system package manager:", "Установите Tor через системный пакетный менеджер:", "Sistem paket yöneticinizle Tor kurun:"));
                println!("  • Debian/Ubuntu: sudo apt install -y tor obfs4proxy");
                println!("  • Arch Linux:    sudo pacman -S tor");
                println!("  • macOS:         brew install tor");
                println!("  • Termux:        pkg install -y tor");
            }
            Ok(())
        }
        NetTorCmd::Start => {
            let sp = spinner(&ctx.out, loc(l, "İzolyasiya olunmuş Tor mühərriki başladılır...", "Starting isolated Tor engine...", "Запуск изолированного движка Tor...", "İzole Tor motoru başlatılıyor..."));
            let st = with_auth(ctx, || ctx.api.start_network_tor()).await?;
            sp.finish_and_clear();
            if ctx.out.json {
                ctx.out.print_json(&st);
            } else if st.tor.state == "error" {
                ctx.out.err(
                    st.tor
                        .error_message
                        .as_deref()
                        .unwrap_or(loc(l, "Tor başlamadı", "Failed to start Tor", "Не удалось запустить Tor", "Tor başlatılamadı")),
                );
            } else {
                ctx.out.ok(&format!(
                    "Tor {}: {} ({}% · {}:{})",
                    t_tor_state(l, &st.tor.state),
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
                ctx.out.ok(loc(l, "İzolyasiya olunmuş Tor mühərriki dayandırıldı.", "Isolated Tor engine stopped.", "Изолированный движок Tor остановлен.", "İzole Tor motoru durduruldu."));
            }
            Ok(())
        }
        NetTorCmd::Source { source, host, port } => {
            let norm = source.trim().to_lowercase();
            if !matches!(norm.as_str(), "embedded" | "external") {
                return Err(ApiError::BadRequest(
                    loc(l, "Yanlış Tor mənbəyi. İstifadə edin: embedded | external", "Invalid Tor source. Use: embedded | external", "Неверный источник Tor. Используйте: embedded | external", "Geçersiz Tor kaynağı. Kullanım: embedded | external").into(),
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
                    "{}: {} ({}:{})",
                    loc(l, "Tor mənbəyi", "Tor source", "Источник Tor", "Tor kaynağı"),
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
                    loc(l, "Yanlış körpü rejimi. İstifadə edin: none | snowflake | obfs4", "Invalid bridge mode. Use: none | snowflake | obfs4", "Неверный режим мостов. Используйте: none | snowflake | obfs4", "Geçersiz köprü modu. Kullanım: none | snowflake | obfs4").into(),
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
                    "{}: {} ({} {})",
                    tr(l, Key::ShieldBridges),
                    st.config.tor_bridge_mode,
                    st.config.custom_bridge_lines.len(),
                    loc(l, "xüsusi körpü sətri", "custom bridge lines", "польз. мостов", "özel köprü satırı")
                ));
            }
            Ok(())
        }
    }
}

fn print_shield_status(ctx: &AppCtx, st: &NetworkShieldStatus) {
    let l = ctx.lang;
    ctx.out.header(loc(l, "Şəbəkə Qalxanı (Tətbiq Daxili Tor və Proksi)", "Network Shield (App-Scoped Tor & Proxy)", "Сетевой щит (Tor и прокси внутри приложения)", "Ağ Kalkanı (Uygulama İçi Tor ve Proxy)"));
    let state_label = if st.kill_switch_blocking {
        loc(l, "BLOKLANDI (Kill-Switch)", "BLOCKED (Kill-Switch)", "ЗАБЛОКИРОВАНО (Kill-Switch)", "ENGELLENDİ (Kill-Switch)")
    } else if st.config.mode == "direct" {
        loc(l, "Birbaşa (Proksisiz)", "Direct (Unproxied)", "Напрямую (без прокси)", "Doğrudan (Proxysiz)")
    } else {
        loc(l, "Qorunur", "Protected", "Защищено", "Korunuyor")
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

    ctx.out.kv(tr(l, Key::Status), state_label);
    ctx.out.kv(tr(l, Key::ShieldMode), t_shield_mode(l, &st.config.mode));
    ctx.out.kv(loc(l, "Aktiv Marşrut", "Active Route", "Активный маршрут", "Aktif Rota"), &st.active_route_label);
    ctx.out.kv(loc(l, "Çıxış IP", "Exit IP", "Выходной IP", "Çıkış IP"), &exit_str);
    ctx.out.kv(loc(l, "Gecikmə", "Latency", "Задержка", "Gecikme"), &lat);
    ctx.out.kv(
        loc(l, "Tor Mühərriki", "Tor Engine", "Движок Tor", "Tor Motoru"),
        &format!(
            "{} ({} · {}% · {}={})",
            st.config.tor_engine_source,
            t_tor_state(l, &st.tor.state),
            st.tor.bootstrap_percent,
            tr(l, Key::ShieldBridges),
            st.config.tor_bridge_mode
        ),
    );
    let on = tr(l, Key::Enabled);
    let off = tr(l, Key::Disabled);
    ctx.out.kv(
        loc(l, "Qorumalar", "Protections", "Защита", "Korumalar"),
        &format!(
            "{}={} · {}={} · {}={}",
            tr(l, Key::ShieldKillSwitch),
            if st.config.kill_switch_enabled { on } else { off },
            tr(l, Key::ShieldAutoRotate),
            if st.config.auto_rotate_on_rate_limit { on } else { off },
            tr(l, Key::ShieldSticky),
            if st.config.sticky_session_protection { on } else { off },
        ),
    );
    let via_sh = tr(l, Key::ShieldViaShield);
    let direct = tr(l, Key::ShieldDirectFast);
    ctx.out.kv(
        loc(l, "Trafik Əhatəsi", "Traffic Scope", "Охват трафика", "Trafik Kapsamı"),
        &format!(
            "API={} · Media={} · Gateway={}",
            if st.config.routing_scope.instagram_api { via_sh } else { direct },
            if st.config.routing_scope.media_downloads { via_sh } else { direct },
            if st.config.routing_scope.gateway_and_updates { via_sh } else { direct },
        ),
    );
    ctx.out.kv(
        loc(l, "Proksi Hovuzu", "Proxy Pool", "Пул прокси", "Proxy Havuzu"),
        &format!(
            "{} {} / {} {} · {} {}",
            st.healthy_proxy_count,
            tr(l, Key::ShieldHealthy),
            st.proxies.len(),
            loc(l, "cəmi", "total", "всего", "toplam"),
            st.total_rotations,
            loc(l, "rotasiya", "rotations", "ротаций", "rotasyon")
        ),
    );
    if !st.proxies.is_empty() {
        println!();
        print_proxies_table(ctx, st);
    }
}

fn print_proxies_table(ctx: &AppCtx, st: &NetworkShieldStatus) {
    let l = ctx.lang;
    if st.proxies.is_empty() {
        ctx.out.info(loc(
            l,
            "Hovuzda proksi yoxdur. Əlavə edin: instalogger net proxy add <uri>",
            "No proxies in pool. Add with: instalogger net proxy add <uri>",
            "В пуле нет прокси. Добавьте: instalogger net proxy add <uri>",
            "Havuzda proxy yok. Eklemek için: instalogger net proxy add <uri>",
        ));
        return;
    }
    let cols = vec![
        Column::new("ID", 14, 1),
        Column::new(loc(l, "Ünvan", "Endpoint", "Адрес", "Uç Nokta"), 26, 1),
        Column::new(tr(l, Key::Status), 10, 1),
        Column::new(loc(l, "Gecikmə", "Latency", "Задержка", "Gecikme"), 8, 2).right(),
        Column::new(loc(l, "Çıxış", "Exit", "Выход", "Çıkış"), 16, 2),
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
                tr(l, Key::Disabled).to_string()
            } else {
                t_proxy_status(l, &p.status).to_string()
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
