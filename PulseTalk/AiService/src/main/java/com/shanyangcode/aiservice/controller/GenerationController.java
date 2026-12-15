package com.shanyangcode.aiservice.controller;

import com.shanyangcode.aiservice.Monitor.MonitorContext;
import com.shanyangcode.aiservice.Monitor.MonitorContextHolder;
import com.shanyangcode.aiservice.ai.AiChatService;
import com.shanyangcode.aiservice.ai.VisionChat;
import com.shanyangcode.common.model.dto.AiGeneration;
import dev.langchain4j.community.store.memory.chat.redis.RedisChatMemoryStore;
import dev.langchain4j.data.message.*;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.time.Duration;
import java.util.*;

/** An internal, one-use grant binds the stream to an already authorized question. */
@RestController
@RequiredArgsConstructor
public class GenerationController {
    private final StringRedisTemplate redis;
    private final AiChatService chatFactory;
    private final VisionChat visionChat;
    private final RedisChatMemoryStore legacy;

    @PostMapping(value="/api/internal/ai/generate",produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter generate(@RequestHeader("X-Generation-Grant") String grant, @RequestBody AiGeneration gen) {
        if (gen.input()==null || !gen.grant().equals(redis.opsForValue().getAndDelete("ai:grant:"+grant))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var input = gen.input();
        SseEmitter out=new SseEmitter(150_000L);
        StagedMemory memory=new StagedMemory();
        if (gen.history().size()<10) {
            for (ChatMessage item : legacy.getMessages(input.getSessionId())) {
                if ((item instanceof UserMessage u && u.hasSingleText()) ||
                    (item instanceof AiMessage a && !a.hasToolExecutionRequests() && a.text()!=null))
                    memory.items.add(item);
            }
        }
        for (var turn : gen.history()) {
            memory.items.add(UserMessage.from(turn.question()));
            memory.items.add(AiMessage.from(turn.answer()));
        }
        if (memory.items.size()>20)
            memory.items=new ArrayList<>(memory.items.subList(memory.items.size()-20,memory.items.size()));
        var stop=Flux.interval(Duration.ofMillis(400)).publishOn(Schedulers.boundedElastic())
                .filter(t->Boolean.TRUE.equals(redis.hasKey(gen.cancelKey()))).next();
        Flux<String> pieces=Flux.create(sink -> {
            MonitorContextHolder.setContext(MonitorContext.builder().sessionId(input.getSessionId())
                    .userId(input.getUserId()).build());
            try {
                Flux<String> source = input.getImage()==null ?
                        chatFactory.withMemory(memory).streamChat(input.getSessionId(),input.getPrompt()) :
                        visionChat.stream(input,memory);
                sink.onDispose(source.subscribe(sink::next, sink::error, sink::complete));
            } finally {
                // Clear on the subscribing worker, even when completion comes from a different thread.
                MonitorContextHolder.clearContext();
            }
        });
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

    private void finish(SseEmitter out, String field) {
        try { send(out,Map.of(field,true)); } finally { out.complete(); }
    }

    private void send(SseEmitter out, Map<String,?> data) {
        try { out.send(SseEmitter.event().data(data,MediaType.APPLICATION_JSON)); }
        catch (IOException e) { throw new IllegalStateException("stream closed",e); }
    }

    /** Temporary tool calls and incomplete replies never enter subsequent conversations. */
    private static final class StagedMemory implements ChatMemoryStore {
        private List<ChatMessage> items=new ArrayList<>();
        public List<ChatMessage> getMessages(Object id) { return new ArrayList<>(items); }
        public void updateMessages(Object id,List<ChatMessage> next) { items=new ArrayList<>(next); }
        public void deleteMessages(Object id) { items.clear(); }
    }
}
