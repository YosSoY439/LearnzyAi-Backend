package th.ac.mju.itsci.learnzy.controller;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.*;
import th.ac.mju.itsci.learnzy.repository.*;
import th.ac.mju.itsci.learnzy.service.AuthService;
import th.ac.mju.itsci.learnzy.service.GeminiService;
import th.ac.mju.itsci.learnzy.service.MathTextSanitizer;
import th.ac.mju.itsci.learnzy.service.RateLimitService;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/teacher/analytics")
public class TeacherAnalyticsController {

    private final ClassroomRepository classroomRepository;
    private final StudentActivityRepository activityRepository;
    private final StudentGoalItemRepository goalItemRepository;
    private final CourseMaterialRepository materialRepository;
    private final ClassroomStudentRepository classroomStudentRepository;
    private final UserAccountRepository userAccountRepository;
    private final TutorChatMessageRepository chatMessageRepository;
    private final GeminiService geminiService;
    private final AuthService authService;
    private final RateLimitService rateLimitService;
    private final ObjectMapper objectMapper;

    public TeacherAnalyticsController(ClassroomRepository classroomRepository,
                                      StudentActivityRepository activityRepository,
                                      StudentGoalItemRepository goalItemRepository,
                                      CourseMaterialRepository materialRepository,
                                      ClassroomStudentRepository classroomStudentRepository,
                                      UserAccountRepository userAccountRepository,
                                      TutorChatMessageRepository chatMessageRepository,
                                      GeminiService geminiService,
                                      AuthService authService,
                                      RateLimitService rateLimitService,
                                      ObjectMapper objectMapper) {
        this.classroomRepository = classroomRepository;
        this.activityRepository = activityRepository;
        this.goalItemRepository = goalItemRepository;
        this.materialRepository = materialRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.userAccountRepository = userAccountRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.geminiService = geminiService;
        this.authService = authService;
        this.rateLimitService = rateLimitService;
        this.objectMapper = objectMapper;
    }

