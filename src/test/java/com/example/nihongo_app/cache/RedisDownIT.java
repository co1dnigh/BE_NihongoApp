package com.example.nihongo_app.cache;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.nihongo_app.entity.Lesson;
import com.example.nihongo_app.entity.Lesson.LessonType;
import com.example.nihongo_app.entity.Topic;
import com.example.nihongo_app.repository.LessonRepository;
import com.example.nihongo_app.repository.TopicRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** Redis tro vao cong khong co ai nghe (khong can Docker): API doc phai van tra du lieu tu DB. */
@SpringBootTest(properties = {"spring.data.redis.port=1", "spring.data.redis.timeout=200ms",
        "spring.data.redis.connect-timeout=200ms"})
@ActiveProfiles("test")
class RedisDownIT {

    @Autowired CachedContentReader reader;
    @Autowired TopicRepository topicRepository;
    @Autowired LessonRepository lessonRepository;

    @Test
    void readsFallBackToDatabaseAndEvictDoesNotThrow() {
        lessonRepository.deleteAll();
        topicRepository.deleteAll();
        Topic t = topicRepository.save(Topic.builder().title("T").orderIndex(1).build());
        lessonRepository.save(Lesson.builder().topicId(t.getId()).title("a").orderIndex(1)
                .lessonType(LessonType.NORMAL).build());

        assertEquals(1, reader.activeStructure().topics().size());
        assertEquals(1, reader.lessonsOfTopic(t.getId()).size());
        assertEquals(0, reader.questionsWithOptions(t.getId()).size());
        assertDoesNotThrow(reader::evictContent);
    }
}
