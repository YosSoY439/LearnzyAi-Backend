package th.ac.mju.itsci.learnzy.controller;

import jakarta.persistence.EntityManager;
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

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/school")
public class SchoolUserController {

    private final UserAccountRepository userAccountRepository;
    private final ClassroomRepository classroomRepository;
    private final ClassroomStudentRepository classroomStudentRepository;
    private final EntityManager entityManager;
    private final AuthService authService;

    public SchoolUserController(
            UserAccountRepository userAccountRepository,
            ClassroomRepository classroomRepository,
            ClassroomStudentRepository classroomStudentRepository,
            EntityManager entityManager,
            AuthService authService) {
        this.userAccountRepository = userAccountRepository;
        this.classroomRepository = classroomRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.entityManager = entityManager;
        this.authService = authService;
    }

    // 1. ดึงรายชื่อครูและนักเรียนทั้งหมดในโรงเรียน
    @GetMapping("/users")
    public Map<String, Object> listSchoolUsers(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        UserAccount caller = authService.requireUser(authHeader, "ADMIN");
        List<Classroom> schoolRooms = classroomRepository.findAll();

        Map<Long, Long> roomCountByOwner = schoolRooms.stream()
                .filter(r -> r.getOwnerTeacherId() != null)
                .collect(Collectors.groupingBy(Classroom::getOwnerTeacherId, Collectors.counting()));

        List<UserAccountRepository.UserBasicView> teacherAccounts =
                userAccountRepository.findBasicByRoleOrderByDisplayNameAsc("TEACHER");

        List<TeacherView> teachers = teacherAccounts.stream()
                .map(t -> new TeacherView(
                        t.getId(),
                        t.getUsername(),
                        t.getDisplayName(),
                        t.getSchoolName() == null ? "" : t.getSchoolName(),
                        roomCountByOwner.getOrDefault(t.getId(), 0L)
                ))
                .toList();

        List<UserAccountRepository.UserBasicView> studentAccounts =
                userAccountRepository.findBasicByRoleOrderByDisplayNameAsc("STUDENT");

        List<Long> studentIds = studentAccounts.stream().map(UserAccountRepository.UserBasicView::getId).toList();
        Map<Long, Long> enrolledCountByStudent = studentIds.isEmpty()
                ? Map.of()
                : classroomStudentRepository.findByStudentIdIn(studentIds).stream()
                        .collect(Collectors.groupingBy(ClassroomStudent::getStudentId, Collectors.counting()));

        List<StudentView> students = studentAccounts.stream()
                .map(s -> new StudentView(
                        s.getId(),
                        s.getUsername(),
                        s.getDisplayName(),
                        s.getStudentCode() == null ? "" : s.getStudentCode(),
                        s.getGradeLevel() == null ? "" : s.getGradeLevel(),
                        s.isPasswordless(),
                        enrolledCountByStudent.getOrDefault(s.getId(), 0L).intValue()
                ))
                .toList();

        return Map.of("teachers", teachers, "students", students);
    }

