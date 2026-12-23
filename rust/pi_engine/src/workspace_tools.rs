//! Herramientas reales de archivos y búsqueda en Rust para el agente pi.
//! Todas las rutas se normalizan y confinan estrictamente dentro de `base_dir`
//! para impedir accesos fuera del workspace o rootfs autorizado.

use crate::json_mini::{self, escape_json_str, json_str_array, JsonValue};
use std::fs;
use std::path::{Component, Path, PathBuf};

fn confine_path(base_dir: &str, rel_path: &str, allow_create: bool) -> Result<PathBuf, String> {
    let base = fs::canonicalize(base_dir)
        .map_err(|e| format!("base_dir inválido ({}): {}", base_dir, e))?;
    let trimmed = rel_path.trim().trim_start_matches('/');
    if trimmed.is_empty() || trimmed == "." {
        return Ok(base);
    }

    let mut clean = PathBuf::new();
    for comp in Path::new(trimmed).components() {
        match comp {
            Component::Normal(p) => clean.push(p),
            Component::CurDir => {}
            Component::ParentDir => {
                return Err("ruta rechazada: no se permiten segmentos '..'".into());
            }
            Component::RootDir | Component::Prefix(_) => {}
        }
    }

    let candidate = base.join(&clean);
    if allow_create && !candidate.exists() {
        let mut ancestor = candidate.parent();
        while let Some(dir) = ancestor {
            if dir.exists() {
                let canon_anc = fs::canonicalize(dir)
                    .map_err(|e| format!("error resolviendo ruta: {}", e))?;
                if !canon_anc.starts_with(&base) {
                    return Err("ruta fuera del workspace permitido".into());
                }
                break;
            }
            ancestor = dir.parent();
        }
        return Ok(candidate);
    }

    let canon = fs::canonicalize(&candidate)
        .map_err(|e| format!("archivo no encontrado ({}): {}", rel_path, e))?;
    if !canon.starts_with(&base) {
        return Err("ruta fuera del workspace permitido".into());
    }
    Ok(canon)
}

pub fn execute_tool_json(request_json: &str) -> String {
    let root = match json_mini::parse(request_json) {
        Ok(v) => v,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e)),
    };
    let tool = root.get("tool").and_then(JsonValue::as_str).unwrap_or("");
    let base_dir = root.get("base_dir").and_then(JsonValue::as_str).unwrap_or("");
    if base_dir.is_empty() {
        return r#"{"ok":false,"error":"missing base_dir"}"#.into();
    }

    match tool {
        "read_file" => {
            let path = root.get("path").and_then(JsonValue::as_str).unwrap_or("");
            let start = root.get("start_line").and_then(JsonValue::as_u64).unwrap_or(1).max(1) as usize;
            let end = root.get("end_line").and_then(JsonValue::as_u64).unwrap_or(250).max(start as u64) as usize;
            read_file(base_dir, path, start, end)
        }
        "write_file" => {
            let path = root.get("path").and_then(JsonValue::as_str).unwrap_or("");
            let content = root.get("content").and_then(JsonValue::as_str).unwrap_or("");
            write_file(base_dir, path, content)
        }
        "edit_file" => {
            let path = root.get("path").and_then(JsonValue::as_str).unwrap_or("");
            let old_str = root.get("old_str").and_then(JsonValue::as_str).unwrap_or("");
            let new_str = root.get("new_str").and_then(JsonValue::as_str).unwrap_or("");
            edit_file(base_dir, path, old_str, new_str)
        }
        "list_files" => {
            let path = root.get("path").and_then(JsonValue::as_str).unwrap_or(".");
            let max_depth = root.get("max_depth").and_then(JsonValue::as_u64).unwrap_or(3).clamp(1, 6) as usize;
            list_files(base_dir, path, max_depth)
        }
        "grep_search" => {
            let query = root.get("query").and_then(JsonValue::as_str).unwrap_or("");
            let max_hits = root.get("max_hits").and_then(JsonValue::as_u64).unwrap_or(40).clamp(1, 200) as usize;
            grep_search(base_dir, query, max_hits)
        }
        "delete_file" => {
            let path = root.get("path").and_then(JsonValue::as_str).unwrap_or("");
            delete_file(base_dir, path)
        }
        "move_file" => {
            let from = root.get("from_path").and_then(JsonValue::as_str).unwrap_or("");
            let to = root.get("to_path").and_then(JsonValue::as_str).unwrap_or("");
            move_file(base_dir, from, to)
        }
        other => format!(
            r#"{{"ok":false,"error":{}}}"#,
            escape_json_str(&format!("herramienta desconocida: {}", other))
        ),
    }
}

