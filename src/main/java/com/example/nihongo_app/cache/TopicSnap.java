package com.example.nihongo_app.cache;

import java.util.List;

/** Ban sao bat bien cua Topic active kem lesson (da sap xep nhu RoadmapServiceImpl). */
public record TopicSnap(Long id, String title, Integer orderIndex, List<LessonSnap> lessons) {

    public TopicSnap {
        lessons = List.copyOf(lessons);
    }
}
