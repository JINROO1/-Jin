//! Motor PTY POSIX nativo en Rust para Android bionic (API 35+, ARM64 y x86_64).
//! Permite sesiones interactivas reales para /system/bin/sh, libproot.so y chroot
//! sin dependencias externas ni proc-macros.

use crate::json_mini::{self, escape_json_str, JsonValue};
use std::ffi::{c_char, c_int, c_short, c_uint, c_ulong, c_ushort, c_void, CString};

// Constantes exactas verificadas en Android NDK r27c sysroot (asm-generic/*):
const O_RDWR: c_int = 0x2;
const O_NOCTTY: c_int = 0x100;
const O_NONBLOCK: c_int = 0x800;
const O_CLOEXEC: c_int = 0x80000;
const F_GETFL: c_int = 3;
const F_SETFL: c_int = 4;
const TIOCSCTTY: c_ulong = 0x540E;
const TIOCSWINSZ: c_ulong = 0x5414;
const POLLIN: c_short = 0x0001;
const POLLERR: c_short = 0x0008;
const POLLHUP: c_short = 0x0010;
const SIGHUP: c_int = 1;
const SIGTERM: c_int = 15;
const SIGKILL: c_int = 9;
const WNOHANG: c_int = 1;
const X_OK: c_int = 1;

#[repr(C)]
struct WinSize {
    ws_row: c_ushort,
    ws_col: c_ushort,
    ws_xpixel: c_ushort,
    ws_ypixel: c_ushort,
}

#[repr(C)]
struct PollFd {
    fd: c_int,
    events: c_short,
    revents: c_short,
}

extern "C" {
    fn posix_openpt(flags: c_int) -> c_int;
    fn grantpt(fd: c_int) -> c_int;
    fn unlockpt(fd: c_int) -> c_int;
    fn ptsname_r(fd: c_int, buf: *mut c_char, buflen: usize) -> c_int;
    fn open(pathname: *const c_char, flags: c_int, ...) -> c_int;
    fn close(fd: c_int) -> c_int;
    fn read(fd: c_int, buf: *mut c_void, count: usize) -> isize;
    fn write(fd: c_int, buf: *const c_void, count: usize) -> isize;
    fn ioctl(fd: c_int, request: c_ulong, ...) -> c_int;
    fn fcntl(fd: c_int, cmd: c_int, ...) -> c_int;
    fn fork() -> c_int;
    fn setsid() -> c_int;
    fn dup2(oldfd: c_int, newfd: c_int) -> c_int;
    fn chdir(path: *const c_char) -> c_int;
    fn execve(
        filename: *const c_char,
        argv: *const *const c_char,
        envp: *const *const c_char,
    ) -> c_int;
    fn _exit(status: c_int) -> !;
    fn kill(pid: c_int, sig: c_int) -> c_int;
    fn waitpid(pid: c_int, status: *mut c_int, options: c_int) -> c_int;
    fn poll(fds: *mut PollFd, nfds: c_ulong, timeout: c_int) -> c_int;
    fn access(pathname: *const c_char, mode: c_int) -> c_int;
}

