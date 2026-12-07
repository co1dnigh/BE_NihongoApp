package com.example.nihongo_app.cache;

import java.util.Map;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * Chi dung RedisCacheManager (khong @EnableCaching: khong dung annotation).
 * Key vat ly: {@code nihongo:v1:<cacheName>::<key logic>}. Moi cache co serializer JSON
 * theo kieu cu the nen khong can default typing.
 */
@Configuration
public class CacheConfig {

    static final String KEY_PREFIX = "nihongo:v1:";

    @Bean
    public CacheManager cacheManager(RedisConnectionFactory factory) {
        RedisCacheWriter writer = RedisCacheWriter.nonLockingRedisCacheWriter(factory);

        RedisCacheConfiguration base = RedisCacheConfiguration.defaultCacheConfig()
                .disableCachingNullValues()
                .prefixCacheNameWith(KEY_PREFIX)
                .serializeKeysWith(SerializationPair.fromSerializer(StringRedisSerializer.UTF_8))
                .entryTtl(CacheNames.CONTENT_TTL);

        return RedisCacheManager.builder(writer)
                .cacheDefaults(base)
                .withInitialCacheConfigurations(Map.of(
                        CacheNames.CONTENT_STRUCTURE, typed(base, StructureSnapshot.class),
                        CacheNames.CONTENT_TOPIC_LESSONS, typed(base, LessonList.class),
                        CacheNames.CONTENT_LESSON_QUESTIONS, typed(base, QuestionSet.class)))
                .build();
    }

    private static <T> RedisCacheConfiguration typed(RedisCacheConfiguration base, Class<T> type) {
        return base.serializeValuesWith(SerializationPair.fromSerializer(new JacksonJsonRedisSerializer<>(type)));
    }
}
