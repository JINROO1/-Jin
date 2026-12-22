use crate::json_mini::escape_json_str;

#[derive(Debug, Clone)]
pub struct UsageStats {
    pub tokens_in: u64,
    pub tokens_out: u64,
    pub cost_usd: f64,
    pub context_percent: u32,
}

#[derive(Debug, Clone)]
pub struct EngineMeta {
    pub name: &'static str,
    pub version: &'static str,
    pub edition: &'static str,
    pub target_arch: &'static str,
    pub page_size_aligned_kb: u32,
}

impl EngineMeta {
    pub fn to_json(&self) -> String {
        format!(
            r#"{{"name":{},"version":{},"edition":{},"target_arch":{},"page_size_aligned_kb":{}}}"#,
            escape_json_str(self.name),
            escape_json_str(self.version),
            escape_json_str(self.edition),
            escape_json_str(self.target_arch),
            self.page_size_aligned_kb,
        )
    }
}

pub fn metadata() -> EngineMeta {
    EngineMeta {
        name: "pi",
        version: env!("CARGO_PKG_VERSION"),
        edition: "phosphor-rust",
        target_arch: std::env::consts::ARCH,
        page_size_aligned_kb: 16,
    }
}

pub fn estimate_context_pct(exchanges: u32, compacted: bool) -> u32 {
    let base: i32 = 58 + (exchanges as i32) * 3 - if compacted { 34 } else { 0 };
    base.clamp(12, 96) as u32
}

pub fn add_usage(
    prev: &UsageStats,
    delta_in: u64,
    delta_out: u64,
    delta_cost: f64,
    exchanges: u32,
    compacted: bool,
) -> UsageStats {
    UsageStats {
        tokens_in: prev.tokens_in + delta_in,
        tokens_out: prev.tokens_out + delta_out,
        cost_usd: prev.cost_usd + delta_cost,
        context_percent: estimate_context_pct(exchanges, compacted),
    }
}
