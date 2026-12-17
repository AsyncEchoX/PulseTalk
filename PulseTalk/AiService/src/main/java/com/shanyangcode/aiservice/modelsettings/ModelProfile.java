package com.shanyangcode.aiservice.modelsettings;

/** Internal, request-scoped credentials. Never serialize this record to the client. */
public record ModelProfile(String provider, String model, @com.fasterxml.jackson.annotation.JsonIgnore String apiKey) {
    public ModelProfile {
        if (provider == null) throw new IllegalArgumentException("请选择服务商");
        endpoint(provider);
    }

    public String baseUrl() { return endpoint(provider); }

    private static String endpoint(String provider) {
        return switch (provider) {
            case "dashscope" -> "https://dashscope.aliyuncs.com/compatible-mode/v1";
            case "deepseek" -> "https://api.deepseek.com/v1";
            case "openai" -> "https://api.openai.com/v1";
            default -> throw new IllegalArgumentException("请选择支持的服务商");
        };
    }

    @Override public String toString() { return "ModelProfile[redacted]"; }
}
