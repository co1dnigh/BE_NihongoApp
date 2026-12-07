package com.example.nihongo_app.cache;

import java.util.List;

/** Gia tri C3: cau hoi + dap an goc cua 1 lesson (chua shuffle, sap theo id). */
public record QuestionSet(List<QuestionSnap> questions) {

    public QuestionSet {
        questions = List.copyOf(questions);
    }
}
