package com.example.engine

/**
 * Tabla real de tarifas (USD por 1M de tokens) y ventanas de contexto por modelo.
 * Para modelos locales (Ollama) el coste siempre es $0.
 */
object PiPricing {
    data class ModelSpec(
        val inputPerMillion: Double,
        val outputPerMillion: Double,
        val contextWindowTokens: Int
    )

    private val FREE_LOCAL = ModelSpec(0.0, 0.0, 32_768)

    fun specFor(provider: PiProvider, model: String): ModelSpec {
        if (provider == PiProvider.OLLAMA || provider == PiProvider.BANSOS) return FREE_LOCAL
        val m = model.lowercase().substringAfterLast('/')
        return when {
            m.contains("claude") && m.contains("opus") -> ModelSpec(15.0, 75.0, 200_000)
            m.contains("claude") && (m.contains("sonnet") || m.contains("4-5") || m.contains("4.5")) ->
                ModelSpec(3.0, 15.0, 200_000)
            m.contains("claude") && m.contains("haiku") -> ModelSpec(0.80, 4.0, 200_000)
            m.contains("gpt-4.1-nano") -> ModelSpec(0.10, 0.40, 1_047_576)
            m.contains("gpt-4.1-mini") -> ModelSpec(0.40, 1.60, 1_047_576)
            m.contains("gpt-4.1") -> ModelSpec(2.0, 8.0, 1_047_576)
            m.contains("gpt-4o-mini") -> ModelSpec(0.15, 0.60, 128_000)
            m.contains("gpt-4o") -> ModelSpec(2.50, 10.0, 128_000)
            m.startsWith("o3-mini") || m.startsWith("o4-mini") -> ModelSpec(1.10, 4.40, 200_000)
            m.startsWith("o3") -> ModelSpec(2.0, 8.0, 200_000)
            m.contains("gemini-2.5-pro") -> ModelSpec(1.25, 10.0, 1_048_576)
            m.contains("gemini-2.5-flash") || m.contains("gemini-2.0-flash") ->
                ModelSpec(0.30, 2.50, 1_048_576)
            m.contains("gemini") && m.contains("flash") -> ModelSpec(0.15, 0.60, 1_000_000)
            m.contains("deepseek-r1") -> ModelSpec(0.55, 2.19, 128_000)
            m.contains("deepseek") -> ModelSpec(0.27, 1.10, 128_000)
            m.contains("qwen") || m.contains("llama") || m.contains("mistral") ->
                if (provider == PiProvider.OPENROUTER) ModelSpec(0.20, 0.60, 128_000) else FREE_LOCAL
            else -> ModelSpec(1.0, 3.0, 128_000)
        }
    }

    fun calculateCostUsd(provider: PiProvider, model: String, inputTokens: Int, outputTokens: Int): Double {
        val spec = specFor(provider, model)
        return (inputTokens.coerceAtLeast(0) / 1_000_000.0) * spec.inputPerMillion +
            (outputTokens.coerceAtLeast(0) / 1_000_000.0) * spec.outputPerMillion
    }

    fun contextPercent(provider: PiProvider, model: String, totalTokens: Int): Int {
        val window = specFor(provider, model).contextWindowTokens.coerceAtLeast(4096)
        return ((totalTokens.toDouble() / window.toDouble()) * 100.0).toInt().coerceIn(0, 100)
    }

    fun formatWindowLabel(tokens: Int): String = when {
        tokens >= 1_000_000 -> "${tokens / 1_000_000}M"
        else -> "${tokens / 1_000}k"
    }
}
