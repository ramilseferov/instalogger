use anyhow::Result;
use chrono::{DateTime, Datelike, Duration, FixedOffset, NaiveDate, NaiveDateTime, Timelike, Utc};
use rusqlite::params;
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashSet};

use super::Database;

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ActivityCategoryCounts {
    pub posts: u32,
    pub stories: u32,
    pub reposts: u32,
    pub changes: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ActivityDayCell {
    pub date: String,
    pub total: u32,
    pub level: u8,
    pub posts: u32,
    pub stories: u32,
    pub reposts: u32,
    pub changes: u32,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ActivityHeatmapSummary {
    pub total_events: u32,
    pub active_days: u32,
    pub peak_day: usize,
    pub peak_hour: usize,
    pub peak_count: u32,
    pub night_activity_pct: f64,
    pub current_streak_days: u32,
    pub longest_streak_days: u32,
    pub by_category: ActivityCategoryCounts,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ActivityHeatmapResponse {
    pub target_id: String,
    pub range: String,
    pub category: String,
    pub tz_offset_minutes: i32,
    pub matrix_7x24: [[u32; 24]; 7],
    pub max_cell: u32,
    pub daily_calendar: Vec<ActivityDayCell>,
    pub summary: ActivityHeatmapSummary,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum EventKind {
    Post,
    Story,
    Repost,
    Change,
}

fn normalize_range(raw: &str) -> (&'static str, Option<i64>, i64) {
    match raw.trim().to_ascii_lowercase().as_str() {
        "30d" => ("30d", Some(30), 30),
        "180d" => ("180d", Some(180), 180),
        "1y" | "365d" => ("1y", Some(365), 365),
        "all" => ("all", None, 365),
        _ => ("90d", Some(90), 90),
    }
}

fn normalize_category(raw: &str) -> &'static str {
    match raw.trim().to_ascii_lowercase().as_str() {
        "posts" | "post" | "reels" => "posts",
        "stories" | "story" => "stories",
        "reposts" | "repost" => "reposts",
        "changes" | "change" => "changes",
        _ => "all",
    }
}

fn matches_category(kind: EventKind, category: &str) -> bool {
    match category {
        "posts" => kind == EventKind::Post,
        "stories" => kind == EventKind::Story,
        "reposts" => kind == EventKind::Repost,
        "changes" => kind == EventKind::Change,
        _ => true,
    }
}

fn parse_epoch_i64(raw: i64) -> Option<DateTime<Utc>> {
    if raw <= 0 {
        return None;
    }
    let secs = if raw > 10_000_000_000_i64 {
        raw / 1_000_i64
    } else {
        raw
    };
    DateTime::<Utc>::from_timestamp(secs, 0)
}

fn parse_timestamp_utc(raw: &str) -> Option<DateTime<Utc>> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Ok(dt) = DateTime::parse_from_rfc3339(trimmed) {
        return Some(dt.with_timezone(&Utc));
    }
    if let Ok(num) = trimmed.parse::<i64>() {
        return parse_epoch_i64(num);
    }
    if let Ok(ndt) = NaiveDateTime::parse_from_str(trimmed, "%Y-%m-%d %H:%M:%S") {
        return Some(ndt.and_utc());
    }
    if let Ok(ndt) = NaiveDateTime::parse_from_str(trimmed, "%Y-%m-%dT%H:%M:%S") {
        return Some(ndt.and_utc());
    }
    None
}

impl Database {
    pub fn get_target_activity_heatmap(
        &self,
        target_id: &str,
        range_raw: &str,
        category_raw: &str,
        tz_offset_minutes: i32,
    ) -> Result<ActivityHeatmapResponse> {
        let (range_norm, range_days_opt, calendar_days) = normalize_range(range_raw);
        let category_norm = normalize_category(category_raw);
        let clamped_tz = tz_offset_minutes.clamp(-720, 840);
        let offset = FixedOffset::east_opt(clamped_tz * 60)
            .unwrap_or_else(|| FixedOffset::east_opt(0).expect("UTC offset valid"));

        let now_utc = Utc::now();
        let cutoff_utc = range_days_opt.map(|days| now_utc - Duration::days(days));

        let mut raw_events: Vec<(DateTime<Utc>, EventKind)> = Vec::new();
        let mut story_minute_buckets: HashSet<i64> = HashSet::new();

        {
            let conn = self.lock_conn();

            // 1. Archived posts, reels, and stories
            let mut stmt_media = conn.prepare(
                "SELECT media_type, posted_at
                 FROM archived_media
                 WHERE (target_id = ?1
                    OR target_id = (SELECT id FROM targets WHERE LOWER(username) = LOWER(?1) LIMIT 1)
                    OR LOWER(target_id) = LOWER((SELECT username FROM targets WHERE id = ?1 LIMIT 1)))",
            )?;
            let media_rows = stmt_media.query_map(params![target_id], |row| {
                Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?))
            })?;
            for row in media_rows {
                let (mtype, ts_str) = row?;
                if let Some(dt) = parse_timestamp_utc(&ts_str) {
                    let kind = match mtype.trim().to_ascii_lowercase().as_str() {
                        "post" | "reel" => Some(EventKind::Post),
                        "story" => {
                            story_minute_buckets.insert(dt.timestamp() / 60);
                            Some(EventKind::Story)
                        }
                        _ => None,
                    };
                    if let Some(k) = kind {
                        raw_events.push((dt, k));
                    }
                }
            }

            // 2. Change logs (story_added + profile changes)
            let mut stmt_logs = conn.prepare(
                "SELECT event_type, timestamp
                 FROM change_logs
                 WHERE target_id = ?1",
            )?;
            let log_rows = stmt_logs.query_map(params![target_id], |row| {
                Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?))
            })?;
            for row in log_rows {
                let (etype, ts_str) = row?;
                if let Some(dt) = parse_timestamp_utc(&ts_str) {
                    let norm_type = etype.trim().to_ascii_lowercase();
                    if norm_type == "story_added" {
                        let minute_bucket = dt.timestamp() / 60;
                        if !story_minute_buckets.contains(&minute_bucket) {
                            story_minute_buckets.insert(minute_bucket);
                            raw_events.push((dt, EventKind::Story));
                        }
                    } else {
                        raw_events.push((dt, EventKind::Change));
                    }
                }
            }

            // 3. Target reposts
            let mut stmt_reposts = conn.prepare(
                "SELECT COALESCE(reposted_at, 0), COALESCE(first_seen_at, 0)
                 FROM target_reposts
                 WHERE target_id = ?1",
            )?;
            let repost_rows = stmt_reposts.query_map(params![target_id], |row| {
                Ok((row.get::<_, i64>(0)?, row.get::<_, i64>(1)?))
            })?;
            for row in repost_rows {
                let (reposted_at, first_seen_at) = row?;
                let chosen = if reposted_at > 0 { reposted_at } else { first_seen_at };
                if let Some(dt) = parse_epoch_i64(chosen) {
                    raw_events.push((dt, EventKind::Repost));
                }
            }
        }

        let mut matrix = [[0u32; 24]; 7];
        let mut by_category = ActivityCategoryCounts::default();
        let mut total_events: u32 = 0;
        let mut night_events: u32 = 0;

        #[derive(Default)]
        struct DayBucket {
            posts: u32,
            stories: u32,
            reposts: u32,
            changes: u32,
        }

        let mut daily_map: BTreeMap<NaiveDate, DayBucket> = BTreeMap::new();
        let mut active_date_set: HashSet<NaiveDate> = HashSet::new();

        for (dt_utc, kind) in raw_events {
            if let Some(cutoff) = cutoff_utc {
                if dt_utc < cutoff {
                    continue;
                }
            }

            match kind {
                EventKind::Post => by_category.posts = by_category.posts.saturating_add(1),
                EventKind::Story => by_category.stories = by_category.stories.saturating_add(1),
                EventKind::Repost => by_category.reposts = by_category.reposts.saturating_add(1),
                EventKind::Change => by_category.changes = by_category.changes.saturating_add(1),
            }

            if !matches_category(kind, category_norm) {
                continue;
            }

            let local_dt = dt_utc.with_timezone(&offset);
            let day_idx = local_dt.weekday().num_days_from_monday() as usize;
            let hour_idx = local_dt.hour() as usize;
            if day_idx < 7 && hour_idx < 24 {
                matrix[day_idx][hour_idx] = matrix[day_idx][hour_idx].saturating_add(1);
            }
            if hour_idx < 6 {
                night_events = night_events.saturating_add(1);
            }
            total_events = total_events.saturating_add(1);

            let local_date = local_dt.date_naive();
            active_date_set.insert(local_date);
            let bucket = daily_map.entry(local_date).or_default();
            match kind {
                EventKind::Post => bucket.posts = bucket.posts.saturating_add(1),
                EventKind::Story => bucket.stories = bucket.stories.saturating_add(1),
                EventKind::Repost => bucket.reposts = bucket.reposts.saturating_add(1),
                EventKind::Change => bucket.changes = bucket.changes.saturating_add(1),
            }
        }

        let mut max_cell: u32 = 0;
        let mut peak_day: usize = 0;
        let mut peak_hour: usize = 0;
        for (d, row) in matrix.iter().enumerate() {
            for (h, &cnt) in row.iter().enumerate() {
                if cnt > max_cell {
                    max_cell = cnt;
                    peak_day = d;
                    peak_hour = h;
                }
            }
        }

        let today_local = now_utc.with_timezone(&offset).date_naive();
        let start_date = today_local - Duration::days(calendar_days.saturating_sub(1));

        let mut max_day_total: u32 = 0;
        let mut day_cursor = start_date;
        while day_cursor <= today_local {
            if let Some(b) = daily_map.get(&day_cursor) {
                let t = b.posts + b.stories + b.reposts + b.changes;
                if t > max_day_total {
                    max_day_total = t;
                }
            }
            day_cursor += Duration::days(1);
        }

        let mut daily_calendar: Vec<ActivityDayCell> = Vec::with_capacity(calendar_days as usize);
        let mut cur = start_date;
        while cur <= today_local {
            let (posts, stories, reposts, changes) = match daily_map.get(&cur) {
                Some(b) => (b.posts, b.stories, b.reposts, b.changes),
                None => (0, 0, 0, 0),
            };
            let total = posts + stories + reposts + changes;
            let level = if total == 0 || max_day_total == 0 {
                0u8
            } else {
                let scaled = ((total as f64 / max_day_total as f64) * 4.0).ceil();
                scaled.clamp(1.0, 4.0) as u8
            };
            daily_calendar.push(ActivityDayCell {
                date: cur.format("%Y-%m-%d").to_string(),
                total,
                level,
                posts,
                stories,
                reposts,
                changes,
            });
            cur += Duration::days(1);
        }

        // Streaks across active dates
        let mut sorted_dates: Vec<NaiveDate> = active_date_set.iter().copied().collect();
        sorted_dates.sort_unstable();

        let mut longest_streak_days: u32 = 0;
        let mut run: u32 = 0;
        let mut prev_date: Option<NaiveDate> = None;
        for d in &sorted_dates {
            if let Some(prev) = prev_date {
                if *d == prev + Duration::days(1) {
                    run += 1;
                } else {
                    run = 1;
                }
            } else {
                run = 1;
            }
            if run > longest_streak_days {
                longest_streak_days = run;
            }
            prev_date = Some(*d);
        }

        let mut current_streak_days: u32 = 0;
        let streak_anchor = if active_date_set.contains(&today_local) {
            Some(today_local)
        } else {
            let yesterday = today_local - Duration::days(1);
            if active_date_set.contains(&yesterday) {
                Some(yesterday)
            } else {
                None
            }
        };
        if let Some(mut check_day) = streak_anchor {
            while active_date_set.contains(&check_day) {
                current_streak_days += 1;
                check_day -= Duration::days(1);
            }
        }

        let night_activity_pct = if total_events > 0 {
            ((night_events as f64 / total_events as f64) * 1000.0).round() / 10.0
        } else {
            0.0
        };

        Ok(ActivityHeatmapResponse {
            target_id: target_id.to_string(),
            range: range_norm.to_string(),
            category: category_norm.to_string(),
            tz_offset_minutes: clamped_tz,
            matrix_7x24: matrix,
            max_cell,
            daily_calendar,
            summary: ActivityHeatmapSummary {
                total_events,
                active_days: active_date_set.len() as u32,
                peak_day,
                peak_hour,
                peak_count: max_cell,
                night_activity_pct,
                current_streak_days,
                longest_streak_days,
                by_category,
            },
        })
    }
}
