package com.shanyangcode.userservice.model.dto.request;

import jakarta.validation.constraints.NotBlank;

public record MediaReadRequest(@NotBlank String reference, Long sessionId, Long messageId) {
}
