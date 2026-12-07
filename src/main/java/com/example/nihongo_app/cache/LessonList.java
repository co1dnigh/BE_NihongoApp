package com.example.nihongo_app.cache;

import java.util.List;

/** Gia tri C2: lesson cua 1 topic, da sap xep. */
public record LessonList(List<LessonSnap> lessons) {

    public LessonList {
        lessons = List.copyOf(lessons);
    }
}