fn read_file(base_dir: &str, rel_path: &str, start_line: usize, end_line: usize) -> String {
    let path = match confine_path(base_dir, rel_path, false) {
        Ok(p) => p,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e)),
    };
    let content = match fs::read_to_string(&path) {
        Ok(c) => c,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e.to_string())),
    };
    let lines: Vec<&str> = content.lines().collect();
    let total = lines.len();
    let from = start_line.saturating_sub(1).min(total);
    let to = end_line.min(total);
    let mut formatted = String::new();
    for (idx, line) in lines[from..to].iter().enumerate() {
        formatted.push_str(&format!("{}: {}\n", from + idx + 1, line));
    }
    let truncated = to < total;
    format!(
        r#"{{"ok":true,"path":{},"total_lines":{},"truncated":{},"content":{}}}"#,
        escape_json_str(rel_path),
        total,
        if truncated { "true" } else { "false" },
        escape_json_str(&formatted.trim_end())
    )
}

fn write_file(base_dir: &str, rel_path: &str, content: &str) -> String {
    if rel_path.trim().is_empty() {
        return r#"{"ok":false,"error":"path vacío"}"#.into();
    }
    let path = match confine_path(base_dir, rel_path, true) {
        Ok(p) => p,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e)),
    };
    if let Some(parent) = path.parent() {
        if let Err(e) = fs::create_dir_all(parent) {
            return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e.to_string()));
        }
    }
    let prev_exists = path.exists();
    if let Err(e) = fs::write(&path, content.as_bytes()) {
        return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e.to_string()));
    }
    let line_count = content.lines().count();
    format!(
        r#"{{"ok":true,"path":{},"created":{},"bytes":{},"lines":{}}}"#,
        escape_json_str(rel_path),
        if prev_exists { "false" } else { "true" },
        content.len(),
        line_count
    )
}

fn edit_file(base_dir: &str, rel_path: &str, old_str: &str, new_str: &str) -> String {
    if old_str.is_empty() {
        return r#"{"ok":false,"error":"old_str no puede estar vacío"}"#.into();
    }
    let path = match confine_path(base_dir, rel_path, false) {
        Ok(p) => p,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e)),
    };
    let original = match fs::read_to_string(&path) {
        Ok(c) => c,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e.to_string())),
    };
    let count = original.matches(old_str).count();
    if count == 0 {
        return r#"{"ok":false,"error":"old_str no coincide con ningún fragmento del archivo"}"#.into();
    }
    if count > 1 {
        return format!(
            r#"{{"ok":false,"error":{}}}"#,
            escape_json_str(&format!("old_str coincide {} veces; aporta más contexto único", count))
        );
    }
    let updated = original.replacen(old_str, new_str, 1);
    if let Err(e) = fs::write(&path, updated.as_bytes()) {
        return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e.to_string()));
    }
    let removed = old_str.lines().count();
    let added = new_str.lines().count();
    let mut diff = String::new();
    diff.push_str(&format!("@@ {} @@\n", rel_path));
    for l in old_str.lines().take(20) {
        diff.push_str("- ");
        diff.push_str(l);
        diff.push('\n');
    }
    for l in new_str.lines().take(20) {
        diff.push_str("+ ");
        diff.push_str(l);
        diff.push('\n');
    }
    format!(
        r#"{{"ok":true,"path":{},"added":{},"removed":{},"diff":{}}}"#,
        escape_json_str(rel_path),
        added,
        removed,
        escape_json_str(diff.trim_end())
    )
}

fn collect_entries(base: &Path, current: &Path, depth: usize, max_depth: usize, out: &mut Vec<String>) {
    if depth > max_depth || out.len() >= 250 {
        return;
    }
    let Ok(rd) = fs::read_dir(current) else { return };
    let mut entries: Vec<_> = rd.filter_map(Result::ok).collect();
    entries.sort_by_key(|e| e.file_name());
    for entry in entries {
        if out.len() >= 250 {
            break;
        }
        let name = entry.file_name().to_string_lossy().to_string();
        if name == ".git" || name == "target" || name == "node_modules" {
            continue;
        }
        let path = entry.path();
        let Ok(rel) = path.strip_prefix(base) else { continue };
        let rel_str = rel.to_string_lossy().to_string();
        if path.is_dir() {
            out.push(format!("{}/", rel_str));
            collect_entries(base, &path, depth + 1, max_depth, out);
        } else {
            out.push(rel_str);
        }
    }
}

