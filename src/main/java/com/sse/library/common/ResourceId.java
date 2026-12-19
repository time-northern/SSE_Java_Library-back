package com.sse.library.common;

import java.math.BigInteger;

/** Unsigned 64-bit identifiers used by the existing MySQL schema and API. */
public final class ResourceId {

    private static final BigInteger MAX_ID = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);

    private ResourceId() {
    }

    public static BigInteger parse(String value) {
        if (value == null || !value.matches("[0-9]{1,20}")) {
            throw new ApiException(400, "userId参数格式错误");
        }
        BigInteger id = new BigInteger(value);
        if (id.compareTo(MAX_ID) > 0) {
            throw new ApiException(400, "userId参数格式错误");
        }
        return id;
    }
}
