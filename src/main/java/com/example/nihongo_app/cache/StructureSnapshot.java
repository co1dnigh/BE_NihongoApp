package com.example.nihongo_app.cache;

import java.util.List;

/** Gia tri C1: toan bo topic active + lesson. */
public record StructureSnapshot(List<TopicSnap> topics) {

    public StructureSnapshot {
        topics = List.copyOf(topics);
    }
}
