package com.example.nihongo_app.cache;

import java.util.Objects;

/**
 * Moi key logic di qua day. Chi nhan {@code Long} (khong co delimiter de va cham).
 * Khong chua tien to ung dung: tien to vat ly do {@link CacheConfig} them.
 */
public final class CacheKeys {

    private CacheKeys() {
    }

    /** Gan phien ban noi dung vao key; tang phien ban (evict) lam moi key cu khong con duoc doc. */
    public static String versioned(long version, String key) {
        return "ver=" + version + ":" + Objects.requireNonNull(key, "key");
    }

    public static String structure() {
        return "all";
    }

    public static String topicLessons(Long topicId) {
        return "topicId=" + Objects.requireNonNull(topicId, "topicId");
    }

    public static String lessonQuestions(Long lessonId) {
        return "lessonId=" + Objects.requireNonNull(lessonId, "lessonId");
    }
}
