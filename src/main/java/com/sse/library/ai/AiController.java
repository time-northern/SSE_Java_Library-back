package com.sse.library.ai;

import java.math.BigInteger;
import java.util.Locale;
import java.util.Map;

import com.sse.library.common.ApiException;
import com.sse.library.common.ApiResponse;
import com.sse.library.common.ResourceId;
import com.sse.library.security.AuthenticatedUser;
import com.sse.library.security.PublicEndpoint;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import static com.sse.library.common.SqlRows.*;

@RestController
@RequestMapping("/api")
@Profile("!bootstrap")
public class AiController {
    private final AiSessionService sessions;
    private final AiContentService content;
    private final AiStreams streams;
    public AiController(AiSessionService sessions,AiContentService content,AiStreams streams) {
        this.sessions=sessions; this.content=content; this.streams=streams;
    }

    public record UserRequest(BigInteger userId) {}
    public record Rename(BigInteger userId, BigInteger sessionId, String newTitle) {}
    public record Question(BigInteger userId,String question,boolean isThink) {}
    public record SummaryRequest(boolean regenerate) {}
    public record ThinkRequest(boolean isThink) {}

    @PostMapping("/ai/chat/sessions")
    public ApiResponse<?> create(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestBody UserRequest body) {
        self(user.userId(),id(body.userId()));
        return ApiResponse.success("AI会话创建成功",sessions.create(user.userId()));
    }

    @GetMapping("/ai/chat/sessions")
    public ApiResponse<?> list(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestParam String userId) {
        self(user.userId(),ResourceId.parse(userId));
        return ApiResponse.success("获取AI会话列表成功",sessions.list(user.userId()));
    }

    @PutMapping("/ai/chat/sessions")
    public ApiResponse<?> rename(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestBody Rename body) {
        self(user.userId(),id(body.userId())); sessions.rename(user.userId(),id(body.sessionId()),body.newTitle());
        return ApiResponse.success("AI会话更新成功",null);
    }

    @DeleteMapping("/ai/chat/sessions/{sessionId}")
    public ApiResponse<?> delete(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@PathVariable String sessionId,@RequestBody UserRequest body) {
        self(user.userId(),id(body.userId())); sessions.delete(user.userId(),ResourceId.parse(sessionId));
        return ApiResponse.success("AI会话删除成功",null);
    }

    @PostMapping("/ai/chat/sessions/{sessionId}/messages")
    public SseEmitter send(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@PathVariable String sessionId,
            @RequestBody(required=false) Question body) {
        BigInteger sid;
        try { sid=ResourceId.parse(sessionId); } catch (ApiException exception) {
            throw new BadStreamRequest("无效的会话ID");
        }
        if (body==null || body.question()==null || body.question().isEmpty())
            throw new BadStreamRequest("消息内容不能为空");
        self(user.userId(),id(body.userId()));
        return sessions.send(user.userId(),sid,body.question(),body.isThink());
    }

    @GetMapping("/ai/chat/sessions/{sessionId}/messages")
    public ApiResponse<?> history(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@PathVariable String sessionId) {
        return ApiResponse.success("获取历史消息成功",sessions.history(user.userId(),ResourceId.parse(sessionId)));
    }

    @PostMapping("/ai/chat/sessions/{sessionId}/stop")
    public ApiResponse<?> stop(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@PathVariable String sessionId) {
        return ApiResponse.success("终止AI输出成功",sessions.stop(user.userId(),ResourceId.parse(sessionId)));
    }

    @PublicEndpoint
    @GetMapping("/ai/chat/test")
    public SseEmitter demo() {
        try { return sessions.demo(); } catch (RuntimeException exception) {
            throw new DemoFailure();
        }
    }

    @PublicEndpoint
    @GetMapping("/ai/chat/test-title")
    public Object title() {
        try { return Map.of("input",AiSessionService.DEMO_QUESTION,"title",sessions.title(AiSessionService.DEMO_QUESTION)); }
        catch (RuntimeException exception) { return ResponseEntity.internalServerError().body(Map.of("error","AI 服务调用失败")); }
    }

    @PostMapping("/ai/{contentType}/{contentId}/summary")
    public ApiResponse<?> summary(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String contentType,@PathVariable String contentId,@RequestBody(required=false) SummaryRequest request) {
        return new ApiResponse<>(0,"获取摘要成功",content.summary(user,contentType.strip().toLowerCase(Locale.ROOT),
                id(ResourceId.parse(contentId.strip())),request!=null && request.regenerate()));
    }

    @PostMapping("/document/{id}/summary/stream")
    public SseEmitter summaryStream(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String id,@RequestBody(required=false) ThinkRequest request) {
        String source=content.source(user,"document",id(ResourceId.parse(id)));
        return streams.simple(content.summaryMessages(source),request!=null && request.isThink());
    }

    @GetMapping("/ai/{userId}/book-recommendations")
    public ApiResponse<?> recommend(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@PathVariable String userId) {
        self(user.userId(),ResourceId.parse(userId));
        return ApiResponse.success("获取推荐成功",content.recommend(user.userId()));
    }

    private static class BadStreamRequest extends RuntimeException {
        BadStreamRequest(String message) { super(message); }
    }

    private static class DemoFailure extends RuntimeException {}

    @ExceptionHandler(BadStreamRequest.class)
    public ResponseEntity<?> badStream(BadStreamRequest exception) {
        return ResponseEntity.badRequest().body(Map.of("code",400,"msg",exception.getMessage()));
    }

    @ExceptionHandler(DemoFailure.class)
    public ResponseEntity<?> demoFailure() {
        return ResponseEntity.internalServerError().body(Map.of("error","AI 服务调用失败"));
    }
}
