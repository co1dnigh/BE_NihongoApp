package com.example.nihongo_app.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class CacheKeysTest {

    @Test
    void keysAreLogicalAndStable() {
        assertEquals("all", CacheKeys.structure());
        assertEquals("topicId=7", CacheKeys.topicLessons(7L));
        assertEquals("lessonId=42", CacheKeys.lessonQuestions(42L));
        assertFalse(CacheKeys.lessonQuestions(42L).contains("nihongo:"));
    }

    @Test
    void versionedKeyEmbedsVersion() {
        assertEquals("ver=5:topicId=7", CacheKeys.versioned(5L, CacheKeys.topicLessons(7L)));
    }

    @Test
    void nullIdRejected() {
        assertThrows(NullPointerException.class, () -> CacheKeys.topicLessons(null));
    }
}
