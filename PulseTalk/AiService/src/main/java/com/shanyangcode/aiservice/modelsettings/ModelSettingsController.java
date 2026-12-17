package com.shanyangcode.aiservice.modelsettings;

import com.shanyangcode.common.common.BaseResponse;
import com.shanyangcode.common.common.ResultUtils;
import com.shanyangcode.aiservice.config.DashScopeModelConfig;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ai/model-settings")
@RequiredArgsConstructor
public class ModelSettingsController {
    private final ModelSettingsService settings;
    private final ModelAccount accounts;
    private final DashScopeModelConfig defaults;

    public record Status(boolean configured, String provider, String model, String keyHint,
                         String defaultModel, boolean defaultConfigured) {}

    private Status view(ModelProfile personal) {
        boolean active = personal != null;
        return new Status(active, active ? personal.provider() : null, active ? personal.model() : null,
                active ? "•••• " + personal.apiKey().substring(personal.apiKey().length() - 4) : null,
                defaults.defaultModel(), defaults.isConfigured());
    }

    private long account(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return accounts.require(request.getHeader("Access-Token"));
    }

    @GetMapping
    public BaseResponse<Status> current(HttpServletRequest request, HttpServletResponse response) {
        return ResultUtils.success(view(settings.find(account(request, response)).orElse(null)));
    }

    @PutMapping(consumes = "application/json")
    public BaseResponse<Status> save(HttpServletRequest request, HttpServletResponse response,
                                     @RequestBody ModelSettingsService.Input input) {
        return ResultUtils.success(view(settings.save(account(request, response), input)));
    }

    @PostMapping(value = "/test", consumes = "application/json")
    public BaseResponse<String> test(HttpServletRequest request, HttpServletResponse response,
                                     @RequestBody ModelSettingsService.Input input) {
        settings.test(account(request, response), input);
        return ResultUtils.success("连接成功，模型已响应");
    }

    @DeleteMapping
    public BaseResponse<Status> reset(HttpServletRequest request, HttpServletResponse response) {
        settings.remove(account(request, response));
        return ResultUtils.success(view(null));
    }

    // Never include the malformed JSON or a Jackson parse exception in logs.
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public BaseResponse<?> malformed() {
        return ResultUtils.error(40000, "请检查模型设置格式");
    }
}
