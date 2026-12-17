package com.shanyangcode.aiservice.modelsettings;

import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.common.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Explicit, short opt-in check. No user content, no redirects and no automatic retries. */
@Component
class ModelProbe {
    private final ObjectMapper json;
    private final HttpClient client;

    @Autowired
    ModelProbe(ObjectMapper json) {
        this(json, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build());
    }

    ModelProbe(ObjectMapper json, HttpClient client) {
        this.json = json;
        this.client = client;
    }

    void check(ModelProfile selected) {
        var body = Map.of("model", selected.model(),
                "messages", List.of(Map.of("role", "user", "content", "Reply with OK.")),
                "openai".equals(selected.provider()) ? "max_completion_tokens" : "max_tokens", 16);
        try {
            var request = HttpRequest.newBuilder(URI.create(selected.baseUrl() + "/chat/completions"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + selected.apiKey())
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)))
                    .build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw failure(switch (response.statusCode()) {
                    case 401, 403 -> "模型服务拒绝访问，请检查 API Key、模型权限和服务区域";
                    case 400, 404, 422 -> "模型不可用，请检查模型 ID 和接口兼容性";
                    case 429 -> "请求受限，请检查配额或稍后再试";
                    default -> "模型服务暂不可用，请稍后重试";
                });
            }
            var result = json.readTree(response.body());
            if (result == null || !result.path("choices").path(0).path("message").isObject()) {
                throw failure("模型返回格式不兼容，请检查模型 ID");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw failure("连接测试已取消");
        } catch (IOException ex) {
            throw failure("无法连接模型服务，请检查服务器网络和服务区域");
        }
    }

    private BusinessException failure(String message) {
        return new BusinessException(ErrorCode.OPERATION_ERROR, message);
    }
}
