package th.ac.mju.itsci.learnzy.controller;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.ClassroomStudent;
import th.ac.mju.itsci.learnzy.entity.StudentActivity;
import th.ac.mju.itsci.learnzy.entity.TeacherMessage;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomStudentRepository;
import th.ac.mju.itsci.learnzy.repository.StudentActivityRepository;
import th.ac.mju.itsci.learnzy.repository.TeacherMessageRepository;
import th.ac.mju.itsci.learnzy.repository.UserAccountRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;
import th.ac.mju.itsci.learnzy.service.BehaviorRiskService;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@RestController
public class StudentEngagementController {
    private final StudentActivityRepository activityRepository;
    private final TeacherMessageRepository teacherMessageRepository;
    private final ClassroomRepository classroomRepository;
    private final ClassroomStudentRepository classroomStudentRepository;
    private final UserAccountRepository userAccountRepository;
    private final BehaviorRiskService behaviorRiskService;
    private final AuthService authService;
    private final ObjectMapper objectMapper;

    public StudentEngagementController(StudentActivityRepository activityRepository,
                                       TeacherMessageRepository teacherMessageRepository,
                                       ClassroomRepository classroomRepository,
                                       ClassroomStudentRepository classroomStudentRepository,
                                       UserAccountRepository userAccountRepository,
                                       BehaviorRiskService behaviorRiskService,
                                       AuthService authService,
                                       ObjectMapper objectMapper) {
        this.activityRepository = activityRepository;
        this.teacherMessageRepository = teacherMessageRepository;
        this.classroomRepository = classroomRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.userAccountRepository = userAccountRepository;
        this.behaviorRiskService = behaviorRiskService;
        this.authService = authService;
        this.objectMapper = objectMapper;
    }

