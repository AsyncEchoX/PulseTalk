package com.shanyangcode.offlinedataservice.service;

import com.shanyangcode.common.model.dto.MessageBody;
import com.shanyangcode.common.model.dto.MessageRequest;
import com.shanyangcode.common.utils.ImageMessageStorage;
import com.shanyangcode.common.utils.MessageRows;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

class MessageJournalTest {
    @Test
    void fingerprintsLogicalCommandAndIgnoresRetryMetadata() {
        MessageRequest request = new MessageRequest();
        MessageBody body = new MessageBody();
        body.setContent("再看一下这张图");
        request.setBody(body);
        request.setType(0);
        request.setSessionType(2);
        byte[] original = MessageJournal.fingerprint(request);
        request.setMessageId(222L);
        request.setCreatedTime(new Date());
        assertArrayEquals(original, MessageJournal.fingerprint(request));
        body.setImageContextMessageId(64L);
        assertFalse(Arrays.equals(original, MessageJournal.fingerprint(request)));
        body.setImageContextMessageId(null);
        body.setReplyId(123L);
        assertFalse(Arrays.equals(original, MessageJournal.fingerprint(request)));
        body.setReplyId(null);
        request.setForwardSourceId(6L);
        assertFalse(Arrays.equals(original, MessageJournal.fingerprint(request)));
        byte[] firstForward = MessageJournal.fingerprint(request);
        request.setForwardSourceId(8L);
        assertFalse(Arrays.equals(firstForward, MessageJournal.fingerprint(request)));
    }

    @Test
    void searchOnlyIndexesHumanReadableImageAndPacketText() {
        MessageBody body = new MessageBody();
        body.setContent("http://localhost:19000/pulsetalk/chat_42_100_a.png");
        assertEquals("", MessageRows.searchable(1, ImageMessageStorage.encode(body)));
        body.setCaption("图片备注");
        assertEquals("图片备注", MessageRows.searchable(1, ImageMessageStorage.encode(body)));
        assertEquals("新年快乐", MessageRows.searchable(3, "{\"redPacketId\":1234,\"redPacketWrapperText\":\"新年快乐\"}"));
        assertEquals("原始正文", MessageRows.searchable(0, "原始正文"));
    }
}
