package com.sse.library.category;

import java.math.BigInteger;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sse.library.category.CategoryRepository.Category;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

@Service
@Profile("!bootstrap")
public class CategoryHeatService {
    private static final Logger LOGGER = LoggerFactory.getLogger(CategoryHeatService.class);
    static final String KEY = "hot_categories_zset";
    private static final DefaultRedisScript<Long> REFRESH = new DefaultRedisScript<>("""
            redis.call('DEL', KEYS[1])
            for i=1,#ARGV,2 do
                redis.call('ZADD', KEYS[1], ARGV[i], ARGV[i+1])
            end
            return redis.call('EXPIRE', KEYS[1], 300)
            """, Long.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final CategoryService categories;

    public CategoryHeatService(StringRedisTemplate redis, ObjectMapper json, CategoryService categories) {
        this.redis = redis;
        this.json = json;
        this.categories = categories;
    }

    public record Member(BigInteger categoryId, String name, boolean isCourse, double readCounts) {}

    public synchronized List<CategoryService.View> hot(String count) {
        int limit = 10;
        try {
            int requested = Integer.parseInt(count);
            if (requested > 0) {
                limit = requested;
            }
        } catch (NumberFormatException ignored) {
            // The Go endpoint defaults to ten on malformed requests.
        }
        try {
            if (!Boolean.TRUE.equals(redis.hasKey(KEY))) {
                refresh();
            } else if (Long.valueOf(-1).equals(redis.getExpire(KEY))) {
                redis.expire(KEY, Duration.ofMinutes(5));
            }
            Set<String> members = redis.opsForZSet().reverseRange(KEY, 0, limit - 1L);
            if (members == null || members.isEmpty()) {
                return List.of();
            }
            CategoryService.Snapshot snapshot = categories.snapshot(false);
            List<CategoryService.View> result = new ArrayList<>();
            Set<BigInteger> seen = new HashSet<>();
            for (String member : members) {
                try {
                    BigInteger id = json.readValue(member, Member.class).categoryId();
                    if (snapshot.categories.containsKey(id) && seen.add(id)) {
                        result.add(snapshot.flat(id));
                    }
                } catch (JsonProcessingException ignored) {
                    // Ignore malformed legacy cache members.
                }
            }
            return result;
        } catch (RuntimeException | JsonProcessingException exception) {
            LOGGER.warn("Category heat unavailable");
            return List.of();
        }
    }

    private void refresh() throws JsonProcessingException {
        CategoryService.Snapshot snapshot = categories.snapshot(true);
        LocalDateTime now = LocalDateTime.now();
        List<Category> candidates = snapshot.categories.values().stream()
                .filter(c -> c.updatedAt() != null && !c.updatedAt().isBefore(now.minusDays(10))).toList();
        if (candidates.isEmpty()) {
            candidates = List.copyOf(snapshot.categories.values());
        }
        List<String> args = new ArrayList<>();
        for (Category c : candidates) {
            var counts = snapshot.totals(c.id());
            double days = c.updatedAt() == null ? 30
                    : Math.floor(Duration.between(c.updatedAt(), now).toSeconds() / 86400.0);
            args.add(Double.toString(score(counts.reads(), counts.files(), counts.postHeat(), days)));
            args.add(json.writeValueAsString(new Member(c.id(), c.name(), c.isCourse(), counts.reads())));
        }
        redis.execute(REFRESH, List.of(KEY), args.toArray());
    }

    static double score(long reads, long files, long posts, double days) {
        return Math.max(0, Math.log10(Math.max(1, reads + files / 10.0 + posts / 5.0))
                - Math.min(days, 30) * 0.05);
    }

    public synchronized void invalidate() {
        try {
            redis.delete(KEY);
        } catch (RuntimeException exception) {
            LOGGER.warn("Category heat invalidation failed");
        }
    }
}
