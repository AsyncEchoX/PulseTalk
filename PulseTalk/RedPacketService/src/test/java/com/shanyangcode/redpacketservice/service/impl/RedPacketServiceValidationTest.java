package com.shanyangcode.redpacketservice.service.impl;

import com.shanyangcode.common.constant.SessionTypeConstant;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.redpacketservice.model.dto.RedPacketBody;
import com.shanyangcode.redpacketservice.model.dto.RedPacketSendRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class RedPacketServiceValidationTest {

    @Test
    void rejectsNullAndRobotSessionTypeWithoutNpe() {
        RedPacketServiceImpl service = new RedPacketServiceImpl(
                null, null, null, null, null,
                mock(RedPacketValidationServiceImpl.class),
                null, null, null, null);

        RedPacketSendRequest req = new RedPacketSendRequest();
        req.setSenderId(1L);
        req.setSessionId(2L);
        RedPacketBody body = new RedPacketBody();
        body.setRedPacketType(0);
        body.setTotalAmount(new BigDecimal("1.00"));
        body.setTotalCount(1);
        req.setBody(body);

        req.setSessionType(null);
        assertThrows(BusinessException.class, () -> service.validateSendRequest(req));

        req.setSessionType(SessionTypeConstant.ROBOT_TYPE);
        assertThrows(BusinessException.class, () -> service.validateSendRequest(req));
        assertThrows(BusinessException.class, () -> service.checkMessage(SessionTypeConstant.ROBOT_TYPE, 111111111L));
    }
}
