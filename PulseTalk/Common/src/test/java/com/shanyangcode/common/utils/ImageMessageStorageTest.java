package com.shanyangcode.common.utils;

import com.shanyangcode.common.constant.MessageTypeConstant;
import com.shanyangcode.common.model.dto.MessageBody;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ImageMessageStorageTest {

    @Test
    void encodeHandlesNullBodyAndNullContentSafely() {
        assertNull(ImageMessageStorage.encode(null));

        MessageBody body = new MessageBody();
        body.setCaption("hello");
        assertEquals("", ImageMessageStorage.encode(body));
    }

    @Test
    void decodeMessageBodyParsesRedPacketJson() {
        String json = "{\"redPacketId\":\"1234567890123456789\",\"redPacketWrapperText\":\"恭喜发财\"}";
        MessageBody decoded = ImageMessageStorage.decodeMessageBody(MessageTypeConstant.RED_PACKET_MESSAGE, json);

        assertEquals("1234567890123456789", decoded.getRedPacketId());
        assertEquals("恭喜发财", decoded.getRedPacketWrapperText());
    }

    @Test
    void decodeMessageBodyFallsBackOnMalformedRedPacketJson() {
        String bad = "{invalid-json";
        MessageBody decoded = ImageMessageStorage.decodeMessageBody(MessageTypeConstant.RED_PACKET_MESSAGE, bad);
        assertEquals(bad, decoded.getContent());
    }
}
