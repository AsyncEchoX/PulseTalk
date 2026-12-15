package com.shanyangcode.userservice.controller;

import com.shanyangcode.common.common.ErrorCode;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.utils.JwtUtil;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class UserControllerUploadUrlTest {

    @Test
    void rejectsTraversalAndForeignPrefixAndAcceptsOwnedNames() {
        String token = JwtUtil.generate("1001", 10, TimeUnit.MINUTES);

        assertDoesNotThrow(() -> UserController.validateUploadFileName(token, "1001_123_avatar.png"));
        assertDoesNotThrow(() -> UserController.validateUploadFileName(token, "chat_1001_123_pic.png"));

        BusinessException traversal = assertThrows(BusinessException.class,
                () -> UserController.validateUploadFileName(token, "../1001_avatar.png"));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), traversal.getCode());

        BusinessException slash = assertThrows(BusinessException.class,
                () -> UserController.validateUploadFileName(token, "1001_a/b.png"));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), slash.getCode());

        BusinessException foreign = assertThrows(BusinessException.class,
                () -> UserController.validateUploadFileName(token, "chat_2002_123_pic.png"));
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), foreign.getCode());
    }
}
