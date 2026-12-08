package com.example.nihongo_app.cache;

import com.example.nihongo_app.entity.Lesson;
import com.example.nihongo_app.entity.LessonQuestion;
import com.example.nihongo_app.entity.LessonQuestionOption;
import com.example.nihongo_app.entity.Topic;
import com.example.nihongo_app.repository.LessonQuestionOptionRepository;
import com.example.nihongo_app.repository.LessonQuestionRepository;
import com.example.nihongo_app.repository.LessonRepository;
import com.example.nihongo_app.repository.TopicRepository;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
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
    private final MeterRegistry meters;

    /** Khoa theo nhom key: cac request cung miss mot key chi cho 1 request doc DB (chong stampede, trong 1 JVM). */
    private final ReentrantLock[] loadLocks = newLocks(64);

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
     * Vo hieu hoa moi cache noi dung bang cach tang phien ban noi dung (khong xoa key). Chay sau commit.
     * Reader doc phien ban TRUOC khi doc DB va put vao key cua phien ban do, nen reader da doc DB cu
     * truoc commit chi ghi vao key phien ban cu (khong ai doc nua, tu het han theo TTL).
     */
    public void evictContent() {
        runAfterCommit(() -> {
            try {
                redis.opsForValue().increment(CacheConfig.CONTENT_VERSION_KEY);
            } catch (RuntimeException e) {
                log.error("Khong tang duoc phien ban cache: du lieu cu ton tai toi da den het TTL", e);
            }
        });
    }

    /**
     * Phien ban hien tai. Chua co thi khoi tao bang thoi gian hien tai: neu key bi mat (Redis restart,
     * LRU) phien ban moi van lon hon moi phien ban cu, nen khong doc lai entry cu.
     */
    private long contentVersion() {
        ValueOperations<String, String> ops = redis.opsForValue();
        String v = ops.get(CacheConfig.CONTENT_VERSION_KEY);
        if (v == null) {
            ops.setIfAbsent(CacheConfig.CONTENT_VERSION_KEY, Long.toString(System.currentTimeMillis()));
            v = ops.get(CacheConfig.CONTENT_VERSION_KEY);
        }
        return Long.parseLong(v);
    }

    private <T> T cached(String cacheName, String key, Class<T> type, Supplier<T> loader) {
        Cache cache = null;
        String versionedKey = null;
        try {
            versionedKey = CacheKeys.versioned(contentVersion(), key); // doc phien ban truoc khi doc DB
            cache = cacheManager.getCache(cacheName);
            T hit = cache == null ? null : cache.get(versionedKey, type);
            if (hit != null) {
                count(cacheName, "hit");
                return hit;
            }
        } catch (RuntimeException e) {
            count(cacheName, "error");
            log.warn("Cache {} doc loi, doc thang DB: {}", cacheName, e.toString());
        }
        if (cache == null || versionedKey == null) {
            return loader.get();
        }
        ReentrantLock lock = loadLocks[(versionedKey.hashCode() & 0x7fffffff) % loadLocks.length];
        lock.lock();
        try {
            T raced = peek(cache, versionedKey, type); // request truoc co the da nap xong trong luc cho khoa
            if (raced != null) {
                count(cacheName, "hit");
                return raced;
            }
            count(cacheName, "miss");
            T value = loader.get(); // loi DB/mapping khong bi nuot
            try {
                cache.put(versionedKey, value);
            } catch (RuntimeException e) {
                log.warn("Cache {} ghi loi: {}", cacheName, e.toString());
            }
            return value;
        } finally {
            lock.unlock();
        }
    }

    /** Metric nihongo.cache.requests{cache, result=hit|miss|error}; error = Redis loi khi doc, da doc thang DB. */
    private void count(String cacheName, String result) {
        meters.counter("nihongo.cache.requests", "cache", cacheName, "result", result).increment();
    }

    private static <T> T peek(Cache cache, String key, Class<T> type) {
        try {
            return cache.get(key, type);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static ReentrantLock[] newLocks(int n) {
        ReentrantLock[] locks = new ReentrantLock[n];
        for (int i = 0; i < n; i++) {
            locks[i] = new ReentrantLock();
        }
        return locks;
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