pub fn spawn_from_json(config_json: &str) -> String {
    let root = match json_mini::parse(config_json) {
        Ok(v) => v,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e)),
    };

    let Some(program) = root.get("program").and_then(JsonValue::as_str) else {
        return r#"{"ok":false,"error":"missing program"}"#.into();
    };
    let cwd = root.get("cwd").and_then(JsonValue::as_str).unwrap_or("/");
    let rows = root.get("rows").and_then(JsonValue::as_u64).unwrap_or(32) as u16;
    let cols = root.get("cols").and_then(JsonValue::as_u64).unwrap_or(80) as u16;

    let mut args_vec: Vec<CString> = Vec::new();
    let Ok(prog_c) = CString::new(program) else {
        return r#"{"ok":false,"error":"invalid program string"}"#.into();
    };
    args_vec.push(prog_c.clone());
    if let Some(arr) = root.get("args").and_then(JsonValue::as_array) {
        for item in arr {
            if let Some(s) = item.as_str() {
                if let Ok(c) = CString::new(s) {
                    args_vec.push(c);
                }
            }
        }
    }

    let mut env_vec: Vec<CString> = Vec::new();
    if let Some(arr) = root.get("env").and_then(JsonValue::as_array) {
        for pair in arr {
            if let Some(items) = pair.as_array() {
                if items.len() == 2 {
                    if let (Some(k), Some(v)) = (items[0].as_str(), items[1].as_str()) {
                        if let Ok(c) = CString::new(format!("{}={}", k, v)) {
                            env_vec.push(c);
                        }
                    }
                }
            }
        }
    }

    let Ok(cwd_c) = CString::new(cwd) else {
        return r#"{"ok":false,"error":"invalid cwd"}"#.into();
    };

    let mut arg_ptrs: Vec<*const c_char> = args_vec.iter().map(|c| c.as_ptr()).collect();
    arg_ptrs.push(std::ptr::null());
    let mut env_ptrs: Vec<*const c_char> = env_vec.iter().map(|c| c.as_ptr()).collect();
    env_ptrs.push(std::ptr::null());

    unsafe {
        let master_fd = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
        if master_fd < 0 {
            return r#"{"ok":false,"error":"posix_openpt failed"}"#.into();
        }
        if grantpt(master_fd) != 0 || unlockpt(master_fd) != 0 {
            close(master_fd);
            return r#"{"ok":false,"error":"grantpt/unlockpt failed"}"#.into();
        }
        let mut name_buf = [0u8; 128];
        if ptsname_r(master_fd, name_buf.as_mut_ptr() as *mut c_char, name_buf.len()) != 0 {
            close(master_fd);
            return r#"{"ok":false,"error":"ptsname_r failed"}"#.into();
        }

        let ws = WinSize {
            ws_row: rows.max(4),
            ws_col: cols.max(16),
            ws_xpixel: 0,
            ws_ypixel: 0,
        };
        ioctl(master_fd, TIOCSWINSZ, &ws as *const WinSize);

        let pid = fork();
        if pid < 0 {
            close(master_fd);
            return r#"{"ok":false,"error":"fork failed"}"#.into();
        }

        if pid == 0 {
            // Proceso hijo: nueva sesión + terminal de control slave PTY
            close(master_fd);
            setsid();
            let slave_fd = open(name_buf.as_ptr() as *const c_char, O_RDWR);
            if slave_fd < 0 {
                _exit(126);
            }
            ioctl(slave_fd, TIOCSCTTY, 0 as c_int);
            ioctl(slave_fd, TIOCSWINSZ, &ws as *const WinSize);
            dup2(slave_fd, 0);
            dup2(slave_fd, 1);
            dup2(slave_fd, 2);
            if slave_fd > 2 {
                close(slave_fd);
            }
            let _ = chdir(cwd_c.as_ptr());
            let mut resolved_prog = prog_c;
            if !program.contains('/') {
                let search_dirs = [
                    "/system/bin",
                    "/system/xbin",
                    "/vendor/bin",
                    "/sbin",
                    "/su/bin",
                    "/data/local/xbin",
                    "/data/local/bin",
                ];
                for dir in search_dirs {
                    let cand = format!("{}/{}", dir, program);
                    if let Ok(cand_c) = CString::new(cand.as_str()) {
                        if access(cand_c.as_ptr(), X_OK) == 0 {
                            resolved_prog = cand_c;
                            break;
                        }
                    }
                }
            }
            execve(resolved_prog.as_ptr(), arg_ptrs.as_ptr(), env_ptrs.as_ptr());
            _exit(127);
        }

        // Proceso padre: modo no bloqueante en master_fd
        let flags = fcntl(master_fd, F_GETFL, 0 as c_int);
        if flags >= 0 {
            fcntl(master_fd, F_SETFL, flags | O_NONBLOCK);
        }

        format!(
            r#"{{"ok":true,"pid":{},"master_fd":{}}}"#,
            pid, master_fd
        )
    }
}

use std::sync::Mutex;

static UTF8_PENDING: Mutex<Vec<(i32, Vec<u8>)>> = Mutex::new(Vec::new());

