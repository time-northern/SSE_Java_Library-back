package com.sse.library.security;

import com.sse.library.common.ApiException;
import com.sse.library.user.User;
import com.sse.library.user.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
@Profile("!bootstrap")
public class AuthInterceptor implements HandlerInterceptor {

    private final JwtService jwtService;
    private final UserRepository users;

    public AuthInterceptor(JwtService jwtService, UserRepository users) {
        this.jwtService = jwtService;
        this.users = users;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)
                || method.hasMethodAnnotation(PublicEndpoint.class)
                || "OPTIONS".equals(request.getMethod())) {
            return true;
        }

        String authorization = request.getHeader("Authorization");
        if (authorization == null || authorization.isEmpty()) {
            throw new ApiException(401, "请求未携带token，无权限访问");
        }
        if (!authorization.startsWith("Bearer ") || authorization.length() <= 7) {
            throw new ApiException(401, "Token格式错误");
        }

        var id = jwtService.verify(authorization.substring(7));
        User user = users.findById(id).filter(User::active)
                .orElseThrow(() -> new ApiException(401, "无法获取用户信息，请重新登录"));
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if ((method.hasMethodAnnotation(AdminEndpoint.class) || path.startsWith("/api/admin/"))
                && !"admin".equals(user.role())) {
            throw new ApiException(403, "无管理员权限，禁止访问");
        }

        request.setAttribute(AuthenticatedUser.ATTRIBUTE,
                new AuthenticatedUser(user.id(), user.username(), user.role()));
        return true;
    }
}
