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
            String school = user.getSchoolName() == null ? "" : user.getSchoolName().trim();
            visible = school.isBlank()
                    ? classroomRepository.findAll().stream().sorted(Comparator.comparing(Classroom::getId)).toList()
                    : classroomRepository.findBySchoolNameIgnoreCaseOrderByIdAsc(school);
        }

        return visible.stream()
                .map(classroom -> Map.<String, Object>of(
                        "id", classroom.getId(),
                        "schoolName", classroom.getSchoolName() == null ? "" : classroom.getSchoolName(),
                        "subjectName", classroom.getSubjectName(),
                        "gradeLevel", classroom.getGradeLevel() == null ? "" : classroom.getGradeLevel(),
                        "roomName", classroom.getRoomName() == null ? "" : classroom.getRoomName(),
                        "teacherName", resolveTeacherDisplay(classroom)))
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
        Map<Long, Classroom> roomMap = classroomRepository.findAllById(roomIds).stream()
                .collect(Collectors.toMap(Classroom::getId, room -> room, (a, b) -> a));

        return pending.stream()
                .map(req -> {
                    Classroom room = roomMap.get(req.getClassroomId());
                    if (room == null) return null;
                    return toStudentJoinRequestMap(req, room);
                })
                .filter(Objects::nonNull)
                .toList();
    }

    // ส่งคำขอเข้าห้องเรียนด้วยรหัสห้องเรียน 6 หลัก เพื่อให้ครูอนุมัติ
    @PostMapping("/join-requests")
    @Transactional
    public Map<String, Object> submitJoinRequest(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) JoinCodeRequest request) {
        UserAccount student = authService.requireUser(authHeader, "STUDENT");
        String rawCode = request == null || request.joinCode() == null ? "" : request.joinCode().trim().toUpperCase();
        if (rawCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอกรหัสห้องเรียน 6 หลัก");
        }
        Classroom room = classroomRepository.findByJoinCodeIgnoreCase(rawCode)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียนที่ใช้รหัส " + rawCode));
        authService.verifySameSchool(student, room.getSchoolName());

        if (classroomStudentRepository.existsByClassroomIdAndStudentId(room.getId(), student.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "คุณอยู่ในห้องเรียนนี้อยู่แล้ว สามารถเลือกเข้าห้องได้ทันที");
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

        return toStudentJoinRequestMap(saved, room);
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

    private String resolveTeacherDisplay(Classroom classroom) {
        String ownerDisplay = classroom.getOwnerTeacherId() != null
                ? authService.findTeacherDisplayNameByUserId(classroom.getOwnerTeacherId())
                : "";
        return !ownerDisplay.isBlank()
                ? ownerDisplay
                : (classroom.getTeacherName() == null || classroom.getTeacherName().isBlank()
                        ? "ครูประจำวิชา" : classroom.getTeacherName().trim());
    }

    private Map<String, Object> toStudentJoinRequestMap(ClassroomJoinRequest req, Classroom room) {
        return Map.of(
                "id", req.getId(),
                "classroomId", room.getId(),
                "joinCode", room.getJoinCode() == null ? "" : room.getJoinCode(),
                "subjectName", room.getSubjectName(),
                "gradeLevel", room.getGradeLevel() == null ? "" : room.getGradeLevel(),
                "roomName", room.getRoomName() == null ? "" : room.getRoomName(),
                "teacherName", resolveTeacherDisplay(room),
                "schoolName", room.getSchoolName() == null ? "" : room.getSchoolName(),
                "status", req.getStatus(),
                "requestedAt", req.getRequestedAt() == null ? "" : req.getRequestedAt().toString()
        );
    }

    public record JoinCodeRequest(String joinCode) {}
}
