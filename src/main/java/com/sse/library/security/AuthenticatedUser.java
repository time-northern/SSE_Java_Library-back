package com.sse.library.security;

import java.math.BigInteger;

public record AuthenticatedUser(BigInteger userId, String username, String role) {

    public static final String ATTRIBUTE = "authenticatedUser";
}
