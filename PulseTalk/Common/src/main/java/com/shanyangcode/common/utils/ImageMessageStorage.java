package com.shanyangcode.common.utils;

import cn.hutool.json.JSONUtil;
import com.shanyangcode.common.constant.MessageTypeConstant;
import com.shanyangcode.common.model.dto.MessageBody;

/** 兼容原有纯 URL 图片，只有带提问的图片才需要将两个字段一起存入 content。 */
public final class ImageMessageStorage {
    private ImageMessageStorage() {}

    public static String encode(MessageBody body) {
        if (body == null) return null;
        if (body.getCaption() == null || body.getCaption().isBlank()) return body.getContent();
        if (body.getContent() == null) return "";
        return JSONUtil.createObj().set("content", body.getContent())
                .set("caption", body.getCaption()).toString();
    }

    public static MessageBody decodeMessageBody(Integer type, String stored) {
        if (Integer.valueOf(MessageTypeConstant.RED_PACKET_MESSAGE).equals(type)
                && stored != null && stored.startsWith("{")) {
            MessageBody body = new MessageBody();
            body.setContent(stored);
            try {
                var json = JSONUtil.parseObj(stored);
                if (json.get("redPacketId") != null) {
                    body.setRedPacketId(String.valueOf(json.get("redPacketId")));
                }
                if (json.get("redPacketWrapperText") != null) {
                    body.setRedPacketWrapperText(String.valueOf(json.get("redPacketWrapperText")));
                }
                if (json.get("content") instanceof String content) {
                    body.setContent(content);
                }
            } catch (RuntimeException ignored) {
                // 不可识别的旧记录保持原样，避免中断整页历史消息的加载。
            }
            return body;
        }
        return decode(type, stored);
    }

    public static MessageBody decode(Integer type, String stored) {
        MessageBody body = new MessageBody();
        body.setContent(stored);
        if (Integer.valueOf(MessageTypeConstant.IMAGE_MESSAGE).equals(type)
                && stored != null && stored.startsWith("{")) {
            try {
                var json = JSONUtil.parseObj(stored);
                if (json.get("content") instanceof String reference && json.get("caption") instanceof String caption) {
                    body.setContent(reference);
                    body.setCaption(caption);
                }
            } catch (RuntimeException ignored) {
                // 不可识别的旧记录保持原样，避免中断整页历史消息的加载。
            }
        }
        return body;
    }
}
