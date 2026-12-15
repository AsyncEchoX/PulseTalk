package com.shanyangcode.common.model.dto;

import java.util.List;

/** Only used between the real-time worker and AI service. */
public record AiGeneration(long runId, int attempt, ChatRequest input, List<Turn> history) {
    public record Turn(String question, String answer) {}

    public String grant() {
        return runId + ":" + attempt + ":" + input.getSessionId() + ":" + input.getUserId();
    }

    public String cancelKey() {
        return "ai:stop:"+runId+":"+attempt;
    }

    @Override
    public String toString() { return "AiGeneration[runId="+runId+",attempt="+attempt+"]"; }
}
