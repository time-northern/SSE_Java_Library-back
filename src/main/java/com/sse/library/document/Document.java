package com.sse.library.document;

import java.math.BigInteger;
import java.time.LocalDateTime;

record Document(BigInteger id, String type, String name, String bookISBN, String author,
                BigInteger uploaderId, BigInteger categoryId, String cover, String introduction,
                String createYear, String status, int readCounts, int collections, String url,
                LocalDateTime createdAt) {}
