package com.sse.library.messaging;

import java.math.BigInteger;
import com.sse.library.common.ApiResponse;
import com.sse.library.common.ResourceId;
import com.sse.library.security.AuthenticatedUser;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import static com.sse.library.common.SqlRows.*;

@RestController
@RequestMapping("/api")
@Profile("!bootstrap")
public class ChatController {
    private final ChatService chat;
    public ChatController(ChatService chat) { this.chat=chat; }

    public record Create(BigInteger myId, BigInteger oppositeId) {}
    public record Send(BigInteger sessionId,BigInteger receiverId,String content) {}
    public record MarkRead(BigInteger sessionId) {}

    @PostMapping("/createChat")
    public ApiResponse<?> create(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestBody Create body) {
        self(user.userId(),id(body.myId()));
        return ApiResponse.success("创建新会话成功",chat.create(user.userId(),id(body.oppositeId())));
    }

    @PostMapping("/chat/message")
    public ApiResponse<?> send(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required=false) String sessionId,@RequestParam(required=false) String receiverId,@RequestParam String content) {
        return ApiResponse.success("消息发送成功",chat.send(user.userId(),optional(sessionId),optional(receiverId),content));
    }

    @PostMapping(value="/chat/message",consumes="application/json")
    public ApiResponse<?> sendJson(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestBody Send body) {
        return ApiResponse.success("消息发送成功",chat.send(user.userId(),checkedOptional(body.sessionId()),
                checkedOptional(body.receiverId()),body.content()));
    }

    @GetMapping("/chat/sessions")
    public ApiResponse<?> sessions(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestParam String userId) {
        self(user.userId(),ResourceId.parse(userId));
        return ApiResponse.success("获取会话列表成功",chat.sessions(user.userId()));
    }

    @GetMapping("/chat/messages")
    public ApiResponse<?> messages(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,
            @RequestParam String sessionId,@RequestParam String userId) {
        self(user.userId(),ResourceId.parse(userId));
        return ApiResponse.success("获取聊天记录成功",chat.messages(user.userId(),ResourceId.parse(sessionId)));
    }

    @GetMapping("/chat/globalSearch")
    public ApiResponse<?> search(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestParam String searchKey) {
        return ApiResponse.success("搜索聊天记录成功",chat.search(user.userId(),searchKey));
    }

    @PostMapping("/markSessionRead")
    public ApiResponse<?> read(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestParam String sessionId) {
        chat.markRead(user.userId(),ResourceId.parse(sessionId));
        return ApiResponse.success("标记会话为已读成功",null);
    }

    @PostMapping(value="/markSessionRead",consumes="application/json")
    public ApiResponse<?> readJson(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestBody MarkRead body) {
        chat.markRead(user.userId(),id(body.sessionId()));
        return ApiResponse.success("标记会话为已读成功",null);
    }

    private static BigInteger optional(String value) { return value==null || value.isEmpty()?null:ResourceId.parse(value); }
    private static BigInteger checkedOptional(BigInteger value) { return value==null?null:ResourceId.parse(value.toString()); }
}
