package com.shanyangcode.offlinedataservice.client;


import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(name = "AiService")
public interface AiServiceClient {

    @PostMapping("/api/ai/summary")
    String chatSummary(@RequestBody String historyLog);

}