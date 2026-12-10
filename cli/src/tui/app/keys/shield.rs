use crossterm::event::{KeyCode, KeyEvent};

use crate::api::dto::NetworkShieldConfig;
use crate::i18n::{loc, t_on_off, t_shield_mode, tr, Key};

use super::super::{App, BgResult, ConfirmAction, InputAction, Modal, ToastKind};

impl App {
    pub(super) fn key_shield(&mut self, key: KeyEvent) {
        let len = self.shield.proxies.len();
        let l = self.lang;
        match key.code {
            KeyCode::Down | KeyCode::Char('j') if len > 0 => {
                self.shield_selected = (self.shield_selected + 1).min(len - 1);
            }
            KeyCode::Up | KeyCode::Char('k') => {
                self.shield_selected = self.shield_selected.saturating_sub(1);
            }
            KeyCode::Char('m') => {
                let mut cfg = self.shield.config.clone();
                cfg.mode = match cfg.mode.as_str() {
                    "direct" => "tor".into(),
                    "tor" => "proxy".into(),
                    "proxy" => "smart".into(),
                    _ => "direct".into(),
                };
                let label = format!("{}: {}", tr(l, Key::ShieldMode), t_shield_mode(l, &cfg.mode));
                self.spawn_shield_config(cfg, label);
            }
            KeyCode::Char('r') => {
                self.toast(
                    ToastKind::Info,
                    loc(
                        l,
                        "Çıxış IP dəyişdirilir...",
                        "Rotating exit IP...",
                        "Смена выходного IP...",
                        "Çıkış IP döndürülüyor...",
                    ),
                );
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    match api.rotate_network_ip().await {
                        Ok((p, st)) => {
                            let _ = tx.send(BgResult::ShieldProbed(p, st)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            KeyCode::Char('t') => {
                self.toast(
                    ToastKind::Info,
                    loc(
                        l,
                        "Aktiv marşrut yoxlanılır...",
                        "Probing active route...",
                        "Проверка активного маршрута...",
                        "Aktif rota test ediliyor...",
                    ),
                );
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    match api.test_network_route().await {
                        Ok((p, st)) => {
                            let _ = tx.send(BgResult::ShieldProbed(p, st)).await;
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            KeyCode::Char('K') => {
                let mut cfg = self.shield.config.clone();
                cfg.kill_switch_enabled = !cfg.kill_switch_enabled;
                let msg = format!("{}: {}", tr(l, Key::ShieldKillSwitch), t_on_off(l, cfg.kill_switch_enabled));
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('o') => {
                let mut cfg = self.shield.config.clone();
                cfg.auto_rotate_on_rate_limit = !cfg.auto_rotate_on_rate_limit;
                let msg = format!("{}: {}", tr(l, Key::ShieldAutoRotate), t_on_off(l, cfg.auto_rotate_on_rate_limit));
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('y') => {
                let mut cfg = self.shield.config.clone();
                cfg.sticky_session_protection = !cfg.sticky_session_protection;
                let msg = format!("{}: {}", tr(l, Key::ShieldSticky), t_on_off(l, cfg.sticky_session_protection));
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('b') => {
                let mut cfg = self.shield.config.clone();
                cfg.tor_bridge_mode = match cfg.tor_bridge_mode.as_str() {
                    "none" => "snowflake".into(),
                    "snowflake" => "obfs4".into(),
                    _ => "none".into(),
                };
                let msg = format!("{}: {}", tr(l, Key::ShieldBridges), cfg.tor_bridge_mode);
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('e') => {
                let mut cfg = self.shield.config.clone();
                cfg.tor_engine_source = if cfg.tor_engine_source == "external" {
                    "embedded".into()
                } else {
                    "external".into()
                };
                let eng = if cfg.tor_engine_source == "external" {
                    loc(l, "xarici", "external", "внешний", "harici")
                } else {
                    loc(l, "daxili", "embedded", "встроенный", "dahili")
                };
                let msg = format!(
                    "{}: {}",
                    loc(l, "Tor mühərriki", "Tor engine", "Движок Tor", "Tor motoru"),
                    eng
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('s') => {
                let mut cfg = self.shield.config.clone();
                cfg.routing_scope.media_downloads = !cfg.routing_scope.media_downloads;
                let msg = format!(
                    "{}: {}",
                    loc(l, "Media (Qalxan)", "Media via Shield", "Медиа через Щит", "Kalkan ile Medya"),
                    if cfg.routing_scope.media_downloads {
                        tr(l, Key::ShieldViaShield)
                    } else {
                        tr(l, Key::ShieldDirectFast)
                    }
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('A') => {
                let mut cfg = self.shield.config.clone();
                cfg.routing_scope.instagram_api = !cfg.routing_scope.instagram_api;
                let msg = format!(
                    "API ({}): {}",
                    tr(l, Key::ShieldViaShield),
                    t_on_off(l, cfg.routing_scope.instagram_api)
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('W') => {
                let mut cfg = self.shield.config.clone();
                cfg.routing_scope.webview = !cfg.routing_scope.webview;
                let msg = format!(
                    "Web ({}): {}",
                    tr(l, Key::ShieldViaShield),
                    t_on_off(l, cfg.routing_scope.webview)
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('G') => {
                let mut cfg = self.shield.config.clone();
                cfg.routing_scope.gateway_and_updates = !cfg.routing_scope.gateway_and_updates;
                let msg = format!(
                    "Gateway ({}): {}",
                    tr(l, Key::ShieldViaShield),
                    t_on_off(l, cfg.routing_scope.gateway_and_updates)
                );
                self.spawn_shield_config(cfg, msg);
            }
            KeyCode::Char('E') => {
                self.modal = Some(Modal::Input {
                    title: loc(l, "Xarici Tor SOCKS5", "External Tor SOCKS5", "Внешний Tor SOCKS5", "Harici Tor SOCKS5").into(),
                    hint: loc(
                        l,
                        "host:port (məs. 127.0.0.1:9050)",
                        "host:port (e.g. 127.0.0.1:9050)",
                        "host:port (напр. 127.0.0.1:9050)",
                        "host:port (örn. 127.0.0.1:9050)",
                    )
                    .into(),
                    value: format!(
                        "{}:{}",
                        self.shield.config.external_tor_host, self.shield.config.external_tor_port
                    ),
                    masked: false,
                    action: InputAction::EditExternalTor,
                });
            }
            KeyCode::Char('B') => {
                self.modal = Some(Modal::Input {
                    title: loc(
                        l,
                        "Fərdi obfs4 Körpüləri",
                        "Custom obfs4 Bridges",
                        "Свои мосты obfs4",
                        "Özel obfs4 Köprüleri",
                    )
                    .into(),
                    hint: loc(
                        l,
                        "Körpü sətirlərini ';' ilə ayırın (təmizləmək üçün boş buraxın)",
                        "Separate bridge lines with ';' (empty to clear)",
                        "Разделяйте строки мостов через ';' (пусто — очистить)",
                        "Köprü satırlarını ';' ile ayırın (temizlemek için boş bırakın)",
                    )
                    .into(),
                    value: self.shield.config.custom_bridge_lines.join("; "),
                    masked: false,
                    action: InputAction::EditTorBridges,
                });
            }
            KeyCode::Char('x') => {
                let tor_running = matches!(
                    self.shield.tor.state.as_str(),
                    "bootstrapping" | "ready" | "connecting"
                );
                self.toast(
                    ToastKind::Info,
                    if tor_running {
                        loc(l, "Tor dayandırılır...", "Stopping Tor...", "Остановка Tor...", "Tor durduruluyor...")
                    } else {
                        loc(l, "Tor başladılır...", "Starting Tor...", "Запуск Tor...", "Tor başlatılıyor...")
                    },
                );
                let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                tokio::spawn(async move {
                    let res = if tor_running {
                        api.stop_network_tor().await
                    } else {
                        api.start_network_tor().await
                    };
                    match res {
                        Ok(st) => {
                            let tor_err = (!tor_running && st.tor.state == "error").then(|| {
                                st.tor
                                    .error_message
                                    .clone()
                                    .filter(|s| !s.trim().is_empty())
                                    .unwrap_or_else(|| st.tor.summary.clone())
                            });
                            let _ = tx.send(BgResult::Shield(st)).await;
                            if let Some(err_msg) = tor_err {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, err_msg)).await;
                            } else {
                                let msg = if tor_running {
                                    loc(l, "Tor dayandırıldı", "Tor stopped", "Tor остановлен", "Tor durduruldu")
                                } else {
                                    loc(
                                        l,
                                        "Tor başladılma sorğusu göndərildi",
                                        "Tor start requested",
                                        "Запущен старт Tor",
                                        "Tor başlatma istendi",
                                    )
                                };
                                let _ = tx.send(BgResult::Toast(ToastKind::Ok, msg.into())).await;
                            }
                        }
                        Err(e) => {
                            let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                        }
                    }
                });
            }
            KeyCode::Char('T') => {
                let ids: Vec<String> = self.shield.proxies.iter().map(|p| p.id.clone()).collect();
                if ids.is_empty() {
                    self.toast(
                        ToastKind::Warn,
                        loc(
                            l,
                            "Yoxlamaq üçün proxy yoxdur",
                            "No proxies to test",
                            "Нет прокси для проверки",
                            "Test edilecek proxy yok",
                        ),
                    );
                } else {
                    self.toast(
                        ToastKind::Info,
                        format!(
                            "{} {}...",
                            ids.len(),
                            loc(
                                l,
                                "proxy yoxlanılır",
                                "proxy node(s) testing",
                                "прокси проверяется",
                                "proxy test ediliyor",
                            )
                        ),
                    );
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        let mut ok_cnt = 0usize;
                        let mut last_st = None;
                        for id in &ids {
                            if let Ok((pr, st)) = api.test_network_proxy(id).await {
                                if pr.ok {
                                    ok_cnt += 1;
                                }
                                last_st = Some(st);
                            }
                        }
                        if let Some(st) = last_st {
                            let _ = tx.send(BgResult::Shield(st)).await;
                        }
                        let _ = tx
                            .send(BgResult::Toast(
                                ToastKind::Ok,
                                format!(
                                    "{} {}: {}/{} {}",
                                    loc(l, "Yoxlandı", "Tested", "Проверено", "Test edildi"),
                                    ids.len(),
                                    ok_cnt,
                                    ids.len(),
                                    tr(l, Key::ShieldHealthy),
                                ),
                            ))
                            .await;
                    });
                }
            }
            KeyCode::Char('a') => {
                self.modal = Some(Modal::Input {
                    title: loc(
                        l,
                        "Hovuza Proxy Əlavə Et",
                        "Add Proxy to Pool",
                        "Добавить прокси в пул",
                        "Havuza Proxy Ekle",
                    )
                    .into(),
                    hint: loc(
                        l,
                        "socks5h://[istifadəçi:şifrə@]host:port və ya http://host:port",
                        "socks5h://[user:pass@]host:port or http://host:port",
                        "socks5h://[user:pass@]host:port или http://host:port",
                        "socks5h://[kullanıcı:şifre@]host:port veya http://host:port",
                    )
                    .into(),
                    value: String::new(),
                    masked: false,
                    action: InputAction::AddShieldProxy,
                });
            }
            KeyCode::Char(' ') => {
                if let Some(p) = self.shield.proxies.get(self.shield_selected).cloned() {
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        match api.toggle_network_proxy(&p.id).await {
                            Ok(st) => {
                                let _ = tx.send(BgResult::Shield(st)).await;
                                let _ = tx
                                    .send(BgResult::Toast(
                                        ToastKind::Ok,
                                        loc(
                                            l,
                                            "Proxy vəziyyəti dəyişdi",
                                            "Proxy toggled",
                                            "Статус прокси переключён",
                                            "Proxy durumu değiştirildi",
                                        )
                                        .into(),
                                    ))
                                    .await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Enter => {
                if let Some(p) = self.shield.proxies.get(self.shield_selected).cloned() {
                    self.toast(
                        ToastKind::Info,
                        format!(
                            "{} {}...",
                            loc(l, "Yoxlanılır:", "Testing", "Проверка", "Test ediliyor:"),
                            p.safe_uri
                        ),
                    );
                    let (api, tx) = (self.api.clone(), self.bg_tx.clone());
                    tokio::spawn(async move {
                        let _ = api.select_network_proxy(&p.id).await;
                        match api.test_network_proxy(&p.id).await {
                            Ok((pr, st)) => {
                                let _ = tx.send(BgResult::ShieldProbed(pr, st)).await;
                            }
                            Err(e) => {
                                let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                            }
                        }
                    });
                }
            }
            KeyCode::Char('d') => {
                if let Some(p) = self.shield.proxies.get(self.shield_selected).cloned() {
                    self.modal = Some(Modal::Confirm {
                        title: tr(l, Key::ConfirmDeleteTitle).into(),
                        message: format!(
                            "{} {}?",
                            loc(l, "Proxy silinsin:", "Remove proxy", "Удалить прокси", "Proxy kaldırılsın mı:"),
                            p.safe_uri
                        ),
                        action: ConfirmAction::DeleteShieldProxy(p.id),
                    });
                }
            }
            _ => {}
        }
    }

    pub(in crate::tui::app) fn spawn_shield_config(&self, cfg: NetworkShieldConfig, ok_msg: String) {
        let (api, tx) = (self.api.clone(), self.bg_tx.clone());
        tokio::spawn(async move {
            match api.update_network_config(&cfg).await {
                Ok(st) => {
                    let tor_err = (st.config.mode == "tor" && st.tor.state == "error").then(|| {
                        st.tor
                            .error_message
                            .clone()
                            .filter(|s| !s.trim().is_empty())
                            .unwrap_or_else(|| st.tor.summary.clone())
                    });
                    let _ = tx.send(BgResult::Shield(st)).await;
                    if let Some(err_msg) = tor_err {
                        let _ = tx.send(BgResult::Toast(ToastKind::Err, err_msg)).await;
                    } else {
                        let _ = tx.send(BgResult::Toast(ToastKind::Ok, ok_msg)).await;
                    }
                }
                Err(e) => {
                    let _ = tx.send(BgResult::Toast(ToastKind::Err, e.to_string())).await;
                }
            }
        });
    }
}
