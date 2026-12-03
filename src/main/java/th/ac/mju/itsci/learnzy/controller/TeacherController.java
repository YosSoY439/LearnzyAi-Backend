package th.ac.mju.itsci.learnzy.controller;

import jakarta.persistence.EntityManager;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.*;
import th.ac.mju.itsci.learnzy.repository.*;
import th.ac.mju.itsci.learnzy.service.AuthService;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/teacher")
public class TeacherController {

    private final ClassroomRepository classroomRepository;
    private final FaqCacheEntryRepository faqCacheRepository;
    private final UserAccountRepository userAccountRepository;
    private final EntityManager entityManager;
    private final AuthService authService;

    public TeacherController(
            ClassroomRepository classroomRepository,
            FaqCacheEntryRepository faqCacheRepository,
            UserAccountRepository userAccountRepository,
            EntityManager entityManager,
            AuthService authService) {
        this.classroomRepository = classroomRepository;
        this.faqCacheRepository = faqCacheRepository;
        this.userAccountRepository = userAccountRepository;
        this.entityManager = entityManager;
        this.authService = authService;
    }

    // 0. ดึงรายชื่อครูที่มีบัญชีอยู่ในโรงเรียน (ใช้เลือกครูประจำวิชาตอนเพิ่ม/แก้ไขรายวิชา)
    @GetMapping("/school-teachers")
    public List<Map<String, Object>> listSchoolTeachers(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        String callerSchool = caller != null && caller.getSchoolName() != null
                ? caller.getSchoolName().trim() : "";
        return userAccountRepository.findByRoleOrderByDisplayNameAsc("TEACHER").stream()
                .filter(t -> callerSchool.isBlank()
                        || t.getSchoolName() == null || t.getSchoolName().isBlank()
                        || t.getSchoolName().trim().equalsIgnoreCase(callerSchool))
                .map(t -> Map.<String, Object>of(
                        "id", t.getId(),
                        "username", t.getUsername(),
                        "displayName", t.getDisplayName(),
                        "schoolName", t.getSchoolName() == null ? "" : t.getSchoolName()
                ))
                .toList();
    }

