package th.ac.mju.itsci.learnzy.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.*;
import th.ac.mju.itsci.learnzy.repository.*;
import th.ac.mju.itsci.learnzy.service.AuthService;
import th.ac.mju.itsci.learnzy.service.DailyQuotaService;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api")
public class ParentController {

    public static final String PDPA_PARENT_NOTICE =
            "เพื่อคุ้มครองความเป็นส่วนตัวตาม พ.ร.บ. PDPA ผู้ปกครองดูได้เฉพาะผลสรุปพัฒนาการ คะแนนงาน และโควตาเรียน ไม่สามารถเปิดดูข้อความแชตส่วนตัวของนักเรียนได้";

    private static final String INVITE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final ParentStudentLinkRepository parentStudentLinkRepository;
    private final UserAccountRepository userAccountRepository;
    private final ClassroomStudentRepository classroomStudentRepository;
    private final ClassroomRepository classroomRepository;
    private final StudentActivityRepository activityRepository;
    private final StudentGoalItemRepository goalItemRepository;
    private final DailyQuotaService dailyQuotaService;
    private final AuthService authService;
    private final ObjectMapper objectMapper;
    private final ClassroomAssignmentRepository assignmentRepository;
    private final AssignmentSubmissionRepository submissionRepository;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired
    public ParentController(ParentStudentLinkRepository parentStudentLinkRepository,
                            UserAccountRepository userAccountRepository,
                            ClassroomStudentRepository classroomStudentRepository,
                            ClassroomRepository classroomRepository,
                            StudentActivityRepository activityRepository,
                            StudentGoalItemRepository goalItemRepository,
                            DailyQuotaService dailyQuotaService,
                            AuthService authService,
                            ObjectMapper objectMapper,
                            ClassroomAssignmentRepository assignmentRepository,
                            AssignmentSubmissionRepository submissionRepository) {
        this.parentStudentLinkRepository = parentStudentLinkRepository;
        this.userAccountRepository = userAccountRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.classroomRepository = classroomRepository;
        this.activityRepository = activityRepository;
        this.goalItemRepository = goalItemRepository;
        this.dailyQuotaService = dailyQuotaService;
        this.authService = authService;
        this.objectMapper = objectMapper;
        this.assignmentRepository = assignmentRepository;
        this.submissionRepository = submissionRepository;
    }

    public ParentController(ParentStudentLinkRepository parentStudentLinkRepository,
                            UserAccountRepository userAccountRepository,
                            ClassroomStudentRepository classroomStudentRepository,
                            ClassroomRepository classroomRepository,
                            StudentActivityRepository activityRepository,
                            StudentGoalItemRepository goalItemRepository,
                            DailyQuotaService dailyQuotaService,
                            AuthService authService,
                            ObjectMapper objectMapper) {
        this(parentStudentLinkRepository, userAccountRepository, classroomStudentRepository,
                classroomRepository, activityRepository, goalItemRepository,
                dailyQuotaService, authService, objectMapper, null, null);
    }

