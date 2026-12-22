//! Estimación de tokens y compactación de contexto de sesión en Rust.

use crate::json_mini::{self, escape_json_str, JsonValue};

pub fn estimate_tokens(text: &str) -> u64 {
    let chars = text.chars().count() as u64;
    let words = text.split_whitespace().count() as u64;
    let approx = ((chars + 3) / 4).max((words * 4) / 3);
    approx.max(if text.trim().is_empty() { 0 } else { 1 })
}

pub fn compact_messages_json(messages_json: &str) -> String {
    let Ok(val) = json_mini::parse(messages_json) else {
        return r#"{"ok":false,"error":"invalid messages json"}"#.into();
    };
    let Some(arr) = val.as_array() else {
        return r#"{"ok":false,"error":"expected array"}"#.into();
    };
    let mut total_tokens: u64 = 0;
    let mut user_snippets: Vec<String> = Vec::new();
    let mut assistant_snippets: Vec<String> = Vec::new();

    for msg in arr {
        let role = msg.get("role").and_then(JsonValue::as_str).unwrap_or("");
        let content = msg.get("content").and_then(JsonValue::as_str).unwrap_or("");
        total_tokens += estimate_tokens(content);
        let snippet: String = content.lines().next().unwrap_or("").chars().take(90).collect();
        if snippet.is_empty() {
            continue;
        }
        if role == "user" && user_snippets.len() < 4 {
            user_snippets.push(snippet);
        } else if role == "assistant" && assistant_snippets.len() < 3 {
            assistant_snippets.push(snippet);
        }
    }

    let mut summary = String::new();
    summary.push_str(&format!("Resumen compacto ({} mensajes, ~{} tok):\n", arr.len(), total_tokens));
    if !user_snippets.is_empty() {
        summary.push_str("Peticiones: ");
        summary.push_str(&user_snippets.join(" · "));
        summary.push('\n');
    }
    if !assistant_snippets.is_empty() {
        summary.push_str("Hallazgos: ");
        summary.push_str(&assistant_snippets.join(" · "));
    }

    let compacted_tokens = estimate_tokens(&summary);
    format!(
        r#"{{"ok":true,"before_tokens":{},"after_tokens":{},"summary":{}}}"#,
        total_tokens,
        compacted_tokens,
        escape_json_str(summary.trim())
    )
}
