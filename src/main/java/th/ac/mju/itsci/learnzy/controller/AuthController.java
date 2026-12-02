package th.ac.mju.itsci.learnzy.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.ClassroomStudent;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomStudentRepository;
import th.ac.mju.itsci.learnzy.repository.UserAccountRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;
import th.ac.mju.itsci.learnzy.service.RateLimitService;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final UserAccountRepository userRepository;
    private final ClassroomRepository classroomRepository;
    private final ClassroomStudentRepository classroomStudentRepository;
    private final RateLimitService rateLimitService;

    public AuthController(AuthService authService,
                          UserAccountRepository userRepository,
                          ClassroomRepository classroomRepository,
                          ClassroomStudentRepository classroomStudentRepository,
                          RateLimitService rateLimitService) {
        this.authService = authService;
        this.userRepository = userRepository;
        this.classroomRepository = classroomRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.rateLimitService = rateLimitService;
    }

    @PostMapping("/register")
    public AuthService.AuthResult register(@RequestBody(required = false) RegisterRequest request) {
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "ระบบปิดการสมัครสมาชิกด้วยตนเองแล้ว กรุณาติดต่อผู้ดูแลโรงเรียน (Admin) เพื่อเพิ่มบัญชีครูหรือนักเรียน");
    }

    @PostMapping("/login")
    public AuthService.AuthResult login(@RequestBody(required = false) LoginRequest request,
                                        HttpServletRequest httpRequest) {
        String clientIp = clientIpOf(httpRequest);
        rateLimitService.checkLoginQuota(clientIp);
        if (request == null) {
            return authService.login(null, null);
        }
        if (request.username() != null && !request.username().isBlank()) {
            rateLimitService.checkLoginQuota("user:" + request.username().trim().toLowerCase());
        }
        return authService.login(request.username(), request.password());
    }

    // ค้นหาห้องเรียนด้วยรหัสเข้าห้อง 6 หลัก (Join Code / QR Code) และคืนรายชื่อนักเรียนในห้องนั้น
    @GetMapping("/join/{joinCode}")
    public Map<String, Object> lookupClassroomByJoinCode(@PathVariable("joinCode") String joinCode,
                                                         HttpServletRequest httpRequest) {
        rateLimitService.checkLoginQuota("join:" + clientIpOf(httpRequest));
        if (joinCode == null || joinCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอกรหัสเข้าห้องเรียน");
        }
        Classroom room = classroomRepository.findByJoinCodeIgnoreCase(joinCode.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียนที่ใช้รหัส " + joinCode.trim().toUpperCase()));

        Set<Long> enrolledIds = classroomStudentRepository.findByClassroomIdOrderByEnrolledAtDesc(room.getId()).stream()
                .map(ClassroomStudent::getStudentId)
                .collect(Collectors.toSet());

        List<Map<String, Object>> students = enrolledIds.isEmpty()
                ? List.of()
                : userRepository.findAllById(enrolledIds).stream()
                        .filter(s -> "STUDENT".equalsIgnoreCase(s.getRole()))
                        .sorted(Comparator.comparing(UserAccount::getDisplayName, String.CASE_INSENSITIVE_ORDER))
                        .map(student -> Map.<String, Object>of(
                                "id", student.getId(),
                                "displayName", student.getDisplayName(),
                                "gradeLevel", student.getGradeLevel() == null ? "" : student.getGradeLevel(),
                                "requiresCode", student.getStudentCode() != null && !student.getStudentCode().isBlank()
                        ))
                        .toList();

        return Map.of(
                "classroom", Map.of(
                        "id", room.getId(),
                        "joinCode", room.getJoinCode() == null ? "" : room.getJoinCode(),
                        "subjectName", room.getSubjectName(),
                        "gradeLevel", room.getGradeLevel() == null ? "" : room.getGradeLevel(),
                        "roomName", room.getRoomName() == null ? "" : room.getRoomName(),
                        "teacherName", room.getTeacherName() == null ? "ครูประจำวิชา" : room.getTeacherName(),
                        "schoolName", room.getSchoolName() == null ? "" : room.getSchoolName()
                ),
                "students", students
        );
    }

    public Map<String, Object> lookupClassroomByJoinCode(String joinCode) {
        return lookupClassroomByJoinCode(joinCode, null);
    }

    // คืนรายชื่อนักเรียนเฉพาะห้องเรียนที่ระบุ joinCode เพื่อไม่เปิดเผยรายชื่อนักเรียนทั้งระบบต่อสาธารณะ
    @GetMapping("/students")
    public List<Map<String, Object>> listStudentsForEntry(
            @RequestParam(name = "joinCode", required = false) String joinCode,
            HttpServletRequest httpRequest) {
        if (joinCode == null || joinCode.isBlank()) {
            return List.of();
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> students = (List<Map<String, Object>>) lookupClassroomByJoinCode(joinCode, httpRequest).get("students");
        return students == null ? List.of() : students;
    }

    // เข้าสู่ระบบในฐานะนักเรียน (หากนักเรียนมีรหัสนักเรียน/PIN ระบบจะตรวจสอบเพื่อป้องกันการสวมรอย)
    @PostMapping("/student-enter")
    public AuthService.AuthResult studentEnter(@RequestBody(required = false) StudentEnterRequest request,
                                               HttpServletRequest httpRequest) {
        String ip = clientIpOf(httpRequest);
        String studentKey = request != null && request.studentId() != null ? ":" + request.studentId() : "";
        rateLimitService.checkLoginQuota("stu:" + ip + studentKey);
        if (request == null) {
            return authService.enterAsStudent(null, null, true);
        }
        return authService.enterAsStudent(request.studentId(), request.studentCode(), true);
    }

    public AuthService.AuthResult studentEnter(StudentEnterRequest request) {
        return studentEnter(request, null);
    }

    // เข้าสู่ระบบนักเรียนด้วยรหัสนักเรียน/PIN โดยตรง (ใช้ได้แม้ยังไม่ได้อยู่ในห้องเรียนใด)
    @PostMapping("/student-enter-code")
    public AuthService.AuthResult studentEnterByCode(@RequestBody(required = false) StudentCodeLoginRequest request,
                                                     HttpServletRequest httpRequest) {
        rateLimitService.checkLoginQuota("stucode:" + clientIpOf(httpRequest));
        return authService.enterAsStudentByCode(request == null ? null : request.studentCode());
    }

    @GetMapping("/me")
    public AuthService.UserView me(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        UserAccount user = authService.requireUser(authHeader);
        return authService.toView(user);
    }

    @PutMapping("/me")
    @Transactional
    public AuthService.UserView updateMe(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) ProfileUpdateRequest request) {
        UserAccount user = authService.requireUser(authHeader);
        UserAccount updated = authService.updateProfile(
                user,
                request == null ? null : request.titlePrefix(),
                request == null ? null : request.displayName(),
                request == null ? null : request.gradeLevel(),
                request == null ? null : request.interests());
        if ("TEACHER".equalsIgnoreCase(updated.getRole()) || "ADMIN".equalsIgnoreCase(updated.getRole())) {
            String formattedTeacher = authService.formatNameWithPrefix(updated);
            if (!formattedTeacher.isBlank()) {
                List<Classroom> ownedRooms = classroomRepository.findByOwnerTeacherIdOrderByIdAsc(updated.getId());
                if (!ownedRooms.isEmpty()) {
                    ownedRooms.forEach(room -> room.setTeacherName(formattedTeacher));
                    classroomRepository.saveAll(ownedRooms);
                }
            }
        }
        return authService.toView(updated);
    }

    @PutMapping("/me/avatar")
    public AuthService.UserView updateMyAvatar(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) AvatarUpdateRequest request) {
        UserAccount user = authService.requireUser(authHeader);
        UserAccount updated = authService.updateAvatar(user, request == null ? "" : request.avatarData());
        return authService.toView(updated);
    }

    private String clientIpOf(HttpServletRequest request) {
        return request != null && request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }

    public record RegisterRequest(String username, String password, String displayName,
                                  String role, String gradeLevel, String interests, String schoolName) {}
    public record LoginRequest(String username, String password) {}
    public record StudentEnterRequest(Long studentId, String studentCode) {}
    public record StudentCodeLoginRequest(String studentCode) {}
    public record ProfileUpdateRequest(String titlePrefix, String displayName, String gradeLevel, String interests) {}
    public record AvatarUpdateRequest(String avatarData) {}
}
