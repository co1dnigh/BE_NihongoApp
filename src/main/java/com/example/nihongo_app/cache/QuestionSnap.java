package com.example.nihongo_app.cache;

import com.example.nihongo_app.entity.LessonQuestion.QuestionType;
import java.util.List;
import tools.jackson.databind.JsonNode;

public record QuestionSnap(Long id, QuestionType questionType, String text, String audioUrl, String imageUrl,
                           JsonNode metadataJson, List<OptionSnap> options) {

    public QuestionSnap {
        options = List.copyOf(options);
    }
}