    @PostMapping("/student/parent-link/generate")
    @Transactional
    public Map<String, Object> generateInviteCode(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "studentId", required = false) Long studentIdParam,
            @RequestBody(required = false) GenerateInviteRequest body) {
        UserAccount caller = authService.requireUser(authHeader, "STUDENT", "ADMIN");
        Long targetStudentId;
        String targetStudentName;
        if ("STUDENT".equalsIgnoreCase(caller.getRole())) {
            targetStudentId = caller.getId();
            targetStudentName = resolveDisplayName(caller);
        } else {
            Long requestedId = studentIdParam != null ? studentIdParam : (body != null ? body.studentId() : null);
            if (requestedId == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุ studentId");
            }
            UserAccount student = userAccountRepository.findById(requestedId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบบัญชีนักเรียน"));
            if (!"STUDENT".equalsIgnoreCase(student.getRole())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "บัญชีที่เลือกไม่ใช่บัญชีนักเรียน");
            }
            targetStudentId = student.getId();
            targetStudentName = resolveDisplayName(student);
        }

        List<ParentStudentLink> existing = safeList(
                parentStudentLinkRepository.findByStudentIdOrderByCreatedAtDesc(targetStudentId));
        ParentStudentLink pending = existing.stream()
                .filter(l -> l.getParentUserId() == null)
                .findFirst()
                .orElse(null);

        if (pending == null) {
            pending = new ParentStudentLink();
            pending.setStudentId(targetStudentId);
            pending.setStudentName(truncateName(targetStudentName));
            pending.setInviteCode(nextUniqueInviteCode());
            pending.setCreatedAt(LocalDateTime.now());
            pending = parentStudentLinkRepository.save(pending);
            existing = new ArrayList<>(existing);
            existing.add(0, pending);
        }

        long linkedCount = existing.stream()
                .filter(l -> l.getParentUserId() != null && l.isPdpaConsentAccepted())
                .count();
        boolean premiumActive = existing.stream()
                .anyMatch(l -> l.getParentUserId() != null && l.isPdpaConsentAccepted() && l.isParentPremiumActive());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("inviteCode", pending.getInviteCode());
        result.put("linkedParentsCount", linkedCount);
        result.put("parentPremiumActive", premiumActive);
        result.put("pdpaNotice", PDPA_PARENT_NOTICE);
        return result;
    }

    @GetMapping("/student/parent-link")
    @Transactional(readOnly = true)
    public Map<String, Object> getStudentParentLinks(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        UserAccount student = authService.requireUser(authHeader, "STUDENT");
        List<ParentStudentLink> allLinks = safeList(
                parentStudentLinkRepository.findByStudentIdOrderByCreatedAtDesc(student.getId()));

        String pendingInviteCode = allLinks.stream()
                .filter(l -> l.getParentUserId() == null)
                .map(ParentStudentLink::getInviteCode)
                .findFirst()
                .orElse("");

        List<ParentStudentLink> activeLinks = allLinks.stream()
                .filter(l -> l.getParentUserId() != null && l.isPdpaConsentAccepted())
                .toList();

        Set<Long> parentIds = activeLinks.stream()
                .map(ParentStudentLink::getParentUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, String> parentNames = new HashMap<>();
        if (!parentIds.isEmpty()) {
            for (UserAccount ua : userAccountRepository.findAllById(parentIds)) {
                parentNames.put(ua.getId(), resolveDisplayName(ua));
            }
        }

        List<Map<String, Object>> linkedParents = activeLinks.stream()
                .map(link -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("linkId", link.getId());
                    row.put("parentName", parentNames.getOrDefault(link.getParentUserId(), "ผู้ปกครอง"));
                    row.put("linkedAt", link.getLinkedAt());
                    row.put("parentPremiumActive", link.isParentPremiumActive());
                    return row;
                })
                .toList();

        return Map.of(
                "inviteCode", pendingInviteCode,
                "linkedParents", linkedParents,
                "pdpaNotice", PDPA_PARENT_NOTICE
        );
    }

    @DeleteMapping("/student/parent-link/{linkId}")
    @Transactional
    public Map<String, Object> revokeParentLink(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("linkId") Long linkId) {
        UserAccount student = authService.requireUser(authHeader, "STUDENT");
        ParentStudentLink link = parentStudentLinkRepository.findById(linkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบข้อมูลการเชื่อมโยงผู้ปกครอง"));
        if (!student.getId().equals(link.getStudentId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "คุณไม่มีสิทธิ์ยกเลิกการเชื่อมโยงนี้");
        }
        parentStudentLinkRepository.delete(link);
        return Map.of("revoked", true, "linkId", linkId);
    }

    @PostMapping("/parent/link")
    @Transactional
    public Map<String, Object> linkChild(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) LinkChildRequest request) {
        UserAccount parent = authService.requireUser(authHeader, "PARENT");
        if (request == null || !Boolean.TRUE.equals(request.pdpaConsent())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "กรุณายอมรับข้อตกลงความเป็นส่วนตัวตาม พ.ร.บ. PDPA ก่อนเชื่อมบัญชี");
        }
        String cleanCode = request.inviteCode() == null ? "" : request.inviteCode().trim().toUpperCase();
        if (cleanCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอกรหัสเชิญ (LZP-XXXXXX)");
        }
        ParentStudentLink link = parentStudentLinkRepository.findByInviteCodeIgnoreCase(cleanCode)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบรหัสเชิญผู้ปกครองนี้ในระบบ"));
        if (link.getParentUserId() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "รหัสเชิญนี้ถูกใช้งานแล้ว กรุณาขอรหัสใหม่จากนักเรียน");
        }
        if (parentStudentLinkRepository
                .findFirstByStudentIdAndParentUserIdAndPdpaConsentAcceptedTrue(link.getStudentId(), parent.getId())
                .isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "คุณได้เชื่อมบัญชีกับนักเรียนคนนี้แล้ว");
        }

        link.setParentUserId(parent.getId());
        link.setPdpaConsentAccepted(true);
        link.setLinkedAt(LocalDateTime.now());
        ParentStudentLink saved = parentStudentLinkRepository.save(link);
        return Map.of(
                "linked", true,
                "linkId", saved.getId(),
                "studentId", saved.getStudentId(),
                "studentName", saved.getStudentName(),
                "pdpaNotice", PDPA_PARENT_NOTICE
        );
    }

    @GetMapping("/parent/dashboard")
    @Transactional(readOnly = true)
    public Map<String, Object> getParentDashboard(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        UserAccount parent = authService.requireUser(authHeader, "PARENT");
        List<ParentStudentLink> activeLinks = safeList(
                parentStudentLinkRepository.findByParentUserIdAndPdpaConsentAcceptedTrueOrderByLinkedAtDesc(parent.getId()));

        Map<Long, ParentStudentLink> uniqueByStudent = new LinkedHashMap<>();
        for (ParentStudentLink link : activeLinks) {
            if (link.getStudentId() != null) {
                uniqueByStudent.putIfAbsent(link.getStudentId(), link);
            }
        }

        Set<Long> studentIds = uniqueByStudent.keySet();
        Map<Long, UserAccount> studentMap = new HashMap<>();
        if (!studentIds.isEmpty()) {
            for (UserAccount ua : userAccountRepository.findAllById(studentIds)) {
                studentMap.put(ua.getId(), ua);
            }
        }

        List<Map<String, Object>> children = new ArrayList<>();
        for (Map.Entry<Long, ParentStudentLink> entry : uniqueByStudent.entrySet()) {
            Long studentId = entry.getKey();
            ParentStudentLink link = entry.getValue();
            UserAccount studentUser = studentMap.get(studentId);
            String childName = studentUser != null ? resolveDisplayName(studentUser)
                    : (!link.getStudentName().isBlank() ? link.getStudentName() : "นักเรียน #" + studentId);
            String childGrade = studentUser != null && studentUser.getGradeLevel() != null
                    ? studentUser.getGradeLevel() : "";

            List<ClassroomStudent> enrollments = safeList(classroomStudentRepository.findByStudentId(studentId));
            Set<Long> roomIds = enrollments.stream()
                    .map(ClassroomStudent::getClassroomId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            List<Classroom> rooms = roomIds.isEmpty()
                    ? List.of()
                    : safeList(classroomRepository.findAllById(roomIds)).stream()
                            .sorted(Comparator.comparing(Classroom::getId))
                            .toList();

            List<Map<String, Object>> classroomSummaries = new ArrayList<>();
            for (Classroom room : rooms) {
                classroomSummaries.add(buildClassroomSummaryForChild(room, studentId, childName));
            }

            Map<String, Object> childMap = new LinkedHashMap<>();
            childMap.put("studentId", studentId);
            childMap.put("studentName", childName);
            childMap.put("gradeLevel", childGrade);
            childMap.put("parentPremiumActive", link.isParentPremiumActive());
            childMap.put("premiumDailyQuota", link.getPremiumDailyQuota());
            childMap.put("classrooms", classroomSummaries);
            children.add(childMap);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("parentName", resolveDisplayName(parent));
        result.put("pdpaNotice", PDPA_PARENT_NOTICE);
        result.put("children", children);
        return result;
    }

    @PostMapping("/parent/premium/toggle")
    @Transactional
    public Map<String, Object> toggleParentPremium(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) TogglePremiumRequest request) {
        UserAccount parent = authService.requireUser(authHeader, "PARENT");
        if (request == null || request.studentId() == null || request.active() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุ studentId และสถานะ active");
        }
        ParentStudentLink link = parentStudentLinkRepository
                .findFirstByStudentIdAndParentUserIdAndPdpaConsentAcceptedTrue(request.studentId(), parent.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "คุณไม่มีสิทธิ์จัดการแพ็กเกจของนักเรียนที่ไม่ได้เชื่อมบัญชี"));

        boolean active = Boolean.TRUE.equals(request.active());
        link.setParentPremiumActive(active);
        link.setPremiumDailyQuota(active ? DailyQuotaService.PARENT_PREMIUM_DAILY_BONUS : 0);
        ParentStudentLink saved = parentStudentLinkRepository.save(link);
        return Map.of(
                "studentId", request.studentId(),
                "parentPremiumActive", saved.isParentPremiumActive(),
                "premiumDailyQuota", saved.getPremiumDailyQuota()
        );
    }

    private Map<String, Object> buildClassroomSummaryForChild(Classroom room, Long studentId, String childName) {
        StudentActivity activity = activityRepository
                .findFirstByStudentIdAndClassroomId(studentId, room.getId())
                .orElse(null);
        StudentGoalItem goal = goalItemRepository
                .findFirstByStudentIdAndClassroomId(studentId, room.getId())
                .orElse(null);

        int progress = 0;
        if (activity != null && activity.getProgressByTopicJson() != null && !activity.getProgressByTopicJson().isBlank()) {
            Map<String, Integer> raw = parseProgress(activity.getProgressByTopicJson());
            List<Integer> allowed = raw.entrySet().stream()
                    .filter(e -> ChatbotController.isTopicAllowedForClassroom(e.getKey(), room))
                    .map(Map.Entry::getValue)
                    .filter(Objects::nonNull)
                    .toList();
            if (!allowed.isEmpty()) {
                progress = (int) Math.round(allowed.stream().mapToInt(Integer::intValue).average().orElse(0.0));
            }
        }

        DailyQuotaService.QuotaStatusView quotaStatus = dailyQuotaService != null
                ? dailyQuotaService.getStudentQuotaStatus(room.getId(), studentId, childName)
                : null;

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("classroomId", room.getId());
        summary.put("subjectName", room.getSubjectName() == null ? "" : room.getSubjectName());
        summary.put("gradeLevel", room.getGradeLevel() == null ? "" : room.getGradeLevel());
        summary.put("roomName", room.getRoomName() == null ? "" : room.getRoomName());
        summary.put("teacherName", room.getTeacherName() == null ? "" : room.getTeacherName());
        summary.put("progress", progress);
        summary.put("selfSolvedCount", activity == null ? 0 : activity.getSelfSolvedCount());
        summary.put("hintRequestCount", activity == null ? 0 : activity.getHintRequestCount());
        summary.put("activeMinutes", activity == null ? 0L : activity.getActiveSeconds() / 60L);
        summary.put("weaknessSummary", activity == null || activity.getWeaknessSummary() == null ? "" : activity.getWeaknessSummary());
        summary.put("dreamCareer", goal == null ? "" : goal.getDreamCareer());
        summary.put("learningStyle", goal == null ? "" : goal.getLearningStyle());
        summary.put("xp", goal == null ? 0 : goal.getXp());
        summary.put("stage", goal == null ? 1 : goal.getStage());
        summary.put("bonusSolvedCount", goal == null ? 0 : goal.getBonusSolvedCount());
        summary.put("assignments", summarizeAssignmentsForChild(room.getId(), studentId));
        summary.put("quotaStatus", quotaStatus);
        return summary;
    }

    private List<Map<String, Object>> summarizeAssignmentsForChild(Long classroomId, Long studentId) {
        if (assignmentRepository == null || classroomId == null) {
            return List.of();
        }
        List<ClassroomAssignment> assignments = safeList(
                assignmentRepository.findByClassroomIdOrderByCreatedAtDesc(classroomId));
        if (assignments.isEmpty()) {
            return List.of();
        }
        Map<Long, AssignmentSubmission> submissionByAssignment = new HashMap<>();
        if (submissionRepository != null && studentId != null) {
            for (AssignmentSubmission sub : safeList(
                    submissionRepository.findByClassroomIdAndStudentId(classroomId, studentId))) {
                if (sub.getAssignmentId() != null) {
                    submissionByAssignment.putIfAbsent(sub.getAssignmentId(), sub);
                }
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>(assignments.size());
        for (ClassroomAssignment a : assignments) {
            AssignmentSubmission sub = submissionByAssignment.get(a.getId());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("assignmentId", a.getId());
            item.put("title", a.getTitle());
            item.put("status", sub != null ? sub.getStatus() : "NOT_SUBMITTED");
            item.put("score", sub != null ? sub.getScore() : null);
            item.put("maxScore", a.getMaxScore());
            item.put("dueAt", a.getDueAt());
            rows.add(item);
        }
        return rows;
    }

    private Map<String, Integer> parseProgress(String json) {
        if (json == null || json.isBlank() || objectMapper == null) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Integer>>() {});
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    private String nextUniqueInviteCode() {
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder sb = new StringBuilder("LZP-");
            for (int i = 0; i < 6; i++) {
                sb.append(INVITE_ALPHABET.charAt(secureRandom.nextInt(INVITE_ALPHABET.length())));
            }
            String candidate = sb.toString();
            if (!parentStudentLinkRepository.existsByInviteCodeIgnoreCase(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Cannot generate unique parent invite code");
    }

    private static String resolveDisplayName(UserAccount user) {
        if (user == null) return "";
        String display = user.getDisplayName() == null ? "" : user.getDisplayName().trim();
        return display.isBlank() ? (user.getUsername() == null ? "" : user.getUsername()) : display;
    }

    private static String truncateName(String name) {
        if (name == null) return "";
        String clean = name.trim();
        return clean.length() > 120 ? clean.substring(0, 120) : clean;
    }

    private static <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : list;
    }

    public record GenerateInviteRequest(Long studentId) {}
    public record LinkChildRequest(String inviteCode, Boolean pdpaConsent) {}
    public record TogglePremiumRequest(Long studentId, Boolean active) {}
}
