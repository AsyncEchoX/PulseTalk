package com.shanyangcode.common.model.dto;


import lombok.Data;

@Data
public class MessageBody {


    private String content;

    /** AI 图片的可选提问，content 仍为私有对象引用。 */
    private String caption;


    private Long replyId;

    /** 连续视觉追问所选择的同会话原图。 */
    private Long imageContextMessageId;

    /**
     * 红包ID（红包消息专用）
     */
    private String redPacketId;

    /**
     * 红包封面文案（红包消息专用）
     */
    private String redPacketWrapperText;


}
