package com.shanyangcode.common.utils;

import cn.hutool.json.JSONUtil;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.constant.MessageTypeConstant;
import com.shanyangcode.common.model.dto.MessageBody;

/** 兼容原有纯 URL 图片，只有带提问的图片才需要将两个字段一起存入 content。 */
public final class ImageMessageStorage {
    private ImageMessageStorage() {}

    /** Only a direct object in this sender's namespace may be attached to a new message. */
    public static String ownedObject(String endpoint, String reference, Long sender) {
        if (endpoint == null || endpoint.isBlank() || sender == null || reference == null) return null;
        String prefix = endpoint.replaceAll("/+$", "") + "/" + CommonConstant.BUCKET_NAME + "/";
        if (!reference.startsWith(prefix + "chat_" + sender + "_")) return null;
        String name = reference.substring(prefix.length());
        return name.matches("chat_[0-9]+_[0-9]+_[^/\\\\\\p{Cntrl}]+") ? name : null;
    }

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
