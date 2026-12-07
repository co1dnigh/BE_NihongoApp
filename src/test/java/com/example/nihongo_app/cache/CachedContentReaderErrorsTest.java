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
import org.springframework.dao.DataAccessResourceFailureException;

/** Chi loi Redis duoc nuot; loi DB phai di thang ra ngoai. Khong can Redis/DB that. */
class CachedContentReaderErrorsTest {

    private TopicRepository topics;
    private LessonRepository lessons;
    private Cache cache;
    private CachedContentReader reader;

    @BeforeEach
    void setUp() {
        topics = mock(TopicRepository.class);
        lessons = mock(LessonRepository.class);
        cache = mock(Cache.class);
        CacheManager cm = mock(CacheManager.class);
        when(cm.getCache(anyString())).thenReturn(cache);
        reader = new CachedContentReader(cm, mock(StringRedisTemplate.class), topics, lessons,
                mock(LessonQuestionRepository.class), mock(LessonQuestionOptionRepository.class));
    }

    @Test
    void redisGetAndPutFailuresFallBackToDatabase() {
        when(cache.get(anyString(), any(Class.class))).thenThrow(new RedisConnectionFailureException("down"));
        org.mockito.Mockito.doThrow(new RedisConnectionFailureException("down"))
                .when(cache).put(anyString(), any());
        when(lessons.findAllByTopicIdOrdered(1L)).thenReturn(List.of());

        assertEquals(List.of(), reader.lessonsOfTopic(1L));
    }

    @Test
    void databaseErrorIsNotSwallowed() {
        when(cache.get(anyString(), any(Class.class))).thenReturn(null);
        DataAccessResourceFailureException boom = new DataAccessResourceFailureException("sql down");
        when(lessons.findAllByTopicIdOrdered(1L)).thenThrow(boom);

        assertSame(boom, assertThrows(DataAccessResourceFailureException.class, () -> reader.lessonsOfTopic(1L)));
    }
}