    // 2. เพิ่มครูใหม่เข้าโรงเรียน
    @PostMapping("/teachers")
    public TeacherView createTeacher(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) CreateTeacherRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "ADMIN");
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอกข้อมูลครู");
        }
        String callerSchool = caller.getSchoolName() == null ? "" : caller.getSchoolName().trim();
        String schoolName = !callerSchool.isBlank()
                ? callerSchool
                : (request.schoolName() == null ? "" : request.schoolName().trim());
        UserAccount created = authService.createTeacherAccount(
                request.username(), request.password(), request.displayName(), schoolName);
        return new TeacherView(
                created.getId(),
                created.getUsername(),
                created.getDisplayName(),
                created.getSchoolName() == null ? "" : created.getSchoolName(),
                0L
        );
    }

    // 3. แก้ไขข้อมูลครู (ชื่อที่แสดง / รีเซ็ตรหัสผ่าน)
    @PutMapping("/teachers/{teacherId}")
    @Transactional
    public TeacherView updateTeacher(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("teacherId") Long teacherId,
            @RequestBody(required = false) UpdateTeacherRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "ADMIN");
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุข้อมูลที่ต้องการแก้ไข");
        }
        UserAccount teacher = userAccountRepository.findById(teacherId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบบัญชีครู"));
        if (!"TEACHER".equalsIgnoreCase(teacher.getRole())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "แก้ไขได้เฉพาะบัญชีครูผู้สอนเท่านั้น");
        }
        authService.verifySameSchool(caller, teacher.getSchoolName());
        // Validate password before mutating owned classrooms to avoid partial writes.
        if (request.newPassword() != null && !request.newPassword().isBlank()) {
            authService.updatePassword(teacher, request.newPassword());
        }
        if (request.displayName() != null && !request.displayName().isBlank()) {
            String newName = request.displayName().trim();
            if (newName.length() > 120) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ชื่อครูยาวเกินกำหนด");
            }
            teacher.setDisplayName(newName);
            List<Classroom> owned = classroomRepository.findByOwnerTeacherIdOrderByIdAsc(teacher.getId());
            for (Classroom room : owned) {
                room.setTeacherName(newName);
            }
            if (!owned.isEmpty()) classroomRepository.saveAll(owned);
        }
        UserAccount saved = userAccountRepository.save(teacher);
        long roomCount = classroomRepository.countByOwnerTeacherId(saved.getId());
        return new TeacherView(
                saved.getId(),
                saved.getUsername(),
                saved.getDisplayName(),
                saved.getSchoolName() == null ? "" : saved.getSchoolName(),
                roomCount
        );
    }

    // 4. ลบบัญชีครู (ป้องกันลบบัญชีตัวเอง และถอด ownerTeacherId บนรายวิชาเดิมไม่ให้ข้อมูลพัง)
    @DeleteMapping("/teachers/{teacherId}")
    @Transactional
    public Map<String, Object> deleteTeacher(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("teacherId") Long teacherId) {
        UserAccount caller = authService.requireUser(authHeader, "ADMIN");
        if (caller.getId().equals(teacherId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ไม่สามารถลบบัญชีที่กำลังใช้งานอยู่ได้");
        }
        UserAccount teacher = userAccountRepository.findById(teacherId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบบัญชีครู"));
        if (!"TEACHER".equalsIgnoreCase(teacher.getRole())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ลบได้เฉพาะบัญชีครูผู้สอนเท่านั้น");
        }
        authService.verifySameSchool(caller, teacher.getSchoolName());
        entityManager.createNativeQuery("UPDATE classrooms SET owner_teacher_id = NULL WHERE owner_teacher_id = :tid")
                .setParameter("tid", teacherId)
                .executeUpdate();
        userAccountRepository.delete(teacher);
        return Map.of("deleted", true, "teacherId", teacherId);
    }

    // 5. เพิ่มนักเรียนใหม่ในโรงเรียน (ไม่ต้องมีรหัสผ่าน รองรับตั้งรหัสนักเรียน/PIN)
    @PostMapping("/students")
    public StudentView createStudent(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) CreateSchoolStudentRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "ADMIN");
        if (request == null || request.displayName() == null || request.displayName().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุชื่อนักเรียน");
        }
        String callerSchool = caller.getSchoolName() == null ? "" : caller.getSchoolName().trim();
        String schoolName = !callerSchool.isBlank()
                ? callerSchool
                : (request.schoolName() == null ? "" : request.schoolName().trim());
        String grade = request.gradeLevel() == null || request.gradeLevel().isBlank() ? "ม.5" : request.gradeLevel().trim();
        if (grade.length() > 40) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ระดับชั้นยาวเกินกำหนด");
        }
        String cleanCode = request.studentCode() == null ? "" : request.studentCode().trim();
        if (!cleanCode.isBlank() && !cleanCode.matches("^\\d{5}$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุ PIN เป็นตัวเลข 5 หลัก หรือเว้นว่าง");
        }
        UserAccount created = authService.createPasswordlessStudent(
                request.displayName(), cleanCode, grade, "", schoolName);
        return new StudentView(
                created.getId(),
                created.getUsername(),
                created.getDisplayName(),
                created.getStudentCode() == null ? "" : created.getStudentCode(),
                created.getGradeLevel() == null ? "" : created.getGradeLevel(),
                created.isPasswordless(),
                0
        );
    }

    // 6. แก้ไขข้อมูลนักเรียน (ชื่อ / รหัสนักเรียน / ระดับชั้น)
    @PutMapping("/students/{studentId}")
    @Transactional
    public StudentView updateStudent(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("studentId") Long studentId,
            @RequestBody(required = false) UpdateSchoolStudentRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "ADMIN");
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุข้อมูลนักเรียนที่ต้องการแก้ไข");
        }
        UserAccount student = userAccountRepository.findById(studentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบบัญชีนักเรียน"));
        if (!"STUDENT".equalsIgnoreCase(student.getRole())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "แก้ไขได้เฉพาะบัญชีนักเรียนเท่านั้น");
        }
        authService.verifySameSchool(caller, student.getSchoolName());
        if (request.displayName() != null && !request.displayName().isBlank()) {
            String cleanName = request.displayName().trim();
            if (cleanName.length() > 120) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ชื่อนักเรียนยาวเกินกำหนด");
            }
            student.setDisplayName(cleanName);
        }
        if (request.studentCode() != null) {
            String cleanCode = request.studentCode().trim();
            if (!cleanCode.isBlank() && !cleanCode.matches("^\\d{5}$")) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุ PIN เป็นตัวเลข 5 หลัก หรือเว้นว่าง");
            }
            if (!cleanCode.isBlank()) {
                boolean duplicate = userAccountRepository.findByRoleAndStudentCodeIgnoreCase("STUDENT", cleanCode)
                        .stream()
                        .anyMatch(other -> !other.getId().equals(student.getId()));
                if (duplicate) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "PIN " + cleanCode + " ถูกใช้งานแล้ว กรุณาใช้ PIN อื่น");
                }
            }
            String prevCode = student.getStudentCode() == null ? "" : student.getStudentCode().trim();
            if (!prevCode.equals(cleanCode)) {
                student.setTokenVersion(student.getTokenVersion() + 1);
            }
            student.setStudentCode(cleanCode.isBlank() ? null : cleanCode);
        }
        if (request.gradeLevel() != null && !request.gradeLevel().isBlank()) {
            String cleanGrade = request.gradeLevel().trim();
            if (cleanGrade.length() > 40) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ระดับชั้นยาวเกินกำหนด");
            }
            student.setGradeLevel(cleanGrade);
        }
        UserAccount saved = userAccountRepository.save(student);
        int enrolledCount = classroomStudentRepository.findByStudentId(saved.getId()).size();
        return new StudentView(
                saved.getId(),
                saved.getUsername(),
                saved.getDisplayName(),
                saved.getStudentCode() == null ? "" : saved.getStudentCode(),
                saved.getGradeLevel() == null ? "" : saved.getGradeLevel(),
                saved.isPasswordless(),
                enrolledCount
        );
    }

    // 7. ลบบัญชีนักเรียนและข้อมูลที่เกี่ยวข้องทั้งหมดอย่างปลอดภัย
    @DeleteMapping("/students/{studentId}")
    @Transactional
    public Map<String, Object> deleteStudent(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("studentId") Long studentId) {
        UserAccount caller = authService.requireUser(authHeader, "ADMIN");
        UserAccount student = userAccountRepository.findById(studentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบบัญชีนักเรียน"));
        if (!"STUDENT".equalsIgnoreCase(student.getRole())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ลบได้เฉพาะบัญชีนักเรียนเท่านั้น");
        }
        authService.verifySameSchool(caller, student.getSchoolName());
        purgeStudentData(student);
        return Map.of("deleted", true, "studentId", studentId);
    }

    @Transactional
    public void purgeStudentData(UserAccount student) {
        Long studentId = student.getId();
        String studentName = student.getDisplayName() == null ? "" : student.getDisplayName().trim();
        classroomStudentRepository.deleteByStudentId(studentId);
        entityManager.createNativeQuery("DELETE FROM classroom_join_requests WHERE student_id = :sid")
                .setParameter("sid", studentId).executeUpdate();
        entityManager.createNativeQuery("DELETE FROM student_activity WHERE student_id = :sid")
                .setParameter("sid", studentId).executeUpdate();
        entityManager.createNativeQuery("DELETE FROM student_goal_items WHERE student_id = :sid")
                .setParameter("sid", studentId).executeUpdate();
        entityManager.createNativeQuery("DELETE FROM tutor_chat_messages WHERE student_id = :sid")
                .setParameter("sid", studentId).executeUpdate();
        entityManager.createNativeQuery("DELETE FROM teacher_messages WHERE student_id = :sid")
                .setParameter("sid", studentId).executeUpdate();
        if (!studentName.isBlank()) {
            entityManager.createNativeQuery("DELETE FROM teacher_messages WHERE student_id IS NULL AND student_name = :sname")
                    .setParameter("sname", studentName).executeUpdate();
            entityManager.createNativeQuery("DELETE FROM student_material_requests WHERE student_name = :sname")
                    .setParameter("sname", studentName).executeUpdate();
        }
        userAccountRepository.delete(student);
    }

    public record TeacherView(Long id, String username, String displayName, String schoolName, long classroomCount) {}
    public record StudentView(Long id, String username, String displayName, String studentCode,
                              String gradeLevel, boolean passwordless, int classroomCount) {}
    public record CreateTeacherRequest(String username, String password, String displayName, String schoolName) {}
    public record UpdateTeacherRequest(String displayName, String newPassword) {}
    public record CreateSchoolStudentRequest(String displayName, String studentCode, String gradeLevel, String schoolName) {}
    public record UpdateSchoolStudentRequest(String displayName, String studentCode, String gradeLevel) {}
}
