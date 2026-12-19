package com.sse.library.user;

import java.util.List;

import com.sse.library.common.ApiResponse;
import com.sse.library.common.ResourceId;
import com.sse.library.security.AdminEndpoint;
import com.sse.library.security.AuthenticatedUser;
import com.sse.library.security.PublicEndpoint;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api")
@Profile("!bootstrap")
public class UserController {

    private final UserService users;

    public UserController(UserService users) {
        this.users = users;
    }

    // API-U-01
    @PublicEndpoint
    @PostMapping("/VCode")
    public ApiResponse<UserViews.SuccessFlag> sendCode(@Valid @RequestBody SendCode request) {
        users.sendCode(request.email(), request.usage());
        return ApiResponse.success("验证码已发送至您的邮箱，请注意查收", new UserViews.SuccessFlag(true));
    }

    // API-U-02
    @PublicEndpoint
    @PostMapping("/register")
    public ApiResponse<UserViews.UserBrief> register(
            @RequestParam @NotEmpty @Email @Size(max = 100) String email,
            @RequestParam @NotEmpty String username,
            @RequestParam @NotEmpty String password,
            @RequestParam("Code") @NotEmpty String code,
            @RequestParam(required = false) MultipartFile userAvatar) {
        return ApiResponse.success("用户注册成功", users.register(email, username, password, code, userAvatar));
    }

    // API-U-03
    @PublicEndpoint
    @PostMapping("/login")
    public ApiResponse<UserViews.LoginResult> login(@Valid @RequestBody Login request) {
        return ApiResponse.success("用户登录成功", users.login(request.email(), request.password()));
    }

    // API-U-04
    @PublicEndpoint
    @PutMapping("/Password")
    public ApiResponse<UserViews.SuccessFlag> changePassword(@Valid @RequestBody ChangePassword request) {
        users.changePassword(request.email(), request.newPassword(), request.code());
        return ApiResponse.success("密码更新成功", new UserViews.SuccessFlag(true));
    }

    // API-U-05
    @GetMapping("/user/{user_id}")
    public ApiResponse<UserViews.Homepage> homepage(
            @PathVariable("user_id") String userId,
            @RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser principal) {
        return ApiResponse.success("获取用户个人主页成功", users.homepage(principal, ResourceId.parse(userId)));
    }

    // API-U-06
    @PutMapping("/user/{user_id}")
    public ApiResponse<UserViews.UserBrief> modifyProfile(
            @PathVariable("user_id") String userId,
            @RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser principal,
            @RequestParam(required = false) String userName,
            @RequestParam(required = false) @Email @Size(max = 100) String email,
            @RequestParam(required = false) MultipartFile userAvatar) {
        UserViews.UserBrief result = users.updateProfile(principal, ResourceId.parse(userId), userName, email, userAvatar);
        return ApiResponse.success(result == null ? "没有需要更新的信息" : "个人资料修改成功", result);
    }

    // API-U-07
    @GetMapping("/user")
    public ApiResponse<List<UserViews.UserBrief>> search(@RequestParam(required = false) String username,
                                                        @RequestParam(required = false) String userId) {
        return ApiResponse.success("搜索用户信息成功",
                users.search(username, userId == null || userId.isEmpty() ? null : ResourceId.parse(userId)));
    }

    // API-U-08
    @AdminEndpoint
    @PutMapping("/admin/user")
    public ApiResponse<UserViews.UserBrief> updateStatus(@RequestParam String userId, @RequestParam String status) {
        return ApiResponse.success("更新用户状态成功", users.updateStatus(ResourceId.parse(userId), status));
    }

    // API-U-09
    @AdminEndpoint
    @GetMapping("/admin/usersList")
    public ApiResponse<List<UserViews.UserBrief>> listAll() {
        return ApiResponse.success("搜索用户信息成功", users.listAll());
    }

    public record SendCode(@NotEmpty @Email @Size(max = 100) String email, @NotEmpty String usage) {
    }

    public record Login(@NotEmpty String email, @NotEmpty String password) {
    }

    public record ChangePassword(@NotEmpty @Email @Size(max = 100) String email, @NotEmpty String newPassword,
                                 @JsonProperty("Code") @NotEmpty String code) {
    }
}
