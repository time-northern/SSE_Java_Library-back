package com.sse.library.user;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

import com.sse.library.common.ApiException;
import com.sse.library.security.AuthenticatedUser;
import com.sse.library.security.JwtService;
import com.sse.library.storage.OssStorage;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
@Profile("!bootstrap")
public class UserService {

    private final UserRepository users;
    private final ProfileRepository profiles;
    private final VerificationCodeService codes;
    private final JwtService jwt;
    private final OssStorage storage;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(10);

    public UserService(UserRepository users, ProfileRepository profiles, VerificationCodeService codes,
                       JwtService jwt, OssStorage storage) {
        this.users = users;
        this.profiles = profiles;
        this.codes = codes;
        this.jwt = jwt;
        this.storage = storage;
    }

    public void sendCode(String email, String usage) {
        switch (usage) {
            case VerificationCodeService.REGISTER -> {
                if (users.emailTaken(email, null)) {
                    throw new ApiException(422, "邮箱已被注册");
                }
            }
            case VerificationCodeService.RESET_PASSWORD -> {
                if (users.findByEmail(email).filter(User::active).isEmpty()) {
                    throw new ApiException(404, "用户邮箱错误");
                }
            }
            default -> throw new ApiException(400, "无效的验证码业务");
        }
        codes.send(email, usage);
    }

    public UserViews.UserBrief register(String email, String username, String password, String code, MultipartFile avatar) {
        requireLength(username, 3, 20);
        requireLength(password, 6, 20);
        requireLength(code, 6, 6);
        if (users.usernameTaken(username, null)) {
            throw new ApiException(400, "用户名已存在");
        }
        if (users.emailTaken(email, null)) {
            throw new ApiException(422, "邮箱已被注册");
        }
        if (avatar == null || avatar.isEmpty()) {
            throw new ApiException(500, "用户没有上传头像");
        }

        String hash = hashPassword(password);
        verifyCode(email, VerificationCodeService.REGISTER, code);
        String avatarKey = storage.uploadAvatar(avatar);

        try {
            User user = users.create(username, hash, email, avatarKey);
            return fullBrief(user);
        } catch (DuplicateKeyException exception) {
            storage.deleteAvatarQuietly(avatarKey);
            if (users.usernameTaken(username, null)) {
                throw new ApiException(400, "用户名已存在");
            }
            if (users.emailTaken(email, null)) {
                throw new ApiException(422, "邮箱已被注册");
            }
            throw new ApiException(500, "用户注册失败");
        } catch (DataAccessException exception) {
            storage.deleteAvatarQuietly(avatarKey);
            throw new ApiException(500, "用户注册失败");
        }
    }

    public UserViews.LoginResult login(String email, String password) {
        User user = users.findByEmail(email).filter(User::active)
                .orElseThrow(() -> new ApiException(401, "用户邮箱错误"));
        if (password.getBytes(StandardCharsets.UTF_8).length > 72
                || !passwords.matches(password, user.password())) {
            throw new ApiException(401, "密码错误");
        }
        return new UserViews.LoginResult(jwt.issue(user), fullBrief(user));
    }

    public void changePassword(String email, String password, String code) {
        requireLength(password, 6, 20);
        requireLength(code, 6, 6);
        User user = users.findByEmail(email).orElseThrow(() -> new ApiException(404, "用户邮箱错误"));
        if (!user.active()) {
            throw new ApiException(400, "用户已被停用");
        }

        String hash = hashPassword(password);
        verifyCode(email, VerificationCodeService.RESET_PASSWORD, code);
        try {
            if (!users.updatePassword(user.id(), email, hash)) {
                throw new ApiException(500, "密码更新失败");
            }
        } catch (DataAccessException exception) {
            throw new ApiException(500, "密码更新失败");
        }
    }

    public UserViews.Homepage homepage(AuthenticatedUser principal, BigInteger targetId) {
        requireSelf(principal, targetId);
        User user = activeUser(targetId);
        return new UserViews.Homepage(fullBrief(user), null,
                profiles.collections(targetId).stream().map(this::withCoverUrl).toList(),
                profiles.history(targetId).stream().map(this::withCoverUrl).toList());
    }

