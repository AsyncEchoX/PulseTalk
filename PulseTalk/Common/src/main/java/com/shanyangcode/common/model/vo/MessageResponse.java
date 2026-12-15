package com.shanyangcode.common.model.vo;


import com.shanyangcode.common.model.dto.MessageBody;
import lombok.Data;

@Data
public class MessageResponse {

    private Long sessionId;


    private Long senderId;


    private Integer type;


    private Integer sessionType;


    private String createdTime;


    private Long messageId;


    private String clientMessageId;
    private Boolean recalled;
    private String replyPreview;
    private Long replySenderId;
    private Long questionMessageId;


    private String nickname;


    private String avatar;


    private Integer role;


    private MessageBody body;
}
