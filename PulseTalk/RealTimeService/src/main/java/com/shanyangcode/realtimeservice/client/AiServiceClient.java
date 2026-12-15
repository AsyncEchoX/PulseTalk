package com.shanyangcode.realtimeservice.client;

import com.shanyangcode.common.model.dto.ChatRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;


@FeignClient(name = "AiService")
public interface AiServiceClient {


    @PostMapping("/api/ai/chat")
    String chat(@RequestBody ChatRequest chatRequest);

    @PostMapping(value="/api/internal/ai/generate", produces="text/event-stream")
    feign.Response stream(@org.springframework.web.bind.annotation.RequestHeader("X-Generation-Grant") String grant,
                          @RequestBody com.shanyangcode.common.model.dto.AiGeneration generation);

}
