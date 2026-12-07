package com.example.nihongo_app.cache;

import com.example.nihongo_app.entity.Lesson;
import com.example.nihongo_app.entity.LessonQuestion;
import com.example.nihongo_app.entity.LessonQuestionOption;
import com.example.nihongo_app.entity.Topic;
import com.example.nihongo_app.repository.LessonQuestionOptionRepository;
import com.example.nihongo_app.repository.LessonQuestionRepository;
import com.example.nihongo_app.repository.LessonRepository;
import com.example.nihongo_app.repository.TopicRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Decorator doc noi dung: cache -> miss thi doc DB -> put. Service nghiep vu khong biet Redis/key.
 *
 * <p>Chi loi cua chinh Redis (get/put/clear) bi nuot va ghi log; loi DB, mapping hay nghiep vu
 * (loader) di thang ra ngoai.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CachedContentReader {

    private final CacheManager cacheManager;
    private final StringRedisTemplate redis;
    private final TopicRepository topicRepository;
    private final LessonRepository lessonRepository;
    private final LessonQuestionRepository questionRepository;
    private final LessonQuestionOptionRepository optionRepository;

    /** C1: topic active + lesson, dung thu tu nhu RoadmapServiceImpl (lesson orderIndex null cuoi). */
    public StructureSnapshot activeStructure() {
        return cached(CacheNames.CONTENT_STRUCTURE, CacheKeys.structure(), StructureSnapshot.class, () -> {
            Comparator<Lesson> byOrder = Comparator.comparing(Lesson::getOrderIndex,
                    Comparator.nullsLast(Comparator.naturalOrder()));
            List<TopicSnap> topics = topicRepository.findAllActiveWithLessons().stream()
                    .map(t -> new TopicSnap(t.getId(), t.getTitle(), t.getOrderIndex(),
                            t.getLessons().stream().sorted(byOrder).map(LessonSnap::from).toList()))
                    .toList();
            return new StructureSnapshot(topics);
        });
    }

    /** C2: lesson cua 1 topic, thu tu cua findAllByTopicIdOrdered. */
    public List<LessonSnap> lessonsOfTopic(Long topicId) {
        return cached(CacheNames.CONTENT_TOPIC_LESSONS, CacheKeys.topicLessons(topicId), LessonList.class,
                () -> new LessonList(lessonRepository.findAllByTopicIdOrdered(topicId).stream()
                        .map(LessonSnap::from).toList())).lessons();
    }

    /** C3: cau hoi + dap an goc cua lesson (chua shuffle). 2 query khi miss. */
    public List<QuestionSnap> questionsWithOptions(Long lessonId) {
        return cached(CacheNames.CONTENT_LESSON_QUESTIONS, CacheKeys.lessonQuestions(lessonId), QuestionSet.class,
                () -> loadQuestions(lessonId)).questions();
    }

    private QuestionSet loadQuestions(Long lessonId) {
        List<LessonQuestion> questions = questionRepository.findAllByLessonIdOrderByIdAsc(lessonId);
        Map<Long, List<LessonQuestionOption>> options = questions.isEmpty() ? Map.of()
                : optionRepository.findAllByQuestionIdInOrderByOrderIndexAscIdAsc(
                                questions.stream().map(LessonQuestion::getId).toList())
                        .stream().collect(Collectors.groupingBy(LessonQuestionOption::getQuestionId));
        return new QuestionSet(questions.stream()
                .map(q -> new QuestionSnap(q.getId(), q.getQuestionType(), q.getQuestionText(), q.getAudioUrl(),
                        q.getImageUrl(), q.getMetadataJson(),
                        options.getOrDefault(q.getId(), List.of()).stream()
                                .map(o -> new OptionSnap(o.getId(), o.getOptionText(), o.getImageUrl(),
                                        o.getAudioUrl(), o.getMetadataJson(), o.getCorrect(), o.getOrderIndex()))
                                .toList()))
                .toList());
    }

    /**
     * Xoa het cache noi dung. Chay sau commit de request khac khong nap lai du lieu cu giua luc commit.
     * Day chi dam bao eventual consistency: reader da doc DB cu truoc commit van co the put sau evict
     * (du lieu cu ton tai toi da den het TTL).
     */
    public void evictContent() {
        runAfterCommit(() -> {
            for (String name : List.of(CacheNames.CONTENT_STRUCTURE, CacheNames.CONTENT_TOPIC_LESSONS,
                    CacheNames.CONTENT_LESSON_QUESTIONS)) {
                try {
                    deleteByScan(CacheConfig.KEY_PREFIX + name + "::*");
                } catch (RuntimeException e) {
                    log.error("Khong xoa duoc cache {}: du lieu cu ton tai toi da den het TTL", name, e);
                }
            }
        });
    }

    /** SCAN (khong KEYS) roi xoa dong bo; RedisCache.clear() khong dam bao xoa xong khi tra ve. */
    private void deleteByScan(String pattern) {
        List<String> keys = new ArrayList<>();
        try (Cursor<String> cursor = redis.scan(ScanOptions.scanOptions().match(pattern).count(100).build())) {
            cursor.forEachRemaining(keys::add);
        }
        if (!keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    private <T> T cached(String cacheName, String key, Class<T> type, Supplier<T> loader) {
        Cache cache = null;
        try {
            cache = cacheManager.getCache(cacheName);
            T hit = cache == null ? null : cache.get(key, type);
            if (hit != null) {
                return hit;
            }
        } catch (RuntimeException e) {
            log.warn("Cache {} doc loi, doc thang DB: {}", cacheName, e.toString());
        }
        T value = loader.get(); // loi DB/mapping khong bi nuot
        if (cache != null) {
            try {
                cache.put(key, value);
            } catch (RuntimeException e) {
                log.warn("Cache {} ghi loi: {}", cacheName, e.toString());
            }
        }
        return value;
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
