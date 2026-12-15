package com.shanyangcode.offlinedataservice.controller;

import java.util.List;
import java.util.Map;

import com.shanyangcode.common.common.BaseResponse;
import com.shanyangcode.common.common.ResultUtils;
import com.shanyangcode.common.model.vo.MessageResponse;
import com.shanyangcode.offlinedataservice.model.dto.HistoryMessageRequest;
import com.shanyangcode.offlinedataservice.model.dto.OfflineMessageRequest;

import com.shanyangcode.offlinedataservice.model.dto.SessionSummaryRequest;
import com.shanyangcode.offlinedataservice.service.MessageAccess;
import com.shanyangcode.offlinedataservice.service.MessageService;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/message")
public class MessageController {

    @Resource
    private MessageService messageService;

    @Resource
    private MessageCaller caller;
    @Resource
    private MessageAccess access;

    @PostMapping("/offline")
    public BaseResponse<Map<Long, List<MessageResponse>>> getOfflineMessages(@RequestBody OfflineMessageRequest request) {
        long uid = caller.id();
        request.setUserId(uid);
        var results = messageService.getOfflineMessages(request);
        results.replaceAll((sid, rows)->access.refresh(uid,rows));
        return ResultUtils.success(results);
    }

    @PostMapping("/history")
    public BaseResponse<List<MessageResponse>> getHistoryMessages(@RequestBody HistoryMessageRequest request) {
        long uid = caller.id();
        access.member(uid,request.getSessionId());
        return ResultUtils.success(access.refresh(uid,messageService.getHistoryMessages(request)));
    }

    @PostMapping("/summary")
    public BaseResponse<String> chatSummary(@RequestBody SessionSummaryRequest request) {
        long uid = caller.id();
        access.member(uid,request.getSessionId());
        request.setSenderId(uid);
        return ResultUtils.success(messageService.getSummary(request));
    }
}