    public UserViews.UserBrief updateProfile(AuthenticatedUser principal, BigInteger targetId,
                                            String username, String email, MultipartFile avatar) {
        requireSelf(principal, targetId);
        User user = activeUser(targetId);
        String nextName = changed(username, user.username());
        String nextEmail = changed(email, user.email());

        if (nextName != null) {
            requireLength(nextName, 3, 20);
            if (users.usernameTaken(nextName, user.id())) {
                throw new ApiException(422, "用户名已存在");
            }
        }
        if (nextEmail != null && users.emailTaken(nextEmail, user.id())) {
            throw new ApiException(422, "邮箱已被注册");
        }
        boolean replaceAvatar = avatar != null && !avatar.isEmpty();
        if (nextName == null && nextEmail == null && !replaceAvatar) {
            return null;
        }

        String newAvatar = replaceAvatar ? storage.uploadAvatar(avatar) : null;
        User updated;
        try {
            updated = users.updateProfile(user.id(), nextName, nextEmail, newAvatar, user.avatar());
        } catch (DuplicateKeyException exception) {
            storage.deleteAvatarQuietly(newAvatar);
            if (nextName != null && users.usernameTaken(nextName, user.id())) {
                throw new ApiException(422, "用户名已存在");
            }
            if (nextEmail != null && users.emailTaken(nextEmail, user.id())) {
                throw new ApiException(422, "邮箱已被注册");
            }
            throw new ApiException(500, "更新用户信息失败");
        } catch (DataAccessException exception) {
            storage.deleteAvatarQuietly(newAvatar);
            throw new ApiException(500, "更新用户信息失败");
        }

        if (replaceAvatar && !Objects.equals(user.avatar(), updated.avatar())) {
            storage.deleteAvatarQuietly(user.avatar());
        }
        return fullBrief(updated);
    }

    public List<UserViews.UserBrief> search(String username, BigInteger userId) {
        return briefsOrNull(users.search(username, userId));
    }

    public List<UserViews.UserBrief> listAll() {
        return briefsOrNull(users.listAll());
    }

    public UserViews.UserBrief updateStatus(BigInteger targetId, String status) {
        if (targetId.signum() == 0) {
            throw new ApiException(400, "参数解析失败");
        }
        if (!"active".equals(status) && !"disabled".equals(status)) {
            throw new ApiException(400, "无效用户状态");
        }

        User user = users.findById(targetId).orElseThrow(() -> new ApiException(404, "用户不存在"));
        try {
            if (!status.equals(user.status())) {
                user = users.updateStatus(targetId, status);
            }
        } catch (DataAccessException exception) {
            throw new ApiException(500, "更新用户状态失败");
        }
        return fullBrief(user);
    }

    private String hashPassword(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(500, "密码加密失败");
        }
        return passwords.encode(password);
    }

    private void verifyCode(String email, String usage, String code) {
        if (!codes.consume(email, usage, code)) {
            throw new ApiException(400, "验证码错误或已过期");
        }
    }

    private User activeUser(BigInteger id) {
        return users.findById(id).filter(User::active)
                .orElseThrow(() -> new ApiException(404, "用户不存在"));
    }

    private static void requireSelf(AuthenticatedUser principal, BigInteger targetId) {
        if (!principal.userId().equals(targetId)) {
            throw new ApiException(401, "非用户本人，不允许访问");
        }
    }

    private static void requireLength(String value, int min, int max) {
        int count = value.codePointCount(0, value.length());
        if (count < min || count > max) {
            throw new ApiException(400, "参数解析失败");
        }
    }

    private static String changed(String value, String previous) {
        return value != null && !value.isEmpty() && !value.equals(previous) ? value : null;
    }

    private List<UserViews.UserBrief> briefsOrNull(List<User> rows) {
        return rows.isEmpty() ? null : rows.stream().map(this::fullBrief).toList();
    }

    private UserViews.UserBrief fullBrief(User user) {
        return UserViews.brief(user, storage.readUrl(user.avatar()));
    }

    private UserViews.DocumentBrief withCoverUrl(UserViews.DocumentBrief doc) {
        return new UserViews.DocumentBrief(doc.name(), doc.documentId(), doc.type(), doc.uploadTime(),
                doc.status(), doc.category(), doc.collections(), doc.readCounts(), storage.readUrl(doc.cover()));
    }
}