fn list_files(base_dir: &str, rel_path: &str, max_depth: usize) -> String {
    let base = match fs::canonicalize(base_dir) {
        Ok(b) => b,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e.to_string())),
    };
    let target = match confine_path(base_dir, rel_path, false) {
        Ok(p) => p,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e)),
    };
    let mut items = Vec::new();
    collect_entries(&base, &target, 1, max_depth, &mut items);
    format!(
        r#"{{"ok":true,"count":{},"entries":{}}}"#,
        items.len(),
        json_str_array(&items)
    )
}

fn grep_walk(base: &Path, current: &Path, needle: &str, max_hits: usize, hits: &mut Vec<String>) {
    if hits.len() >= max_hits {
        return;
    }
    let Ok(rd) = fs::read_dir(current) else { return };
    for entry in rd.filter_map(Result::ok) {
        if hits.len() >= max_hits {
            break;
        }
        let name = entry.file_name().to_string_lossy().to_string();
        if name == ".git" || name == "target" || name == "node_modules" {
            continue;
        }
        let path = entry.path();
        if path.is_dir() {
            grep_walk(base, &path, needle, max_hits, hits);
        } else if let Ok(meta) = path.metadata() {
            if meta.len() > 512 * 1024 {
                continue;
            }
            if let Ok(content) = fs::read_to_string(&path) {
                let Ok(rel) = path.strip_prefix(base) else { continue };
                for (i, line) in content.lines().enumerate() {
                    if line.to_lowercase().contains(needle) {
                        let clipped: String = line.chars().take(160).collect();
                        hits.push(format!("{}:{}: {}", rel.display(), i + 1, clipped));
                        if hits.len() >= max_hits {
                            break;
                        }
                    }
                }
            }
        }
    }
}

fn grep_search(base_dir: &str, query: &str, max_hits: usize) -> String {
    let q = query.trim();
    if q.is_empty() {
        return r#"{"ok":false,"error":"query vacío"}"#.into();
    }
    let base = match fs::canonicalize(base_dir) {
        Ok(b) => b,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e.to_string())),
    };
    let mut hits = Vec::new();
    grep_walk(&base, &base, &q.to_lowercase(), max_hits, &mut hits);
    format!(
        r#"{{"ok":true,"count":{},"hits":{}}}"#,
        hits.len(),
        json_str_array(&hits)
    )
}

fn delete_file(base_dir: &str, rel_path: &str) -> String {
    if rel_path.trim().is_empty() || rel_path.trim() == "." {
        return r#"{"ok":false,"error":"no se puede borrar la raíz del workspace"}"#.into();
    }
    let base = match fs::canonicalize(base_dir) {
        Ok(b) => b,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e.to_string())),
    };
    let target = match confine_path(base_dir, rel_path, false) {
        Ok(p) => p,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e)),
    };
    if target == base {
        return r#"{"ok":false,"error":"no se puede borrar la raíz del workspace"}"#.into();
    }
    let res = if target.is_dir() {
        fs::remove_dir_all(&target)
    } else {
        fs::remove_file(&target)
    };
    match res {
        Ok(_) => format!(
            r#"{{"ok":true,"deleted":{}}}"#,
            escape_json_str(rel_path)
        ),
        Err(e) => format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e.to_string())),
    }
}

fn move_file(base_dir: &str, from_rel: &str, to_rel: &str) -> String {
    if from_rel.trim().is_empty() || to_rel.trim().is_empty() {
        return r#"{"ok":false,"error":"from_path y to_path son obligatorios"}"#.into();
    }
    let src = match confine_path(base_dir, from_rel, false) {
        Ok(p) => p,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e)),
    };
    let dst = match confine_path(base_dir, to_rel, true) {
        Ok(p) => p,
        Err(e) => return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e)),
    };
    if let Some(parent) = dst.parent() {
        if let Err(e) = fs::create_dir_all(parent) {
            return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e.to_string()));
        }
    }
    match fs::rename(&src, &dst) {
        Ok(_) => format!(
            r#"{{"ok":true,"from":{},"to":{}}}"#,
            escape_json_str(from_rel),
            escape_json_str(to_rel)
        ),
        Err(_) => {
            // Fallback si hay rename cross-device
            if src.is_file() {
                if let Err(e) = fs::copy(&src, &dst) {
                    return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e.to_string()));
                }
                if let Err(e) = fs::remove_file(&src) {
                    return format!(r#"{{"ok":false,"error":{}}}"#, escape_json_str(&e.to_string()));
                }
                format!(
                    r#"{{"ok":true,"from":{},"to":{}}}"#,
                    escape_json_str(from_rel),
                    escape_json_str(to_rel)
                )
            } else {
                r#"{"ok":false,"error":"no se pudo mover el directorio"}"#.into()
            }
        }
    }
}

