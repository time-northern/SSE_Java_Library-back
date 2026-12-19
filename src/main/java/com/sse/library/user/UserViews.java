package com.sse.library.user;

import java.math.BigInteger;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

public final class UserViews {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private UserViews() {
    }

    public record UserBrief(BigInteger userId, String username, String userAvatar, String status,
                            String createTime, String email, String role) {
    }

    public record LoginResult(String token, UserBrief user) {
    }

    public record SuccessFlag(boolean success) {
    }

    public record DocumentBrief(String name, BigInteger documentId, String type, String uploadTime,
                                String status, String category, int collections, int readCounts, String cover) {
    }

    public record Homepage(UserBrief userBrief, String password, List<DocumentBrief> collectionList,
                           List<DocumentBrief> historyList) {
    }

    public static UserBrief brief(User user, String avatar) {
        return new UserBrief(user.id(), user.username(), avatar, user.status(),
                formatTime(user.createdAt()), user.email(), user.role());
    }

    public static String formatTime(LocalDateTime value) {
        return value == null ? "" : TIME_FORMAT.format(value);
    }
}
