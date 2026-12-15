package com.shanyangcode.offlinedataservice.controller;

import com.shanyangcode.common.common.BaseResponse;
import com.shanyangcode.common.common.ResultUtils;
import com.shanyangcode.offlinedataservice.service.ForwardService;
import com.shanyangcode.offlinedataservice.service.MessageJournal;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/message")
@RequiredArgsConstructor
public class MessageActionController {
    private final MessageCaller caller;
    private final MessageJournal journal;
    private final ForwardService forwards;

    public record Recall(long sessionId,long messageId) {}

    @PostMapping("/recall")
    public BaseResponse<Boolean> recall(@RequestBody Recall req) {
        journal.recall(caller.id(),req.sessionId,req.messageId);
        return ResultUtils.success(true);
    }

    @PostMapping("/forward")
    public BaseResponse<MessageJournal.Receipt> forward(@RequestBody ForwardService.Forward req) {
        return ResultUtils.success(forwards.forward(caller.id(),req));
    }
}
