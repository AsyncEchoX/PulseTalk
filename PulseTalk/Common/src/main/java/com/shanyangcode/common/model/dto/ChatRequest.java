package com.shanyangcode.common.model.dto;

import lombok.Data;

@Data
public class ChatRequest {

    private Long sessionId;

    private Long userId;

    private String prompt;

    /** 仅供本次推理使用，Jackson 将字节数组编码为 Base64。 */
    @lombok.ToString.Exclude
    private byte[] image;
}