fn decode_utf8_streaming(master_fd: i32, incoming: &[u8]) -> String {
    let mut combined = {
        let mut guard = UTF8_PENDING.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(pos) = guard.iter().position(|(fd, _)| *fd == master_fd) {
            let mut prev = guard.remove(pos).1;
            prev.extend_from_slice(incoming);
            prev
        } else {
            incoming.to_vec()
        }
    };

    let (valid_str, remainder) = match std::str::from_utf8(&combined) {
        Ok(s) => (s.to_string(), Vec::new()),
        Err(err) => {
            let valid_up_to = err.valid_up_to();
            match err.error_len() {
                None => {
                    let valid = String::from_utf8_lossy(&combined[..valid_up_to]).into_owned();
                    let rem = combined.split_off(valid_up_to);
                    (valid, rem)
                }
                Some(_) => (String::from_utf8_lossy(&combined).into_owned(), Vec::new()),
            }
        }
    };

    if !remainder.is_empty() && remainder.len() <= 4 {
        let mut guard = UTF8_PENDING.lock().unwrap_or_else(|e| e.into_inner());
        guard.push((master_fd, remainder));
    }
    valid_str
}

fn clear_utf8_pending(master_fd: i32) {
    if let Ok(mut guard) = UTF8_PENDING.lock() {
        guard.retain(|(fd, _)| *fd != master_fd);
    }
}

pub fn read_chunk_json(master_fd: i32, max_bytes: usize, timeout_ms: i32) -> String {
    if master_fd < 0 {
        return r#"{"ok":false,"eof":true,"data":""}"#.into();
    }
    let cap = max_bytes.clamp(256, 32768);
    let mut pfd = PollFd {
        fd: master_fd,
        events: POLLIN,
        revents: 0,
    };
    unsafe {
        let pr = poll(&mut pfd as *mut PollFd, 1, timeout_ms.clamp(0, 500));
        if pr < 0 {
            return r#"{"ok":false,"eof":true,"data":""}"#.into();
        }
        if pr == 0 {
            return r#"{"ok":true,"eof":false,"data":""}"#.into();
        }
        if (pfd.revents & POLLIN) == 0 && (pfd.revents & (POLLHUP | POLLERR)) != 0 {
            return r#"{"ok":true,"eof":true,"data":""}"#.into();
        }
        let mut buf = vec![0u8; cap];
        let n = read(master_fd, buf.as_mut_ptr() as *mut c_void, buf.len());
        if n > 0 {
            let text = decode_utf8_streaming(master_fd, &buf[..n as usize]);
            format!(
                r#"{{"ok":true,"eof":false,"data":{}}}"#,
                escape_json_str(&text)
            )
        } else if n == 0 {
            r#"{"ok":true,"eof":true,"data":""}"#.into()
        } else {
            // EAGAIN o EIO tras cierre del slave
            if (pfd.revents & (POLLHUP | POLLERR)) != 0 {
                r#"{"ok":true,"eof":true,"data":""}"#.into()
            } else {
                r#"{"ok":true,"eof":false,"data":""}"#.into()
            }
        }
    }
}

pub fn write_bytes(master_fd: i32, data: &str) -> i32 {
    if master_fd < 0 || data.is_empty() {
        return 0;
    }
    let bytes = data.as_bytes();
    unsafe {
        let written = write(master_fd, bytes.as_ptr() as *const c_void, bytes.len());
        if written < 0 {
            -1
        } else {
            written as i32
        }
    }
}

pub fn resize_pty(master_fd: i32, rows: i32, cols: i32) -> bool {
    if master_fd < 0 {
        return false;
    }
    let ws = WinSize {
        ws_row: rows.clamp(4, 300) as c_ushort,
        ws_col: cols.clamp(16, 400) as c_ushort,
        ws_xpixel: 0,
        ws_ypixel: 0,
    };
    unsafe { ioctl(master_fd, TIOCSWINSZ, &ws as *const WinSize) == 0 }
}

pub fn close_pty(master_fd: i32, pid: i32) -> i32 {
    clear_utf8_pending(master_fd);
    let mut exit_code: c_int = -1;
    unsafe {
        if master_fd >= 0 {
            close(master_fd);
        }
        if pid > 0 {
            let _ = kill(pid, SIGHUP);
            let _ = kill(pid, SIGTERM);
            let mut status: c_int = 0;
            let waited = waitpid(pid, &mut status as *mut c_int, WNOHANG);
            if waited == 0 {
                let _ = kill(pid, SIGKILL);
                let _ = waitpid(pid, &mut status as *mut c_int, 0);
            }
            if waited >= 0 {
                if (status & 0x7f) == 0 {
                    exit_code = (status >> 8) & 0xff;
                } else {
                    exit_code = 128 + (status & 0x7f);
                }
            }
        }
    }
    // Evitar warning por c_uint en caso de ajustes
    let _ = 0 as c_uint;
    exit_code
}
