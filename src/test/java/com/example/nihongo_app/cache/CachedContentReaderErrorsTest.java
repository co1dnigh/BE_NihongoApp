package com.example.nihongo_app.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.nihongo_app.repository.LessonQuestionOptionRepository;
import com.example.nihongo_app.repository.LessonQuestionRepository;
import com.example.nihongo_app.repository.LessonRepository;
import com.example.nihongo_app.repository.TopicRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.dao.DataAccessResourceFailureException;

/** Chi loi Redis duoc nuot; loi DB phai di thang ra ngoai. Khong can Redis/DB that. */
class CachedContentReaderErrorsTest {

    private TopicRepository topics;
    private LessonRepository lessons;
    private Cache cache;
    private final io.micrometer.core.instrument.simple.SimpleMeterRegistry meters =
            new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
    private StringRedisTemplate redis;
    private ValueOperations<String, String> versionOps;
    private CachedContentReader reader;

    @BeforeEach
    void setUp() {
        topics = mock(TopicRepository.class);
        lessons = mock(LessonRepository.class);
        cache = mock(Cache.class);
        CacheManager cm = mock(CacheManager.class);
        when(cm.getCache(anyString())).thenReturn(cache);
        redis = mock(StringRedisTemplate.class);
        versionOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(versionOps);
        when(versionOps.get(CacheConfig.CONTENT_VERSION_KEY)).thenReturn("1");
        reader = new CachedContentReader(cm, redis, topics, lessons,
                mock(LessonQuestionRepository.class), mock(LessonQuestionOptionRepository.class),
                meters);
    }

    @Test
    void redisGetAndPutFailuresFallBackToDatabase() {
        when(cache.get(anyString(), any(Class.class))).thenThrow(new RedisConnectionFailureException("down"));
        org.mockito.Mockito.doThrow(new RedisConnectionFailureException("down"))
                .when(cache).put(anyString(), any());
        when(lessons.findAllByTopicIdOrdered(1L)).thenReturn(List.of());

        assertEquals(List.of(), reader.lessonsOfTopic(1L));
        assertEquals(1.0, meters.counter("nihongo.cache.requests", "cache", CacheNames.CONTENT_TOPIC_LESSONS,
                "result", "error").count());
    }

    @Test
    void databaseErrorIsNotSwallowed() {
        when(cache.get(anyString(), any(Class.class))).thenReturn(null);
        DataAccessResourceFailureException boom = new DataAccessResourceFailureException("sql down");
        when(lessons.findAllByTopicIdOrdered(1L)).thenThrow(boom);

        assertSame(boom, assertThrows(DataAccessResourceFailureException.class, () -> reader.lessonsOfTopic(1L)));
    }

    /** Cuoc dua: reader doc DB cu, evict chen vao truoc khi put -> entry cu khong duoc phuc vu sau do. */
    @Test
    void evictDuringLoadDoesNotServeStaleEntry() {
        java.util.concurrent.atomic.AtomicLong version = new java.util.concurrent.atomic.AtomicLong(1);
        when(versionOps.get(CacheConfig.CONTENT_VERSION_KEY)).thenAnswer(i -> Long.toString(version.get()));
        when(versionOps.increment(CacheConfig.CONTENT_VERSION_KEY)).thenAnswer(i -> version.incrementAndGet());
        CacheManager cm = mock(CacheManager.class);
        when(cm.getCache(anyString())).thenReturn(new org.springframework.cache.concurrent.ConcurrentMapCache("c"));
        reader = new CachedContentReader(cm, redis, topics, lessons,
                mock(LessonQuestionRepository.class), mock(LessonQuestionOptionRepository.class),
                meters);

        com.example.nihongo_app.entity.Lesson old = com.example.nihongo_app.entity.Lesson.builder()
                .id(1L).topicId(1L).title("old").orderIndex(1).build();
        com.example.nihongo_app.entity.Lesson fresh = com.example.nihongo_app.entity.Lesson.builder()
                .id(1L).topicId(1L).title("new").orderIndex(1).build();
        when(lessons.findAllByTopicIdOrdered(1L)).thenAnswer(i -> {
            reader.evictContent();   // admin commit xay ra giua luc reader dang doc DB
            return List.of(old);     // reader van thay du lieu cu
        }).thenReturn(List.of(fresh));

        assertEquals("old", reader.lessonsOfTopic(1L).get(0).title());   // request dang dua: tra ban cu, put vao v1
        assertEquals("new", reader.lessonsOfTopic(1L).get(0).title());   // request sau: v2 -> miss -> DB moi
        assertEquals("new", reader.lessonsOfTopic(1L).get(0).title());   // v2 da duoc cache
        assertEquals(2.0, meters.counter("nihongo.cache.requests", "cache", CacheNames.CONTENT_TOPIC_LESSONS,
                "result", "miss").count());
        assertEquals(1.0, meters.counter("nihongo.cache.requests", "cache", CacheNames.CONTENT_TOPIC_LESSONS,
                "result", "hit").count());
    }

    /** 20 request cung miss mot key: DB chi bi doc dung 1 lan. */
    @Test
    void concurrentMissesLoadDatabaseOnce() throws Exception {
        CacheManager cm = mock(CacheManager.class);
        when(cm.getCache(anyString())).thenReturn(new org.springframework.cache.concurrent.ConcurrentMapCache("c"));
        reader = new CachedContentReader(cm, redis, topics, lessons,
                mock(LessonQuestionRepository.class), mock(LessonQuestionOptionRepository.class),
                meters);
        java.util.concurrent.atomic.AtomicInteger dbReads = new java.util.concurrent.atomic.AtomicInteger();
        when(lessons.findAllByTopicIdOrdered(1L)).thenAnswer(i -> {
            dbReads.incrementAndGet();
            Thread.sleep(100);
            return List.of();
        });

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(20);
        java.util.List<java.util.concurrent.Future<?>> fs = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            fs.add(pool.submit(() -> reader.lessonsOfTopic(1L)));
        }
        for (var f : fs) {
            f.get();
        }
        pool.shutdown();

        assertEquals(1, dbReads.get());
    }
}
