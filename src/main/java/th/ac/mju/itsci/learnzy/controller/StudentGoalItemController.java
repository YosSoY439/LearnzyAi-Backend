package th.ac.mju.itsci.learnzy.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.ClassroomStudent;
import th.ac.mju.itsci.learnzy.entity.StudentGoalItem;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomStudentRepository;
import th.ac.mju.itsci.learnzy.repository.StudentGoalItemRepository;
import th.ac.mju.itsci.learnzy.repository.UserAccountRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@RestController
public class StudentGoalItemController {

    private static final Set<String> VALID_THEMES = Set.of("rocket", "crystal", "robot", "tree");
    private static final int[] STAGE_THRESHOLDS = {0, 50, 120, 220, 350};
    private static final List<String> ALL_PARTS = List.of(
            "ฐานความคิด (Foundation)",
            "แกนตรรกะ (Logic Core)",
            "ปีกวิเคราะห์ (Analysis Wing)",
            "เกราะคิดเอง (Integrity Shield)",
            "แกนสมบูรณ์สู่มหาวิทยาลัย (Mastery Core)"
    );

    private final StudentGoalItemRepository goalItemRepository;
    private final ClassroomRepository classroomRepository;
    private final ClassroomStudentRepository classroomStudentRepository;
    private final UserAccountRepository userAccountRepository;
    private final AuthService authService;

    public StudentGoalItemController(StudentGoalItemRepository goalItemRepository,
                                     ClassroomRepository classroomRepository,
                                     ClassroomStudentRepository classroomStudentRepository,
                                     AuthService authService) {
        this(goalItemRepository, classroomRepository, classroomStudentRepository, null, authService);
    }

    @Autowired
    public StudentGoalItemController(StudentGoalItemRepository goalItemRepository,
                                     ClassroomRepository classroomRepository,
                                     ClassroomStudentRepository classroomStudentRepository,
                                     UserAccountRepository userAccountRepository,
                                     AuthService authService) {
        this.goalItemRepository = goalItemRepository;
        this.classroomRepository = classroomRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.userAccountRepository = userAccountRepository;
        this.authService = authService;
    }

