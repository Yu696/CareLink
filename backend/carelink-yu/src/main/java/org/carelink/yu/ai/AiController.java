package org.carelink.yu.ai;

import java.io.*;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.carelink.common.*;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/internal/v1/ai")
@RequiredArgsConstructor
public class AiController {
    private final AiService ai;

    @PostMapping("/structured")
    public Result<AiService.Output> structured(@RequestBody AiService.Structured request) {
        ai.authorize(request.sceneCode());
        return Result.ok(ai.structured(request),MDC.get("traceId"));
    }

    @PostMapping(value="/chat/stream",produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@RequestBody AiService.Chat request) {
        ai.authorize(request.sceneCode());
        var scene=ai.check(request);
        String trace=MDC.get("traceId");
        var emitter=new SseEmitter(105000L);
        Thread.startVirtualThread(()->{
            try {
                String model=ai.stream(request,text->send(emitter,"delta",Map.of("requestId",request.requestId(),"delta",text)));
                send(emitter,"done",Map.of("requestId",request.requestId(),"modelVersion",model,
                        "promptVersion",scene.version(),"finishReason","stop"));
            } catch (RuntimeException e) {
                try { send(emitter,"error",Map.of("requestId",request.requestId(),"code",41008,"traceId",trace)); }
                catch (RuntimeException disconnected) { /* Client closed the stream. */ }
            } finally { emitter.complete(); }
        });
        return emitter;
    }

    private void send(SseEmitter emitter,String event,Object value) {
        try { emitter.send(SseEmitter.event().name(event).data(value,MediaType.APPLICATION_JSON)); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }
}
