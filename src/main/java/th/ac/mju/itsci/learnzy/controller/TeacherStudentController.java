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
import th.ac.mju.itsci.learnzy.repository.UserAccountRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/teacher")
public class TeacherStudentController {

    private final ClassroomRepository classroomRepository;
    private final ClassroomStudentRepository classroomStudentRepository;
    private final ClassroomJoinRequestRepository joinRequestRepository;
    private final UserAccountRepository userAccountRepository;
    private final SchoolUserController schoolUserController;
    private final AuthService authService;

    public TeacherStudentController(ClassroomRepository classroomRepository,
                                    ClassroomStudentRepository classroomStudentRepository,
                                    ClassroomJoinRequestRepository joinRequestRepository,
                                    UserAccountRepository userAccountRepository,
                                    SchoolUserController schoolUserController,
                                    AuthService authService) {
        this.classroomRepository = classroomRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.joinRequestRepository = joinRequestRepository;
        this.userAccountRepository = userAccountRepository;
        this.schoolUserController = schoolUserController;
        this.authService = authService;
    }

    // 1. ดูรายชื่อนักเรียนเฉพาะในโรงเรียนเดียวกัน
    @GetMapping("/students")
    public List<StudentItemView> listAllStudents(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        List<UserAccount> students = listStudentsForSchool(caller.getSchoolName());
        return toViews(students);
    }

