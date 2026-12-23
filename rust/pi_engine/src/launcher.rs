use crate::json_mini::{self, escape_json_str, json_pair_array, json_str_array, JsonValue};
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Backend {
    Proot,
    Chroot,
}

#[derive(Debug, Clone)]
pub struct LaunchConfig {
    pub backend: Backend,
    pub rootfs: String,
    pub native_lib_dir: String,
    pub tmp_dir: String,
    pub shell: String,
    pub sdk_int: u32,
    pub has_root: bool,
    pub binds: Vec<String>,
    pub kill_on_exit: bool,
    pub link2symlink: bool,
    pub su_path: Option<String>,
}

impl LaunchConfig {
    pub fn from_json(input: &str) -> Result<Self, String> {
        let root = json_mini::parse(input)?;
        let req_str = |k: &str| -> Result<String, String> {
            root.get(k)
                .and_then(JsonValue::as_str)
                .map(|s| s.to_string())
                .ok_or_else(|| format!("missing string field '{}'", k))
        };
        let backend = match req_str("backend")?.as_str() {
            "proot" => Backend::Proot,
            "chroot" => Backend::Chroot,
            other => return Err(format!("unknown backend '{}'", other)),
        };
        let binds = match root.get("binds").and_then(JsonValue::as_array) {
            Some(arr) => arr
                .iter()
                .filter_map(JsonValue::as_str)
                .map(|s| s.to_string())
                .collect(),
            None => Vec::new(),
        };
        Ok(Self {
            backend,
            rootfs: req_str("rootfs")?,
            native_lib_dir: req_str("native_lib_dir")?,
            tmp_dir: req_str("tmp_dir")?,
            shell: req_str("shell")?,
            sdk_int: root.get("sdk_int").and_then(JsonValue::as_u64).unwrap_or(35) as u32,
            has_root: root.get("has_root").and_then(JsonValue::as_bool).unwrap_or(false),
            binds,
            kill_on_exit: root
                .get("kill_on_exit")
                .and_then(JsonValue::as_bool)
                .unwrap_or(true),
            link2symlink: root
                .get("link2symlink")
                .and_then(JsonValue::as_bool)
                .unwrap_or(true),
            su_path: root.get("su_path").and_then(JsonValue::as_str).map(|s| s.to_string()),
        })
    }
}

#[derive(Debug, Clone)]
pub struct LaunchPlan {
    pub executable: String,
    pub args: Vec<String>,
    pub env: Vec<(String, String)>,
    pub warnings: Vec<String>,
}

impl LaunchPlan {
    pub fn to_json(&self) -> String {
        format!(
            r#"{{"executable":{},"args":{},"env":{},"warnings":{}}}"#,
            escape_json_str(&self.executable),
            json_str_array(&self.args),
            json_pair_array(&self.env),
            json_str_array(&self.warnings),
        )
    }
}

/// Resuelve symlinks típicos de Android (como /sdcard -> /storage/self/primary)
/// para evitar rechazos de SELinux en binds de proot/chroot.
pub fn resolve_android_path(path: &str, sdk_int: u32) -> PathBuf {
    if path == "/sdcard" && sdk_int >= 34 {
        return PathBuf::from("/storage/self/primary");
    }
    let p = Path::new(path);
    std::fs::canonicalize(p).unwrap_or_else(|_| p.to_path_buf())
}

