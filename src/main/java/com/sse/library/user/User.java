package com.sse.library.user;

import java.math.BigInteger;
import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonIgnore;

public record User(
        BigInteger id,
        String username,
        @JsonIgnore String password,
        String email,
        String role,
        String avatar,
        String status,
        LocalDateTime createdAt) {

    public boolean active() {
        return "active".equals(status);
    }
}
