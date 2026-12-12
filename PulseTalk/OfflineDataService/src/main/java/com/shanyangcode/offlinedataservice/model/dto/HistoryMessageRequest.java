package com.shanyangcode.offlinedataservice.model.dto;

import lombok.Data;

@Data
public class HistoryMessageRequest {
    /**
     * 会话ID
     */
    private Long sessionId;
    
    /**
     * 查询该时间戳之前的消息（毫秒）
     */
    private Long beforeTime;

    /** 同一时间戳内只返回此 ID 之前的消息。为空时保持时间戳开区间。 */
    private Long beforeMessageId;
    
    /**
     * 每页数量，默认20
     */
    private Integer limit = 20;
}