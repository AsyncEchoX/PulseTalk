package com.shanyangcode.offlinedataservice.controller;

import java.util.List;
import java.util.Map;

import com.shanyangcode.common.common.BaseResponse;
import com.shanyangcode.common.common.ErrorCode;
import com.shanyangcode.common.common.ResultUtils;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.model.vo.MessageResponse;
import com.shanyangcode.common.utils.JwtUtil;
import com.shanyangcode.offlinedataservice.model.dto.HistoryMessageRequest;
import com.shanyangcode.offlinedataservice.model.dto.OfflineMessageRequest;

import com.shanyangcode.offlinedataservice.model.dto.SessionSummaryRequest;
import com.shanyangcode.offlinedataservice.service.MessageService;
import io.jsonwebtoken.Claims;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/message")
public class MessageController {

    @Resource
    private MessageService messageService;

    /**
     * 获取离线消息（用户上线后调用）
     * 
     * @return Map<sessionId, List<消息>>
     */
    @PostMapping("/offline")
    public BaseResponse<Map<Long, List<MessageResponse>>> getOfflineMessages(
            @RequestBody OfflineMessageRequest request) {
        return ResultUtils.success(messageService.getOfflineMessages(request));
    }



    /**
     * 获取历史消息（往上翻页）
     */
    @PostMapping("/history")
    public BaseResponse<List<MessageResponse>> getHistoryMessages(
            @RequestBody HistoryMessageRequest request,
            HttpServletRequest httpRequest) {
        Long callerId = resolveCallerUserId(httpRequest);
        if (callerId != null && request != null && request.getSessionId() != null) {
            messageService.assertSessionMember(callerId, request.getSessionId());
        }
        return ResultUtils.success(messageService.getHistoryMessages(request));
    }



    @PostMapping("/summary")
    public BaseResponse<String> chatSummary(
            @RequestBody SessionSummaryRequest sessionSummaryRequest,
            HttpServletRequest httpRequest) {
        Long callerId = resolveCallerUserId(httpRequest);
        if (callerId != null && sessionSummaryRequest != null && sessionSummaryRequest.getSessionId() != null) {
            messageService.assertSessionMember(callerId, sessionSummaryRequest.getSessionId());
        }
        return ResultUtils.success(messageService.getSummary(sessionSummaryRequest));
    }

    private Long resolveCallerUserId(HttpServletRequest httpRequest) {
        if (httpRequest == null) {
            return null;
        }
        String token = httpRequest.getHeader("Access-Token");
        if (token == null || token.isBlank()) {
            return null;
        }
        Claims claims = JwtUtil.parse(token);
        if (claims == null || claims.getSubject() == null) {
            throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
        }
        try {
            return Long.valueOf(claims.getSubject());
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.TOKEN_INVALID);
        }
    }
}