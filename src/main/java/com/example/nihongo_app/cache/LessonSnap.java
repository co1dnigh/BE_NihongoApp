package com.example.nihongo_app.cache;

import com.example.nihongo_app.entity.Lesson;
import com.example.nihongo_app.entity.Lesson.LessonType;

/** Ban sao bat bien cua Lesson, chi gom truong cau truc (khong co configJson). */
public record LessonSnap(Long id, Long topicId, String title, Integer orderIndex, LessonType lessonType) {

    public static LessonSnap from(Lesson l) {
        return new LessonSnap(l.getId(), l.getTopicId(), l.getTitle(), l.getOrderIndex(), l.getLessonType());
    }
}
