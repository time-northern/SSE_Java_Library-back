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
public class NotificationController {
    private final NotificationService notifications;
    public NotificationController(NotificationService notifications) { this.notifications = notifications; }

    @GetMapping("/getReminder")
    public ApiResponse<?> list(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestParam String userId) {
        self(user.userId(),ResourceId.parse(userId));
        return ApiResponse.success("成功获取通知",notifications.list(user.userId()));
    }

    public record Read(BigInteger reminderId) {}

    @PostMapping("/markRead")
    public ApiResponse<?> read(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestBody Read body) {
        notifications.read(user.userId(),id(body.reminderId()));
        return ApiResponse.success("标记已读成功",null);
    }

    @GetMapping("/unreadMessage")
    public ApiResponse<?> unread(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,
                                 @RequestParam String id,@RequestParam("Type") String type) {
        if (!user.userId().equals(ResourceId.parse(id))) throw new com.sse.library.common.ApiException(400,"非用户本人，不允许访问");
        return ApiResponse.success("获取总的未读消息数量成功",notifications.unread(user.userId(),type));
    }
}
