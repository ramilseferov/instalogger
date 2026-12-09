use axum::{
    body::Body,
    http::{Request, StatusCode},
};
use http_body_util::BodyExt;
use instalogger_backend::api::create_router;
use instalogger_backend::db::Database;
use instalogger_backend::notify::Notifier;
use instalogger_backend::scheduler::Scheduler;
use instalogger_backend::worker::WorkerBridge;
use std::sync::Arc;
use tower::ServiceExt;

#[tokio::test]
async fn test_api_health_and_targets_list() {
    let db = Database::init(":memory:").expect("DB init failed");
    instalogger_backend::api::auth::initialize_pin(&db, "487519").unwrap();
    let notify = Arc::new(Notifier::new(db.clone()));
    let worker = Arc::new(WorkerBridge::new("engine/worker.py".into()));
    let (scheduler, _) = Scheduler::new(db.clone(), notify, worker);
    let app = create_router(db, Arc::new(scheduler));

    // Test health endpoint
    let response = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/health")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();

    assert_eq!(response.status(), StatusCode::OK);
    let body = response.into_body().collect().await.unwrap().to_bytes();
    let json: serde_json::Value = serde_json::from_slice(&body).unwrap();
    assert_eq!(json["status"], "ok");

    // Authentication must precede file serving, upgrades and API handlers.
    for path in [
        "/api/targets",
        "/api/ws",
        "/archives/test.png",
        "/api/settings",
    ] {
        let response = app
            .clone()
            .oneshot(Request::builder().uri(path).body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(response.status(), StatusCode::UNAUTHORIZED, "{path}");
    }
    let response = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/auth/unlock")
                .header("content-type", "application/json")
                .body(Body::from(r#"{"pin":"487519"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(response.status(), StatusCode::OK);
    let cookie = response.headers()["set-cookie"]
        .to_str()
        .unwrap()
        .split(';')
        .next()
        .unwrap()
        .to_owned();

    // Test targets list endpoint
    let targets_res = app
        .clone()
        .oneshot(
            Request::builder()
                .header("cookie", &cookie)
                .uri("/api/targets")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();

    assert_eq!(targets_res.status(), StatusCode::OK);

    // Test developer logs redaction & endpoint
    instalogger_backend::api::dev_logs::push_dev_log(
        "E",
        "TestSuite",
        "HTTP 500 sessionid=SECRET_COOKIE_999&oh=SIGNED_123",
    );
    let logs_res = app
        .clone()
        .oneshot(
            Request::builder()
                .header("cookie", &cookie)
                .uri("/api/dev-logs")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(logs_res.status(), StatusCode::OK);
    let logs_bytes = logs_res.into_body().collect().await.unwrap().to_bytes();
    let logs_text = String::from_utf8_lossy(&logs_bytes);
    assert!(!logs_text.contains("SECRET_COOKIE_999"));
    assert!(!logs_text.contains("SIGNED_123"));
    assert!(logs_text.contains("[REDACTED]"));

    // Test global pool settings round-trip
    let settings_res = app
        .clone()
        .oneshot(
            Request::builder()
                .header("cookie", &cookie)
                .uri("/api/settings")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(settings_res.status(), StatusCode::OK);
    let settings_bytes = settings_res.into_body().collect().await.unwrap().to_bytes();
    let settings_json: serde_json::Value = serde_json::from_slice(&settings_bytes).unwrap();
    assert_eq!(settings_json["settings"]["pool_mode"], "OFF");
    assert_eq!(settings_json["settings"]["list_completeness_guard"], true);

    let rotation = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/auth/setup")
                .header("cookie", &cookie)
                .header("content-type", "application/json")
                .body(Body::from(r#"{"current_pin":"487519","pin":"501682"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(rotation.status(), StatusCode::OK);
    let new_cookie = rotation.headers()["set-cookie"]
        .to_str()
        .unwrap()
        .split(';')
        .next()
        .unwrap()
        .to_owned();
    let expired = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/targets")
                .header("cookie", &cookie)
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(expired.status(), StatusCode::UNAUTHORIZED);
    let cookie = new_cookie;

    let response = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/auth/lock")
                .header("cookie", &cookie)
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(response.status(), StatusCode::OK);
    let response = app
        .oneshot(
            Request::builder()
                .uri("/api/targets")
                .header("cookie", cookie)
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(response.status(), StatusCode::UNAUTHORIZED);
}

#[tokio::test]
async fn pin_setup_lock_immediately_timeout_and_disable_flow() {
    let db = Database::init(":memory:").unwrap();
    let notify = Arc::new(Notifier::new(db.clone()));
    let worker = Arc::new(WorkerBridge::new("engine/worker.py".into()));
    let (scheduler, _) = Scheduler::new(db.clone(), notify, worker);
    let app = create_router(db.clone(), Arc::new(scheduler));

    // Initial PIN setup with lock_immediately=true stores PIN and locks immediately
    let setup = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/auth/setup")
                .header("content-type", "application/json")
                .body(Body::from(
                    r#"{"pin":"123456","timeout_minutes":5,"lock_immediately":true}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(setup.status(), StatusCode::OK);
    assert!(!db
        .get_setting("dashboard_pin_hash")
        .unwrap()
        .unwrap_or_default()
        .is_empty());

    // Immediately after lock_immediately setup, API & /archives must return 401
    for path in ["/api/targets", "/archives/1000000101/posts/photo.jpg"] {
        let locked_res = app
            .clone()
            .oneshot(Request::builder().uri(path).body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(locked_res.status(), StatusCode::UNAUTHORIZED, "{path}");
    }

    // Unlock with the new PIN
    let unlock = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/auth/unlock")
                .header("content-type", "application/json")
                .body(Body::from(r#"{"pin":"123456"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(unlock.status(), StatusCode::OK);
    let set_cookie = unlock.headers()["set-cookie"].to_str().unwrap().to_owned();
    assert!(set_cookie.contains("HttpOnly"));
    assert!(set_cookie.contains("SameSite=Strict"));
    assert!(set_cookie.contains("Max-Age=300"));
    let cookie = set_cookie.split(';').next().unwrap().to_owned();

    // Update timeout
    let timeout_res = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/auth/timeout")
                .header("cookie", &cookie)
                .header("content-type", "application/json")
                .body(Body::from(r#"{"timeout_minutes":30}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(timeout_res.status(), StatusCode::OK);

    // Disable with wrong PIN must fail
    let bad_disable = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/auth/disable")
                .header("cookie", &cookie)
                .header("content-type", "application/json")
                .body(Body::from(r#"{"current_pin":"000000"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(bad_disable.status(), StatusCode::UNAUTHORIZED);

    // Disable with correct PIN clears PIN cleanly
    let ok_disable = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/auth/disable")
                .header("cookie", &cookie)
                .header("content-type", "application/json")
                .body(Body::from(r#"{"current_pin":"123456"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(ok_disable.status(), StatusCode::OK);
    assert!(db
        .get_setting("dashboard_pin_hash")
        .unwrap()
        .unwrap_or_default()
        .is_empty());
}

#[tokio::test]
async fn cross_origin_and_bruteforce_are_blocked() {
    let db = Database::init(":memory:").unwrap();
    instalogger_backend::api::auth::initialize_pin(&db, "487519").unwrap();
    let notify = Arc::new(Notifier::new(db.clone()));
    let worker = Arc::new(WorkerBridge::new("engine/worker.py".into()));
    let (scheduler, _) = Scheduler::new(db.clone(), notify, worker);
    let app = create_router(db, Arc::new(scheduler));

    // Cross-origin unlock and API calls must be rejected with 403
    let cross_unlock = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/auth/unlock")
                .header("host", "127.0.0.1:3000")
                .header("origin", "https://evil.example")
                .header("content-type", "application/json")
                .body(Body::from(r#"{"pin":"487519"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(cross_unlock.status(), StatusCode::FORBIDDEN);

    let cross_api = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/api/targets")
                .header("host", "127.0.0.1:3000")
                .header("origin", "https://evil.example")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(cross_api.status(), StatusCode::FORBIDDEN);

    // 5 failed PIN attempts must trigger 429 rate-limit lockout
    for _ in 0..5 {
        let bad = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/auth/unlock")
                    .header("content-type", "application/json")
                    .body(Body::from(r#"{"pin":"000000"}"#))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(bad.status(), StatusCode::UNAUTHORIZED);
    }

    let throttled = app
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/auth/unlock")
                .header("content-type", "application/json")
                .body(Body::from(r#"{"pin":"487519"}"#))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(throttled.status(), StatusCode::TOO_MANY_REQUESTS);
}

#[tokio::test]
async fn multi_provider_gateway_auto_detect_ssrf_and_coverage() {
    let db = Database::init(":memory:").unwrap();
    let notify = Arc::new(Notifier::new(db.clone()));
    let worker = Arc::new(WorkerBridge::new("engine/worker.py".into()));
    let (scheduler, _) = Scheduler::new(db.clone(), notify, worker);
    let app = create_router(db.clone(), Arc::new(scheduler));

    // Add API.SH key via prefix auto-detection
    let add_apish = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/gateway")
                .header("content-type", "application/json")
                .body(Body::from(
                    r#"{"add_key":{"label":"My APISH","api_key":"ash_live_demo1234567890"}}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(add_apish.status(), StatusCode::OK);
    let body_bytes = http_body_util::BodyExt::collect(add_apish.into_body())
        .await
        .unwrap()
        .to_bytes();
    let v: serde_json::Value = serde_json::from_slice(&body_bytes).unwrap();
    assert_eq!(v["gateway"]["keys"][0]["provider"], "apish");
    assert_eq!(v["gateway"]["keys"][0]["key_masked"], "••••7890");
    assert_eq!(v["gateway"]["capability_coverage"]["highlights"]["covered"], true);
    assert_eq!(v["gateway"]["capability_coverage"]["stories"]["covered"], false);

    // Add Extracto key -> active 24h stories coverage becomes true
    let add_ext = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/gateway")
                .header("content-type", "application/json")
                .body(Body::from(
                    r#"{"add_key":{"api_key":"ext_live_demo_secret_9999"}}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(add_ext.status(), StatusCode::OK);
    let body_bytes = http_body_util::BodyExt::collect(add_ext.into_body())
        .await
        .unwrap()
        .to_bytes();
    let v2: serde_json::Value = serde_json::from_slice(&body_bytes).unwrap();
    assert_eq!(v2["gateway"]["keys"][1]["provider"], "extracto");
    assert_eq!(v2["gateway"]["capability_coverage"]["stories"]["covered"], true);

    // SSRF custom base_url must be rejected with 400
    let ssrf_req = app
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/gateway")
                .header("content-type", "application/json")
                .body(Body::from(
                    r#"{"add_key":{"provider":"custom","base_url":"https://127.0.0.1:8080/api","api_key":"custom_key_12345678"}}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(ssrf_req.status(), StatusCode::BAD_REQUEST);
}

#[tokio::test]
async fn settings_preserves_unlimited_zero_and_high_post_limits() {
    let db = Database::init(":memory:").unwrap();
    let notify = Arc::new(Notifier::new(db.clone()));
    let worker = Arc::new(WorkerBridge::new("engine/worker.py".into()));
    let (scheduler, _) = Scheduler::new(db.clone(), notify, worker);
    let app = create_router(db.clone(), Arc::new(scheduler));

    let upd = app
        .clone()
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/settings")
                .header("content-type", "application/json")
                .body(Body::from(
                    r#"{"comment_archive_max_per_post":0,"max_posts_sync_limit":2500,"comment_archive_concurrency":4}"#,
                ))
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(upd.status(), StatusCode::OK);

    let get_res = app
        .oneshot(
            Request::builder()
                .method("GET")
                .uri("/api/settings")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(get_res.status(), StatusCode::OK);
    let bytes = http_body_util::BodyExt::collect(get_res.into_body())
        .await
        .unwrap()
        .to_bytes();
    let v: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
    assert_eq!(v["settings"]["comment_archive_max_per_post"], 0);
    assert_eq!(v["settings"]["max_posts_sync_limit"], 2500);
    assert_eq!(v["settings"]["comment_archive_concurrency"], 4);
}

