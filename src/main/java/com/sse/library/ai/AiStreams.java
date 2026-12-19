package com.sse.library.ai;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;

import com.sse.library.common.ApiException;
import jakarta.annotation.PreDestroy;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
@Profile("!bootstrap")
public class AiStreams {
    private final ExecutorService workers=new ThreadPoolExecutor(4,4,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(32));
    private final AiClient ai;
    public AiStreams(AiClient ai) { this.ai=ai; }

    public SseEmitter launch(AiClient.StreamControl control,Consumer<SseEmitter> work) {
        SseEmitter emitter=new SseEmitter(180_000L);
        emitter.onCompletion(control::cancel);
        emitter.onTimeout(control::cancel);
        emitter.onError(error -> control.cancel());
        try { workers.execute(() -> work.accept(emitter)); }
        catch (RejectedExecutionException exception) { throw new ApiException(503,"AI 服务繁忙"); }
        return emitter;
    }

    public SseEmitter simple(List<AiClient.Message> messages,boolean think) {
        if (!ai.configured()) throw new ApiException(500,"AI 服务尚未配置");
        var control=new AiClient.StreamControl();
        return launch(control,emitter -> {
            try {
                ai.stream(messages,think,control,(event,text) -> send(emitter,event,text,control));
            } catch (RuntimeException ignored) {
                // The legacy streaming protocol terminates with end/DONE.
            } finally {
                finish(emitter);
            }
        });
    }

    static void send(SseEmitter emitter,String event,String text,AiClient.StreamControl control) {
        try { emitter.send(SseEmitter.event().name(event).data(text)); }
        catch (IOException | IllegalStateException exception) { control.cancel(); }
    }

    static void finish(SseEmitter emitter) {
        try { emitter.send(SseEmitter.event().name("end").data("DONE")); }
        catch (IOException | IllegalStateException ignored) {}
        emitter.complete();
    }

    @PreDestroy public void close() { workers.shutdownNow(); }
}
