# Kế hoạch tầng Cache — BE_NihongoApp

> Trạng thái (2026-12-08): **đã triển khai** C1, C2, C3 bằng Redis, gộp N+1 của `/start`, chống stampede (1 JVM) và metrics hit/miss/error.

---

## 1. Dữ liệu được cache

Chỉ cache dữ liệu **đọc nhiều, ghi ít, dùng chung cho mọi user** (nội dung do admin quản lý).

| ID | Dữ liệu | Nơi dùng | Lý do |
|----|---------|----------|-------|
| C1 | Cấu trúc nội dung: toàn bộ Topic active + Lesson, đã sắp xếp (`TopicRepository.findAllActiveWithLessons`) | `RoadmapServiceImpl.getRoadmap`, `LessonAttemptServiceImpl.isFirstTopicOfSystem` | `JOIN FETCH` cả bảng topic và lesson, giống nhau cho mọi user |
| C2 | Lesson của 1 topic, đã sắp xếp (`LessonRepository.findAllByTopicIdOrdered`) | `LessonUnlockPolicy.evaluate`, `markAllInTopicCompleted`, `isAllLessonsInTopicCompleted` | Lặp lại ở mỗi lần start/submit |
| C3 | Câu hỏi + đáp án gốc của 1 lesson (chưa shuffle) | `LessonAttemptServiceImpl.startLesson` | Trước đây N+1: 1 query câu hỏi + 1 query đáp án mỗi câu |

Lưu ý:
- Cache chỉ lưu `record` bất biến (`List.copyOf`), không lưu entity JPA.
- C3 lưu danh sách gốc; việc cắt `questionsPerSession` và shuffle vẫn chạy trong code ở mỗi lần start.
- `lessonRepository.findById` giữ nguyên, không cache.

## 2. Không cache

| Dữ liệu | Lý do |
|---------|-------|
| `user_lesson_progress` | Đổi sau mỗi start/submit/cancel; cache sai làm user thấy sai LOCKED/UNLOCKED |
| Năng lượng, XP, streak, `user_exp_logs`, `userRepository.findById` trong start/submit/cancel | Dữ liệu tiền tệ của game, luôn đọc DB trong transaction |
| Trạng thái roadmap của user | Phụ thuộc từng user; chỉ cache phần cấu trúc (C1), trạng thái tính mỗi request |
| Kết quả shuffle | Phải ngẫu nhiên mỗi lần |
| Các thao tác ghi, `login`, `register`, tìm kiếm user | Ghi/xác thực, hoặc khóa đa dạng nên hit rate thấp |
| GET của admin | Admin cần thấy dữ liệu mới ngay sau khi sửa |

## 3. Thiết kế

Package `com.example.nihongo_app.cache`:

| Thành phần | Trách nhiệm |
|-----------|-------------|
| `CacheNames` | Tên cache và TTL |
| `CacheKeys` | Mọi key logic (chỉ nhận `Long`); không chứa prefix |
| `CacheConfig` | `RedisCacheManager`, prefix vật lý `nihongo:v1:`, mỗi cache một `JacksonJsonRedisSerializer` theo kiểu cụ thể |
| `CachedContentReader` | Đọc cache; miss thì đọc DB rồi lưu (khóa theo nhóm key chống stampede, đếm metrics). Có `evictContent()` |
| `LessonSnap`, `TopicSnap`, `StructureSnapshot`, `LessonList`, `QuestionSnap`, `OptionSnap`, `QuestionSet` | Giá trị được cache |

Luồng: service/policy → `CachedContentReader` → (`CacheKeys` + Redis) → repository khi miss. Service nghiệp vụ không biết key hay Redis.

### Key và TTL

Key vật lý: `nihongo:v1:<cacheName>::ver=<phiên bản>:<key logic>`; phiên bản nội dung nằm ở key `nihongo:v1:content:version`. Đổi cấu trúc record được cache thì tăng `v1` lên `v2`.

