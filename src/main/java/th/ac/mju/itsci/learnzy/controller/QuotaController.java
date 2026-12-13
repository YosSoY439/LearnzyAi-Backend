package th.ac.mju.itsci.learnzy.controller;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomStudentRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;
import th.ac.mju.itsci.learnzy.service.DailyQuotaService;

@RestController
@RequestMapping("/api")
public class QuotaController {

    private final DailyQuotaService dailyQuotaService;
    private final ClassroomRepository classroomRepository;
    private final ClassroomStudentRepository classroomStudentRepository;
    private final AuthService authService;

    public QuotaController(DailyQuotaService dailyQuotaService,
                           ClassroomRepository classroomRepository,
                           ClassroomStudentRepository classroomStudentRepository,
                           AuthService authService) {
        this.dailyQuotaService = dailyQuotaService;
        this.classroomRepository = classroomRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.authService = authService;
    }

    @GetMapping("/student/quota")
    public DailyQuotaService.QuotaStatusView getStudentQuota(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId") Long classroomId) {
        UserAccount user = authService.requireUser(authHeader, "STUDENT", "TEACHER", "ADMIN");
        if (classroomId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุ classroomId");
        }
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        if ("STUDENT".equalsIgnoreCase(user.getRole())) {
            if (!classroomStudentRepository.existsByClassroomIdAndStudentId(classroomId, user.getId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "คุณไม่ได้ลงทะเบียนในห้องเรียนนี้");
            }
        } else {
            authService.verifyClassroomAccess(user, classroom);
        }
        return dailyQuotaService.getStudentQuotaStatus(classroomId, user.getId(), user.getDisplayName());
    }

    @GetMapping("/teacher/quota")
    public DailyQuotaService.TeacherClassroomQuotaView getTeacherQuota(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId") Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        if (classroomId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุ classroomId");
        }
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, classroom);
        return dailyQuotaService.getTeacherClassroomQuota(classroomId);
    }

    @PostMapping("/teacher/quota/approve-reserve")
    public DailyQuotaService.StudentQuotaRow approveReserve(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) ApproveReserveRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        if (request == null || request.classroomId() == null || request.studentId() == null || request.extraTurns() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุ classroomId, studentId และ extraTurns");
        }
        Classroom classroom = classroomRepository.findById(request.classroomId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, classroom);
        if (!classroomStudentRepository.existsByClassroomIdAndStudentId(request.classroomId(), request.studentId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบนักเรียนคนนี้ในห้องเรียน");
        }
        return dailyQuotaService.approveReserve(request.classroomId(), request.studentId(), request.extraTurns());
    }

    public record ApproveReserveRequest(Long classroomId, Long studentId, Integer extraTurns) {}
}
