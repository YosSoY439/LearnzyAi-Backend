package th.ac.mju.itsci.learnzy.controller;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.ClassroomJoinRequest;
import th.ac.mju.itsci.learnzy.entity.ClassroomStudent;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.ClassroomJoinRequestRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomStudentRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/student")
public class StudentClassroomController {
    private final ClassroomRepository classroomRepository;
    private final ClassroomStudentRepository classroomStudentRepository;
    private final ClassroomJoinRequestRepository joinRequestRepository;
    private final AuthService authService;

    public StudentClassroomController(ClassroomRepository classroomRepository,
                                      ClassroomStudentRepository classroomStudentRepository,
                                      ClassroomJoinRequestRepository joinRequestRepository,
                                      AuthService authService) {
        this.classroomRepository = classroomRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.joinRequestRepository = joinRequestRepository;
        this.authService = authService;
    }

    @GetMapping("/classrooms")
    public List<Map<String, Object>> listClassrooms(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        Optional<UserAccount> userOpt = authService.resolveUser(authHeader);
        if (userOpt.isEmpty()) {
            return List.of();
        }
        UserAccount user = userOpt.get();
        List<Classroom> visible;
        if ("STUDENT".equalsIgnoreCase(user.getRole())) {
            // นักเรียนจะเห็นเฉพาะห้องเรียนที่ครูเพิ่มหรืออนุมัติเข้าห้องแล้วเท่านั้น
            Set<Long> enrolledIds = classroomStudentRepository.findByStudentId(user.getId()).stream()
                    .map(ClassroomStudent::getClassroomId)
                    .collect(Collectors.toSet());
            visible = enrolledIds.isEmpty()
                    ? List.of()
                    : classroomRepository.findAllById(enrolledIds).stream()
                            .sorted(Comparator.comparing(Classroom::getId))
                            .toList();
        } else if ("TEACHER".equalsIgnoreCase(user.getRole())) {
            visible = classroomRepository.findByOwnerTeacherIdOrderByIdAsc(user.getId());
        } else {
            visible = classroomRepository.findAll().stream().sorted(Comparator.comparing(Classroom::getId)).toList();
        }

        Map<Long, String> teacherNames = batchTeacherNames(visible);
        return visible.stream()
                .map(classroom -> Map.<String, Object>of(
                        "id", classroom.getId(),
                        "schoolName", classroom.getSchoolName() == null ? "" : classroom.getSchoolName(),
                        "subjectName", classroom.getSubjectName(),
                        "gradeLevel", classroom.getGradeLevel() == null ? "" : classroom.getGradeLevel(),
                        "roomName", classroom.getRoomName() == null ? "" : classroom.getRoomName(),
                        "teacherName", resolveTeacherDisplay(classroom, teacherNames),
                        "locked", classroom.isLocked()))
                .toList();
    }

    // ดูห้องเรียนที่ไม่ได้ล็อก (เปิดอิสระ) ที่นักเรียนยังไม่ได้เข้า — ใครก็ได้ที่มีบัญชีสามารถกดเข้าเรียนได้ทันทีไม่ต้องรออนุมัติ
    @GetMapping("/open-classrooms")
    public List<Map<String, Object>> listOpenClassrooms(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        Optional<UserAccount> userOpt = authService.resolveUser(authHeader);
        if (userOpt.isEmpty() || !"STUDENT".equalsIgnoreCase(userOpt.get().getRole())) {
            return List.of();
        }
        UserAccount student = userOpt.get();
        Set<Long> enrolledIds = classroomStudentRepository.findByStudentId(student.getId()).stream()
                .map(ClassroomStudent::getClassroomId)
                .collect(Collectors.toSet());

        List<Classroom> openRooms = classroomRepository.findByLockedFalseOrderByIdAsc().stream()
                .filter(room -> !enrolledIds.contains(room.getId()))
                .toList();
        Map<Long, String> teacherNames = batchTeacherNames(openRooms);
        return openRooms.stream()
                .map(room -> Map.<String, Object>of(
                        "id", room.getId(),
                        "schoolName", room.getSchoolName() == null ? "" : room.getSchoolName(),
                        "subjectName", room.getSubjectName(),
                        "gradeLevel", room.getGradeLevel() == null ? "" : room.getGradeLevel(),
                        "roomName", room.getRoomName() == null ? "" : room.getRoomName(),
                        "teacherName", resolveTeacherDisplay(room, teacherNames),
                        "locked", false))
                .toList();
    }