    @GetMapping("/api/student/goal-item")
    @Transactional(readOnly = true)
    public GoalItemView getGoalItem(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "studentName", required = false) String studentName,
            @RequestParam(name = "classroomId", required = false) Long classroomId) {
        UserAccount user = authService.requireUser(authHeader, "STUDENT", "TEACHER", "ADMIN");
        verifyGoalClassroomAccess(user, classroomId);
        String effectiveName = resolveName(studentName, user);
        Long studentId = "STUDENT".equalsIgnoreCase(user.getRole()) ? user.getId() : null;
        StudentGoalItem item = findExisting(studentId, effectiveName, classroomId).orElseGet(() -> {
            StudentGoalItem transientItem = new StudentGoalItem();
            transientItem.setStudentId(studentId);
            transientItem.setStudentName(effectiveName);
            transientItem.setClassroomId(classroomId);
            return transientItem;
        });
        return toView(item, false, "");
    }

    @PutMapping("/api/student/goal-item")
    @Transactional
    public GoalItemView updateGoalItem(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) GoalItemUpdateRequest request) {
        UserAccount user = authService.requireUser(authHeader, "STUDENT", "TEACHER", "ADMIN");
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุข้อมูลไอเทมเป้าหมาย");
        }
        verifyGoalClassroomAccess(user, request.classroomId());
        String effectiveName = resolveName(request.studentName(), user);
        Long studentId = "STUDENT".equalsIgnoreCase(user.getRole()) ? user.getId() : null;
        StudentGoalItem item = findOrCreate(studentId, effectiveName, request.classroomId());
        if (request.targetMajor() != null && !request.targetMajor().isBlank()) {
            String major = request.targetMajor().trim();
            item.setTargetMajor(major.substring(0, Math.min(120, major.length())));
        }
        if (request.itemTheme() != null && VALID_THEMES.contains(request.itemTheme().trim().toLowerCase())) {
            item.setItemTheme(request.itemTheme().trim().toLowerCase());
        }
        item.setUpdatedAt(LocalDateTime.now());
        return toView(goalItemRepository.save(item), false, "บันทึกเป้าหมายประจำตัวแล้ว");
    }

    // นักเรียนรับ XP อัตโนมัติจากฝั่ง Server ใน ChatbotController เท่านั้น — endpoint นี้สงวนให้ครู/ผู้ดูแล
    @PostMapping("/api/student/goal-item/award")
    @Transactional
    public GoalItemView awardProgress(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) GoalAwardRequest request) {
        UserAccount user = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ข้อมูลการให้คะแนนไม่ถูกต้อง");
        }
        verifyGoalClassroomAccess(user, request.classroomId());
        String effectiveName = resolveName(request.studentName(), user);
        Long studentId = resolveEnrolledStudentIdByName(request.classroomId(), effectiveName);
        StudentGoalItem item = findOrCreate(studentId, effectiveName, request.classroomId());
        if (request.pasted() || request.xpDelta() <= 0) {
            return toView(item, false, "รอบนี้ไม่เพิ่มพลังไอเทมเพราะพบการวางข้อความ ลองอธิบายด้วยตนเองเพื่อประกอบร่างต่อนะ");
        }
        int delta = Math.min(50, request.xpDelta());
        int previousStage = item.getStage();
        item.setXp(item.getXp() + delta);
        item.setHonestTurns(item.getHonestTurns() + 1);
        int nextStage = stageForXp(item.getXp());
        item.setStage(nextStage);
        item.setUpdatedAt(LocalDateTime.now());
        StudentGoalItem saved = goalItemRepository.save(item);
        boolean evolved = nextStage > previousStage;
        String message = evolved
                ? "ยินดีด้วย! ไอเทมเป้าหมายวิวัฒนาการสู่ขั้นที่ " + nextStage + " และประกอบชิ้นส่วนใหม่แล้ว"
                : "+" + delta + " XP จากการคิดแก้โจทย์ด้วยตนเอง";
        return toView(saved, evolved, message);
    }

    @GetMapping("/api/teacher/goal-items")
    public List<GoalItemView> listForTeacher(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId", required = false) Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        List<StudentGoalItem> items;
        if (classroomId != null) {
            Classroom room = classroomRepository.findById(classroomId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
            authService.verifyClassroomAccess(caller, room);
            items = goalItemRepository.findByClassroomIdOrderByXpDesc(classroomId);
        } else {
            List<Classroom> rooms = "TEACHER".equalsIgnoreCase(caller.getRole())
                    ? classroomRepository.findByOwnerTeacherIdOrderByIdAsc(caller.getId())
                    : classroomRepository.findAll();
            List<Long> roomIds = rooms.stream().map(Classroom::getId).toList();
            items = roomIds.isEmpty() ? List.of() : goalItemRepository.findByClassroomIdInOrderByXpDesc(roomIds);
        }
        return items.stream().map(item -> toView(item, false, "")).toList();
    }

    private void verifyGoalClassroomAccess(UserAccount user, Long classroomId) {
        if (classroomId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุห้องเรียน");
        }
        Classroom room = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        if ("STUDENT".equalsIgnoreCase(user.getRole())) {
            if (!classroomStudentRepository.existsByClassroomIdAndStudentId(classroomId, user.getId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "คุณไม่ได้ลงทะเบียนในห้องเรียนนี้");
            }
        } else {
            authService.verifyClassroomAccess(user, room);
        }
    }

    private String resolveName(String studentName, UserAccount user) {
        if (user != null && "STUDENT".equalsIgnoreCase(user.getRole())
                && user.getDisplayName() != null && !user.getDisplayName().isBlank()) {
            return user.getDisplayName().trim();
        }
        if (studentName != null && !studentName.isBlank()) return studentName.trim();
        if (user != null && user.getDisplayName() != null && !user.getDisplayName().isBlank()) {
            return user.getDisplayName().trim();
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุชื่อนักเรียน");
    }

    private Long resolveEnrolledStudentIdByName(Long classroomId, String studentName) {
        if (userAccountRepository == null || classroomId == null || studentName == null || studentName.isBlank()) {
            return null;
        }
        List<Long> enrolledIds = classroomStudentRepository.findByClassroomIdOrderByEnrolledAtDesc(classroomId).stream()
                .map(ClassroomStudent::getStudentId).toList();
        if (enrolledIds.isEmpty()) return null;
        return userAccountRepository.findAllById(enrolledIds).stream()
                .filter(u -> u.getDisplayName() != null && u.getDisplayName().trim().equalsIgnoreCase(studentName))
                .map(UserAccount::getId)
                .findFirst().orElse(null);
    }

    private java.util.Optional<StudentGoalItem> findExisting(Long studentId, String studentName, Long classroomId) {
        java.util.Optional<StudentGoalItem> found = studentId != null
                ? goalItemRepository.findFirstByStudentIdAndClassroomId(studentId, classroomId)
                : java.util.Optional.empty();
        if (found.isEmpty()) {
            // Only fall back to name match for legacy rows (studentId == null) to prevent hijacking another student's row.
            found = goalItemRepository.findFirstByStudentNameAndClassroomId(studentName, classroomId)
                    .filter(existing -> studentId == null || existing.getStudentId() == null || studentId.equals(existing.getStudentId()));
        }
        return found;
    }

    private StudentGoalItem findOrCreate(Long studentId, String studentName, Long classroomId) {
        return findExisting(studentId, studentName, classroomId).map(existing -> {
                    if (studentId != null && existing.getStudentId() == null) {
                        existing.setStudentId(studentId);
                        return goalItemRepository.save(existing);
                    }
                    return existing;
                })
                .orElseGet(() -> {
                    StudentGoalItem created = new StudentGoalItem();
                    created.setStudentId(studentId);
                    created.setStudentName(studentName);
                    created.setClassroomId(classroomId);
                    return goalItemRepository.save(created);
                });
    }

    private int stageForXp(int xp) {
        int stage = 1;
        for (int i = 0; i < STAGE_THRESHOLDS.length; i++) {
            if (xp >= STAGE_THRESHOLDS[i]) stage = i + 1;
        }
        return stage;
    }

    private GoalItemView toView(StudentGoalItem item, boolean evolved, String notice) {
        int stage = Math.max(1, Math.min(5, stageForXp(item.getXp())));
        int nextStageXp = stage >= 5 ? STAGE_THRESHOLDS[4] : STAGE_THRESHOLDS[stage];
        int currentFloor = STAGE_THRESHOLDS[stage - 1];
        int progressPercent = stage >= 5 ? 100
                : Math.min(100, Math.max(0, (int) Math.round(((item.getXp() - currentFloor) * 100.0) / (nextStageXp - currentFloor))));
        String stageTitle = switch (stage) {
            case 1 -> "ขั้นที่ 1 · แบบร่างเริ่มต้น";
            case 2 -> "ขั้นที่ 2 · โครงสร้างพื้นฐาน";
            case 3 -> "ขั้นที่ 3 · ประกอบส่วนหลัก";
            case 4 -> "ขั้นที่ 4 · เสริมพลังเชี่ยวชาญ";
            default -> "ขั้นที่ 5 · ร่างสมบูรณ์พร้อมสู่มหาวิทยาลัย";
        };
        List<String> unlockedParts = ALL_PARTS.subList(0, stage);
        return new GoalItemView(
                item.getId(), item.getStudentId(), item.getStudentName(), item.getClassroomId(),
                item.getTargetMajor(), item.getItemTheme(), item.getXp(), stage, stageTitle,
                nextStageXp, progressPercent, item.getHonestTurns(), item.getWeeklyStreak(),
                unlockedParts, ALL_PARTS, evolved, notice);
    }

    public record GoalItemUpdateRequest(String studentName, Long classroomId, String targetMajor, String itemTheme) {}
    public record GoalAwardRequest(String studentName, Long classroomId, int xpDelta, boolean pasted) {}
    public record GoalItemView(
            Long id, Long studentId, String studentName, Long classroomId, String targetMajor, String itemTheme,
            int xp, int stage, String stageTitle, int nextStageXp, int stageProgressPercent,
            int honestTurns, int weeklyStreak, List<String> unlockedParts, List<String> allParts,
            boolean evolved, String notice) {}
}
