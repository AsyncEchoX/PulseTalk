package com.shanyangcode.aiservice.controller;

import com.shanyangcode.aiservice.Monitor.MonitorContext;
import com.shanyangcode.aiservice.Monitor.MonitorContextHolder;
import com.shanyangcode.aiservice.ai.AiChatService;
import com.shanyangcode.common.model.dto.AiGeneration;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

/** An internal, one-use grant binds the stream to an already authorized question. */
@RestController
@RequiredArgsConstructor
public class GenerationController {
    private final StringRedisTemplate redis;
    private final AiChatService aiChatService;

    @PostMapping(value="/api/internal/ai/generate",produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter generate(@RequestHeader("X-Generation-Grant") String grant, @RequestBody AiGeneration gen) {
        if (gen.input() == null || gen.input().getUserId() == null || gen.input().getSessionId() == null ||
                !gen.grant().equals(redis.opsForValue().getAndDelete("ai:grant:"+grant))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var input = gen.input();
        SseEmitter out=new SseEmitter(150_000L);
        var stop=Flux.interval(Duration.ofMillis(400)).publishOn(Schedulers.boundedElastic())
                .filter(t->Boolean.TRUE.equals(redis.hasKey(gen.cancelKey()))).next();
        var context = MonitorContext.builder().sessionId(input.getSessionId()).userId(input.getUserId()).build();
        // The consumed grant binds the account and session to the authorized worker job.
        Flux<String> pieces = MonitorContextHolder.monitorStream(context, () ->
                aiChatService.generate(input.getUserId(), input, gen.history()));
        Disposable work=pieces
                .subscribeOn(Schedulers.boundedElastic()).takeUntilOther(stop)
                .bufferTimeout(64,Duration.ofMillis(50)).filter(parts->!parts.isEmpty())
                .map(parts->String.join("",parts))
                .doOnNext(text->send(out,Map.of("text",text)))
                .subscribe(ignored->{},err->finish(out,"error"),()->finish(out,"done"));
        out.onTimeout(work::dispose);
        out.onCompletion(work::dispose);
        out.onError(err->work.dispose());
        return out;
    }

    // The common exception handler wraps runtime errors in HTTP 200, which would look like a stream.
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Void> rejected(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).build();
    }

    private void finish(SseEmitter out, String field) {
        try { send(out,Map.of(field,true)); } finally { out.complete(); }
    }

    private void send(SseEmitter out, Map<String,?> data) {
        try { out.send(SseEmitter.event().data(data,MediaType.APPLICATION_JSON)); }
        catch (IOException e) { throw new IllegalStateException("stream closed",e); }
    }
}
