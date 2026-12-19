package com.sse.library.user;

import java.time.Duration;
import java.util.List;
import java.util.Properties;

import com.sse.library.config.LibraryProperties;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VerificationCodeServiceTest {

    @Test
    void storesSixDigitsForFiveMinutesAndSendsMatchingEmail() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);

        JavaMailSender mail = mock(JavaMailSender.class);
        var message = new MimeMessage(Session.getInstance(new Properties()));
        when(mail.createMimeMessage()).thenReturn(message);

        var service = new VerificationCodeService(redis, mail,
                new LibraryProperties(null, null, null, null, new LibraryProperties.Email("sender@example.test")));

        service.send("reader@example.test", "register");

        var code = ArgumentCaptor.forClass(String.class);
        verify(values).set(eq("verify_code:register:reader@example.test"), code.capture(), eq(Duration.ofMinutes(5)));
        assertThat(code.getValue()).matches("[0-9]{6}");
        assertThat(message.getContent().toString()).contains(code.getValue());
        verify(mail).send(message);

        when(redis.execute(any(RedisScript.class), eq(List.of("verify_code:register:reader@example.test")), eq(code.getValue())))
                .thenReturn(1L, 0L);
        assertThat(service.consume("reader@example.test", "register", code.getValue())).isTrue();
        assertThat(service.consume("reader@example.test", "register", code.getValue())).isFalse();
    }

    @Test
    void reportsMailFailureAndAttemptsToRemoveTheMatchingCode() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        JavaMailSender mail = mock(JavaMailSender.class);
        var message = new MimeMessage(Session.getInstance(new Properties()));
        when(mail.createMimeMessage()).thenReturn(message);
        doThrow(new MailSendException("fixture failure")).when(mail).send(message);

        var service = new VerificationCodeService(redis, mail,
                new LibraryProperties(null, null, null, null, new LibraryProperties.Email("sender@example.test")));

        assertThatThrownBy(() -> service.send("reader@example.test", "reset-password"))
                .hasMessage("验证码发送失败");
        var code = ArgumentCaptor.forClass(String.class);
        verify(values).set(eq("verify_code:reset-password:reader@example.test"), code.capture(), eq(Duration.ofMinutes(5)));
        verify(redis).execute(any(RedisScript.class), eq(List.of("verify_code:reset-password:reader@example.test")), eq(code.getValue()));
    }
}