    // ดูคำขอเข้าห้องเรียนที่รอครูอนุมัติของนักเรียนคนนี้
    @GetMapping("/join-requests")
    public List<Map<String, Object>> listMyJoinRequests(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        Optional<UserAccount> userOpt = authService.resolveUser(authHeader);
        if (userOpt.isEmpty() || !"STUDENT".equalsIgnoreCase(userOpt.get().getRole())) {
            return List.of();
        }
        UserAccount student = userOpt.get();
        List<ClassroomJoinRequest> pending = joinRequestRepository
                .findByStudentIdAndStatusOrderByRequestedAtDesc(student.getId(), "PENDING");
        if (pending.isEmpty()) return List.of();
        Set<Long> roomIds = pending.stream().map(ClassroomJoinRequest::getClassroomId).collect(Collectors.toSet());
        List<Classroom> rooms = classroomRepository.findAllById(roomIds);
        Map<Long, Classroom> roomMap = rooms.stream()
                .collect(Collectors.toMap(Classroom::getId, room -> room, (a, b) -> a));
        Map<Long, String> teacherNames = batchTeacherNames(rooms);

        return pending.stream()
                .map(req -> {
                    Classroom room = roomMap.get(req.getClassroomId());
                    if (room == null) return null;
                    return toStudentJoinRequestMap(req, room, teacherNames);
                })
                .filter(Objects::nonNull)
                .toList();
    }

