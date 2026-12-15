package com.shanyangcode.userservice.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.shanyangcode.userservice.model.entity.User;
import com.shanyangcode.userservice.service.UserSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserServiceImplUnitTest {

    @Test
    @SuppressWarnings("unchecked")
    void getUserNickNameHandlesEmptySessionAndNullNicknames() {
        UserSessionService userSessionService = mock(UserSessionService.class);
        UserServiceImpl service = spy(new UserServiceImpl());
        ReflectionTestUtils.setField(service, "userSessionService", userSessionService);

        when(userSessionService.getUserIdBySessionId(1L)).thenReturn(List.of());
        assertTrue(service.getUserNickName(1L).isEmpty());

        when(userSessionService.getUserIdBySessionId(2L)).thenReturn(List.of(10L, 20L));
        User u1 = new User();
        u1.setUserId(10L);
        u1.setNickname(null);
        User u2 = new User();
        u2.setUserId(20L);
        u2.setNickname("Bob");
        doReturn(List.of(u1, u2)).when(service).list(any(Wrapper.class));

        Map<Long, String> map = service.getUserNickName(2L);
        assertEquals("", map.get(10L));
        assertEquals("Bob", map.get(20L));
    }
}
