package th.ac.mju.itsci.learnzy.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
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
import th.ac.mju.itsci.learnzy.repository.UserAccountRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;
import th.ac.mju.itsci.learnzy.service.RateLimitService;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final UserAccountRepository userRepository;
    private final ClassroomRepository classroomRepository;
    private final ClassroomStudentRepository classroomStudentRepository;
    private final ClassroomJoinRequestRepository joinRequestRepository;
    private final RateLimitService rateLimitService;

    @Autowired
    public AuthController(AuthService authService,
                          UserAccountRepository userRepository,
                          ClassroomRepository classroomRepository,
                          ClassroomStudentRepository classroomStudentRepository,
                          ClassroomJoinRequestRepository joinRequestRepository,
                          RateLimitService rateLimitService) {
        this.authService = authService;
        this.userRepository = userRepository;
        this.classroomRepository = classroomRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.joinRequestRepository = joinRequestRepository;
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
            rateLimitService.checkLoginQuota(clientIp + ":" + request.username().trim().toLowerCase());
        }
        return authService.login(request.username(), request.password());
    }

    @PostMapping("/logout")
    @Transactional
    public Map<String, Object> logout(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        authService.resolveUser(authHeader).ifPresent(authService::revokeTokens);
        return Map.of("loggedOut", true);
    }

    // ตรวจสอบ PIN นักเรียน: ถ้ามีบัญชีอยู่แล้ว -> เข้าสู่ระบบทันที (พร้อมเข้าห้อง/ส่งคำขอถ้ามี joinCode), ถ้ายังไม่มี -> ให้กรอกชื่อและระดับชั้น
    @PostMapping("/student-pin/enter")
    @Transactional
    public Map<String, Object> studentPinEnter(@RequestBody(required = false) StudentPinEnterRequest request,
                                               HttpServletRequest httpRequest) {
        rateLimitService.checkLoginQuota(clientIpOf(httpRequest));
        String cleanPin = normalizeStudentPin(request == null ? null : request.pin());
        List<UserAccount> matches = userRepository.findByRoleAndStudentCodeIgnoreCase("STUDENT", cleanPin);
        if (matches.isEmpty()) {
            return Map.of("status", "NEW_PIN", "pin", cleanPin);
        }
        if (matches.size() > 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "พบ PIN นี้ซ้ำกันในระบบ กรุณาติดต่อครูผู้สอน");
        }
        UserAccount student = matches.get(0);
        AuthService.AuthResult auth = authService.enterAsStudent(student.getId());
        return buildPinAuthResponse("LOGGED_IN", auth, student, request == null ? null : request.joinCode());
    }

    public Map<String, Object> studentPinEnter(StudentPinEnterRequest request) {
        return studentPinEnter(request, null);
    }

    // สมัครบัญชีนักเรียนใหม่ด้วย PIN ที่ไม่ซ้ำ + ชื่อ + ระดับชั้น และเข้าสู่ระบบทันที
    @PostMapping("/student-pin/register")
    @Transactional
    public Map<String, Object> studentPinRegister(@RequestBody(required = false) StudentPinRegisterRequest request,
                                                  HttpServletRequest httpRequest) {
        rateLimitService.checkRegisterQuota(clientIpOf(httpRequest));
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอกข้อมูลให้ครบถ้วน");
        }
        String cleanPin = normalizeStudentPin(request.pin());
        if (request.displayName() == null || request.displayName().isBlank() || request.displayName().trim().length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอกชื่อของคุณ");
        }
        if (!userRepository.findByRoleAndStudentCodeIgnoreCase("STUDENT", cleanPin).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "PIN นี้ถูกใช้งานแล้ว กรุณาใช้ PIN อื่น หรือกลับไปเข้าสู่ระบบด้วย PIN นี้");
        }

        Classroom scannedRoom = resolveRoomByJoinCode(request.joinCode()).orElse(null);
        String resolvedGrade = request.gradeLevel() != null && !request.gradeLevel().isBlank()
                ? request.gradeLevel().trim()
                : (scannedRoom != null && scannedRoom.getGradeLevel() != null && !scannedRoom.getGradeLevel().isBlank()
                        ? scannedRoom.getGradeLevel().trim() : "ม.5");
        String schoolName = scannedRoom != null && scannedRoom.getSchoolName() != null
                ? scannedRoom.getSchoolName().trim() : "";

        UserAccount created = authService.createPasswordlessStudent(
                request.displayName().trim(), cleanPin, resolvedGrade, "", schoolName);
        AuthService.AuthResult auth = authService.enterAsStudent(created.getId());
        return buildPinAuthResponse("REGISTERED", auth, created, request.joinCode());
    }

    public Map<String, Object> studentPinRegister(StudentPinRegisterRequest request) {
        return studentPinRegister(request, null);
    }

    private String normalizeStudentPin(String rawPin) {
        String clean = rawPin == null ? "" : rawPin.trim();
        if (!clean.matches("^\\d{5}$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอก PIN เป็นตัวเลข 5 หลัก (เช่น 65001)");
        }
        return clean;
    }

    private Optional<Classroom> resolveRoomByJoinCode(String rawJoinCode) {
        if (rawJoinCode == null || rawJoinCode.isBlank()) return Optional.empty();
        return classroomRepository.findByJoinCodeIgnoreCase(rawJoinCode.trim());
    }

    private Map<String, Object> buildPinAuthResponse(String status, AuthService.AuthResult auth,
                                                     UserAccount student, String joinCode) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", status);
        payload.put("token", auth.token());
        payload.put("user", auth.user());

        Classroom room = resolveRoomByJoinCode(joinCode).orElse(null);
        if (room == null) {
            payload.put("joinStatus", "NONE");
            return payload;
        }

        payload.put("classroomSubject", room.getSubjectName());
        if (classroomStudentRepository.existsByClassroomIdAndStudentId(room.getId(), student.getId())) {
            payload.put("joinedClassroomId", room.getId());
            payload.put("joinStatus", "ENROLLED");
            return payload;
        }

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
            payload.put("joinedClassroomId", room.getId());
            payload.put("joinStatus", "AUTO_JOINED");
            return payload;
        }

        // ห้องที่ล็อก: สร้างหรืออัปเดตคำขอรออนุมัติ (ถ้าโรงเรียนตรงกันหรือบัญชีไม่ได้ล็อกโรงเรียน)
        boolean schoolCompatible = student.getSchoolName() == null || student.getSchoolName().isBlank()
                || authService.isSameSchool(student, room.getSchoolName());
        if (schoolCompatible) {
            Optional<ClassroomJoinRequest> existingOpt = joinRequestRepository
                    .findByClassroomIdAndStudentId(room.getId(), student.getId());
            if (existingOpt.isPresent()) {
                ClassroomJoinRequest existing = existingOpt.get();
                if (!"PENDING".equalsIgnoreCase(existing.getStatus())) {
                    existing.setStatus("PENDING");
                    existing.setRequestedAt(LocalDateTime.now());
                    existing.setReviewedAt(null);
                    joinRequestRepository.save(existing);
                }
            } else {
                ClassroomJoinRequest createdReq = new ClassroomJoinRequest();
                createdReq.setClassroomId(room.getId());
                createdReq.setStudentId(student.getId());
                createdReq.setStatus("PENDING");
                createdReq.setRequestedAt(LocalDateTime.now());
                joinRequestRepository.save(createdReq);
            }
            payload.put("joinStatus", "PENDING_APPROVAL");
        } else {
            payload.put("joinStatus", "SCHOOL_MISMATCH");
        }
        return payload;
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
        boolean isTeacherOrAdmin = "TEACHER".equalsIgnoreCase(user.getRole()) || "ADMIN".equalsIgnoreCase(user.getRole());
        UserAccount updated = authService.updateProfile(
                user,
                request == null ? null : request.titlePrefix(),
                request == null ? null : request.displayName(),
                request == null ? null : request.gradeLevel(),
                request == null ? null : request.interests(),
                (request == null || !isTeacherOrAdmin) ? null : request.teacherPersona());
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
        if (request == null) return "unknown";
        String remote = request.getRemoteAddr();
        if (remote == null || remote.isBlank()) return "unknown";
        String cleanRemote = remote.trim();
        return cleanRemote.length() > 64 ? cleanRemote.substring(0, 64) : cleanRemote;
    }

    public record RegisterRequest(String username, String password, String displayName,
                                  String role, String gradeLevel, String interests, String schoolName) {}
    public record LoginRequest(String username, String password) {}
    public record StudentEnterRequest(Long studentId, String studentCode) {}
    public record StudentCodeLoginRequest(String studentCode) {}
    public record StudentPinEnterRequest(String pin, String joinCode) {}
    public record StudentPinRegisterRequest(String pin, String displayName, String gradeLevel, String joinCode) {}
    public record ProfileUpdateRequest(String titlePrefix, String displayName, String gradeLevel, String interests, String teacherPersona) {
        public ProfileUpdateRequest(String titlePrefix, String displayName, String gradeLevel, String interests) {
            this(titlePrefix, displayName, gradeLevel, interests, null);
        }
    }
    public record AvatarUpdateRequest(String avatarData) {}
}
