//! 记录有限窗口内的容量、温度与充电状态。正常样本降频，异常及恢复事件不应被降频吞掉。
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

const MAX_DAYS: i64 = 90;
const MAX_SAMPLES: usize = 4320;
const MIN_INTERVAL_MS: i64 = 25 * 60 * 1000;
const CRITICAL_FREE_BYTES: u64 = 2 * 1024 * 1024 * 1024;
const LOW_SPACE_RATIO: f64 = 0.05;
const GAP_THRESHOLD_MS: i64 = 3 * 3_600_000;
const MAX_GAPS: usize = 50;
const HIGH_TEMP_WARN: f32 = 42.0;
const HIGH_TEMP_CRITICAL: f32 = 46.0;
const FUTURE_TOLERANCE_MS: i64 = 600_000;
const MS_PER_DAY: i64 = 86_400_000;

static HISTORY_LOCK: OnceLock<Mutex<()>> = OnceLock::new();

fn lock_history() -> std::sync::MutexGuard<'static, ()> {
    HISTORY_LOCK
        .get_or_init(|| Mutex::new(()))
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

#[derive(Serialize, Deserialize, Debug, Clone)]
pub struct HealthSample {
    pub ts_ms: i64,
    pub free_bytes: u64,
    pub total_bytes: u64,
    pub temp_c: f32,
    pub battery_pct: i32,
    // 老版本历史记录没有充电诊断字段，反序列化缺省不应导致整份历史消失。
    #[serde(default)]
    pub charge_anomaly: String,
    #[serde(default)]
    pub stalled_minutes: u64,
}

#[derive(Serialize, Deserialize, Debug, Clone)]
pub struct HealthGap {
    pub from_ts_ms: i64,
    pub to_ts_ms: i64,
    pub duration_min: i64,
}

#[derive(Serialize, Deserialize, Debug, Clone)]
pub struct HealthAlert {
    pub code: String,
    pub level: String,
    pub message: String,
    pub ts_ms: i64,
}

#[derive(Serialize, Deserialize, Debug, Clone)]
pub struct HealthHistoryResponse {
    pub days: u32,
    pub sample_count: usize,
    pub samples: Vec<HealthSample>,
    pub gaps: Vec<HealthGap>,
    pub alerts: Vec<HealthAlert>,
    pub latest: Option<HealthSample>,
}

pub fn default_history_path() -> PathBuf {
    crate::paths::service_dir()
        .join("health_history.json")
}

fn normalize_days(days: u32) -> u32 {
    match days {
        7 | 30 | 90 => days,
        _ => 7,
    }
}

fn load_samples(path: &Path) -> Vec<HealthSample> {
    let raw = match fs::read_to_string(path) {
        Ok(s) => s,
        Err(_) => return Vec::new(),
    };
    let mut samples: Vec<HealthSample> = serde_json::from_str(&raw).unwrap_or_default();
    samples.sort_by_key(|s| s.ts_ms);
    samples
}

fn save_samples(path: &Path, samples: &[HealthSample]) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
    }
    let json = serde_json::to_string(samples).map_err(|e| e.to_string())?;
    let mut tmp_os = path.as_os_str().to_owned();
    tmp_os.push(".tmp");
    let tmp_path = PathBuf::from(tmp_os);
    fs::write(&tmp_path, json).map_err(|e| e.to_string())?;
    if let Err(e) = fs::rename(&tmp_path, path) {
        let _ = fs::remove_file(&tmp_path);
        return Err(e.to_string());
    }
    Ok(())
}

