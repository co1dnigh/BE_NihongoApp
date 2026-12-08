package com.example.nihongo_app.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.nihongo_app.dto.request.CreateLessonRequest;
import com.example.nihongo_app.entity.Lesson;
import com.example.nihongo_app.entity.Lesson.LessonType;
import com.example.nihongo_app.entity.Topic;
import com.example.nihongo_app.repository.LessonRepository;
import com.example.nihongo_app.repository.TopicRepository;
import com.example.nihongo_app.service.AdminContentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Can Redis o localhost:6380. Test class khong @Transactional de commit that su xay ra. */
@SpringBootTest
@ActiveProfiles("test")
class AdminContentCacheEvictIT {

    @Autowired CachedContentReader reader;
    @Autowired AdminContentService admin;
    @Autowired TopicRepository topicRepository;
    @Autowired LessonRepository lessonRepository;
    @Autowired StringRedisTemplate redis;
    @Autowired TransactionTemplate tx;

    private Long topicId;

    private String topicLessonsKey() {
        long version = Long.parseLong(redis.opsForValue().get(CacheConfig.CONTENT_VERSION_KEY));
        return "nihongo:v1:content:topic-lessons::" + CacheKeys.versioned(version, CacheKeys.topicLessons(topicId));
    }

    @BeforeEach
    void setUp() {
        lessonRepository.deleteAll();
        topicRepository.deleteAll();
        reader.evictContent();
        Topic t = topicRepository.save(Topic.builder().title("T").orderIndex(1).build());
        topicId = t.getId();
        lessonRepository.save(Lesson.builder().topicId(topicId).title("a").orderIndex(1)
                .lessonType(LessonType.NORMAL).build());
    }

    /** Nap cache roi cho key xuat hien (lenh put dau tien co the cham hon timeout 200ms luc JVM con lanh). */
    private void warmCache() throws InterruptedException {
        reader.lessonsOfTopic(topicId);
        redis.opsForValue().get(CacheConfig.CONTENT_VERSION_KEY); // phien ban da duoc khoi tao boi lan doc tren
        for (int i = 0; i < 40 && !Boolean.TRUE.equals(redis.hasKey(topicLessonsKey())); i++) {
            Thread.sleep(50);
        }
        assertTrue(Boolean.TRUE.equals(redis.hasKey(topicLessonsKey())), "cache chua duoc nap");
    }

    private CreateLessonRequest newLesson(Long forTopicId) {
        CreateLessonRequest req = new CreateLessonRequest();
        req.setTopicId(forTopicId);
        req.setTitle("b");
        req.setLessonType(LessonType.NORMAL);
        req.setOrderIndex(2);
        return req;
    }

    @Test
    void adminWriteEvictsContentCacheAfterCommit() throws InterruptedException {
        warmCache();

        admin.createLesson(newLesson(topicId));

        assertFalse(Boolean.TRUE.equals(redis.hasKey(topicLessonsKey())), "cache phai bi xoa sau commit");
        assertEquals(2, reader.lessonsOfTopic(topicId).size());
    }

    @Test
    void rolledBackWriteDoesNotEvict() throws InterruptedException {
        warmCache();

        // topic khong ton tai -> nem loi, transaction rollback -> afterCommit khong chay
        assertThrows(ResponseStatusException.class, () -> admin.createLesson(newLesson(999_999L)));

        assertTrue(Boolean.TRUE.equals(redis.hasKey(topicLessonsKey())), "rollback khong duoc xoa cache");
    }

    @Test
    void evictInsideTransactionWaitsForCommit() throws InterruptedException {
        warmCache();

        tx.executeWithoutResult(status -> {
            reader.evictContent();
            assertTrue(Boolean.TRUE.equals(redis.hasKey(topicLessonsKey())), "chua commit thi chua duoc xoa");
        });

        assertFalse(Boolean.TRUE.equals(redis.hasKey(topicLessonsKey())));
    }
}
