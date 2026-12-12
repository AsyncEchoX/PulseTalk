package com.shanyangcode.userservice.controller;


import com.shanyangcode.common.common.BaseResponse;
import com.shanyangcode.common.common.ErrorCode;
import com.shanyangcode.common.common.ResultUtils;
import com.shanyangcode.common.exception.ThrowUtils;
import com.shanyangcode.common.utils.JwtUtil;

import com.shanyangcode.userservice.constants.UserConstant;
import com.shanyangcode.userservice.model.dto.request.MediaReadRequest;

import com.shanyangcode.userservice.model.dto.request.UpdateAvatarRequest;
import com.shanyangcode.userservice.model.dto.request.UserLoginPasswordRequest;
import com.shanyangcode.userservice.model.dto.request.UserRegisterRequest;
import com.shanyangcode.userservice.model.vo.LoginAndRegisterResponse;
import com.shanyangcode.userservice.model.vo.TokenResponse;
import com.shanyangcode.userservice.model.vo.UploadUrlResponse;
import com.shanyangcode.userservice.service.MediaReadService;
import com.shanyangcode.userservice.service.UserService;
import io.jsonwebtoken.Claims;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/user")
@Validated
public class UserController {

    @Resource
    private UserService userService;

    @Resource
    private MediaReadService mediaReadService;

    @PostMapping("/register")
    public BaseResponse<LoginAndRegisterResponse> register(@Valid @RequestBody UserRegisterRequest userRegisterRequest) {
        return ResultUtils.success(userService.register(userRegisterRequest));
    }


    @PostMapping("/login/password")
    public BaseResponse<LoginAndRegisterResponse> loginPassword(@Valid @RequestBody UserLoginPasswordRequest userLoginPasswordRequest) {
        return ResultUtils.success(userService.loginPassword(userLoginPasswordRequest));
    }


    @GetMapping("/logout")
    public BaseResponse<Boolean> logout(HttpServletRequest request) {
        String accessToken = request.getHeader("Access-Token");
        Claims claims = JwtUtil.parse(accessToken);
        ThrowUtils.throwIf(claims == null, ErrorCode.NOT_LOGIN_ERROR);
        return ResultUtils.success(userService.logout(claims.getSubject()));
    }


    @PostMapping("/refresh")
    public BaseResponse<TokenResponse> refreshToken(HttpServletRequest request) {
        String refreshToken = request.getHeader("Refresh-Token");
        ThrowUtils.throwIf(StringUtils.isBlank(refreshToken), ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(userService.refreshToken(refreshToken));
    }


    @GetMapping("/refresh/uri")
    public BaseResponse<String> refreshUri(@RequestParam Long userId) {
        return ResultUtils.success(userService.refreshUri(userId));
    }


    @GetMapping("/uploadUrl")
    public BaseResponse<UploadUrlResponse> getUploadUrl(@RequestParam String fileName) {
        return ResultUtils.success(userService.uploadUrl(fileName));
    }

    @PostMapping("/media/read-url")
    public ResponseEntity<BaseResponse<MediaReadService.ReadUrl>> getMediaReadUrl(
            @RequestHeader("Access-Token") String accessToken, @Valid @RequestBody MediaReadRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ResultUtils.success(mediaReadService.resolve(accessToken, request)));
    }

    @PostMapping("/update/avatar")
    public BaseResponse<Boolean> updateAvatar(@RequestBody UpdateAvatarRequest updateAvatarRequest)  {
        return ResultUtils.success(userService.updateAvatar(updateAvatarRequest));
    }


    @GetMapping("/get/nickname")
    public Map<Long, String> getUserNickName(@RequestParam("sessionId")  Long sessionId) {
        return userService.getUserNickName(sessionId);
    }
}


