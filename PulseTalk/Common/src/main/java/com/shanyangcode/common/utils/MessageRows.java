package com.shanyangcode.common.utils;

import com.shanyangcode.common.model.dto.MessageBody;
import com.shanyangcode.common.model.vo.MessageResponse;

import java.sql.ResultSet;
import java.sql.SQLException;

/** Shared projection for committed events, history, search, bookmarks and context. */
public final class MessageRows {
    private MessageRows() {}

    private static final String PROJECTION = """
            m.*, r.sender_id AS reply_sender, r.type AS reply_type,
                   r.content AS reply_content, r.recalled_at AS reply_recalled,
                   a.question_message_id AS question_id
              FROM message m
              LEFT JOIN message r ON r.message_id=m.reply_id AND r.session_id=m.session_id
              LEFT JOIN ai_run a ON a.answer_message_id=m.message_id
            """;

    public static final String SELECT = "SELECT " + PROJECTION;
    public static final String SELECT_EVENT = "SELECT e.seq,e.kind," + PROJECTION;
    public static final String SELECT_FAVORITE = "SELECT f.created_at AS saved_at," + PROJECTION;

    public static MessageResponse read(ResultSet row, int index) throws SQLException {
        MessageResponse msg = new MessageResponse();
        msg.setMessageId(row.getLong("message_id"));
        msg.setSessionId(row.getLong("session_id"));
        msg.setSenderId(row.getLong("sender_id"));
        msg.setSessionType(row.getInt("session_type"));
        msg.setClientMessageId(row.getString("client_message_id"));
        msg.setType(row.getInt("type"));
        msg.setCreatedTime(String.valueOf(row.getTimestamp("created_time").getTime()));
        msg.setQuestionMessageId(row.getObject("question_id", Long.class));
        msg.setRecalled(row.getTimestamp("recalled_at") != null);
        if (msg.getRecalled()) {
            msg.setBody(new MessageBody());
            return msg;
        }
        MessageBody body = ImageMessageStorage.decodeMessageBody(msg.getType(), row.getString("content"));
        body.setImageContextMessageId(row.getObject("image_context_id", Long.class));
        body.setReplyId(row.getObject("reply_id", Long.class));
        if (body.getReplyId() != null) {
            msg.setReplySenderId(row.getObject("reply_sender", Long.class));
            if (msg.getReplySenderId() == null) msg.setReplyPreview("原消息不可用");
            else if (row.getTimestamp("reply_recalled") != null) msg.setReplyPreview("原消息已撤回");
            else msg.setReplyPreview(preview(row.getInt("reply_type"), row.getString("reply_content")));
        }
        msg.setBody(body);
        return msg;
    }

    public static String searchable(int type, String stored) {
        MessageBody body = ImageMessageStorage.decodeMessageBody(type, stored);
        String text = switch (type) {
            case 1 -> body.getCaption();
            case 3 -> body.getRedPacketWrapperText();
            default -> body.getContent();
        };
        return text == null ? "" : text;
    }

    public static String preview(int type, String stored) {
        String label = switch (type) {
            case 1 -> "[图片] ";
            case 3 -> "[红包] ";
            default -> "";
        };
        String text = (label + searchable(type, stored)).replaceAll("\\s+", " ").strip();
        return text.codePointCount(0, text.length()) > 80 ? text.substring(0, text.offsetByCodePoints(0,80)) + "…" : text;
    }
}