pub fn build_launch_plan(cfg: &LaunchConfig) -> LaunchPlan {
    let mut warnings = Vec::new();
    let mut args = Vec::new();
    let mut env = vec![
        ("HOME".into(), "/root".into()),
        ("TERM".into(), "xterm-256color".into()),
        ("COLORTERM".into(), "truecolor".into()),
        ("LANG".into(), "C.UTF-8".into()),
        (
            "PATH".into(),
            "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin".into(),
        ),
    ];

    match cfg.backend {
        Backend::Proot => {
            let proot_bin = format!("{}/libproot.so", cfg.native_lib_dir);
            let loader_bin = format!("{}/libproot_loader.so", cfg.native_lib_dir);
            if !Path::new(&proot_bin).exists() {
                warnings.push("libproot.so aún no empaquetado en nativeLibraryDir".into());
            }
            if !Path::new(&loader_bin).exists() {
                warnings.push("libproot_loader.so no encontrado en nativeLibraryDir".into());
            }
            if !Path::new(&format!("{}/bin/sh", cfg.rootfs)).exists() {
                warnings.push(format!("rootfs no instalado en {}", cfg.rootfs));
            }
            env.push(("PROOT_TMP_DIR".into(), cfg.tmp_dir.clone()));
            env.push(("PROOT_LOADER".into(), loader_bin));
            // Android 15 W^X: desactivar seccomp acelerado cuando el kernel bloquea ptrace-seccomp
            if cfg.sdk_int >= 35 {
                env.push(("PROOT_NO_SECCOMP".into(), "1".into()));
            }
            args.push("-0".into()); // UID/GID virtual root
            if cfg.link2symlink {
                args.push("--link2symlink".into());
            }
            if cfg.kill_on_exit {
                args.push("--kill-on-exit".into());
            }
            args.push("-r".into());
            args.push(cfg.rootfs.clone());
            args.push("-w".into());
            args.push("/root".into());

            for bind in &cfg.binds {
                let real = resolve_android_path(bind, cfg.sdk_int);
                let real_s = real.to_string_lossy();
                if bind == "/sdcard" && cfg.sdk_int >= 34 {
                    args.push("--bind=/storage/self/primary=/sdcard".into());
                } else {
                    args.push(format!("--bind={}={}", real_s, bind));
                }
            }

            let effective_shell = {
                let candidate = format!("{}/{}", cfg.rootfs.trim_end_matches('/'), cfg.shell.trim_start_matches('/'));
                if Path::new(&candidate).exists() {
                    cfg.shell.clone()
                } else {
                    "/bin/sh".to_string()
                }
            };

            args.push(effective_shell);
            args.push("-l".into());

            LaunchPlan {
                executable: proot_bin,
                args,
                env,
                warnings,
            }
        }
        Backend::Chroot => {
            if !cfg.has_root {
                warnings.push("chroot requiere root; usando fallback seguro en proot".into());
                let mut fallback = cfg.clone();
                fallback.backend = Backend::Proot;
                let mut plan = build_launch_plan(&fallback);
                let mut merged = warnings;
                merged.append(&mut plan.warnings);
                plan.warnings = merged;
                return plan;
            }
            let mut script_lines = vec![
                format!("ROOTFS='{}'", cfg.rootfs.replace('\'', "'\\''")),
                "mkdir -p \"$ROOTFS/dev\" \"$ROOTFS/proc\" \"$ROOTFS/sys\" \"$ROOTFS/tmp\"".into(),
                "mount --bind /dev \"$ROOTFS/dev\" 2>/dev/null || true".into(),
                "mount -t proc proc \"$ROOTFS/proc\" 2>/dev/null || true".into(),
                "mount -t sysfs sys \"$ROOTFS/sys\" 2>/dev/null || true".into(),
            ];
            for bind in &cfg.binds {
                if matches!(bind.as_str(), "/dev" | "/proc" | "/sys" | "/tmp") {
                    continue;
                }
                let real = resolve_android_path(bind, cfg.sdk_int);
                let target = format!("\"$ROOTFS{}\"", bind);
                script_lines.push(format!(
                    "mkdir -p {} && mount --bind '{}' {} 2>/dev/null || true",
                    target,
                    real.display().to_string().replace('\'', "'\\''"),
                    target
                ));
            }
            let effective_shell = {
                let candidate = format!("{}/{}", cfg.rootfs.trim_end_matches('/'), cfg.shell.trim_start_matches('/'));
                if Path::new(&candidate).exists() {
                    cfg.shell.clone()
                } else {
                    "/bin/sh".to_string()
                }
            };
            script_lines.push(format!(
                "exec chroot \"$ROOTFS\" /usr/bin/env -i HOME=/root TERM=xterm-256color PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin {} -l",
                effective_shell
            ));

            let su_exe = cfg.su_path.clone().unwrap_or_else(|| "/system/bin/su".into());
            LaunchPlan {
                executable: su_exe,
                args: vec!["-c".into(), script_lines.join(" && ")],
                env,
                warnings,
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bind_sdcard_android14_and_15() {
        let cfg = LaunchConfig {
            backend: Backend::Proot,
            rootfs: "/data/user/0/app/files/rootfs".into(),
            native_lib_dir: "/data/app/lib/arm64".into(),
            tmp_dir: "/data/user/0/app/cache".into(),
            shell: "/bin/bash".into(),
            sdk_int: 35,
            has_root: false,
            binds: vec!["/sdcard".into(), "/dev".into(), "/proc".into()],
            kill_on_exit: true,
            link2symlink: true,
            su_path: None,
        };
        let plan = build_launch_plan(&cfg);
        assert!(plan.args.iter().any(|a| a == "--bind=/storage/self/primary=/sdcard"));
        assert!(plan.env.iter().any(|(k, v)| k == "PROOT_NO_SECCOMP" && v == "1"));
    }

    #[test]
    fn chroot_without_root_falls_back_to_proot() {
        let cfg = LaunchConfig {
            backend: Backend::Chroot,
            rootfs: "/data/user/0/app/files/rootfs".into(),
            native_lib_dir: "/data/app/lib/arm64".into(),
            tmp_dir: "/data/user/0/app/cache".into(),
            shell: "/bin/sh".into(),
            sdk_int: 34,
            has_root: false,
            binds: vec!["/dev".into(), "/proc".into()],
            kill_on_exit: true,
            link2symlink: true,
            su_path: None,
        };
        let plan = build_launch_plan(&cfg);
        assert!(plan.executable.ends_with("libproot.so"));
        assert!(plan.warnings.iter().any(|w| w.contains("chroot requiere root")));
    }

    #[test]
    fn roundtrip_config_json() {
        let raw = r#"{"backend":"proot","rootfs":"/r","native_lib_dir":"/lib","tmp_dir":"/tmp","shell":"/bin/sh","sdk_int":35,"has_root":false,"binds":["/sdcard","/dev"],"kill_on_exit":true,"link2symlink":true}"#;
        let cfg = LaunchConfig::from_json(raw).expect("valid json");
        assert_eq!(cfg.backend, Backend::Proot);
        assert_eq!(cfg.sdk_int, 35);
        assert_eq!(cfg.binds, vec!["/sdcard", "/dev"]);
        let out = build_launch_plan(&cfg).to_json();
        assert!(out.contains("PROOT_NO_SECCOMP"));
        assert!(out.contains("/storage/self/primary=/sdcard"));
    }
}
