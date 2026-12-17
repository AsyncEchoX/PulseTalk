package com.shanyangcode.aiservice.Monitor;

import reactor.core.publisher.Flux;

import java.util.function.Supplier;

public class MonitorContextHolder {

    private static final ThreadLocal<MonitorContext> CONTEXT_HOLDER = new ThreadLocal<>();

    public static Flux<String> monitorStream(MonitorContext context, Supplier<Flux<String>> source) {
        return Flux.create(sink -> {
            setContext(context);
            try {
                sink.onDispose(source.get().subscribe(sink::next, sink::error, sink::complete));
            } finally {
                // Clear on the subscribing worker, even when completion comes from a different thread.
                clearContext();
            }
        });
    }

    /**
     * 设置监控上下文
     */
    public static void setContext(MonitorContext context) {
        CONTEXT_HOLDER.set(context);
    }

    /**
     * 获取当前监控上下文
     */
    public static MonitorContext getContext() {
        return CONTEXT_HOLDER.get();
    }

    /**
     * 清除监控上下文
     */
    public static void clearContext() {
        CONTEXT_HOLDER.remove();
    }
}