    // 1. สร้างห้องเรียนและตั้งค่า Persona ของครู (สร้างรหัสเข้าห้อง 6 หลักอัตโนมัติ + ป้องกัน Mass Assignment)
    @PostMapping("/classrooms")
    public Classroom createClassroom(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody Classroom classroom) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        if (classroom == null
                || classroom.getSubjectName() == null || classroom.getSubjectName().isBlank()
                || classroom.getPersonaTone() == null || classroom.getPersonaTone().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "ต้องระบุ subjectName และ personaTone");
        }
        if (classroom.getScaffoldingLevel() < 1 || classroom.getScaffoldingLevel() > 3) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "scaffoldingLevel ต้องอยู่ระหว่าง 1 ถึง 3");
        }

        // Copy only whitelisted fields into a fresh entity so client-supplied id/joinCode cannot overwrite other rooms.
        Classroom fresh = new Classroom();
        fresh.setSubjectName(classroom.getSubjectName().trim());
        fresh.setPersonaTone(classroom.getPersonaTone().trim());
        fresh.setScaffoldingLevel(classroom.getScaffoldingLevel());
        fresh.setCustomRules(classroom.getCustomRules());
        fresh.setGradeLevel(classroom.getGradeLevel());
        fresh.setRoomName(classroom.getRoomName());
        fresh.setSchoolSubjects(classroom.getSchoolSubjects());
        fresh.setTeacherBio(classroom.getTeacherBio());
        fresh.setTeacherAvatarData(authService.validateAvatarData(classroom.getTeacherAvatarData()));
        fresh.setSchoolScope(classroom.getSchoolScope());
        fresh.setLessonScope(classroom.getLessonScope());
        fresh.setLearningObjectives(classroom.getLearningObjectives());
        fresh.setCurriculumReference(classroom.getCurriculumReference());
        fresh.setCoreProblemSet(classroom.getCoreProblemSet() == null ? null : classroom.getCoreProblemSet().trim());
        fresh.setLocked(classroom.rawLocked() == null ? Boolean.TRUE : classroom.rawLocked());

        boolean isAdmin = "ADMIN".equalsIgnoreCase(caller.getRole());
        UserAccount assignedTeacher = isAdmin
                ? resolveAssignedTeacher(caller, classroom.getOwnerTeacherId(), classroom.getTeacherName())
                : caller;
        fresh.setOwnerTeacherId(assignedTeacher.getId());
        fresh.setTeacherName(assignedTeacher.getDisplayName());

        String callerSchool = caller.getSchoolName() == null ? "" : caller.getSchoolName().trim();
        if (!callerSchool.isBlank()) {
            fresh.setSchoolName(callerSchool);
        } else if (isAdmin && classroom.getSchoolName() != null && !classroom.getSchoolName().isBlank()) {
            fresh.setSchoolName(classroom.getSchoolName().trim());
        } else if (assignedTeacher.getSchoolName() != null && !assignedTeacher.getSchoolName().isBlank()) {
            fresh.setSchoolName(assignedTeacher.getSchoolName().trim());
        }
        fresh.setJoinCode(generateUniqueJoinCode());
        return classroomRepository.save(fresh);
    }

    private UserAccount resolveAssignedTeacher(UserAccount caller, Long requestedTeacherId, String requestedTeacherName) {
        String callerSchool = caller != null && caller.getSchoolName() != null
                ? caller.getSchoolName().trim() : "";

        if (requestedTeacherId != null) {
            UserAccount found = userAccountRepository.findById(requestedTeacherId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "ไม่พบครูที่เลือกในระบบโรงเรียน"));
            if (!"TEACHER".equalsIgnoreCase(found.getRole())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "บัญชีที่เลือกไม่ใช่ครูผู้สอน");
            }
            if (!callerSchool.isBlank() && found.getSchoolName() != null && !found.getSchoolName().isBlank()
                    && !found.getSchoolName().trim().equalsIgnoreCase(callerSchool)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "เลือกได้เฉพาะครูที่มีอยู่ในโรงเรียนเดียวกันเท่านั้น");
            }
            return found;
        }

        if (requestedTeacherName != null && !requestedTeacherName.isBlank()) {
            String trimmed = requestedTeacherName.trim();
            UserAccount matchedByName = userAccountRepository.findByRoleOrderByDisplayNameAsc("TEACHER").stream()
                    .filter(t -> callerSchool.isBlank()
                            || t.getSchoolName() == null || t.getSchoolName().isBlank()
                            || t.getSchoolName().trim().equalsIgnoreCase(callerSchool))
                    .filter(t -> trimmed.equalsIgnoreCase(t.getDisplayName().trim())
                            || trimmed.equalsIgnoreCase(t.getUsername().trim()))
                    .findFirst()
                    .orElse(null);
            if (matchedByName != null) {
                return matchedByName;
            }
            if (caller != null && "ADMIN".equalsIgnoreCase(caller.getRole())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาเลือกครูประจำวิชาที่มีบัญชีอยู่ในโรงเรียนเท่านั้น");
            }
        }

        if (caller != null && "TEACHER".equalsIgnoreCase(caller.getRole())) {
            return caller;
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาเลือกครูประจำวิชาที่มีอยู่ในโรงเรียน");
    }

    @PutMapping("/classrooms/{classroomId}")
    @Transactional
    public Classroom updateClassroom(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("classroomId") Long classroomId,
            @RequestBody(required = false) Classroom classroomRequest) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = requireClassroom(classroomId);
        authService.verifyClassroomAccess(caller, classroom);
        if (classroomRequest == null
                || classroomRequest.getSubjectName() == null || classroomRequest.getSubjectName().isBlank()
                || classroomRequest.getPersonaTone() == null || classroomRequest.getPersonaTone().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "ต้องระบุ subjectName และ personaTone");
        }
        if (classroomRequest.getScaffoldingLevel() < 1 || classroomRequest.getScaffoldingLevel() > 3) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "scaffoldingLevel ต้องอยู่ระหว่าง 1 ถึง 3");
        }
        classroom.setSubjectName(classroomRequest.getSubjectName().trim());
        classroom.setPersonaTone(classroomRequest.getPersonaTone().trim());
        classroom.setScaffoldingLevel(classroomRequest.getScaffoldingLevel());
        classroom.setCustomRules(classroomRequest.getCustomRules());
        if ("ADMIN".equalsIgnoreCase(caller.getRole()) && classroomRequest.getSchoolName() != null && !classroomRequest.getSchoolName().isBlank()) {
            classroom.setSchoolName(classroomRequest.getSchoolName().trim());
        }
        classroom.setGradeLevel(classroomRequest.getGradeLevel());
        classroom.setRoomName(classroomRequest.getRoomName());
        classroom.setSchoolSubjects(classroomRequest.getSchoolSubjects());
        classroom.setTeacherName(classroomRequest.getTeacherName());
        classroom.setTeacherBio(classroomRequest.getTeacherBio());
        classroom.setTeacherAvatarData(authService.validateAvatarData(classroomRequest.getTeacherAvatarData()));
        classroom.setSchoolScope(classroomRequest.getSchoolScope());
        classroom.setLessonScope(classroomRequest.getLessonScope());
        classroom.setLearningObjectives(classroomRequest.getLearningObjectives());
        classroom.setCurriculumReference(classroomRequest.getCurriculumReference());
        if (classroomRequest.getCoreProblemSet() != null) {
            classroom.setCoreProblemSet(classroomRequest.getCoreProblemSet().trim());
        }
        if (classroomRequest.rawLocked() != null) {
            classroom.setLocked(classroomRequest.rawLocked());
        }
        Classroom saved = classroomRepository.save(classroom);
        faqCacheRepository.deleteByClassroomId(classroomId);
        return saved;
    }

    @PutMapping("/classrooms/{classroomId}/scaffolding")
    @Transactional
    public Map<String, Object> updateScaffoldingLevel(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("classroomId") Long classroomId,
            @RequestBody(required = false) ScaffoldingRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = requireClassroom(classroomId);
        authService.verifyClassroomAccess(caller, classroom);
        if (request == null || request.scaffoldingLevel() < 1 || request.scaffoldingLevel() > 3) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ระดับการให้คำใบ้ต้องอยู่ระหว่าง 1 ถึง 3");
        }
        classroom.setScaffoldingLevel(request.scaffoldingLevel());
        if (request.customRules() != null) {
            classroom.setCustomRules(request.customRules().trim());
        }
        if (request.coreProblemSet() != null) {
            classroom.setCoreProblemSet(request.coreProblemSet().trim());
        }
        classroomRepository.save(classroom);
        faqCacheRepository.deleteByClassroomId(classroomId);
        return Map.of(
                "classroomId", classroom.getId(),
                "scaffoldingLevel", classroom.getScaffoldingLevel(),
                "customRules", classroom.getCustomRules() == null ? "" : classroom.getCustomRules(),
                "coreProblemSet", classroom.getCoreProblemSet() == null ? "" : classroom.getCoreProblemSet()
        );
    }

    // 1b. สลับสถานะล็อก/ปลดล็อกห้องเรียน (ล็อก = ต้องอนุมัติ, ปลดล็อก = ใครก็ได้ที่มีบัญชีเข้าเรียนได้ทันที)
    @PutMapping("/classrooms/{classroomId}/lock")
    @Transactional
    public Map<String, Object> updateClassroomLock(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("classroomId") Long classroomId,
            @RequestBody(required = false) LockClassroomRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = requireClassroom(classroomId);
        authService.verifyClassroomAccess(caller, classroom);
        boolean nextLocked = request == null || request.locked() == null ? !classroom.isLocked() : request.locked();
        classroom.setLocked(nextLocked);
        classroomRepository.save(classroom);
        return Map.of(
                "classroomId", classroom.getId(),
                "locked", classroom.isLocked()
        );
    }

    // 2. ดึงรายชื่อห้องเรียน (ครูเห็นเฉพาะห้องของตนเอง, ADMIN เห็นเฉพาะห้องในโรงเรียนเดียวกัน)
    @GetMapping("/classrooms")
    @Transactional
    public List<Classroom> getAllClassrooms(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        UserAccount user = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        List<Classroom> rooms;
        if ("TEACHER".equalsIgnoreCase(user.getRole())) {
            rooms = classroomRepository.findByOwnerTeacherIdOrderByIdAsc(user.getId());
        } else {
            String school = user.getSchoolName() == null ? "" : user.getSchoolName().trim();
            rooms = school.isBlank()
                    ? classroomRepository.findAll().stream().sorted(java.util.Comparator.comparing(Classroom::getId)).toList()
                    : classroomRepository.findBySchoolNameIgnoreCaseOrderByIdAsc(school);
        }
        boolean updated = false;
        for (Classroom room : rooms) {
            if (room.getJoinCode() == null || room.getJoinCode().isBlank()) {
                room.setJoinCode(generateUniqueJoinCode());
                updated = true;
            }
        }
        if (updated) classroomRepository.saveAll(rooms);
        return rooms;
    }

    private String generateUniqueJoinCode() {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        java.security.SecureRandom random = new java.security.SecureRandom();
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder code = new StringBuilder(6);
            for (int i = 0; i < 6; i++) {
                code.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            String candidate = code.toString();
            if (!classroomRepository.existsByJoinCodeIgnoreCase(candidate)) {
                return candidate;
            }
        }
        return "LZ" + Long.toString(System.currentTimeMillis() % 10000, 36).toUpperCase();
    }

    @DeleteMapping("/classrooms/{classroomId}")
    @Transactional
    public Map<String, Object> deleteClassroom(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("classroomId") Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = requireClassroom(classroomId);
        authService.verifyClassroomAccess(caller, classroom);

        // 1. ล้างตารางลูกของระบบปัจจุบันตามลำดับ FK จากล่างขึ้นบน
        entityManager.createNativeQuery(
                "DELETE smr FROM student_material_requests smr "
                        + "JOIN course_documents cd ON smr.document_id = cd.id "
                        + "WHERE cd.classroom_id = :cid "
                        + "OR cd.persona_id IN (SELECT id FROM ai_personas WHERE classroom_id = :cid)")
                .setParameter("cid", classroomId)
                .executeUpdate();

        entityManager.createNativeQuery(
                "DELETE FROM course_materials WHERE classroom_id = :cid "
                        + "OR persona_id IN (SELECT id FROM ai_personas WHERE classroom_id = :cid)")
                .setParameter("cid", classroomId)
                .executeUpdate();

        entityManager.createNativeQuery(
                "DELETE FROM course_documents WHERE classroom_id = :cid "
                        + "OR persona_id IN (SELECT id FROM ai_personas WHERE classroom_id = :cid)")
                .setParameter("cid", classroomId)
                .executeUpdate();

        entityManager.createNativeQuery("DELETE FROM ai_personas WHERE classroom_id = :cid")
                .setParameter("cid", classroomId)
                .executeUpdate();

        entityManager.createNativeQuery("DELETE FROM classroom_join_requests WHERE classroom_id = :cid")
                .setParameter("cid", classroomId)
                .executeUpdate();

        entityManager.createNativeQuery("DELETE FROM classroom_students WHERE classroom_id = :cid")
                .setParameter("cid", classroomId)
                .executeUpdate();

        entityManager.createNativeQuery("DELETE FROM faq_cache_entries WHERE classroom_id = :cid")
                .setParameter("cid", classroomId)
                .executeUpdate();

        entityManager.createNativeQuery("DELETE FROM student_activity WHERE classroom_id = :cid")
                .setParameter("cid", classroomId)
                .executeUpdate();

        entityManager.createNativeQuery("DELETE FROM student_goal_items WHERE classroom_id = :cid")
                .setParameter("cid", classroomId)
                .executeUpdate();

        entityManager.createNativeQuery("DELETE FROM teacher_messages WHERE classroom_id = :cid")
                .setParameter("cid", classroomId)
                .executeUpdate();

        entityManager.createNativeQuery("DELETE FROM tutor_chat_messages WHERE classroom_id = :cid")
                .setParameter("cid", classroomId)
                .executeUpdate();

        // 2. ลบห้องเรียนจริง
        entityManager.createNativeQuery("DELETE FROM classrooms WHERE id = :cid")
                .setParameter("cid", classroomId)
                .executeUpdate();
        entityManager.flush();
        entityManager.clear();

        return Map.of("deleted", true, "classroomId", classroomId);
    }

    private Classroom requireClassroom(Long classroomId) {
        return classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
    }

    public record ScaffoldingRequest(int scaffoldingLevel, String customRules, String coreProblemSet) {
        public ScaffoldingRequest(int scaffoldingLevel, String customRules) {
            this(scaffoldingLevel, customRules, null);
        }
    }

    public record LockClassroomRequest(Boolean locked) {}
}