fn is_critical_low_space(s: &HealthSample) -> bool {
    if s.total_bytes == 0 {
        return false;
    }
    s.free_bytes < CRITICAL_FREE_BYTES || (s.free_bytes as f64 / s.total_bytes as f64) < LOW_SPACE_RATIO
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

pub fn record_sample(sample: HealthSample) -> Result<bool, String> {
    record_sample_in(&default_history_path(), sample)
}

pub fn record_sample_in(path: &Path, sample: HealthSample) -> Result<bool, String> {
    let _guard = lock_history();

    let mut samples = load_samples(path);
    let cutoff = sample.ts_ms - MAX_DAYS * MS_PER_DAY;
    samples.retain(|s| s.ts_ms >= cutoff);
    samples.sort_by_key(|s| s.ts_ms);

    if let Some(last) = samples.last() {
        let delta = sample.ts_ms - last.ts_ms;
        if delta >= 0
            && delta < MIN_INTERVAL_MS
            && sample.charge_anomaly == last.charge_anomaly
            && sample.temp_c < HIGH_TEMP_WARN
            && !is_critical_low_space(&sample)
        {
            return Ok(false);
        }
    }

    samples.push(sample);
    samples.sort_by_key(|s| s.ts_ms);
    if samples.len() > MAX_SAMPLES {
        let excess = samples.len() - MAX_SAMPLES;
        samples.drain(0..excess);
    }

    save_samples(path, &samples)?;
    Ok(true)
}

pub fn get_history(days: u32) -> Result<HealthHistoryResponse, String> {
    get_history_in(&default_history_path(), days, now_ms())
}

pub fn get_history_in(
    path: &Path,
    days: u32,
    now_ms: i64,
) -> Result<HealthHistoryResponse, String> {
    let days = normalize_days(days);
    let _guard = lock_history();

    let samples = load_samples(path);

    let cutoff = now_ms - (days as i64) * MS_PER_DAY;
    let upper = now_ms.saturating_add(FUTURE_TOLERANCE_MS);

    let mut filtered: Vec<HealthSample> = samples
        .into_iter()
        .filter(|s| s.ts_ms >= cutoff && s.ts_ms <= upper)
        .collect();
    filtered.sort_by_key(|s| s.ts_ms);

    let mut gaps: Vec<HealthGap> = Vec::new();
    for pair in filtered.windows(2) {
        let delta = pair[1].ts_ms - pair[0].ts_ms;
        if delta > GAP_THRESHOLD_MS {
            gaps.push(HealthGap {
                from_ts_ms: pair[0].ts_ms,
                to_ts_ms: pair[1].ts_ms,
                duration_min: delta / 60_000,
            });
            if gaps.len() >= MAX_GAPS {
                break;
            }
        }
    }

    let latest = filtered.last().cloned();

    let mut alerts: Vec<HealthAlert> = Vec::new();

    if let Some(latest_ref) = latest.as_ref() {
        // 只看最新状态，恢复供电后不让昨日的停充继续显示为当前告警。
        if matches!(latest_ref.charge_anomaly.as_str(), "charging_stalled" | "charge_stalled" | "critical_drain") {
            let critical = latest_ref.charge_anomaly == "critical_drain";
            alerts.push(HealthAlert {
                code: "charge_stalled".into(),
                level: if critical { "critical" } else { "warn" }.into(),
                message: format!("充电已停滞 {} 分钟，当前电量 {}%", latest_ref.stalled_minutes, latest_ref.battery_pct),
                ts_ms: latest_ref.ts_ms,
            });
        }
        if latest_ref.total_bytes > 0
            && (latest_ref.free_bytes < CRITICAL_FREE_BYTES
                || (latest_ref.free_bytes as f64 / latest_ref.total_bytes as f64) < LOW_SPACE_RATIO)
        {
            let pct = (latest_ref.free_bytes as f64 / latest_ref.total_bytes as f64) * 100.0;
            alerts.push(HealthAlert {
                code: "low_space".to_string(),
                level: "warn".to_string(),
                message: format!(
                    "Free space critically low: {:.1}% ({} / {} bytes)",
                    pct, latest_ref.free_bytes, latest_ref.total_bytes
                ),
                ts_ms: latest_ref.ts_ms,
            });
        }
    }

    let twenty_four_hour_cutoff = now_ms - MS_PER_DAY;
    let mut hottest: Option<HealthSample> = None;
    for s in &filtered {
        if s.ts_ms < twenty_four_hour_cutoff {
            continue;
        }
        if s.temp_c >= HIGH_TEMP_WARN {
            match &hottest {
                Some(h) if s.temp_c < h.temp_c => {}
                _ => hottest = Some(s.clone()),
            }
        }
    }
    if let Some(h) = hottest {
        let level = if h.temp_c >= HIGH_TEMP_CRITICAL {
            "critical"
        } else {
            "warn"
        };
        alerts.push(HealthAlert {
            code: "high_temp".to_string(),
            level: level.to_string(),
            message: format!("High temperature detected: {:.1}C", h.temp_c),
            ts_ms: h.ts_ms,
        });
    }

    if !gaps.is_empty() {
        let last_ts = gaps
            .last()
            .map(|g| g.to_ts_ms)
            .unwrap_or_else(|| now_ms);
        alerts.push(HealthAlert {
            code: "collection_gap".to_string(),
            level: "info".to_string(),
            message: format!("{} collection gap(s) detected", gaps.len()),
            ts_ms: last_ts,
        });
    }

    let sample_count = filtered.len();

    Ok(HealthHistoryResponse {
        days,
        sample_count,
        samples: filtered,
        gaps,
        alerts,
        latest,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    static TEST_SERIAL: OnceLock<Mutex<()>> = OnceLock::new();

    fn test_lock() -> std::sync::MutexGuard<'static, ()> {
        TEST_SERIAL
            .get_or_init(|| Mutex::new(()))
            .lock()
            .unwrap_or_else(|e| e.into_inner())
    }

    fn tmp_path(name: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let mut p = std::env::temp_dir();
        p.push(format!("grammer_hub_health_test_{}_{}.json", name, nanos));
        p
    }

    fn sample(ts: i64, free: u64, total: u64, temp: f32) -> HealthSample {
        HealthSample {
            ts_ms: ts,
            free_bytes: free,
            total_bytes: total,
            temp_c: temp,
            battery_pct: 100,
            charge_anomaly: String::new(),
            stalled_minutes: 0,
        }
    }

    fn write_direct(path: &Path, samples: &[HealthSample]) {
        save_samples(path, samples).expect("write test data");
    }

    const NOW: i64 = 1_700_000_000_000;
    const DAY: i64 = 86_400_000;

    #[test]
    fn test_days_filtering() {
        let _guard = test_lock();
        let p = tmp_path("days");
        let samples = vec![
            sample(NOW - 100 * DAY, 500, 500, 20.0),
            sample(NOW - 50 * DAY, 500, 500, 20.0),
            sample(NOW - 20 * DAY, 500, 500, 20.0),
            sample(NOW - 5 * DAY, 500, 500, 20.0),
            sample(NOW - 1 * DAY, 500, 500, 20.0),
        ];
        write_direct(&p, &samples);

        let r7 = get_history_in(&p, 7, NOW).unwrap();
        assert_eq!(r7.days, 7);
        assert_eq!(r7.sample_count, 2);
        assert!(r7.samples.iter().all(|s| s.ts_ms >= NOW - 7 * DAY));

        let r30 = get_history_in(&p, 30, NOW).unwrap();
        assert_eq!(r30.days, 30);
        assert_eq!(r30.sample_count, 3);
        assert!(r30.samples.iter().all(|s| s.ts_ms >= NOW - 30 * DAY));

        let r90 = get_history_in(&p, 90, NOW).unwrap();
        assert_eq!(r90.days, 90);
        assert_eq!(r90.sample_count, 4);
        assert!(r90.samples.iter().all(|s| s.ts_ms >= NOW - 90 * DAY));

        let _ = fs::remove_file(&p);
    }

    #[test]
    fn test_invalid_days_fallback() {
        let _guard = test_lock();
        let p = tmp_path("invalid");
        let _ = fs::write(&p, "[]");

        for days in [0u32, 1, 15, 45, 1000, u32::MAX] {
            let r = get_history_in(&p, days, NOW).unwrap();
            assert_eq!(r.days, 7, "days={} should normalize to 7", days);
        }

        let _ = fs::remove_file(&p);
    }

    #[test]
    fn test_low_space_and_high_temp_dedup() {
        let _guard = test_lock();
        let p = tmp_path("alerts");
        let samples = vec![
            sample(NOW - 3 * DAY, 500, 500, 30.0),
            sample(NOW - 2 * DAY, 500, 500, 43.0),
            sample(NOW - 1 * DAY, 500, 500, 47.5),
            sample(NOW - 1000, 50 * 1024 * 1024, 100 * 1024 * 1024 * 1024, 44.0),
        ];
        write_direct(&p, &samples);

        let r = get_history_in(&p, 7, NOW).unwrap();

        let low: Vec<_> = r.alerts.iter().filter(|a| a.code == "low_space").collect();
        assert_eq!(low.len(), 1, "low_space should be deduplicated");
        assert_eq!(low[0].level, "warn");

        let high: Vec<_> = r.alerts.iter().filter(|a| a.code == "high_temp").collect();
        assert_eq!(high.len(), 1, "high_temp should be deduplicated");
        assert_eq!(high[0].level, "critical");

        let all_low: Vec<_> = r.alerts.iter().filter(|a| a.code == "low_space").collect();
        assert!(all_low.len() <= 1);

        let _ = fs::remove_file(&p);
    }

    #[test]
    fn test_gap_detection() {
        let _guard = test_lock();
        let p = tmp_path("gaps");
        let hour = 3_600_000i64;

        let samples = vec![
            sample(NOW - 10 * hour, 500, 500, 20.0),
            sample(NOW - 9 * hour, 500, 500, 20.0),
            sample(NOW - 4 * hour, 500, 500, 20.0),
            sample(NOW - 3 * hour, 500, 500, 20.0),
        ];
        write_direct(&p, &samples);

        let r = get_history_in(&p, 7, NOW).unwrap();
        assert_eq!(r.gaps.len(), 1);
        assert_eq!(r.gaps[0].from_ts_ms, NOW - 9 * hour);
        assert_eq!(r.gaps[0].to_ts_ms, NOW - 4 * hour);
        assert_eq!(r.gaps[0].duration_min, 5 * 60);

        let gap_alerts: Vec<_> = r.alerts.iter().filter(|a| a.code == "collection_gap").collect();
        assert_eq!(gap_alerts.len(), 1);
        assert_eq!(gap_alerts[0].level, "info");

        let no_gap_ts: Vec<HealthSample> = (0..4i64)
            .map(|i| sample(NOW - (4 - i) * hour, 500, 500, 20.0))
            .collect();
        write_direct(&p, &no_gap_ts);
        let r2 = get_history_in(&p, 7, NOW).unwrap();
        assert_eq!(r2.gaps.len(), 0);
        assert!(r2.alerts.iter().all(|a| a.code != "collection_gap"));

        let _ = fs::remove_file(&p);
    }

    #[test]
    fn legacy_sample_and_charge_transitions() {
        let p = tmp_path("charge");
        let old: HealthSample = serde_json::from_str(
            r#"{"ts_ms":1,"free_bytes":0,"total_bytes":0,"temp_c":20,"battery_pct":41}"#
        ).unwrap();
        assert!(old.charge_anomaly.is_empty());
        let mut s = sample(NOW - 10, 0, 0, 22.0);
        for (state, level) in [("charging_stalled", "warn"), ("critical_drain", "critical"), ("", "")] {
            s.charge_anomaly = state.into();
            s.stalled_minutes = 30;
            s.ts_ms += 1;
            assert!(record_sample_in(&p, s.clone()).unwrap());
            let history = get_history_in(&p, 7, NOW).unwrap();
            let alert = history.alerts.iter().find(|a| a.code == "charge_stalled");
            assert_eq!(alert.map(|a| a.level.as_str()).unwrap_or(""), level);
        }
        fs::remove_file(p).unwrap();
    }
}