| ID | Cache name | Key | Ví dụ | TTL |
|----|-----------|-----|-------|-----|
| C1 | `content:structure` | `all` | `nihongo:v1:content:structure::ver=<n>:all` | 1 giờ |
| C2 | `content:topic-lessons` | `topicId=<id>` | `nihongo:v1:content:topic-lessons::ver=<n>:topicId=7` | 1 giờ |
| C3 | `content:lesson-questions` | `lessonId=<id>` | `nihongo:v1:content:lesson-questions::ver=<n>:lessonId=42` | 1 giờ |

Key không chứa dữ liệu cá nhân và không phụ thuộc user.

### Xóa cache (evict)

- Mọi hàm ghi của `AdminContentServiceImpl` (create/update/delete Topic, Lesson, Question) gọi `contentReader.evictContent()`: **tăng phiên bản nội dung** (`INCR`), nên toàn bộ entry `content:*` cũ không còn được đọc. Không cần `SCAN`/xóa key; entry cũ tự hết hạn theo TTL.
- Tăng phiên bản chạy **sau commit** (`TransactionSynchronization.afterCommit`); rollback thì không tăng.
- Reader đọc phiên bản **trước** khi đọc DB và ghi kết quả vào key của đúng phiên bản đó. Reader đã đọc DB cũ trước commit chỉ ghi vào key phiên bản cũ, nên không thể làm "sống lại" dữ liệu cũ.
- Phiên bản chưa có (Redis restart, bị LRU xóa) được khởi tạo bằng thời gian hiện tại, luôn lớn hơn mọi phiên bản trước.

### Lỗi Redis

`CachedContentReader` bắt lỗi của Redis khi đọc phiên bản, get, put và evict, ghi log (và đếm `result=error` khi đọc) rồi đọc thẳng DB. Lỗi deserialize coi là miss. Lỗi DB hoặc mapping không bị nuốt.

### Hạ tầng

- `docker-compose.yml`: `redis:7.4-alpine`, cổng 6380, `maxmemory 64mb`, `allkeys-lru`.
- `application.yml`: `spring.data.redis.host/port`, `timeout` và `connect-timeout` 200ms.
- Dependency: `spring-boot-starter-data-redis`, `spring-boot-starter-cache`, `spring-boot-starter-actuator` (chỉ để đọc metrics; `/actuator/**` yêu cầu ADMIN trong `SecurityConfig`).

## 4. Kiểm thử

- `CacheKeysTest`: key logic đúng dạng, không chứa `nihongo:`, `versioned` gắn phiên bản vào key, từ chối `null`.
- `CachedContentReaderErrorsTest` (mock, không cần Docker): lỗi Redis get/put bị nuốt rồi đọc DB; lỗi DB đi thẳng ra ngoài; evict chen vào giữa lúc đang đọc DB thì entry cũ không được phục vụ; 20 request cùng miss một key chỉ đọc DB đúng 1 lần.
- `RedisDownIT` (không cần Docker): Redis trỏ vào cổng không có ai nghe, đọc cấu trúc/lesson/câu hỏi vẫn trả dữ liệu từ DB, `evictContent()` không ném lỗi.
- `CachedContentReaderIT` (cần Redis ở `localhost:6380`): round-trip JSON, lesson `orderIndex = null` xếp cuối, đọc lần 2 lấy từ cache cho đến khi evict, dữ liệu hỏng coi là miss, lesson của topic đã xóa mềm không trả về, tập câu hỏi rỗng được cache.
- `AdminContentCacheEvictIT` (cần Redis): gọi `AdminContentService.createLesson` thật thì cache bị vô hiệu sau commit; rollback thì **không**; `evictContent()` trong transaction chỉ có hiệu lực sau commit. Đã kiểm tra bằng cách bỏ lệnh evict: test fail.
- Các `*IT` cần Redis nên chạy riêng bằng `-Dtest=...` sau `docker compose up -d redis`; test dùng vòng chờ vì timeout Redis 200ms có thể làm lệnh ghi đầu tiên đến muộn lúc JVM còn lạnh.

