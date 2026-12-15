package com.shanyangcode.realtimeservice.consumer;

import com.shanyangcode.common.constant.MessageTypeConstant;
import com.shanyangcode.common.model.dto.MessageBody;
import com.shanyangcode.common.utils.ImageMessageStorage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AiImageReaderTest {
    private static final String ORIGINAL = "http://localhost:19000/pulsetalk/chat_42_123_截图.png";

    @Test
    void rejectsAnyOtherOriginOwnerOrPath() {
        var reader = new AiImageReader(null, "http://localhost:19000/", "", "");
        assertEquals("chat_42_123_截图.png", reader.checkedName(ORIGINAL, 42L));
        assertThrows(IllegalArgumentException.class, () -> reader.checkedName(ORIGINAL, 4L));
        assertThrows(IllegalArgumentException.class, () -> reader.checkedName(ORIGINAL.replace("localhost", "example.org"), 42L));
        assertThrows(IllegalArgumentException.class, () -> reader.checkedName(ORIGINAL + "/../test", 42L));
    }

    @Test
    void keepsOriginalReferenceWhenSavingAndReadingQuestions() {
        var body = new MessageBody();
        body.setContent(ORIGINAL);
        assertEquals(ORIGINAL, ImageMessageStorage.encode(body));
        body.setCaption("请提取图片里的数字");
        String stored = ImageMessageStorage.encode(body);
        assertEquals(body, ImageMessageStorage.decode(MessageTypeConstant.IMAGE_MESSAGE, stored));
        assertEquals(stored, ImageMessageStorage.decode(MessageTypeConstant.TEXT_MESSAGE, stored).getContent());
    }
}
