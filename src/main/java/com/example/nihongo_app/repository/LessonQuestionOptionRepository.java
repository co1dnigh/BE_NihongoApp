package com.example.nihongo_app.repository;

import com.example.nihongo_app.entity.LessonQuestionOption;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LessonQuestionOptionRepository extends JpaRepository<LessonQuestionOption, Long> {

    /**
     * Lấy toàn bộ đáp án của 1 câu hỏi, sắp theo {@code orderIndex ASC} (null cuối),
     * tie-break bằng {@code id ASC} để giữ thứ tự ổn định khi shuffle.
     */
    List<LessonQuestionOption> findAllByQuestionIdOrderByOrderIndexAscIdAsc(Long questionId);

    /**
     * Lấy đáp án của nhiều câu hỏi trong 1 query (tránh N+1), cùng thứ tự với
     * {@link #findAllByQuestionIdOrderByOrderIndexAscIdAsc(Long)}.
     */
    List<LessonQuestionOption> findAllByQuestionIdInOrderByOrderIndexAscIdAsc(java.util.Collection<Long> questionIds);

    List<LessonQuestionOption> findAllByQuestionIdOrderByOrderIndexAsc(Long questionId);

    void deleteAllByQuestionId(Long questionId);
}