    @PostMapping("/api/student/activity")
    @Transactional
    public Map<String, Object> saveActivity(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) ActivityRequest request) {
        UserAccount user = authService.requireUser(authHeader, "STUDENT", "TEACHER", "ADMIN");
        boolean isStudent = "STUDENT".equalsIgnoreCase(user.getRole());
        String effectiveName = isStudent
                ? user.getDisplayName()
                : (request != null && request.studentName() != null && !request.studentName().isBlank()
                ? request.studentName().trim()
                : user.getDisplayName());
        if (request == null || effectiveName == null || effectiveName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุชื่อนักเรียน");
        }
        verifyActivityClassroomAccess(user, request.classroomId());

        int deleteCount = request.deleteCount() == null ? 0 : request.deleteCount();
        int tabSwitchCount = request.tabSwitchCount() == null ? 0 : request.tabSwitchCount();
        int hintRequestCount = request.hintRequestCount() == null ? 0 : request.hintRequestCount();
        int cheatAlertCount = request.cheatAlertCount() == null ? 0 : request.cheatAlertCount();
        int selfSolvedCount = request.selfSolvedCount() == null ? 0 : request.selfSolvedCount();

        if (effectiveName.length() > 120 || invalid(request.pasteCount())
                || invalid(request.editCount()) || invalid(deleteCount) || invalid(tabSwitchCount)
                || invalid(request.answerCount()) || invalid(hintRequestCount)
                || invalid(cheatAlertCount) || invalid(selfSolvedCount)
                || request.activeSeconds() < 0 || request.activeSeconds() > 31_536_000
                || (request.progressByTopic() != null && (request.progressByTopic().size() > 100
                || request.progressByTopic().entrySet().stream().anyMatch(entry -> entry.getKey() == null
                || entry.getKey().length() > 100 || entry.getValue() == null
                || entry.getValue() < 0 || entry.getValue() > 100)))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ข้อมูลกิจกรรมไม่ถูกต้อง");
        }
        Long studentId = isStudent ? user.getId() : null;
        Optional<StudentActivity> found = request.classroomId() == null
                ? (studentId != null ? activityRepository.findFirstByStudentId(studentId) : Optional.empty())
                : (studentId != null ? activityRepository.findFirstByStudentIdAndClassroomId(studentId, request.classroomId()) : Optional.empty());
        if (found.isEmpty()) {
            found = (request.classroomId() == null
                    ? activityRepository.findFirstByStudentName(effectiveName)
                    : activityRepository.findFirstByStudentNameAndClassroomId(effectiveName, request.classroomId()))
                    .filter(existing -> studentId == null || existing.getStudentId() == null || studentId.equals(existing.getStudentId()));
        }
        if (isStudent && found.isPresent() && found.get().getStudentId() != null) {
            StudentActivity existing = found.get();
            long cappedActive = Math.min(request.activeSeconds(), existing.getActiveSeconds() + 3_600L);
            LocalDateTime now = LocalDateTime.now();
            activityRepository.updateStudentHeartbeat(
                    existing.getId(),
                    request.pasteCount(),
                    request.editCount(),
                    deleteCount,
                    request.answerCount(),
                    tabSwitchCount,
                    cappedActive,
                    hintRequestCount,
                    now);
            existing.setPasteCount(Math.max(existing.getPasteCount(), request.pasteCount()));
            existing.setEditCount(Math.max(existing.getEditCount(), request.editCount()));
            existing.setDeleteCount(Math.max(existing.getDeleteCount(), deleteCount));
            existing.setAnswerCount(Math.max(existing.getAnswerCount(), request.answerCount()));
            existing.setTabSwitchCount(Math.max(existing.getTabSwitchCount(), tabSwitchCount));
            existing.setActiveSeconds(Math.max(existing.getActiveSeconds(), cappedActive));
            existing.setHintRequestCount(Math.max(existing.getHintRequestCount(), hintRequestCount));
            existing.setUpdatedAt(now);
            return activityView(existing);
        }
        StudentActivity activity = found.orElseGet(StudentActivity::new);
        if (isStudent) {
            activity.setStudentId(user.getId());
        }
        activity.setStudentName(effectiveName);
        activity.setGradeLevel(trim(request.gradeLevel()));
        activity.setClassroomId(request.classroomId());
        // ใช้ Math.max ป้องกันไม่ให้ state เริ่มต้นจากหน้าเว็บตอนรีเฟรชทับข้อมูลสะสมจริงในฐานข้อมูลกลับเป็น 0
        activity.setPasteCount(Math.max(activity.getPasteCount(), request.pasteCount()));
        activity.setEditCount(Math.max(activity.getEditCount(), request.editCount()));
        activity.setDeleteCount(Math.max(activity.getDeleteCount(), deleteCount));
        activity.setAnswerCount(Math.max(activity.getAnswerCount(), request.answerCount()));
        activity.setTabSwitchCount(Math.max(activity.getTabSwitchCount(), tabSwitchCount));
        long cappedActive = isStudent
                ? Math.min(request.activeSeconds(), activity.getActiveSeconds() + 3_600L)
                : request.activeSeconds();
        activity.setActiveSeconds(Math.max(activity.getActiveSeconds(), cappedActive));
        activity.setHintRequestCount(Math.max(activity.getHintRequestCount(), hintRequestCount));
        if (!isStudent) {
            activity.setCheatAlertCount(Math.max(activity.getCheatAlertCount(), cheatAlertCount));
            activity.setSelfSolvedCount(Math.max(activity.getSelfSolvedCount(), selfSolvedCount));
        }

        // คงค่าคะแนนความเสี่ยงแบบพลวัต (Decay) ที่เซิร์ฟเวอร์ประเมินไว้ ไม่ให้ heartbeat เด้งคะแนนกลับขึ้นไป
        int incomingRisk = (isStudent || request.riskScore() == null) ? 0 : Math.max(0, Math.min(100, request.riskScore()));
        if (activity.getPeakRiskScore() == 0 && activity.getRiskScore() == 0) {
            int computedRisk = behaviorRiskService.computeActivityRiskScore(
                    activity.getPasteCount(), activity.getEditCount(), activity.getDeleteCount(),
                    activity.getAnswerCount(), activity.getCheatAlertCount());
            int initialRisk = Math.max(computedRisk, incomingRisk);
            if (initialRisk > 0) {
                activity.setRiskScore(initialRisk);
                activity.setPeakRiskScore(initialRisk);
                activity.setRiskLevel(behaviorRiskService.levelForScore(initialRisk));
            }
        } else if (incomingRisk > activity.getRiskScore()) {
            activity.setRiskScore(incomingRisk);
            activity.setPeakRiskScore(Math.max(activity.getPeakRiskScore(), incomingRisk));
            activity.setRiskLevel(behaviorRiskService.levelForScore(incomingRisk));
        }

        if (!isStudent && request.riskFlags() != null && !request.riskFlags().isEmpty()) {
            try {
                List<String> mergedFlags = new ArrayList<>(parseStringList(activity.getRiskFlagsJson()));
                for (String flag : request.riskFlags()) {
                    if (flag != null && !flag.isBlank() && flag.length() <= 160 && !mergedFlags.contains(flag)) {
                        mergedFlags.add(flag);
                    }
                }
                String serialized = objectMapper.writeValueAsString(mergedFlags.stream().limit(20).toList());
                if (serialized.length() <= 16_000) {
                    activity.setRiskFlagsJson(serialized);
                }
            } catch (Exception ignored) { }
        }
        if (!isStudent && request.hintSequence() != null && !request.hintSequence().isEmpty()) {
            try {
                List<Map<String, Object>> existingHints = new ArrayList<>(parseHintList(activity.getHintSequenceJson()));
                if (request.hintSequence().size() > existingHints.size()) {
                    String serialized = objectMapper.writeValueAsString(request.hintSequence().stream().limit(50).toList());
                    if (serialized.length() <= 32_000) {
                        activity.setHintSequenceJson(serialized);
                    }
                }
            } catch (Exception ignored) { }
        }
        if (!isStudent && request.progressByTopic() != null && !request.progressByTopic().isEmpty()) {
            try {
                Map<String, Integer> merged = new HashMap<>(parseProgress(activity.getProgressByTopicJson()));
                request.progressByTopic().forEach((k, v) -> {
                    if (k != null && !k.isBlank() && v != null) {
                        merged.merge(k, Math.max(0, Math.min(100, v)), Math::max);
                    }
                });
                activity.setProgressByTopicJson(objectMapper.writeValueAsString(merged));
            } catch (Exception exception) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ข้อมูลความคืบหน้าไม่ถูกต้อง");
            }
        }
        activity.setUpdatedAt(LocalDateTime.now());
        return activityView(activityRepository.save(activity));
    }

    @GetMapping("/api/teacher/engagement")
    @Transactional
    public List<Map<String, Object>> listEngagement(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId", required = false) Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        if (classroomId == null) {
            List<Long> roomIds = listAccessibleRoomIds(caller);
            if (roomIds.isEmpty()) return List.of();
            List<StudentActivity> activities = activityRepository.findByClassroomIdInOrderByUpdatedAtDesc(roomIds);
            List<Long> ids = activities.stream()
                    .map(StudentActivity::getStudentId)
                    .filter(id -> id != null)
                    .distinct()
                    .toList();
            Map<Long, UserAccount> studentMap = ids.isEmpty() ? Map.of()
                    : userAccountRepository.findAllById(ids).stream()
                    .collect(Collectors.toMap(UserAccount::getId, u -> u, (a, b) -> a));
            return activities.stream()
                    .map(activity -> activityView(activity, activity.getStudentId() == null ? null : studentMap.get(activity.getStudentId())))
                    .toList();
        }
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, classroom);

        List<ClassroomStudent> enrollments = classroomStudentRepository.findByClassroomIdOrderByEnrolledAtDesc(classroomId);
        if (enrollments.isEmpty()) {
            return List.of();
        }
        List<Long> enrolledIds = enrollments.stream().map(ClassroomStudent::getStudentId).toList();
        Map<Long, UserAccount> studentMap = userAccountRepository.findAllById(enrolledIds).stream()
                .collect(Collectors.toMap(UserAccount::getId, u -> u, (a, b) -> a));

        List<StudentActivity> existingActivities = activityRepository.findByClassroomIdOrderByUpdatedAtDesc(classroomId);
        Map<Long, StudentActivity> byStudentId = new HashMap<>();
        Map<String, StudentActivity> byName = new HashMap<>();
        for (StudentActivity a : existingActivities) {
            if (a.getStudentId() != null) byStudentId.putIfAbsent(a.getStudentId(), a);
            if (a.getStudentName() != null) byName.putIfAbsent(a.getStudentName().trim().toLowerCase(), a);
        }

        List<Map<String, Object>> result = new ArrayList<>();
        List<StudentActivity> toSave = new ArrayList<>();
        for (ClassroomStudent enrollment : enrollments) {
            UserAccount student = studentMap.get(enrollment.getStudentId());
            if (student == null) continue;
            String cleanName = student.getDisplayName().trim();
            StudentActivity activity = byStudentId.get(student.getId());
            if (activity == null) {
                StudentActivity legacy = byName.get(cleanName.toLowerCase());
                if (legacy != null && legacy.getStudentId() == null) {
                    legacy.setStudentId(student.getId());
                    activity = legacy;
                    toSave.add(activity);
                }
            }
            if (activity == null) {
                activity = new StudentActivity();
                activity.setStudentId(student.getId());
                activity.setStudentName(cleanName);
                activity.setGradeLevel(trim(student.getGradeLevel()));
                activity.setClassroomId(classroomId);
                activity.setRiskLevel("LOW");
            }
            result.add(activityView(activity, student, classroom));
        }
        if (!toSave.isEmpty()) {
            activityRepository.saveAll(toSave);
        }
        return result;
    }

    @GetMapping("/api/student/teacher-chat")
    public List<MessageView> studentHistory(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "studentName", required = false) String studentName,
            @RequestParam(name = "classroomId", required = false) Long classroomId) {
        UserAccount user = authService.requireUser(authHeader, "STUDENT", "TEACHER");
        if (classroomId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุห้องเรียน");
        }
        boolean isStudent = "STUDENT".equalsIgnoreCase(user.getRole());
        verifyRoomMembershipOrAccess(user, classroomId);
        List<TeacherMessageRepository.MessageSummary> recent;
        if (isStudent) {
            recent = new ArrayList<>(teacherMessageRepository.findRecentForStudentInClassroom(
                    classroomId, user.getId(), trim(user.getDisplayName()), PageRequest.of(0, 100)));
        } else {
            requireStudentName(studentName);
            recent = new ArrayList<>(teacherMessageRepository.findRecentByStudentNameInClassroom(
                    classroomId, studentName.trim(), PageRequest.of(0, 100)));
        }
        Collections.reverse(recent);
        return recent.stream()
                .filter(m -> !Boolean.TRUE.equals(m.getDeletedByStudent()))
                .filter(m -> m.getMessageText() == null || !m.getMessageText().startsWith("ขอเปิดดูเอกสารประกอบการเรียน:"))
                .map(this::summaryView).toList();
    }

    @PostMapping("/api/student/teacher-chat")
    public MessageView sendTeacherMessage(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) TeacherChatRequest request) {
        UserAccount user = authService.requireUser(authHeader, "STUDENT");
        validateMessage(request);
        if (request.classroomId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุห้องเรียน");
        }
        verifyRoomMembershipOrAccess(user, request.classroomId());
        TeacherMessage message = new TeacherMessage();
        message.setStudentId(user.getId());
        message.setStudentName(user.getDisplayName().trim());
        String accountGrade = trim(user.getGradeLevel());
        message.setGradeLevel(accountGrade.isBlank() ? trim(request.gradeLevel()) : accountGrade);
        message.setClassroomId(request.classroomId());
        message.setSender("STUDENT");
        message.setMessageText(request.message().trim());
        return messageView(teacherMessageRepository.save(message));
    }

    @PostMapping("/api/student/teacher-chat/attachment")
    public MessageView sendStudentAttachment(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "studentName", required = false, defaultValue = "") String studentName,
            @RequestParam(name = "gradeLevel", required = false, defaultValue = "") String gradeLevel,
            @RequestParam(name = "classroomId", required = false) Long classroomId,
            @RequestParam(name = "message", required = false, defaultValue = "") String message,
            @RequestParam("file") MultipartFile file) {
        UserAccount user = authService.requireUser(authHeader, "STUDENT");
        if (classroomId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุห้องเรียน");
        }
        verifyRoomMembershipOrAccess(user, classroomId);
        TeacherMessage created = buildAttachmentMessage(
                user.getId(), user.getDisplayName().trim(), gradeLevel, classroomId, "STUDENT", message, file);
        return messageView(teacherMessageRepository.save(created));
    }

    @GetMapping("/api/teacher/inbox")
    public List<MessageView> teacherInbox(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId", required = false) Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER");
        List<TeacherMessageRepository.MessageSummary> rows;
        if (classroomId != null) {
            Classroom room = classroomRepository.findById(classroomId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
            authService.verifyClassroomAccess(caller, room);
            rows = teacherMessageRepository.findRecentSummariesByClassroomId(classroomId, PageRequest.of(0, 300));
        } else {
            List<Long> roomIds = listAccessibleRoomIds(caller);
            rows = roomIds.isEmpty()
                    ? List.of()
                    : teacherMessageRepository.findRecentSummariesByClassroomIdIn(roomIds, PageRequest.of(0, 300));
        }
        return rows.stream()
                .filter(m -> !Boolean.TRUE.equals(m.getDeletedByTeacher()))
                .filter(m -> m.getMessageText() == null || !m.getMessageText().startsWith("ขอเปิดดูเอกสารประกอบการเรียน:"))
                .sorted(Comparator.comparing(TeacherMessageRepository.MessageSummary::getCreatedAt))
                .map(this::summaryView).toList();
    }

    private static final long MAX_IMAGE_BYTES = 10L * 1024 * 1024;
    private static final long MAX_DOC_BYTES = 20L * 1024 * 1024;
    private static final Map<String, String> SAFE_IMAGE_MIMES = Map.of(
            ".jpg", "image/jpeg",
            ".jpeg", "image/jpeg",
            ".png", "image/png",
            ".webp", "image/webp",
            ".gif", "image/gif"
    );
    private static final Map<String, String> SAFE_DOC_MIMES = Map.of(
            ".pdf", "application/pdf",
            ".doc", "application/msword",
            ".docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            ".ppt", "application/vnd.ms-powerpoint",
            ".pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            ".xls", "application/vnd.ms-excel",
            ".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            ".csv", "text/csv",
            ".txt", "text/plain"
    );

    @PostMapping("/api/teacher/inbox/reply")
    public MessageView teacherReply(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) TeacherChatRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        validateMessage(request);
        verifyClassroomTeachingOwner(caller, request.classroomId());
        Long targetStudentId = resolveTargetStudentId(
                request.classroomId(), request.studentId(), request.studentName().trim());
        TeacherMessage reply = new TeacherMessage();
        reply.setStudentId(targetStudentId);
        reply.setStudentName(request.studentName().trim());
        reply.setGradeLevel(trim(request.gradeLevel()));
        reply.setClassroomId(request.classroomId());
        reply.setSender("TEACHER");
        reply.setMessageText(request.message().trim());
        return messageView(teacherMessageRepository.save(reply));
    }

    @PostMapping("/api/teacher/inbox/reply-attachment")
    public MessageView teacherReplyWithAttachment(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam("studentName") String studentName,
            @RequestParam(name = "studentId", required = false) Long studentId,
            @RequestParam(name = "gradeLevel", required = false, defaultValue = "") String gradeLevel,
            @RequestParam("classroomId") Long classroomId,
            @RequestParam(name = "message", required = false, defaultValue = "") String message,
            @RequestParam("file") MultipartFile file) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        requireStudentName(studentName);
        verifyClassroomTeachingOwner(caller, classroomId);
        Long targetStudentId = resolveTargetStudentId(classroomId, studentId, studentName.trim());
        TeacherMessage reply = buildAttachmentMessage(
                targetStudentId, studentName.trim(), gradeLevel, classroomId, "TEACHER", message, file);
        return messageView(teacherMessageRepository.save(reply));
    }

    @PostMapping("/api/teacher-chat/read")
    @Transactional
    public Map<String, Object> markThreadRead(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) ReadReceiptRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "STUDENT", "TEACHER", "ADMIN");
        if (request == null || request.classroomId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุข้อมูลห้องสนทนา");
        }
        boolean isStudent = "STUDENT".equalsIgnoreCase(caller.getRole());
        Long classroomId = request.classroomId();
        verifyRoomMembershipOrAccess(caller, classroomId);

        boolean markUnread = Boolean.TRUE.equals(request.markUnread());
        LocalDateTime now = LocalDateTime.now();
        int updated = 0;
        if (isStudent) {
            String studentName = trim(caller.getDisplayName());
            if (markUnread) {
                List<Long> latestIds = teacherMessageRepository.findLatestTeacherMessageIdsForStudent(
                        classroomId, caller.getId(), studentName, PageRequest.of(0, 1));
                if (!latestIds.isEmpty()) {
                    updated = teacherMessageRepository.markMessageUnreadById(latestIds.get(0));
                }
            } else {
                updated = teacherMessageRepository.markTeacherMessagesReadForStudent(
                        classroomId, caller.getId(), studentName, now);
            }
        } else {
            verifyClassroomTeachingOwner(caller, classroomId);
            if (request.studentId() != null) {
                if (markUnread) {
                    List<Long> latestIds = teacherMessageRepository.findLatestStudentMessageIdsByStudentId(
                            classroomId, request.studentId(), PageRequest.of(0, 1));
                    if (!latestIds.isEmpty()) {
                        updated = teacherMessageRepository.markMessageUnreadById(latestIds.get(0));
                    }
                } else {
                    updated = teacherMessageRepository.markStudentMessagesReadForTeacherByStudentId(
                            classroomId, request.studentId(), now);
                }
            } else {
                requireStudentName(request.studentName());
                String studentName = request.studentName().trim();
                if (markUnread) {
                    List<Long> latestIds = teacherMessageRepository.findLatestStudentMessageIds(
                            classroomId, studentName, PageRequest.of(0, 1));
                    if (!latestIds.isEmpty()) {
                        updated = teacherMessageRepository.markMessageUnreadById(latestIds.get(0));
                    }
                } else {
                    updated = teacherMessageRepository.markStudentMessagesReadForTeacher(
                            classroomId, studentName, now);
                }
            }
        }
        return Map.of(
                "updated", updated,
                "markUnread", markUnread,
                "readAt", markUnread ? "" : now.toString());
    }

    @PostMapping("/api/teacher-chat/messages/{messageId}/unsend")
    @Transactional
    public MessageView unsendMessage(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("messageId") Long messageId) {
        UserAccount caller = authService.requireUser(authHeader, "STUDENT", "TEACHER", "ADMIN");
        TeacherMessage msg = teacherMessageRepository.findById(messageId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบข้อความ"));
        boolean isStudent = "STUDENT".equalsIgnoreCase(caller.getRole());
        if (isStudent) {
            if (!"STUDENT".equalsIgnoreCase(msg.getSender()) || !isStudentMessageOwner(caller, msg)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "ยกเลิกส่งได้เฉพาะข้อความที่คุณส่งเองเท่านั้น");
            }
        } else {
            if (!"TEACHER".equalsIgnoreCase(msg.getSender())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "ยกเลิกส่งได้เฉพาะข้อความที่ครูส่งเองเท่านั้น");
            }
            verifyClassroomTeachingOwner(caller, msg.getClassroomId());
        }
        if (!msg.isUnsent()) {
            msg.setUnsent(true);
            msg.setUnsentAt(LocalDateTime.now());
            msg.setMessageText("");
            msg.setAttachmentData(null);
            msg.setAttachmentName(null);
            msg.setAttachmentKind(null);
            msg.setAttachmentMimeType(null);
            msg = teacherMessageRepository.save(msg);
        }
        return messageView(msg);
    }

    @DeleteMapping("/api/teacher-chat/messages/{messageId}")
    @Transactional
    public Map<String, Object> deleteMessageForMe(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("messageId") Long messageId) {
        UserAccount caller = authService.requireUser(authHeader, "STUDENT", "TEACHER", "ADMIN");
        TeacherMessage msg = teacherMessageRepository.findById(messageId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบข้อความ"));
        boolean isStudent = "STUDENT".equalsIgnoreCase(caller.getRole());
        if (isStudent) {
            if (!isStudentMessageOwner(caller, msg)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "คุณไม่มีสิทธิ์ลบข้อความของนักเรียนท่านอื่น");
            }
            msg.setDeletedByStudent(true);
        } else {
            verifyClassroomTeachingOwner(caller, msg.getClassroomId());
            msg.setDeletedByTeacher(true);
        }
        teacherMessageRepository.save(msg);
        return Map.of("deleted", true, "id", messageId);
    }

    private TeacherMessage buildAttachmentMessage(
            Long studentId, String studentName, String gradeLevel, Long classroomId, String sender, String message, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาเลือกไฟล์รูปภาพหรือเอกสารที่ต้องการส่ง");
        }
        String cleanText = message == null ? "" : message.trim();
        if (cleanText.length() > 4_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ข้อความยาวเกินกำหนด");
        }

        String originalName = file.getOriginalFilename() == null || file.getOriginalFilename().isBlank()
                ? "attachment" : file.getOriginalFilename().trim().replaceAll("[\\r\\n]", "_");
        if (originalName.length() > 255) {
            originalName = originalName.substring(originalName.length() - 255);
        }
        String lowerName = originalName.toLowerCase();
        String safeImageMime = SAFE_IMAGE_MIMES.entrySet().stream()
                .filter(e -> lowerName.endsWith(e.getKey()))
                .map(Map.Entry::getValue)
                .findFirst().orElse(null);
        String safeDocMime = SAFE_DOC_MIMES.entrySet().stream()
                .filter(e -> lowerName.endsWith(e.getKey()))
                .map(Map.Entry::getValue)
                .findFirst().orElse(null);

        boolean isImage = safeImageMime != null;
        boolean isDoc = safeDocMime != null;
        if (!isImage && !isDoc) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "รองรับเฉพาะไฟล์รูปภาพ (JPG, PNG, WebP, GIF) หรือเอกสาร (PDF, Word, PowerPoint, Excel, TXT)");
        }
        long maxBytes = isImage ? MAX_IMAGE_BYTES : MAX_DOC_BYTES;
        if (file.getSize() > maxBytes) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                    isImage ? "ไฟล์รูปภาพขนาดใหญ่เกิน 10 MB" : "ไฟล์เอกสารขนาดใหญ่เกิน 20 MB");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ไม่สามารถอ่านไฟล์ที่แนบมาได้");
        }

        // Derive MIME strictly from validated extension (never trust client-supplied text/html or image/svg+xml).
        String resolvedMime = isImage ? safeImageMime : safeDocMime;

        TeacherMessage entity = new TeacherMessage();
        entity.setStudentId(studentId);
        entity.setStudentName(studentName);
        entity.setGradeLevel(trim(gradeLevel));
        entity.setClassroomId(classroomId);
        entity.setSender(sender);
        entity.setMessageText(cleanText);
        entity.setAttachmentName(originalName);
        entity.setAttachmentMimeType(resolvedMime);
        entity.setAttachmentKind(isImage ? "IMAGE" : "DOCUMENT");
        entity.setAttachmentData(bytes);
        return entity;
    }

    @GetMapping("/api/teacher-chat/attachments/{messageId}")
    public ResponseEntity<byte[]> downloadChatAttachment(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("messageId") Long messageId) {
        UserAccount caller = authService.requireUser(authHeader, "STUDENT", "TEACHER");
        TeacherMessage msg = teacherMessageRepository.findById(messageId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบไฟล์แนบ"));
        if (msg.isUnsent() || msg.getAttachmentData() == null || msg.getAttachmentData().length == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "ข้อความนี้ไม่มีไฟล์แนบหรือถูกยกเลิกส่งแล้ว");
        }
        if ("STUDENT".equalsIgnoreCase(caller.getRole())) {
            if (!isStudentMessageOwner(caller, msg)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "คุณไม่มีสิทธิ์เปิดไฟล์แนบของนักเรียนท่านอื่น");
            }
        } else {
            if (msg.getClassroomId() == null) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "ไม่มีสิทธิ์เข้าถึงไฟล์แนบนี้");
            }
            Classroom room = classroomRepository.findById(msg.getClassroomId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
            authService.verifyClassroomAccess(caller, room);
        }

        String rawMime = msg.getAttachmentMimeType() == null ? "" : msg.getAttachmentMimeType().trim().toLowerCase();
        boolean safeInline = SAFE_IMAGE_MIMES.containsValue(rawMime) || "application/pdf".equals(rawMime);
        MediaType mediaType = safeInline
                ? MediaType.parseMediaType(rawMime)
                : MediaType.APPLICATION_OCTET_STREAM;
        String fileName = msg.getAttachmentName() == null || msg.getAttachmentName().isBlank()
                ? "attachment" : msg.getAttachmentName();
        ContentDisposition disposition = safeInline
                ? ContentDisposition.inline().filename(fileName, StandardCharsets.UTF_8).build()
                : ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .contentType(mediaType)
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(msg.getAttachmentData());
    }

    private boolean isStudentMessageOwner(UserAccount student, TeacherMessage msg) {
        if (msg.getClassroomId() == null
                || !classroomStudentRepository.existsByClassroomIdAndStudentId(msg.getClassroomId(), student.getId())) {
            return false;
        }
        if (msg.getStudentId() != null) {
            return student.getId().equals(msg.getStudentId());
        }
        String studentName = student.getDisplayName() == null ? "" : student.getDisplayName().trim();
        return !studentName.isBlank() && studentName.equalsIgnoreCase(trim(msg.getStudentName()));
    }

    private void verifyRoomMembershipOrAccess(UserAccount user, Long classroomId) {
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

    private void verifyActivityClassroomAccess(UserAccount user, Long classroomId) {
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

    private List<Long> listAccessibleRoomIds(UserAccount caller) {
        List<Classroom> rooms = "TEACHER".equalsIgnoreCase(caller.getRole())
                ? classroomRepository.findByOwnerTeacherIdOrderByIdAsc(caller.getId())
                : classroomRepository.findAll();
        return rooms.stream().map(Classroom::getId).toList();
    }

    private Long resolveTargetStudentId(Long classroomId, Long studentId, String studentName) {
        if (studentId != null) {
            if (!classroomStudentRepository.existsByClassroomIdAndStudentId(classroomId, studentId)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "นักเรียนไม่ได้ลงทะเบียนในห้องเรียนนี้");
            }
            return studentId;
        }
        return resolveEnrolledStudentIdByName(classroomId, studentName);
    }

    private Long resolveEnrolledStudentIdByName(Long classroomId, String studentName) {
        List<Long> enrolledIds = classroomStudentRepository.findByClassroomIdOrderByEnrolledAtDesc(classroomId).stream()
                .map(ClassroomStudent::getStudentId).toList();
        if (enrolledIds.isEmpty()) return null;
        return userAccountRepository.findAllById(enrolledIds).stream()
                .filter(u -> u.getDisplayName() != null && u.getDisplayName().trim().equalsIgnoreCase(studentName))
                .map(UserAccount::getId)
                .findFirst().orElse(null);
    }

    private void verifyClassroomTeachingOwner(UserAccount caller, Long classroomId) {
        if (caller == null) return;
        if (classroomId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุห้องเรียนก่อนตอบข้อความนักเรียน");
        }
        Classroom room = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, room);
        if (room.getOwnerTeacherId() != null && !room.getOwnerTeacherId().equals(caller.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "ตอบข้อความนักเรียนได้เฉพาะครูผู้สอนประจำห้องเรียนนี้เท่านั้น");
        }
        if (room.getOwnerTeacherId() == null && !"TEACHER".equalsIgnoreCase(caller.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "ห้องเรียนนี้ยังไม่ได้กำหนดครูผู้สอนประจำวิชา");
        }
    }

    private void validateMessage(TeacherChatRequest request) {
        if (request == null || request.studentName() == null || request.studentName().isBlank()
                || request.message() == null || request.message().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุชื่อและข้อความ");
        }
        if (request.studentName().length() > 120 || request.message().length() > 4_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ข้อความยาวเกินกำหนด");
        }
    }

    private void requireStudentName(String name) {
        if (name == null || name.isBlank() || name.length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ชื่อนักเรียนไม่ถูกต้อง");
        }
    }

    private boolean invalid(int value) { return value < 0 || value > 1_000_000; }
    private String trim(String value) { return value == null ? "" : value.trim(); }

    private Map<String, Object> activityView(StudentActivity activity) {
        return activityView(activity, null, null);
    }

    private Map<String, Object> activityView(StudentActivity activity, UserAccount student) {
        return activityView(activity, student, null);
    }

    private Map<String, Object> activityView(StudentActivity activity, UserAccount student, Classroom classroom) {
        Map<String, Object> map = new HashMap<>();
        Long safeId = activity.getId() != null ? activity.getId()
                : (student != null && student.getId() != null ? -student.getId() : 0L);
        map.put("id", safeId);
        map.put("studentId", student != null ? student.getId() : activity.getStudentId());
        map.put("studentCode", student == null || student.getStudentCode() == null ? "" : student.getStudentCode());
        map.put("interests", student == null || student.getInterests() == null ? "" : student.getInterests());
        map.put("avatarData", student == null || student.getAvatarData() == null ? "" : student.getAvatarData());
        map.put("studentName", activity.getStudentName());
        map.put("classroomId", activity.getClassroomId() == null ? 0L : activity.getClassroomId());
        map.put("gradeLevel", trim(activity.getGradeLevel()));
        map.put("pasteCount", activity.getPasteCount());
        map.put("editCount", activity.getEditCount());
        map.put("deleteCount", activity.getDeleteCount());
        map.put("answerCount", activity.getAnswerCount());
        map.put("tabSwitchCount", activity.getTabSwitchCount());
        map.put("activeSeconds", activity.getActiveSeconds());
        map.put("hintRequestCount", activity.getHintRequestCount());
        map.put("cheatAlertCount", activity.getCheatAlertCount());
        map.put("selfSolvedCount", activity.getSelfSolvedCount());
        map.put("riskScore", activity.getRiskScore());
        map.put("peakRiskScore", Math.max(activity.getPeakRiskScore(), activity.getRiskScore()));
        map.put("riskLevel", activity.getRiskLevel() == null ? "LOW" : activity.getRiskLevel());
        map.put("riskFlags", parseStringList(activity.getRiskFlagsJson()));
        map.put("riskEvents", parseHintList(activity.getRiskEventsJson()));
        map.put("hintSequence", parseHintList(activity.getHintSequenceJson()));
        map.put("weaknessSummary", activity.getWeaknessSummary() == null ? "" : activity.getWeaknessSummary());
        map.put("updatedAt", activity.getUpdatedAt());
        Map<String, Integer> progressMap = parseProgress(activity.getProgressByTopicJson());
        if (classroom != null && !progressMap.isEmpty()) {
            progressMap = progressMap.entrySet().stream()
                    .filter(e -> ChatbotController.isTopicAllowedForClassroom(e.getKey(), classroom))
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> b));
        }
        map.put("progressByTopic", progressMap);
        return map;
    }

    private Map<String, Integer> parseProgress(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Integer>>() {});
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private List<Map<String, Object>> parseHintList(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private MessageView summaryView(TeacherMessageRepository.MessageSummary message) {
        if (Boolean.TRUE.equals(message.getUnsent())) {
            return new MessageView(
                    message.getId(),
                    message.getStudentId(),
                    message.getStudentName(),
                    trim(message.getGradeLevel()),
                    message.getClassroomId(),
                    message.getSender(),
                    "",
                    false,
                    "",
                    "",
                    "",
                    "",
                    message.getCreatedAt(),
                    message.getReadAt(),
                    true,
                    message.getUnsentAt());
        }
        boolean hasAttachment = message.getAttachmentName() != null && !message.getAttachmentName().isBlank();
        return new MessageView(
                message.getId(),
                message.getStudentId(),
                message.getStudentName(),
                trim(message.getGradeLevel()),
                message.getClassroomId(),
                message.getSender(),
                message.getMessageText() == null ? "" : message.getMessageText(),
                hasAttachment,
                trim(message.getAttachmentName()),
                trim(message.getAttachmentKind()),
                trim(message.getAttachmentMimeType()),
                "",
                message.getCreatedAt(),
                message.getReadAt(),
                false,
                null);
    }

    private MessageView messageView(TeacherMessage message) {
        if (message.isUnsent()) {
            return new MessageView(
                    message.getId(),
                    message.getStudentId(),
                    message.getStudentName(),
                    trim(message.getGradeLevel()),
                    message.getClassroomId(),
                    message.getSender(),
                    "",
                    false,
                    "",
                    "",
                    "",
                    "",
                    message.getCreatedAt(),
                    message.getReadAt(),
                    true,
                    message.getUnsentAt());
        }
        boolean hasAttachment = message.getAttachmentData() != null && message.getAttachmentData().length > 0;
        return new MessageView(
                message.getId(),
                message.getStudentId(),
                message.getStudentName(),
                trim(message.getGradeLevel()),
                message.getClassroomId(),
                message.getSender(),
                message.getMessageText() == null ? "" : message.getMessageText(),
                hasAttachment,
                trim(message.getAttachmentName()),
                trim(message.getAttachmentKind()),
                trim(message.getAttachmentMimeType()),
                "",
                message.getCreatedAt(),
                message.getReadAt(),
                false,
                null);
    }

    public record ActivityRequest(
            String studentName,
            String gradeLevel,
            int pasteCount,
            int editCount,
            Integer deleteCount,
            int answerCount,
            Integer tabSwitchCount,
            long activeSeconds,
            Long classroomId,
            Integer hintRequestCount,
            Integer cheatAlertCount,
            Integer selfSolvedCount,
            Integer riskScore,
            List<String> riskFlags,
            List<Map<String, Object>> hintSequence,
            Map<String, Integer> progressByTopic) {}
    public record TeacherChatRequest(String studentName, String gradeLevel, String message, Long classroomId, Long studentId) {
        public TeacherChatRequest(String studentName, String gradeLevel, String message, Long classroomId) {
            this(studentName, gradeLevel, message, classroomId, null);
        }
    }
    public record ReadReceiptRequest(Long classroomId, String studentName, Boolean markUnread, Long studentId) {
        public ReadReceiptRequest(Long classroomId, String studentName, Boolean markUnread) {
            this(classroomId, studentName, markUnread, null);
        }
    }
    public record MessageView(Long id, Long studentId, String studentName, String gradeLevel, Long classroomId, String sender,
                              String messageText, boolean hasAttachment, String attachmentName, String attachmentKind,
                              String attachmentMimeType, String attachmentPreviewUrl, LocalDateTime createdAt,
                              LocalDateTime readAt, boolean unsent, LocalDateTime unsentAt) {}
}
