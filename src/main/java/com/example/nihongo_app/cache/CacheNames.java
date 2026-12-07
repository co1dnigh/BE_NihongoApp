package com.example.nihongo_app.cache;

import java.time.Duration;

/** Nguon duy nhat cho ten cache va TTL. Prefix vat ly (nihongo:v1:) do {@link CacheConfig} them. */
public final class CacheNames {

    public static final String CONTENT_STRUCTURE = "content:structure";
    public static final String CONTENT_TOPIC_LESSONS = "content:topic-lessons";
    public static final String CONTENT_LESSON_QUESTIONS = "content:lesson-questions";

    public static final Duration CONTENT_TTL = Duration.ofHours(1);

    private CacheNames() {
    }
}