    // 1. สรุปภาพรวมความเข้าใจทั้งห้อง + Key Metrics + สถิติ Hybrid AI & Caching
    @GetMapping("/classroom-summary")
    public Map<String, Object> getClassroomSummary(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId", required = false) Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom;
        List<StudentActivity> activities;
        List<StudentGoalItem> goalItems;
        Map<Long, Classroom> roomMap = new HashMap<>();
        if (classroomId != null) {
            classroom = classroomRepository.findById(classroomId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
            authService.verifyClassroomAccess(caller, classroom);
            roomMap.put(classroom.getId(), classroom);
            activities = activityRepository.findByClassroomIdOrderByUpdatedAtDesc(classroom.getId());
            goalItems = goalItemRepository.findByClassroomIdOrderByXpDesc(classroom.getId());
        } else {
            List<Classroom> accessibleRooms = listAccessibleRooms(caller);
            classroom = accessibleRooms.isEmpty() ? null : accessibleRooms.getFirst();
            for (Classroom r : accessibleRooms) {
                roomMap.put(r.getId(), r);
            }
            List<Long> roomIds = accessibleRooms.stream().map(Classroom::getId).toList();
            activities = roomIds.isEmpty() ? List.of() : activityRepository.findByClassroomIdInOrderByUpdatedAtDesc(roomIds);
            goalItems = roomIds.isEmpty() ? List.of() : goalItemRepository.findByClassroomIdInOrderByXpDesc(roomIds);
        }

        int totalStudents = activities.size();
        long totalActiveSeconds = activities.stream().mapToLong(StudentActivity::getActiveSeconds).sum();
        int totalHints = activities.stream().mapToInt(StudentActivity::getHintRequestCount).sum();
        int totalSelfSolved = activities.stream().mapToInt(StudentActivity::getSelfSolvedCount).sum();
        int totalAnswers = activities.stream().mapToInt(StudentActivity::getAnswerCount).sum();
        int totalCheatAlerts = activities.stream().mapToInt(StudentActivity::getCheatAlertCount).sum();
        long highRisk = activities.stream().filter(a -> "HIGH".equalsIgnoreCase(a.getRiskLevel())).count();
        long mediumRisk = activities.stream().filter(a -> "MEDIUM".equalsIgnoreCase(a.getRiskLevel())).count();
        long lowRisk = totalStudents - highRisk - mediumRisk;
        double avgRisk = totalStudents == 0 ? 0.0
                : Math.round(activities.stream().mapToInt(StudentActivity::getRiskScore).average().orElse(0.0) * 10.0) / 10.0;

        Map<String, List<Integer>> topicScores = new HashMap<>();
        for (StudentActivity activity : activities) {
            Classroom activityRoom = activity.getClassroomId() != null ? roomMap.get(activity.getClassroomId()) : classroom;
            Map<String, Integer> map = parseProgress(activity.getProgressByTopicJson());
            for (Map.Entry<String, Integer> entry : map.entrySet()) {
                if (activityRoom != null && !ChatbotController.isTopicAllowedForClassroom(entry.getKey(), activityRoom)) {
                    continue;
                }
                topicScores.computeIfAbsent(entry.getKey(), k -> new ArrayList<>()).add(entry.getValue());
            }
        }
        List<Map<String, Object>> topicAverages = topicScores.entrySet().stream()
                .map(entry -> {
                    double avg = entry.getValue().stream().mapToInt(Integer::intValue).average().orElse(0.0);
                    Map<String, Object> item = new HashMap<>();
                    item.put("topicKey", entry.getKey());
                    item.put("averageProgress", Math.round(avg));
                    item.put("studentCount", entry.getValue().size());
                    return item;
                })
                .sorted(Comparator.comparingLong(m -> (Long) m.get("averageProgress")))
                .toList();

        double overallProgress = topicAverages.isEmpty() ? 0.0
                : Math.round(topicAverages.stream().mapToLong(m -> (Long) m.get("averageProgress")).average().orElse(0.0) * 10.0) / 10.0;
        int selfSolveRate = (totalSelfSolved + totalHints) == 0 ? (totalAnswers > 0 ? 78 : 0)
                : (int) Math.round((totalSelfSolved * 100.0) / Math.max(1, totalSelfSolved + totalHints));
        long activeThisWeek = activities.stream()
                .filter(a -> a.getUpdatedAt() != null && a.getUpdatedAt().isAfter(LocalDateTime.now().minusDays(7)))
                .count();
        int weeklyRetentionPercent = totalStudents == 0 ? 0 : (int) Math.round((activeThisWeek * 100.0) / totalStudents);

        double avgGoalStage = goalItems.isEmpty() ? 1.0
                : Math.round(goalItems.stream().mapToInt(StudentGoalItem::getStage).average().orElse(1.0) * 10.0) / 10.0;
        int totalBonusSolved = goalItems.stream().mapToInt(StudentGoalItem::getBonusSolvedCount).sum();
        long studentsWithCareerPersona = goalItems.stream()
                .filter(g -> g.getDreamCareer() != null && !g.getDreamCareer().isBlank())
                .count();

        List<Map<String, Object>> topMisconceptions = topicAverages.stream()
                .filter(item -> ((Long) item.get("averageProgress")) < 75L)
                .limit(3)
                .map(item -> {
                    String rawKey = String.valueOf(item.get("topicKey"));
                    String displayLabel = rawKey.startsWith("lesson-")
                            ? rawKey.substring(7).replace("-", " ")
                            : rawKey;
                    return Map.<String, Object>of(
                            "topicKey", rawKey,
                            "label", displayLabel,
                            "averageProgress", item.get("averageProgress"),
                            "studentCount", item.get("studentCount"));
                })
                .toList();

        Map<String, Object> aiMetrics = geminiService.getAiMetrics();
        long promptTokens = toLong(aiMetrics.get("totalPromptTokens"));
        long outputTokens = toLong(aiMetrics.get("totalOutputTokens"));
        long cachedTokens = toLong(aiMetrics.get("totalCachedTokens"));
        long faqHits = toLong(aiMetrics.get("faqCacheHits"));
        long ctxHits = toLong(aiMetrics.get("contextCacheHits"));
        long ctxMisses = toLong(aiMetrics.get("contextCacheMisses"));
        long simpleCalls = toLong(aiMetrics.get("simpleRoutedCount"));
        long standardCalls = toLong(aiMetrics.get("standardRoutedCount"));
        long complexCalls = toLong(aiMetrics.get("complexRoutedCount"));
        long totalAiCalls = simpleCalls + standardCalls + complexCalls + faqHits;
        int cacheHitRatePercent = totalAiCalls == 0 ? 0
                : (int) Math.min(100L, Math.round(((faqHits + ctxHits) * 100.0) / Math.max(1L, totalAiCalls + ctxMisses)));

        // ประมาณการต้นทุน AI จริงตามราคา Gemini Flash-Lite ($0.10/1M input, $0.025/1M cached, $0.40/1M output, 35 THB/USD)
        long uncachedPromptTokens = Math.max(0L, promptTokens - cachedTokens);
        double totalUsd = (uncachedPromptTokens / 1_000_000.0) * 0.10
                + (cachedTokens / 1_000_000.0) * 0.025
                + (outputTokens / 1_000_000.0) * 0.40;
        double totalThb = Math.round(totalUsd * 35.0 * 100.0) / 100.0;
        int activeStudentBase = Math.max(1, totalStudents);
        double estimatedThbPerStudent = Math.round((totalThb / activeStudentBase) * 100.0) / 100.0;
        double targetBudgetThbPerStudent = 8.0;

        Map<String, Object> aiCostEstimate = new HashMap<>();
        aiCostEstimate.put("totalTokens", promptTokens + outputTokens);
        aiCostEstimate.put("cachedTokens", cachedTokens);
        aiCostEstimate.put("faqCacheHits", faqHits);
        aiCostEstimate.put("contextCacheHits", ctxHits);
        aiCostEstimate.put("cacheHitRatePercent", cacheHitRatePercent);
        aiCostEstimate.put("totalEstimatedThb", totalThb);
        aiCostEstimate.put("estimatedThbPerStudent", estimatedThbPerStudent);
        aiCostEstimate.put("targetBudgetThbPerStudent", targetBudgetThbPerStudent);
        aiCostEstimate.put("withinBudget", estimatedThbPerStudent <= targetBudgetThbPerStudent);
        aiCostEstimate.put("routingSplit", Map.of(
                "simple", simpleCalls,
                "standard", standardCalls,
                "complex", complexCalls));

        Map<String, Object> result = new HashMap<>();
        result.put("classroomId", classroom == null ? null : classroom.getId());
        result.put("subjectName", classroom == null ? "คณิตศาสตร์" : classroom.getSubjectName());
        result.put("scaffoldingLevel", classroom == null ? 2 : classroom.getScaffoldingLevel());
        result.put("totalStudents", totalStudents);
        result.put("averageActiveMinutes", totalStudents == 0 ? 0 : Math.round((totalActiveSeconds / 60.0) / totalStudents));
        result.put("overallProgressPercent", overallProgress);
        result.put("averageRiskScore", avgRisk);
        result.put("riskDistribution", Map.of("HIGH", highRisk, "MEDIUM", mediumRisk, "LOW", lowRisk));
        result.put("totalHintsRequested", totalHints);
        result.put("totalSelfSolved", totalSelfSolved);
        result.put("totalCheatAlerts", totalCheatAlerts);
        result.put("selfSolveRatePercent", selfSolveRate);
        result.put("selfSolveTargetPercent", 75);
        result.put("weeklyRetentionPercent", weeklyRetentionPercent);
        result.put("averageGoalStage", avgGoalStage);
        result.put("totalBonusSolved", totalBonusSolved);
        result.put("studentsWithCareerPersona", studentsWithCareerPersona);
        result.put("topicOverview", topicAverages);
        result.put("topMisconceptions", topMisconceptions);
        result.put("aiCostEstimate", aiCostEstimate);
        result.put("aiMetrics", aiMetrics);
        result.put("ethicsNotice", "ระบบตรวจจับความเสี่ยงเป็นเพียงสัญญาณแจ้งเตือนเพื่อช่วยครูติดตามพัฒนาการ ไม่ใช้ AI ตัดสินทุจริต ครูเป็นผู้พิจารณาขั้นสุดท้ายเสมอ");
        result.put("zeroPiiEnabled", true);
        return result;
    }

    private long toLong(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    // 5. ดูประวัติบทสนทนากับ AI (Transcript) ของนักเรียนรายบุคคลในห้องเรียน
    @GetMapping("/students/{activityId}/transcript")
    public Map<String, Object> getStudentChatTranscript(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("activityId") Long activityId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER");
        StudentActivity activity = activityRepository.findById(activityId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบข้อมูลผู้เรียน"));
        Classroom classroom = requireActivityClassroom(caller, activity);
        Long roomId = classroom.getId();
        List<TutorChatMessage> messages = new ArrayList<>();
        if (activity.getStudentId() != null) {
            messages = new ArrayList<>(chatMessageRepository.findTop60ByStudentIdAndClassroomIdOrderByCreatedAtDesc(
                    activity.getStudentId(), roomId));
        }
        if (messages.isEmpty()) {
            // Only fall back to name lookup for legacy rows without studentId (prevents leaking another same-name student's chat).
            messages = chatMessageRepository.findTop60ByStudentNameAndClassroomIdOrderByCreatedAtDesc(
                    activity.getStudentName(), roomId).stream()
                    .filter(m -> m.getStudentId() == null)
                    .collect(Collectors.toCollection(ArrayList::new));
        }
        Collections.reverse(messages);
        List<Map<String, Object>> view = messages.stream().map(m -> Map.<String, Object>of(
                "id", m.getId(),
                "role", m.getRole(),
                "content", "assistant".equals(m.getRole())
                        ? ChatbotController.personalizeReply(
                                MathTextSanitizer.sanitize(m.getContent()),
                                activity.getStudentName())
                        : m.getContent(),
                "hasImage", m.isHasImage(),
                "riskScore", m.getRiskScore(),
                "questionPivoted", m.isQuestionPivoted(),
                "createdAt", m.getCreatedAt()
        )).toList();
        return Map.of(
                "activityId", activityId,
                "studentName", activity.getStudentName(),
                "messages", view
        );
    }

    // 6. ส่งออกรายงานสรุปผลการเรียนของห้องเป็นไฟล์ CSV (UTF-8 BOM เปิดใน Excel ภาษาไทยตรง)
    @GetMapping("/export-csv")
    public ResponseEntity<byte[]> exportClassroomCsv(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId") Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, classroom);

        List<ClassroomStudent> enrollments = classroomStudentRepository.findByClassroomIdOrderByEnrolledAtDesc(classroomId);
        List<Long> enrolledIds = enrollments.stream().map(ClassroomStudent::getStudentId).toList();
        Map<Long, UserAccount> studentById = enrolledIds.isEmpty()
                ? Map.of()
                : userAccountRepository.findAllById(enrolledIds).stream()
                        .collect(Collectors.toMap(UserAccount::getId, u -> u, (a, b) -> a));

        List<StudentActivity> roomActivities = activityRepository.findByClassroomIdOrderByUpdatedAtDesc(classroomId);
        Map<Long, StudentActivity> activityByStudentId = new HashMap<>();
        Map<String, StudentActivity> activityByName = new HashMap<>();
        for (StudentActivity a : roomActivities) {
            if (a.getStudentId() != null) {
                activityByStudentId.putIfAbsent(a.getStudentId(), a);
            } else if (a.getStudentName() != null) {
                activityByName.putIfAbsent(a.getStudentName().trim().toLowerCase(), a);
            }
        }

        List<StudentGoalItem> goalItems = goalItemRepository.findByClassroomIdOrderByXpDesc(classroomId);
        Map<Long, StudentGoalItem> goalByStudentId = new HashMap<>();
        Map<String, StudentGoalItem> goalByName = new HashMap<>();
        for (StudentGoalItem g : goalItems) {
            if (g.getStudentId() != null) {
                goalByStudentId.putIfAbsent(g.getStudentId(), g);
            } else if (g.getStudentName() != null) {
                goalByName.putIfAbsent(g.getStudentName().trim().toLowerCase(), g);
            }
        }

        StringBuilder csv = new StringBuilder();
        csv.append('\uFEFF'); // UTF-8 BOM สำหรับ Microsoft Excel
        csv.append("รหัสนักเรียน,ชื่อนักเรียน,ระดับชั้น,รอบตอบคำถาม,พิมพ์แก้ไข,ลบข้อความ,วางข้อความ,ขอคำใบ้,คิดเองสำเร็จ,เวลาเรียน(นาที),ความเข้าใจเฉลี่ย(%),คะแนนความเสี่ยง,ระดับความเสี่ยง,ขั้นไอเทมเป้าหมาย,XP,สรุปจุดอ่อน\n");

        for (ClassroomStudent enrollment : enrollments) {
            UserAccount student = studentById.get(enrollment.getStudentId());
            if (student == null) continue;
            String lowerName = student.getDisplayName() == null ? "" : student.getDisplayName().trim().toLowerCase();
            StudentActivity act = activityByStudentId.getOrDefault(student.getId(), activityByName.get(lowerName));
            StudentGoalItem goal = goalByStudentId.getOrDefault(student.getId(), goalByName.get(lowerName));

            Map<String, Integer> rawProg = act == null ? Map.of() : parseProgress(act.getProgressByTopicJson());
            List<Integer> allowedScores = rawProg.entrySet().stream()
                    .filter(e -> ChatbotController.isTopicAllowedForClassroom(e.getKey(), classroom))
                    .map(Map.Entry::getValue)
                    .toList();
            int avgProg = allowedScores.isEmpty() ? 0
                    : (int) Math.round(allowedScores.stream().mapToInt(Integer::intValue).average().orElse(0.0));

            csv.append(csvCell(student.getStudentCode())).append(',')
                    .append(csvCell(student.getDisplayName())).append(',')
                    .append(csvCell(student.getGradeLevel())).append(',')
                    .append(act == null ? 0 : act.getAnswerCount()).append(',')
                    .append(act == null ? 0 : act.getEditCount()).append(',')
                    .append(act == null ? 0 : act.getDeleteCount()).append(',')
                    .append(act == null ? 0 : act.getPasteCount()).append(',')
                    .append(act == null ? 0 : act.getHintRequestCount()).append(',')
                    .append(act == null ? 0 : act.getSelfSolvedCount()).append(',')
                    .append(act == null ? 0 : act.getActiveSeconds() / 60).append(',')
                    .append(avgProg).append(',')
                    .append(act == null ? 0 : act.getRiskScore()).append(',')
                    .append(csvCell(act == null ? "LOW" : act.getRiskLevel())).append(',')
                    .append(goal == null ? 1 : goal.getStage()).append(',')
                    .append(goal == null ? 0 : goal.getXp()).append(',')
                    .append(csvCell(act == null || act.getWeaknessSummary() == null ? "" : act.getWeaknessSummary().replace("\n", " ")))
                    .append('\n');
        }

        String fileName = "learnzy-report-room-" + classroom.getId() + ".csv";
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(fileName, StandardCharsets.UTF_8).build().toString())
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    private Classroom requireActivityClassroom(UserAccount caller, StudentActivity activity) {
        if (activity.getClassroomId() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "ข้อมูลผู้เรียนนี้ไม่ได้ผูกกับห้องเรียนที่เข้าถึงได้");
        }
        Classroom classroom = classroomRepository.findById(activity.getClassroomId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียนของข้อมูลผู้เรียนนี้"));
        authService.verifyClassroomAccess(caller, classroom);
        return classroom;
    }

    private List<Classroom> listAccessibleRooms(UserAccount caller) {
        if ("TEACHER".equalsIgnoreCase(caller.getRole())) {
            return classroomRepository.findByOwnerTeacherIdOrderByIdAsc(caller.getId());
        }
        return classroomRepository.findAll();
    }

    private String csvCell(String value) {
        if (value == null) return "";
        String safe = value;
        if (!safe.isEmpty()) {
            char first = safe.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                safe = "'" + safe;
            }
        }
        String clean = safe.replace("\"", "\"\"");
        return "\"" + clean + "\"";
    }

    // 2. ให้ AI สรุปภาพรวมทั้งห้องและแนะนำแนวทางปรับการสอน
    @PostMapping("/classroom-summary/ai")
    public Map<String, Object> generateClassroomAiSummary(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId", required = false) Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        rateLimitService.checkChatQuota("analytics-ai:" + caller.getId());
        Map<String, Object> summary = getClassroomSummary(authHeader, classroomId);
        String subject = String.valueOf(summary.get("subjectName"));

        if (!geminiService.isApiKeyConfigured()) {
            return Map.of(
                    "classroomSummary", buildFallbackClassSummary(summary),
                    "generatedByAi", false
            );
        }

        String systemPrompt = """
                คุณคือผู้เชี่ยวชาญด้านการวัดผลและออกแบบการสอนของ LearnZy
                วิเคราะห์ข้อมูลภาพรวมห้องเรียนต่อไปนี้แล้วสรุปเป็นภาษาไทยที่กระชับ ชัดเจน สำหรับครูผู้สอน 3 หัวข้อ:
                1. ภาพรวมความเข้าใจของทั้งห้อง
                2. หัวข้อที่นักเรียนส่วนใหญ่ยังติดขัดและสัญญาณพฤติกรรมการเรียน (การขอคำใบ้ / ความเสี่ยงลัดขั้นตอน)
                3. ข้อเสนอแนะเชิงปฏิบัติ 3 ข้อสำหรับคาบสอนถัดไป
                ห้ามแต่งข้อมูลที่ไม่มีในตัวเลขที่ให้
                """;
        String userPrompt = "รายวิชา: " + subject + "\nข้อมูลสรุปห้องเรียน (JSON): " + summary;
        try {
            String aiText = geminiService.askAnalysisPrompt(systemPrompt, userPrompt);
            return Map.of("classroomSummary", aiText, "generatedByAi", true);
        } catch (Exception fallback) {
            return Map.of("classroomSummary", buildFallbackClassSummary(summary), "generatedByAi", false);
        }
    }

    // 3. AI วิเคราะห์จุดอ่อนรายบุคคลของนักเรียน
    @PostMapping("/students/{activityId}/weakness")
    public Map<String, Object> analyzeStudentWeakness(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("activityId") Long activityId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        rateLimitService.checkChatQuota("analytics-ai:" + caller.getId());
        StudentActivity activity = activityRepository.findById(activityId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบข้อมูลผู้เรียน"));
        Classroom classroom = requireActivityClassroom(caller, activity);
        String subject = classroom.getSubjectName();

        Map<String, Integer> progress = parseProgress(activity.getProgressByTopicJson());
        String summaryText;
        boolean usedAi = false;

        if (geminiService.isApiKeyConfigured()) {
            String systemPrompt = """
                    คุณคือผู้ช่วยครู LearnZy ด้านการวินิจฉัยจุดอ่อนรายบุคคล
                    วิเคราะห์ข้อมูลพฤติกรรมการเรียนรู้ของนักเรียนคนนี้และตอบเป็นภาษาไทยแบบอ่านง่าย 3 ส่วน:
                    1. จุดแข็งและพัฒนาการที่เห็นได้
                    2. จุดอ่อน/หัวข้อที่ควรเสริม (อิงจาก % ความคืบหน้า การขอคำใบ้ การลบแก้ และเวลาคิด)
                    3. แนวทางดูแลเฉพาะบุคคลสำหรับครู (รวมคำแนะนำการพูดคุยหากมีสัญญาณวางข้อความ/ลัดขั้นตอน โดยไม่กล่าวหา)
                    """;
            String userPrompt = """
                    รายวิชา: %s
                    ชื่อนักเรียน: %s (%s)
                    ความคืบหน้ารายหัวข้อ: %s
                    ตอบ/ถาม: %d รอบ | แก้ไข: %d ครั้ง | ลบข้อความ: %d ครั้ง | วางข้อความ: %d ครั้ง
                    ขอคำใบ้: %d ครั้ง | แก้โจทย์ได้เอง: %d ครั้ง | เวลาเรียน: %d นาที
                    คะแนนความเสี่ยงลัดขั้นตอน: %d/100 (%s) | ปัจจัยที่พบ: %s
                    """.formatted(
                    subject, "STU-" + activity.getId(), activity.getGradeLevel(), progress,
                    activity.getAnswerCount(), activity.getEditCount(), activity.getDeleteCount(), activity.getPasteCount(),
                    activity.getHintRequestCount(), activity.getSelfSolvedCount(), activity.getActiveSeconds() / 60,
                    activity.getRiskScore(), activity.getRiskLevel(),
                    activity.getRiskFlagsJson() == null ? "ไม่มี" : activity.getRiskFlagsJson());
            try {
                summaryText = geminiService.askAnalysisPrompt(systemPrompt, userPrompt);
                usedAi = true;
            } catch (Exception ignored) {
                summaryText = buildFallbackWeakness(activity, subject, progress);
            }
        } else {
            summaryText = buildFallbackWeakness(activity, subject, progress);
        }

        activity.setWeaknessSummary(summaryText);
        activityRepository.save(activity);
        return Map.of(
                "activityId", activity.getId(),
                "studentName", activity.getStudentName(),
                "weaknessSummary", summaryText,
                "generatedByAi", usedAi
        );
    }

    // 4. สุ่มสร้างชุดคำถามสอบปากเปล่าเจาะจงรายบุคคลให้ครูนำไปวัดความเข้าใจจริงในห้องเรียน
    @PostMapping("/students/{activityId}/oral-quiz")
    public Map<String, Object> generateOralQuiz(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("activityId") Long activityId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        rateLimitService.checkChatQuota("analytics-ai:" + caller.getId());
        StudentActivity activity = activityRepository.findById(activityId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบข้อมูลผู้เรียน"));
        Classroom classroom = requireActivityClassroom(caller, activity);
        String subject = classroom.getSubjectName();
        String lessonScope = classroom.getLessonScope() == null || classroom.getLessonScope().isBlank()
                ? "เนื้อหาที่นักเรียนกำลังเรียนอยู่" : classroom.getLessonScope();
        String curriculum = classroom.getCurriculumReference() == null
                ? "หลักสูตรแกนกลางการศึกษาขั้นพื้นฐานของประเทศไทย" : classroom.getCurriculumReference();

        Map<String, Integer> progress = parseProgress(activity.getProgressByTopicJson());
        List<String> focusTopicNames = progress.entrySet().stream()
                .sorted(Map.Entry.comparingByValue())
                .limit(3)
                .map(Map.Entry::getKey)
                .toList();
        List<String> focusTopics = progress.entrySet().stream()
                .sorted(Map.Entry.comparingByValue())
                .limit(3)
                .map(e -> e.getKey() + " (" + e.getValue() + "%)")
                .toList();

        List<CourseMaterial> allMaterials = materialRepository.findByClassroomId(classroom.getId());
        List<CourseMaterial> selectedMaterials = selectOralQuizMaterials(allMaterials, focusTopicNames);
        String materialSnippet = selectedMaterials.stream()
                .filter(m -> m.getContentChunk() != null && !m.getContentChunk().isBlank())
                .map(m -> {
                    String chunk = m.getContentChunk().trim();
                    String trimmed = chunk.substring(0, Math.min(600, chunk.length()));
                    String fileLabel = (m.getFileName() == null || m.getFileName().isBlank()) ? "เอกสารวิชา" : m.getFileName();
                    return "[" + fileLabel + " · หน้า " + m.getPageNumber() + "]\n" + trimmed;
                })
                .reduce("", (a, b) -> a.isEmpty() ? b : a + "\n\n" + b);

        if (geminiService.isApiKeyConfigured()) {
            String systemPrompt = """
                    คุณคือผู้ช่วยครู LearnZy สร้างชุดคำถามสุ่มสอบปากเปล่าเจาะจงรายบุคคล
                    เพื่อใช้ตรวจสอบความเข้าใจจริงในห้องเรียนของนักเรียนคนนี้ (ป้องกันการคัดลอกคำตอบโดยไม่เข้าใจวิธีคิด)
                    กติกาการจัดรูปแบบ (สำคัญมาก):
                    - ไม่ต้องกล่าวทักทายเกริ่นนำ และไม่ต้องใส่เส้นคั่น ---
                    - สร้างคำถามให้ครบ 4 ข้อพอดี โดยใช้หัวข้อ ### ข้อที่ 1: ..., ### ข้อที่ 2: ..., ### ข้อที่ 3: ..., ### ข้อที่ 4: ...
                    - ใต้แต่ละข้อให้จัดเรียงกระชับ 3 รายการแบบสั้นอ่านง่าย:
                      - **คำถามปากเปล่า:** คำถามที่ครูใช้ถามให้นักเรียนอธิบายเหตุผลและขั้นตอน
                      - **จุดสังเกตความเข้าใจ:** สิ่งที่ครูควรฟังว่านักเรียนเข้าใจจริง (1-2 ประโยค)
                      - **คำถามต่อยอด (Follow-up):** คำถามสั้น ๆ เพื่อเช็กความเข้าใจเชิงลึก
                    - ใช้ภาษาไทยที่ชัดเจน สัญลักษณ์คณิตศาสตร์ปกติ (เช่น a₁, rⁿ⁻¹, ×) ห้ามใช้ LaTeX
                    """;
            String userPrompt = """
                    รายวิชา: %s (ระดับชั้น %s)
                    ขอบเขตบทเรียน: %s
                    มาตรฐานหลักสูตรอ้างอิง: %s
                    นักเรียน: %s
                    หัวข้อที่ยังได้คะแนนต่ำ/ควรตรวจสอบเป็นพิเศษ: %s
                    สัญญาณพฤติกรรม: วางข้อความ %d ครั้ง, ขอคำใบ้ %d ครั้ง, คะแนนความเสี่ยง %d/100 (%s)
                    ตัวอย่างเนื้อหาจากเอกสารครู: %s
                    """.formatted(
                    subject, activity.getGradeLevel(), lessonScope, curriculum,
                    "STU-" + activity.getId(), focusTopics.isEmpty() ? lessonScope : String.join(", ", focusTopics),
                    activity.getPasteCount(), activity.getHintRequestCount(), activity.getRiskScore(), activity.getRiskLevel(),
                    materialSnippet.isBlank() ? "ไม่มีเอกสารแนบเพิ่มเติม" : materialSnippet);
            try {
                String quizText = geminiService.askAnalysisPrompt(systemPrompt, userPrompt);
                return Map.of(
                        "activityId", activity.getId(),
                        "studentName", activity.getStudentName(),
                        "subjectName", subject,
                        "focusTopics", focusTopics,
                        "oralQuiz", quizText,
                        "generatedByAi", true
                );
            } catch (Exception ignored) {
                // Fall back to deterministic oral quiz below
            }
        }

        return Map.of(
                "activityId", activity.getId(),
                "studentName", activity.getStudentName(),
                "subjectName", subject,
                "focusTopics", focusTopics,
                "oralQuiz", buildFallbackOralQuiz(activity, subject, lessonScope, focusTopics),
                "generatedByAi", false
        );
    }

    private String buildFallbackClassSummary(Map<String, Object> summary) {
        return """
                ### 1. ภาพรวมความเข้าใจของทั้งห้อง (%s)
                - จำนวนผู้เรียนที่มีข้อมูลกิจกรรม: %s คน | ความเข้าใจเฉลี่ยทั้งห้อง: %s%%
                - เวลาเรียนรู้เฉลี่ย: %s นาที/คน | อัตราแก้โจทย์ได้เอง: %s%%

                ### 2. สัญญาณพฤติกรรมการเรียนและความเสี่ยง
                - การกระจายความเสี่ยงลัดขั้นตอน: %s
                - จำนวนครั้งที่ขอคำใบ้รวม: %s ครั้ง | การแจ้งเตือนปรับโจทย์รวม: %s ครั้ง

                ### 3. ข้อเสนอแนะสำหรับคาบสอนถัดไป
                1. ทบทวนหัวข้อที่คะแนนเฉลี่ยต่ำสุดของห้องก่อนเริ่มเนื้อหาใหม่ โดยยกตัวอย่างทีละขั้น
                2. ใช้ชุดคำถามสุ่มสอบปากเปล่ากับผู้เรียนที่มีคะแนนความเสี่ยงระดับกลาง-สูง เพื่อเช็กความเข้าใจจริง
                3. ปรับระดับการให้คำใบ้ (Scaffolding Level) ให้เหมาะกับความพร้อมของห้องในแต่ละบท
                """.formatted(
                summary.get("subjectName"), summary.get("totalStudents"), summary.get("overallProgressPercent"),
                summary.get("averageActiveMinutes"), summary.get("selfSolveRatePercent"),
                summary.get("riskDistribution"), summary.get("totalHintsRequested"), summary.get("totalCheatAlerts"));
    }

    private String buildFallbackWeakness(StudentActivity a, String subject, Map<String, Integer> progress) {
        String weakest = progress.entrySet().stream()
                .min(Map.Entry.comparingByValue())
                .map(e -> e.getKey() + " (" + e.getValue() + "%)")
                .orElse("ยังไม่มีหัวข้อที่ทำแบบฝึกหัดครบ");
        return """
                ### การวิเคราะห์รายบุคคล: %s (วิชา %s)
                1. **ภาพรวมการมีส่วนร่วม:** ตอบ/ถาม %d รอบ ใช้เวลา %d นาที แก้ไข %d ครั้ง (ลบแก้ %d ครั้ง) และแก้โจทย์ได้เอง %d ครั้ง
                2. **จุดที่ควรเสริมเพิ่มเติม:** หัวข้อที่ควรทบทวนก่อนคือ **%s** (ขอคำใบ้รวม %d ครั้ง)
                3. **ข้อแนะนำสำหรับครู:** คะแนนความเสี่ยงลัดขั้นตอนอยู่ที่ %d/100 (%s) — แนะนำให้ชวนผู้เรียนอธิบายขั้นตอนคิดด้วยคำพูดของตนเองในห้องเรียน
                """.formatted(
                a.getStudentName(), subject, a.getAnswerCount(), a.getActiveSeconds() / 60,
                a.getEditCount(), a.getDeleteCount(), a.getSelfSolvedCount(),
                weakest, a.getHintRequestCount(), a.getRiskScore(), a.getRiskLevel());
    }

    private String buildFallbackOralQuiz(StudentActivity a, String subject, String lessonScope, List<String> focusTopics) {
        String topicText = focusTopics.isEmpty() ? lessonScope : String.join(", ", focusTopics);
        return """
                ### ชุดคำถามสุ่มสอบปากเปล่าสำหรับ %s (วิชา %s)
                **ขอบเขตที่ตรวจวัด:** %s

                1. **คำถามอธิบายหลักการ:** หากต้องอธิบายแนวคิดหลักของเรื่อง %s ให้เพื่อนที่ยังไม่เข้าใจฟังภายใน 3 ขั้นตอน จะเริ่มจากอะไรและเพราะเหตุใด?
                   - *จุดสังเกต:* ผู้เรียนอธิบายความสัมพันธ์ของแนวคิดได้ด้วยภาษาของตนเอง ไม่ท่องจำนิยาม
                2. **คำถามตรวจสอบขั้นตอน:** ในโจทย์ลักษณะนี้ ขั้นตอนแรกที่ต้องสังเกตจากข้อมูลโจทย์คืออะไร และถ้าเงื่อนไขตัวเลขเปลี่ยนเป็นสองเท่า ผลลัพธ์จะเปลี่ยนอย่างไร?
                   - *จุดสังเกต:* ผู้เรียนระบุตัวแปร/เงื่อนไขสำคัญและคาดการณ์ทิศทางคำตอบได้
                3. **คำถามจับผิด (Error Analysis):** ถ้ามีคนทำโจทย์ข้อนี้แล้วลัดขั้นตอนจนได้คำตอบผิดพลาด จุดที่มักผิดพลาดบ่อยที่สุดคือตรงไหน และจะตรวจคำตอบอย่างไร?
                   - *จุดสังเกต:* ผู้เรียนสามารถชี้จุดผิดและบอกวิธีตรวจสอบความสมเหตุสมผลได้
                4. **คำถามประยุกต์สถานการณ์ใหม่:** ลองยกตัวอย่างเหตุการณ์ในชีวิตประจำวันที่ต้องใช้ความรู้เรื่อง %s มาแก้ปัญหา 1 ตัวอย่าง
                   - *จุดสังเกต:* เชื่อมโยงทฤษฎีกับบริบทจริงได้อย่างถูกต้อง
                """.formatted(a.getStudentName(), subject, topicText, topicText, topicText);
    }

    private List<CourseMaterial> selectOralQuizMaterials(List<CourseMaterial> allMaterials, List<String> focusTopicNames) {
        if (allMaterials == null || allMaterials.isEmpty()) {
            return List.of();
        }
        List<CourseMaterial> ordered = allMaterials.stream()
                .sorted(java.util.Comparator.comparing((CourseMaterial m) -> m.getFileName() == null ? "" : m.getFileName())
                        .thenComparingInt(CourseMaterial::getPageNumber))
                .toList();
        if (focusTopicNames != null && !focusTopicNames.isEmpty()) {
            List<String> keywords = focusTopicNames.stream()
                    .map(k -> k.startsWith("lesson-") ? k.substring(7).replace("-", " ") : k)
                    .map(s -> s.trim().toLowerCase())
                    .filter(s -> s.length() >= 2)
                    .toList();
            List<CourseMaterial> matched = ordered.stream()
                    .filter(m -> {
                        String text = (m.getContentChunk() == null ? "" : m.getContentChunk()).toLowerCase();
                        return keywords.stream().anyMatch(text::contains);
                    })
                    .limit(4)
                    .toList();
            if (!matched.isEmpty()) {
                return matched;
            }
        }
        return ChatbotController.sampleEvenly(ordered, 4);
    }

    private Map<String, Integer> parseProgress(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Integer>>() {});
        } catch (Exception ignored) {
            return Map.of();
        }
    }
}
