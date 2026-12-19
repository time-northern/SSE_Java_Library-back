package com.sse.library.user;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

import com.sse.library.common.ApiException;
import com.sse.library.config.LibraryProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

@Service
@Profile("!bootstrap")
public class VerificationCodeService {

    public static final String REGISTER = "register";
    public static final String RESET_PASSWORD = "reset-password";
    private static final Duration TTL = Duration.ofMinutes(5);
    private static final DefaultRedisScript<Long> CONSUME = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final SecureRandom random = new SecureRandom();
    private final StringRedisTemplate redis;
    private final JavaMailSender mail;
    private final String fromAddress;

    public VerificationCodeService(StringRedisTemplate redis, JavaMailSender mail, LibraryProperties properties) {
        this.redis = redis;
        this.mail = mail;
        this.fromAddress = properties.email().fromAddress();
    }

    public void send(String email, String usage) {
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        String key = key(email, usage);

        try {
            redis.opsForValue().set(key, code, TTL);
        } catch (DataAccessException exception) {
            throw new ApiException(500, "验证码存储失败");
        }

        try {
            var message = mail.createMimeMessage();
            var helper = new MimeMessageHelper(message, "UTF-8");
            helper.setFrom(fromAddress);
            helper.setTo(email);
            helper.setSubject("SSE Library 注册验证码");
            helper.setText("您的验证码是：" + code + "，5分钟内有效。如非本人操作，请忽略。");
            mail.send(message);
        } catch (Exception exception) {
            // Only remove the code we just issued, in case another request has replaced it.
            try {
                redis.execute(CONSUME, List.of(key), code);
            } catch (DataAccessException ignored) {
                // The failed delivery still reports an error. Redis TTL remains authoritative.
            }
            throw new ApiException(500, "验证码发送失败");
        }
    }

    public boolean consume(String email, String usage, String code) {
        try {
            return Long.valueOf(1).equals(redis.execute(CONSUME, List.of(key(email, usage)), code));
        } catch (DataAccessException exception) {
            throw new ApiException(500, "验证码校验失败");
        }
    }

    private String key(String email, String usage) {
        return "verify_code:" + usage + ":" + email;
    }
}