## 5. Đo trước / sau

Cách đo: số query = chênh lệch `Com_select + Com_insert + Com_update + Com_delete` của MySQL trước/sau mỗi request (đã trừ 1 query của lệnh đo); thời gian bằng `curl -w %{time_total}`; hit rate và RAM từ `redis-cli INFO`. App chạy với `SPRING_JPA_HIBERNATE_DDL_AUTO=none`. Trước mỗi `/start` có `/cancel` để hoàn năng lượng.

**So sánh cùng điều kiện (2026-12-07):** bản gốc (commit `a91b983`, chưa có cache) chạy ở cổng 8081 và bản có cache chạy ở cổng 8080, cùng DB MySQL, cùng dữ liệu (6 topic, 41 lesson, 607 câu hỏi), cùng user và token, cùng máy. Mỗi API gọi 40 lần mỗi vòng, 2 vòng xen kẽ giữa hai bản, bỏ 5 lần khởi động.

| API | Query: gốc → có cache | Median vòng 1: gốc → có cache | Median vòng 2: gốc → có cache |
|-----|----------------------|-------------------------------|-------------------------------|
| `GET /topics` | 3 → 2 | 20.9 → 13.9 ms | 15.4 → 13.9 ms |
| `POST /lessons/1/start` (7 câu) | 16 → 6 | 91.6 → 84.9 ms | 98.2 → 74.9 ms |

- Số query ổn định qua các lần gọi. Thời gian dao động giữa hai vòng (đo trên máy cục bộ, độ trễ DB gần bằng 0), nên mức giảm khoảng 10-25% chỉ mang tính tham khảo.
- `/start` giảm 16 → 6 query chủ yếu nhờ gộp N+1 (câu hỏi 7 → 1 query đáp án); phần còn lại nhờ cache C1, C2, C3.
- `/start` vẫn khoảng 75-85 ms ở bản có cache nên phần lớn thời gian nằm ngoài cache (6 query còn lại, log DEBUG của security); nguyên nhân chưa được kiểm chứng.
- Hit rate 145 hit / 16 miss (~90%, tính chung mọi key), RAM Redis 1.23 MB.
- Tắt Redis: `/topics` và `/start` vẫn trả 200, chậm hơn do chờ timeout kết nối (0.24 s và 0.74 s).

## 6. Giới hạn đã biết

- Nếu không tăng được phiên bản (Redis lỗi lúc evict) thì dữ liệu cũ tồn tại đến hết TTL (1 giờ); chỉ log `error`.
- Mỗi lần đọc cache tốn thêm 1 lệnh `GET` phiên bản (chưa đo lại thời gian sau khi thêm cơ chế phiên bản).
- Số đo ở mục 5 lấy trước khi thêm cơ chế phiên bản và metrics.
- Chống stampede chỉ trong 1 JVM (khóa theo nhóm key); nhiều instance vẫn có thể cùng đọc DB một lần mỗi instance khi miss.
- Metrics: `nihongo.cache.requests{cache, result=hit|miss|error}` xem ở `/actuator/metrics/nihongo.cache.requests` (chỉ ADMIN; `management.endpoints.web.exposure.include: health,metrics`).
- `findAllByTopicIdOrdered` đã lọc topic xóa mềm: `/start` vào lesson của topic đã xóa trả LOCKED.
- DB dev hiện đang ở schema của branch khác (Flyway đã áp V17–V25: streak, `energy_to_datetime`, shop...), nên app của branch này không khởi động với DB đó (`ddl-auto: validate` báo `last_energy_reset_date` là datetime). Không phải lỗi code của branch này: cần DB riêng hoặc tạo lại DB cho branch.
- Dữ liệu thử tiền tố `PERF` còn trong DB dev; xóa bằng `d:/tmp/unseed.sql`.
