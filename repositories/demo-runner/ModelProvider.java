package com.paymentlens.demo;

import java.util.Locale;
import java.util.Map;

/** Single server-side provider selection shared by the agent CLI and local UI. */
public final class ModelProvider {
    public record Selected(String provider, String model,
                           LlmEvidenceAssistant.ModelClient client) {}

    private ModelProvider() {}

    public static Selected fromEnvironment(Map<String,String> env) {
        String provider = value(env, "PAYMENTLENS_LLM_PROVIDER", "openai")
            .toLowerCase(Locale.ROOT);
        return switch (provider) {
            case "gemini" -> {
                String key = value(env, "GEMINI_API_KEY", "");
                String model = value(env, "GEMINI_MODEL", "gemini-3.8-flash");
                yield new Selected(provider, model,
                    new GeminiGenerateContentClient(key, model));
            }
            case "openai" -> {
                String key = value(env, "OPENAI_API_KEY", "");
                String model = value(env, "OPENAI_MODEL", "");
                if (key.isBlank())
                    throw new IllegalArgumentException("OPENAI_API_KEY required for OpenAI");
                if (model.isBlank())
                    throw new IllegalArgumentException("OPENAI_MODEL required for OpenAI");
                yield new Selected(provider, model,
                    new LlmEvidenceAssistant.OpenAiResponsesClient(key, model));
            }
            default -> throw new IllegalArgumentException(
                "PAYMENTLENS_LLM_PROVIDER must be openai or gemini");
        };
    }

    public static boolean isConfigured(Map<String,String> env) {
        try { return fromEnvironment(env) != null; }
        catch (IllegalArgumentException invalid) { return false; }
    }

    private static String value(Map<String,String> env, String key, String otherwise) {
        String raw = env.get(key);
        return raw == null || raw.isBlank() ? otherwise : raw.trim();
    }
}
