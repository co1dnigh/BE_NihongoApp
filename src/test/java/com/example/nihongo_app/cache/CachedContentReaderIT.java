package com.example.nihongo_app.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.nihongo_app.entity.Lesson;
import com.example.nihongo_app.entity.Lesson.LessonType;
import com.example.nihongo_app.entity.Topic;
import com.example.nihongo_app.repository.LessonRepository;
import com.example.nihongo_app.repository.TopicRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

/** Can Redis chay o localhost:6380 (docker compose up -d redis) va H2 cho DB. */
@SpringBootTest
@ActiveProfiles("test")
class CachedContentReaderIT {

    @Autowired CachedContentReader reader;
    @Autowired TopicRepository topicRepository;
    @Autowired LessonRepository lessonRepository;
    @Autowired StringRedisTemplate redis;

    @BeforeEach
    void clean() {
        lessonRepository.deleteAll();
        topicRepository.deleteAll();
        reader.evictContent();
    }

    private Topic topic(String title, Integer order) {
        return topicRepository.save(Topic.builder().title(title).orderIndex(order).build());
    }

    private Lesson lesson(Topic t, String title, Integer order, LessonType type) {
        return lessonRepository.save(Lesson.builder().topicId(t.getId()).title(title)
                .orderIndex(order).lessonType(type).build());
    }

    @Test
    void structureRoundTripsAndKeepsNullOrderLast() {
        Topic t = topic("T1", 1);
        lesson(t, "jump", null, LessonType.JUMP_TEST);
        lesson(t, "b", 2, LessonType.NORMAL);
        lesson(t, "a", 1, LessonType.NORMAL);

        StructureSnapshot first = reader.activeStructure();   // miss -> DB -> put
        StructureSnapshot second = reader.activeStructure();  // hit -> JSON tu Redis

        assertEquals(first, second);
        List<LessonSnap> lessons = second.topics().get(0).lessons();
        assertEquals(List.of("a", "b", "jump"), lessons.stream().map(LessonSnap::title).toList());
        assertThrows(UnsupportedOperationException.class, () -> second.topics().get(0).lessons().add(null));
        assertFalse(redis.keys("nihongo:v1:content:structure::*").isEmpty());
    }

    @Test
    void secondReadIsServedFromCacheUntilEvict() {
        Topic t = topic("T1", 1);
        lesson(t, "a", 1, LessonType.NORMAL);
        assertEquals(1, reader.lessonsOfTopic(t.getId()).size());

        // them lesson truc tiep qua repository (khong evict) -> van thay ban cu tu cache
        lesson(t, "b", 2, LessonType.NORMAL);
        assertEquals(1, reader.lessonsOfTopic(t.getId()).size());

        reader.evictContent();
        assertEquals(2, reader.lessonsOfTopic(t.getId()).size());
    }

    @Test
    void corruptEntryIsTreatedAsMiss() {
        Topic t = topic("T1", 1);
        lesson(t, "a", 1, LessonType.NORMAL);
        reader.lessonsOfTopic(t.getId()); // khoi tao phien ban
        String version = redis.opsForValue().get(CacheConfig.CONTENT_VERSION_KEY);
        redis.opsForValue().set("nihongo:v1:content:topic-lessons::ver=" + version + ":topicId=" + t.getId(),
                "not-json");
        assertEquals(1, reader.lessonsOfTopic(t.getId()).size());
    }

    @Test
    void lessonsOfSoftDeletedTopicAreNotReturned() {
        Topic t = topic("T1", 1);
        lesson(t, "a", 1, LessonType.NORMAL);
        t.setDeletedAt(java.time.LocalDateTime.now());
        topicRepository.save(t);

        assertTrue(reader.lessonsOfTopic(t.getId()).isEmpty());
    }

    @Test
    void emptyQuestionSetIsCachedAsEmptyList() {
        assertTrue(reader.questionsWithOptions(999L).isEmpty());
        assertTrue(reader.questionsWithOptions(999L).isEmpty());
    }
}