    // ส่งคำขอเข้าห้องเรียนด้วยรหัสห้องเรียน 6 หลัก หรือกดเข้าห้องเปิดอิสระด้วย classroomId
    @PostMapping("/join-requests")
    @Transactional
    public Map<String, Object> submitJoinRequest(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) JoinCodeRequest request) {
        UserAccount student = authService.requireUser(authHeader, "STUDENT");
        String rawCode = request == null || request.joinCode() == null ? "" : request.joinCode().trim().toUpperCase();
        Long requestedRoomId = request == null ? null : request.classroomId();
        Classroom room;
        if (!rawCode.isBlank()) {
            room = classroomRepository.findByJoinCodeIgnoreCase(rawCode)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียนที่ใช้รหัส " + rawCode));
        } else if (requestedRoomId != null) {
            room = classroomRepository.findById(requestedRoomId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
            if (room.isLocked()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "ห้องเรียนนี้ถูกล็อก กรุณากรอกรหัสห้องเรียน 6 หลักเพื่อส่งคำขอ");
            }
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอกรหัสห้องเรียน 6 หลัก");
        }

        if (classroomStudentRepository.existsByClassroomIdAndStudentId(room.getId(), student.getId())) {
            return Map.ofEntries(
                    Map.entry("id", room.getId()),
                    Map.entry("classroomId", room.getId()),
                    Map.entry("joinCode", room.getJoinCode() == null ? "" : room.getJoinCode()),
                    Map.entry("subjectName", room.getSubjectName()),
                    Map.entry("gradeLevel", room.getGradeLevel() == null ? "" : room.getGradeLevel()),
                    Map.entry("roomName", room.getRoomName() == null ? "" : room.getRoomName()),
                    Map.entry("teacherName", resolveTeacherDisplay(room)),
                    Map.entry("schoolName", room.getSchoolName() == null ? "" : room.getSchoolName()),
                    Map.entry("status", "APPROVED"),
                    Map.entry("autoApproved", true),
                    Map.entry("alreadyEnrolled", true),
                    Map.entry("requestedAt", LocalDateTime.now().toString())
            );
        }

        // ห้องที่ไม่ได้ล็อก (เปิดอิสระ): ใครก็ได้ที่มีบัญชีเข้าเรียนได้ทันทีโดยไม่ต้องรอครูอนุมัติ
        if (!room.isLocked()) {
            ClassroomStudent link = new ClassroomStudent();
            link.setClassroomId(room.getId());
            link.setStudentId(student.getId());
            classroomStudentRepository.save(link);
            joinRequestRepository.findByClassroomIdAndStudentId(room.getId(), student.getId()).ifPresent(req -> {
                req.setStatus("APPROVED");
                req.setReviewedAt(LocalDateTime.now());
                joinRequestRepository.save(req);
            });
            return Map.ofEntries(
                    Map.entry("id", room.getId()),
                    Map.entry("classroomId", room.getId()),
                    Map.entry("joinCode", room.getJoinCode() == null ? "" : room.getJoinCode()),
                    Map.entry("subjectName", room.getSubjectName()),
                    Map.entry("gradeLevel", room.getGradeLevel() == null ? "" : room.getGradeLevel()),
                    Map.entry("roomName", room.getRoomName() == null ? "" : room.getRoomName()),
                    Map.entry("teacherName", resolveTeacherDisplay(room)),
                    Map.entry("schoolName", room.getSchoolName() == null ? "" : room.getSchoolName()),
                    Map.entry("status", "APPROVED"),
                    Map.entry("autoApproved", true),
                    Map.entry("requestedAt", LocalDateTime.now().toString())
            );
        }

        // ห้องที่ล็อก: ตรวจโรงเรียน (เฉพาะบัญชีที่ผูกโรงเรียนไว้แล้ว) และสร้างคำขอให้ครูอนุมัติ
        if (student.getSchoolName() != null && !student.getSchoolName().isBlank()) {
            authService.verifySameSchool(student, room.getSchoolName());
        }

        Optional<ClassroomJoinRequest> existingOpt = joinRequestRepository.findByClassroomIdAndStudentId(room.getId(), student.getId());
        ClassroomJoinRequest saved;
        if (existingOpt.isPresent()) {
            ClassroomJoinRequest existing = existingOpt.get();
            if ("PENDING".equalsIgnoreCase(existing.getStatus())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "คุณส่งคำขอเข้าห้องเรียนนี้ไปแล้ว กรุณารอครูอนุมัติ");
            }
            existing.setStatus("PENDING");
            existing.setRequestedAt(LocalDateTime.now());
            existing.setReviewedAt(null);
            saved = joinRequestRepository.save(existing);
        } else {
            ClassroomJoinRequest created = new ClassroomJoinRequest();
            created.setClassroomId(room.getId());
            created.setStudentId(student.getId());
            created.setStatus("PENDING");
            created.setRequestedAt(LocalDateTime.now());
            saved = joinRequestRepository.save(created);
        }

        return toStudentJoinRequestMap(saved, room, batchTeacherNames(List.of(room)));
    }

    // ยกเลิกคำขอเข้าห้องเรียนที่ยังรออนุมัติ
    @DeleteMapping("/join-requests/{requestId}")
    @Transactional
    public Map<String, Object> cancelJoinRequest(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("requestId") Long requestId) {
        UserAccount student = authService.requireUser(authHeader, "STUDENT");
        ClassroomJoinRequest req = joinRequestRepository.findById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบคำขอเข้าห้องเรียน"));
        if (!student.getId().equals(req.getStudentId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "คุณไม่มีสิทธิ์ยกเลิกคำขอของผู้อื่น");
        }
        joinRequestRepository.delete(req);
        return Map.of("cancelled", true, "requestId", requestId);
    }

    private Map<Long, String> batchTeacherNames(List<Classroom> rooms) {
        Set<Long> ownerIds = rooms.stream()
                .map(Classroom::getOwnerTeacherId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return authService.findTeacherDisplayNamesByUserIds(ownerIds);
    }

    private String resolveTeacherDisplay(Classroom classroom) {
        return resolveTeacherDisplay(classroom, batchTeacherNames(List.of(classroom)));
    }

    private String resolveTeacherDisplay(Classroom classroom, Map<Long, String> teacherNames) {
        String ownerDisplay = classroom.getOwnerTeacherId() != null
                ? teacherNames.getOrDefault(classroom.getOwnerTeacherId(), "")
                : "";
        return !ownerDisplay.isBlank()
                ? ownerDisplay
                : (classroom.getTeacherName() == null || classroom.getTeacherName().isBlank()
                        ? "ครูประจำวิชา" : classroom.getTeacherName().trim());
    }

    private Map<String, Object> toStudentJoinRequestMap(ClassroomJoinRequest req, Classroom room, Map<Long, String> teacherNames) {
        return Map.of(
                "id", req.getId(),
                "classroomId", room.getId(),
                "joinCode", room.getJoinCode() == null ? "" : room.getJoinCode(),
                "subjectName", room.getSubjectName(),
                "gradeLevel", room.getGradeLevel() == null ? "" : room.getGradeLevel(),
                "roomName", room.getRoomName() == null ? "" : room.getRoomName(),
                "teacherName", resolveTeacherDisplay(room, teacherNames),
                "schoolName", room.getSchoolName() == null ? "" : room.getSchoolName(),
                "status", req.getStatus(),
                "requestedAt", req.getRequestedAt() == null ? "" : req.getRequestedAt().toString()
        );
    }

    public record JoinCodeRequest(String joinCode, Long classroomId) {
        public JoinCodeRequest(String joinCode) {
            this(joinCode, null);
        }
    }
}
