//! 运行环境路径统一管理。
//!
//! 过去 `suite.rs` / `main.rs` / `nas_ops.rs` 等处都硬编码了 Termux 的目录
//! （`/data/data/com.termux/files/...`）。为了让 Hub 也能脱离 Termux、以内置引擎方式运行，
//! 这里把所有「根目录类」路径集中到一个模块，并支持用环境变量覆盖。
//!
//! 解析优先级（每一项都是「环境变量 → 回退 → Termux 默认」）：
//! - `HUB_HOME_DIR`：Hub 的家目录。回退 `HOME`，再回退 Termux 默认家目录。
//! - `HUB_BIN_DIR`：外部可执行文件目录（ffmpeg / aria2c / yt-dlp / ssh 等）。回退 `$PREFIX/bin`，再回退 Termux 默认。
//! - `HUB_NAS_ROOT`：NAS 数据根目录。回退 `/storage/emulated/0/NAS`。
//! - `SSL_CERT_FILE`：CA 证书包。回退 `$PREFIX/etc/tls/cert.pem`，再回退 Termux 默认。
//!
//! 不设置任何环境变量时，结果与旧版硬编码值（OPPO Termux 生产环境）完全一致。
//! 结果只在首次访问时解析一次并缓存（`OnceLock`），之后返回 `&'static Path`，调用方零成本。

use std::path::{Path, PathBuf};
use std::sync::OnceLock;

/// Termux 默认家目录（旧版硬编码值，作为最终回退）。
pub const DEFAULT_HOME_DIR: &str = "/data/data/com.termux/files/home";
/// Termux 默认可执行文件目录。
pub const DEFAULT_BIN_DIR: &str = "/data/data/com.termux/files/usr/bin";
/// Termux 默认 CA 证书包。
pub const DEFAULT_SSL_CERT_FILE: &str = "/data/data/com.termux/files/usr/etc/tls/cert.pem";
/// 默认 NAS 数据根。
pub const DEFAULT_NAS_ROOT: &str = "/storage/emulated/0/NAS";

/// 取非空（去空白后）的环境变量值。
fn env_nonempty(key: &str) -> Option<String> {
    std::env::var(key)
        .ok()
        .map(|v| v.trim().to_string())
        .filter(|v| !v.is_empty())
}

/// 纯函数：按「专用变量 → HOME → 默认」解析家目录，便于单测（不读真实环境）。
pub fn resolve_home(hub_home: Option<&str>, home: Option<&str>) -> PathBuf {
    hub_home
        .filter(|s| !s.trim().is_empty())
        .or(home.filter(|s| !s.trim().is_empty()))
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from(DEFAULT_HOME_DIR))
}

/// 纯函数：按「专用变量 → `$PREFIX/<suffix>` → 默认」解析前缀类路径。
pub fn resolve_prefixed(
    explicit: Option<&str>,
    prefix: Option<&str>,
    suffix: &str,
    default: &str,
) -> PathBuf {
    if let Some(p) = explicit.filter(|s| !s.trim().is_empty()) {
        return PathBuf::from(p);
    }
    if let Some(prefix) = prefix.filter(|s| !s.trim().is_empty()) {
        return Path::new(prefix).join(suffix);
    }
    PathBuf::from(default)
}

/// Hub 家目录（`nas-service/`、`.ssh/`、`wol.py` 等都在其下）。
pub fn home_dir() -> &'static Path {
    static V: OnceLock<PathBuf> = OnceLock::new();
    V.get_or_init(|| {
        resolve_home(
            env_nonempty("HUB_HOME_DIR").as_deref(),
            env_nonempty("HOME").as_deref(),
        )
    })
}

/// 外部可执行文件目录。
pub fn bin_dir() -> &'static Path {
    static V: OnceLock<PathBuf> = OnceLock::new();
    V.get_or_init(|| {
        resolve_prefixed(
            env_nonempty("HUB_BIN_DIR").as_deref(),
            env_nonempty("PREFIX").as_deref(),
            "bin",
            DEFAULT_BIN_DIR,
        )
    })
}

/// NAS 数据根目录。
pub fn nas_root() -> &'static Path {
    static V: OnceLock<PathBuf> = OnceLock::new();
    V.get_or_init(|| {
        PathBuf::from(env_nonempty("HUB_NAS_ROOT").unwrap_or_else(|| DEFAULT_NAS_ROOT.to_string()))
    })
}

/// CA 证书包路径（传给 OpenList 等子进程的 `SSL_CERT_FILE`）。
pub fn ssl_cert_file() -> &'static Path {
    static V: OnceLock<PathBuf> = OnceLock::new();
    V.get_or_init(|| {
        resolve_prefixed(
            env_nonempty("SSL_CERT_FILE").as_deref(),
            env_nonempty("PREFIX").as_deref(),
            "etc/tls/cert.pem",
            DEFAULT_SSL_CERT_FILE,
        )
    })
}

/// `~/nas-service`：所有配置、元数据与日志的统一落盘目录。
pub fn service_dir() -> PathBuf {
    home_dir().join("nas-service")
}

// 与 Android 根守护进程约定的固定位置。它们不属于 Termux 的 HOME 或 PREFIX，
// 也不允许用环境变量替换后拼接进 su 命令。
pub const BATTERY_PRIV_DIR: &str = "/data/local/tmp/my_au_nas";
pub const BATTERY_POLICY_FILE: &str = "/data/local/tmp/my_au_nas/oppo_battery_policy.json";
pub const BATTERY_POLICY_LEGACY_FILE: &str = "/data/local/tmp/oppo_battery_policy.json";
pub const BATTERY_PID_FILE: &str = "/data/local/tmp/my_au_nas/oppo-root-guard.pid";
pub const BATTERY_STATE_FILE: &str = "/data/local/tmp/oppo_battery_guard.json";
pub const CHARGE_NODE_CANDIDATES: &[&str] = &[
    "/sys/devices/virtual/oplus_chg/battery/mmi_charging_enable",
    "/sys/class/power_supply/battery/mmi_charging_enable",
    "/sys/class/power_supply/battery/charging_enabled",
];

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn 家目录_无环境变量时回退_termux_默认() {
        assert_eq!(resolve_home(None, None), PathBuf::from(DEFAULT_HOME_DIR));
        assert_eq!(resolve_home(Some("  "), Some("")), PathBuf::from(DEFAULT_HOME_DIR));
    }

    #[test]
    fn 家目录_优先级_专用变量高于_home() {
        assert_eq!(resolve_home(Some("/a"), Some("/b")), PathBuf::from("/a"));
        assert_eq!(resolve_home(None, Some("/b")), PathBuf::from("/b"));
    }

    #[test]
    fn 前缀类路径_三级回退() {
        assert_eq!(
            resolve_prefixed(Some("/x/bin"), Some("/p"), "bin", DEFAULT_BIN_DIR),
            PathBuf::from("/x/bin")
        );
        assert_eq!(
            resolve_prefixed(None, Some("/p"), "bin", DEFAULT_BIN_DIR),
            PathBuf::from("/p").join("bin")
        );
        assert_eq!(
            resolve_prefixed(None, None, "bin", DEFAULT_BIN_DIR),
            PathBuf::from(DEFAULT_BIN_DIR)
        );
    }
}