    // 2. สร้างนักเรียนใหม่โดยไม่ต้องมีรหัสผ่าน (สงวนสิทธิ์เฉพาะ ADMIN เท่านั้น)
    @PostMapping("/students")
    @Transactional
    public StudentItemView createStudent(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) CreateStudentRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "ADMIN");
        if (request == null || request.displayName() == null || request.displayName().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุชื่อนักเรียน");
        }
        Classroom classroom = request.classroomId() == null ? null
                : classroomRepository.findById(request.classroomId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        if (classroom != null) {
            authService.verifyClassroomAccess(caller, classroom);
        }

        String gradeLevel = request.gradeLevel() != null && !request.gradeLevel().isBlank()
                ? request.gradeLevel().trim()
                : (classroom != null && classroom.getGradeLevel() != null ? classroom.getGradeLevel() : "ม.5");
        String callerSchool = caller.getSchoolName() == null ? "" : caller.getSchoolName().trim();
        String schoolName = !callerSchool.isBlank()
                ? callerSchool
                : (classroom != null && classroom.getSchoolName() != null ? classroom.getSchoolName().trim() : "");

        UserAccount student = authService.createPasswordlessStudent(
                request.displayName(), request.studentCode(), gradeLevel, request.interests(), schoolName);

        if (classroom != null) {
            enrollIfNeeded(classroom.getId(), student.getId());
        }
        return toViews(List.of(student)).getFirst();
    }

    // 3. ลบนักเรียนออกจากระบบและล้างข้อมูลที่เกี่ยวข้องทุกตาราง (เฉพาะในโรงเรียนเดียวกัน)
    @DeleteMapping("/students/{studentId}")
    @Transactional
    public Map<String, Object> deleteStudent(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("studentId") Long studentId) {
        UserAccount caller = authService.requireUser(authHeader, "ADMIN");
        UserAccount student = userAccountRepository.findById(studentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบนักเรียน"));
        if (!"STUDENT".equalsIgnoreCase(student.getRole())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ลบได้เฉพาะบัญชีนักเรียนเท่านั้น");
        }
        authService.verifySameSchool(caller, student.getSchoolName());
        schoolUserController.purgeStudentData(student);
        return Map.of("deleted", true, "studentId", studentId);
    }

    // 4. ดูรายชื่อนักเรียนที่อยู่ในห้องเรียนนี้ + นักเรียนในโรงเรียนเดียวกันที่ยังไม่ได้เพิ่มเข้าห้องนี้
    @GetMapping("/classrooms/{classroomId}/students")
    public ClassroomRosterResponse getClassroomRoster(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("classroomId") Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, classroom);

        List<ClassroomStudent> links = classroomStudentRepository.findByClassroomIdOrderByEnrolledAtDesc(classroomId);
        Set<Long> enrolledIds = links.stream().map(ClassroomStudent::getStudentId).collect(Collectors.toSet());

        String targetSchool = classroom.getSchoolName() != null && !classroom.getSchoolName().isBlank()
                ? classroom.getSchoolName() : caller.getSchoolName();
        List<UserAccount> schoolStudents = listStudentsForSchool(targetSchool);
        Map<Long, UserAccount> studentMap = schoolStudents.stream()
                .collect(Collectors.toMap(UserAccount::getId, s -> s, (a, b) -> a));

        Map<Long, List<Long>> enrollmentsByStudent = buildEnrollmentsMap(schoolStudents);
        Map<Long, String> roomNameByClassroomId = buildRoomNameMap(enrollmentsByStudent);

        List<StudentItemView> enrolled = schoolStudents.stream()
                .filter(s -> enrolledIds.contains(s.getId()))
                .map(s -> toView(s, enrollmentsByStudent, roomNameByClassroomId))
                .toList();
        List<StudentItemView> available = schoolStudents.stream()
                .filter(s -> !enrolledIds.contains(s.getId()))
                .map(s -> toView(s, enrollmentsByStudent, roomNameByClassroomId))
                .toList();
        List<JoinRequestItemView> pendingRequests = joinRequestRepository
                .findByClassroomIdAndStatusOrderByRequestedAtDesc(classroomId, "PENDING").stream()
                .filter(req -> !enrolledIds.contains(req.getStudentId()))
                .map(req -> {
                    UserAccount student = studentMap.get(req.getStudentId());
                    if (student == null) return null;
                    return new JoinRequestItemView(
                            req.getId(),
                            classroomId,
                            student.getId(),
                            student.getDisplayName(),
                            student.getStudentCode() == null ? "" : student.getStudentCode(),
                            student.getGradeLevel() == null ? "" : student.getGradeLevel(),
                            req.getStatus(),
                            req.getRequestedAt() == null ? "" : req.getRequestedAt().toString()
                    );
                })
                .filter(Objects::nonNull)
                .toList();

        return new ClassroomRosterResponse(classroomId, enrolled, available, pendingRequests);
    }

    // 5. เพิ่มนักเรียนเข้าห้องเรียนนี้ (เลือกนักเรียนเดิมด้วย studentId หรือสร้างนักเรียนใหม่แบบไม่มีรหัสผ่านพร้อมเพิ่มเข้าห้อง)
    @PostMapping("/classrooms/{classroomId}/students")
    @Transactional
    public ClassroomRosterResponse addStudentToClassroom(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("classroomId") Long classroomId,
            @RequestBody(required = false) EnrollStudentRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, classroom);
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุข้อมูลนักเรียนที่จะเพิ่มเข้าห้อง");
        }

        Long targetStudentId = request.studentId();
        if (targetStudentId != null) {
            UserAccount existing = userAccountRepository.findById(targetStudentId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบบัญชีนักเรียน"));
            if (!"STUDENT".equalsIgnoreCase(existing.getRole())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "เพิ่มเข้าห้องเรียนได้เฉพาะนักเรียนเท่านั้น");
            }
            authService.verifySameSchool(caller, existing.getSchoolName());
            enrollIfNeeded(classroomId, existing.getId());
        } else {
            if (!"ADMIN".equalsIgnoreCase(caller.getRole())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "เฉพาะผู้ดูแลโรงเรียน (Admin) เท่านั้นที่สามารถเพิ่มบัญชีนักเรียนใหม่ได้ กรุณาเลือกจากรายชื่อนักเรียนที่มีอยู่แล้วในระบบ");
            }
            if (request.displayName() == null || request.displayName().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอกชื่อนักเรียนหรือเลือกนักเรียนที่มีอยู่แล้ว");
            }
            String gradeLevel = request.gradeLevel() != null && !request.gradeLevel().isBlank()
                    ? request.gradeLevel().trim()
                    : (classroom.getGradeLevel() == null ? "ม.5" : classroom.getGradeLevel());
            UserAccount created = authService.createPasswordlessStudent(
                    request.displayName(), request.studentCode(), gradeLevel, request.interests(),
                    classroom.getSchoolName() == null ? "" : classroom.getSchoolName());
            enrollIfNeeded(classroomId, created.getId());
        }

        return getClassroomRoster(authHeader, classroomId);
    }

    // 5a. เพิ่มนักเรียนที่มีอยู่ในระบบเข้าห้องเรียนพร้อมกันหลายคน (ใช้สำหรับปุ่ม Add All แยกตามห้อง/ระดับชั้น)
    @PostMapping("/classrooms/{classroomId}/students/batch")
    @Transactional
    public ClassroomRosterResponse batchAddStudentsToClassroom(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("classroomId") Long classroomId,
            @RequestBody(required = false) BatchEnrollRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, classroom);
        if (request == null || request.studentIds() == null || request.studentIds().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาเลือกนักเรียนอย่างน้อย 1 คน");
        }
        List<Long> distinctIds = request.studentIds().stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (distinctIds.size() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "เพิ่มนักเรียนพร้อมกันได้ครั้งละไม่เกิน 500 คน");
        }
        List<UserAccount> students = userAccountRepository.findAllById(distinctIds);
        for (UserAccount student : students) {
            if (!"STUDENT".equalsIgnoreCase(student.getRole())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "เพิ่มเข้าห้องเรียนได้เฉพาะนักเรียนเท่านั้น");
            }
            authService.verifySameSchool(caller, student.getSchoolName());
            enrollIfNeeded(classroomId, student.getId());
        }
        return getClassroomRoster(authHeader, classroomId);
    }

    // 5b. เพิ่มนักเรียนยกห้องทีเดียวจากการวางรายชื่อหลายบรรทัดหรือไฟล์ CSV (รูปแบบ: "รหัส, ชื่อ" หรือ "ชื่อ")
    @PostMapping("/classrooms/{classroomId}/students/bulk")
    @Transactional
    public BulkEnrollResponse bulkAddStudentsToClassroom(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("classroomId") Long classroomId,
            @RequestBody(required = false) BulkEnrollRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, classroom);
        if (request == null || request.rawLines() == null || request.rawLines().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาวางรายชื่อนักเรียนอย่างน้อย 1 บรรทัด");
        }

        String defaultGrade = classroom.getGradeLevel() == null || classroom.getGradeLevel().isBlank()
                ? "ม.5" : classroom.getGradeLevel();
        String schoolName = classroom.getSchoolName() == null ? "" : classroom.getSchoolName();
        List<UserAccount> existingStudents = new ArrayList<>(listStudentsForSchool(schoolName));
        Set<Long> enrolledIds = classroomStudentRepository.findByClassroomIdOrderByEnrolledAtDesc(classroomId).stream()
                .map(ClassroomStudent::getStudentId)
                .collect(Collectors.toSet());

        int addedCount = 0;
        int skippedCount = 0;
        String[] lines = request.rawLines().split("\\r?\\n");
        if (lines.length > 200) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "นำเข้าได้ครั้งละไม่เกิน 200 คน");
        }

        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isBlank()) continue;
            // ข้ามบรรทัดหัวตาราง CSV
            String lower = line.toLowerCase();
            if (lower.startsWith("รหัส") || lower.startsWith("ชื่อ") || lower.startsWith("code") || lower.startsWith("name") || lower.startsWith("student")) {
                continue;
            }
            String[] cols = line.contains("\t") ? line.split("\\t") : line.split(",");
            String studentCode = "";
            String displayName;
            String interests = "";
            if (cols.length >= 2) {
                String c0 = cols[0].trim();
                String c1 = cols[1].trim();
                // ถ้าคอลัมน์แรกเป็นตัวเลข/รหัส ให้ใช้เป็น studentCode และคอลัมน์สองเป็นชื่อ
                if (c0.matches("^[A-Za-z0-9._-]{1,20}$")) {
                    studentCode = c0;
                    displayName = c1;
                    if (cols.length >= 3) interests = cols[2].trim();
                } else {
                    displayName = c0;
                    studentCode = c1;
                    if (cols.length >= 3) interests = cols[2].trim();
                }
            } else {
                displayName = cols[0].trim();
            }

            if (displayName.isBlank()) {
                skippedCount++;
                continue;
            }

            final String fCode = studentCode;
            final String fName = displayName;
            UserAccount matched = existingStudents.stream()
                    .filter(s -> (!fCode.isBlank() && fCode.equalsIgnoreCase(s.getStudentCode()))
                            || (fCode.isBlank() && fName.equalsIgnoreCase(s.getDisplayName())))
                    .findFirst()
                    .orElse(null);

            if (matched == null) {
                if (caller == null || !"ADMIN".equalsIgnoreCase(caller.getRole())) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                            "เฉพาะผู้ดูแลโรงเรียน (Admin) เท่านั้นที่สามารถเพิ่มบัญชีนักเรียนใหม่ได้ (ไม่พบชื่อ \"" + displayName + "\" ในระบบ)");
                }
                matched = authService.createPasswordlessStudent(displayName, studentCode, defaultGrade, interests, schoolName);
                existingStudents.add(matched);
            }
            if (enrolledIds.add(matched.getId())) {
                enrollIfNeeded(classroomId, matched.getId());
                addedCount++;
            } else {
                skippedCount++;
            }
        }

        ClassroomRosterResponse roster = getClassroomRoster(authHeader, classroomId);
        return new BulkEnrollResponse(classroomId, addedCount, skippedCount, roster.enrolledStudents(), roster.availableStudents());
    }

    // 6. นำนักเรียนออกจากห้องเรียนนี้
    @DeleteMapping("/classrooms/{classroomId}/students/{studentId}")
    @Transactional
    public ClassroomRosterResponse removeStudentFromClassroom(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("classroomId") Long classroomId,
            @PathVariable("studentId") Long studentId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, classroom);
        classroomStudentRepository.deleteByClassroomIdAndStudentId(classroomId, studentId);
        return getClassroomRoster(authHeader, classroomId);
    }

    // 6b. เปลี่ยน/รีเซ็ต PIN 5 หลักของนักเรียนที่อยู่ในห้องเรียนนี้
    @PutMapping("/classrooms/{classroomId}/students/{studentId}/pin")
    @Transactional
    public StudentItemView resetStudentPin(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("classroomId") Long classroomId,
            @PathVariable("studentId") Long studentId,
            @RequestBody(required = false) ResetStudentPinRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, classroom);

        UserAccount student = userAccountRepository.findById(studentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบบัญชีนักเรียน"));
        if (!"STUDENT".equalsIgnoreCase(student.getRole())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "เปลี่ยน PIN ได้เฉพาะบัญชีนักเรียนเท่านั้น");
        }
        if (!classroomStudentRepository.existsByClassroomIdAndStudentId(classroomId, studentId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบนักเรียนคนนี้ในห้องเรียน");
        }

        String rawCode = request == null ? null : request.studentCode();
        String cleanCode = rawCode == null ? "" : rawCode.trim();
        if (!cleanCode.matches("^\\d{5}$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอก PIN เป็นตัวเลข 5 หลัก (เช่น 65001)");
        }

        List<UserAccount> matches = userAccountRepository.findByRoleAndStudentCodeIgnoreCase("STUDENT", cleanCode);
        boolean duplicate = matches != null && matches.stream()
                .anyMatch(m -> !Objects.equals(m.getId(), studentId));
        if (duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "PIN " + cleanCode + " ถูกใช้งานแล้ว กรุณาใช้ PIN อื่น");
        }

        student.setStudentCode(cleanCode);
        UserAccount saved = userAccountRepository.save(student);
        return toViews(List.of(saved)).getFirst();
    }

    // 7. อนุมัติคำขอเข้าห้องเรียนของนักเรียน (เพิ่มนักเรียนเข้าห้องเรียนและเปลี่ยนสถานะคำขอเป็น APPROVED)
    @PostMapping("/classrooms/{classroomId}/join-requests/{requestId}/approve")
    @Transactional
    public ClassroomRosterResponse approveJoinRequest(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("classroomId") Long classroomId,
            @PathVariable("requestId") Long requestId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, classroom);

        ClassroomJoinRequest joinReq = joinRequestRepository.findById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบคำขอเข้าห้องเรียน"));
        if (!classroomId.equals(joinReq.getClassroomId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "คำขอนี้ไม่ได้อยู่ในห้องเรียนที่เลือก");
        }
        if (!"PENDING".equalsIgnoreCase(joinReq.getStatus())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "คำขอนี้ถูกดำเนินการไปแล้ว");
        }
        enrollIfNeeded(classroomId, joinReq.getStudentId());
        joinReq.setStatus("APPROVED");
        joinReq.setReviewedAt(LocalDateTime.now());
        joinRequestRepository.save(joinReq);
        return getClassroomRoster(authHeader, classroomId);
    }

    // 7b. อนุมัติคำขอเข้าห้องเรียนที่รออยู่ทั้งหมดในห้องนี้ทีเดียว (Accept All)
    @PostMapping("/classrooms/{classroomId}/join-requests/approve-all")
    @Transactional
    public ClassroomRosterResponse approveAllJoinRequests(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("classroomId") Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, classroom);

        List<ClassroomJoinRequest> pendingList = joinRequestRepository
                .findByClassroomIdAndStatusOrderByRequestedAtDesc(classroomId, "PENDING");
        LocalDateTime now = LocalDateTime.now();
        for (ClassroomJoinRequest joinReq : pendingList) {
            enrollIfNeeded(classroomId, joinReq.getStudentId());
            joinReq.setStatus("APPROVED");
            joinReq.setReviewedAt(now);
            joinRequestRepository.save(joinReq);
        }
        return getClassroomRoster(authHeader, classroomId);
    }

    // 8. ปฏิเสธคำขอเข้าห้องเรียนของนักเรียน
    @PostMapping("/classrooms/{classroomId}/join-requests/{requestId}/reject")
    @Transactional
    public ClassroomRosterResponse rejectJoinRequest(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("classroomId") Long classroomId,
            @PathVariable("requestId") Long requestId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        authService.verifyClassroomAccess(caller, classroom);

        ClassroomJoinRequest joinReq = joinRequestRepository.findById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบคำขอเข้าห้องเรียน"));
        if (!classroomId.equals(joinReq.getClassroomId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "คำขอนี้ไม่ได้อยู่ในห้องเรียนที่เลือก");
        }
        if (!"PENDING".equalsIgnoreCase(joinReq.getStatus())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "คำขอนี้ถูกดำเนินการไปแล้ว");
        }
        if (!"PENDING".equalsIgnoreCase(joinReq.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "คำขอนี้ได้รับการดำเนินการไปแล้ว");
        }
        joinReq.setStatus("REJECTED");
        joinReq.setReviewedAt(LocalDateTime.now());
        joinRequestRepository.save(joinReq);
        return getClassroomRoster(authHeader, classroomId);
    }

    private void enrollIfNeeded(Long classroomId, Long studentId) {
        if (!classroomStudentRepository.existsByClassroomIdAndStudentId(classroomId, studentId)) {
            ClassroomStudent link = new ClassroomStudent();
            link.setClassroomId(classroomId);
            link.setStudentId(studentId);
            classroomStudentRepository.save(link);
        }
        joinRequestRepository.findByClassroomIdAndStudentId(classroomId, studentId).ifPresent(req -> {
            if ("PENDING".equalsIgnoreCase(req.getStatus())) {
                req.setStatus("APPROVED");
                req.setReviewedAt(LocalDateTime.now());
                joinRequestRepository.save(req);
            }
        });
    }

    // ระบบโรงเรียนเดียว: คืนรายชื่อนักเรียนทั้งหมดในระบบ (รวมเด็กที่สมัครเองด้วย PIN)
    private List<UserAccount> listStudentsForSchool(String schoolName) {
        return userAccountRepository.findByRoleOrderByDisplayNameAsc("STUDENT");
    }

    private Map<Long, List<Long>> buildEnrollmentsMap(List<UserAccount> students) {
        List<Long> ids = students.stream().map(UserAccount::getId).toList();
        if (ids.isEmpty()) return Map.of();
        return classroomStudentRepository.findByStudentIdIn(ids).stream()
                .collect(Collectors.groupingBy(
                        ClassroomStudent::getStudentId,
                        Collectors.mapping(ClassroomStudent::getClassroomId, Collectors.toList())
                ));
    }

    private Map<Long, String> buildRoomNameMap(Map<Long, List<Long>> enrollmentsByStudent) {
        Set<Long> allClassroomIds = enrollmentsByStudent.values().stream()
                .flatMap(List::stream)
                .collect(Collectors.toSet());
        if (allClassroomIds.isEmpty()) return Map.of();
        Map<Long, String> map = new HashMap<>();
        for (Classroom room : classroomRepository.findAllById(allClassroomIds)) {
            if (room.getRoomName() != null && !room.getRoomName().isBlank()) {
                map.put(room.getId(), room.getRoomName().trim());
            }
        }
        return map;
    }

    private List<StudentItemView> toViews(List<UserAccount> students) {
        Map<Long, List<Long>> enrollments = buildEnrollmentsMap(students);
        Map<Long, String> roomNameByClassroomId = buildRoomNameMap(enrollments);
        return students.stream().map(s -> toView(s, enrollments, roomNameByClassroomId)).toList();
    }

    private StudentItemView toView(UserAccount student,
                                   Map<Long, List<Long>> enrollmentsByStudent,
                                   Map<Long, String> roomNameByClassroomId) {
        List<Long> classroomIds = enrollmentsByStudent.getOrDefault(student.getId(), List.of());
        List<String> roomNames = classroomIds.stream()
                .map(roomNameByClassroomId::get)
                .filter(name -> name != null && !name.isBlank())
                .distinct()
                .sorted()
                .toList();
        return new StudentItemView(
                student.getId(),
                student.getUsername(),
                student.getDisplayName(),
                student.getStudentCode() == null ? "" : student.getStudentCode(),
                student.getGradeLevel() == null ? "" : student.getGradeLevel(),
                student.getInterests() == null ? "" : student.getInterests(),
                student.getAvatarData() == null ? "" : student.getAvatarData(),
                student.isPasswordless(),
                classroomIds,
                roomNames
        );
    }

    public record CreateStudentRequest(String displayName, String studentCode, String gradeLevel, String interests, Long classroomId) {}
    public record EnrollStudentRequest(Long studentId, String displayName, String studentCode, String gradeLevel, String interests) {}
    public record BatchEnrollRequest(List<Long> studentIds) {}
    public record ResetStudentPinRequest(String studentCode) {}
    public record StudentItemView(Long id, String username, String displayName, String studentCode,
                                  String gradeLevel, String interests, String avatarData, boolean passwordless,
                                  List<Long> classroomIds, List<String> roomNames) {}
    public record JoinRequestItemView(Long id, Long classroomId, Long studentId, String studentName,
                                      String studentCode, String gradeLevel, String status, String requestedAt) {}
    public record ClassroomRosterResponse(Long classroomId, List<StudentItemView> enrolledStudents,
                                          List<StudentItemView> availableStudents,
                                          List<JoinRequestItemView> pendingRequests) {}
    public record BulkEnrollRequest(String rawLines) {}
    public record BulkEnrollResponse(Long classroomId, int addedCount, int skippedCount,
                                     List<StudentItemView> enrolledStudents, List<StudentItemView> availableStudents) {}
}
