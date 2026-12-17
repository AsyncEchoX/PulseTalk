package com.shanyangcode.aiservice.ai;

import com.shanyangcode.aiservice.guardrail.SafeInputGuardrail;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.guardrail.InputGuardrails;

@InputGuardrails(SafeInputGuardrail.class)
public interface ChatSummary {
    @SystemMessage(fromResource = "system-prompt/chat-summary.txt")
    String summarize(@UserMessage String history);
}
