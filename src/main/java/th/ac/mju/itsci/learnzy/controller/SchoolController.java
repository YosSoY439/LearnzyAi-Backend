package th.ac.mju.itsci.learnzy.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.AssignmentSubmission;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.MaterialLicense;
import th.ac.mju.itsci.learnzy.entity.StudentActivity;
import th.ac.mju.itsci.learnzy.entity.StudentGoalItem;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.AssignmentSubmissionRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.DailyQuotaUsageRepository;
import th.ac.mju.itsci.learnzy.repository.FaqCacheEntryRepository;
import th.ac.mju.itsci.learnzy.repository.MaterialLicenseRepository;
import th.ac.mju.itsci.learnzy.repository.StudentActivityRepository;
import th.ac.mju.itsci.learnzy.repository.StudentGoalItemRepository;
import th.ac.mju.itsci.learnzy.repository.StudentMaterialRequestRepository;
import th.ac.mju.itsci.learnzy.repository.TeacherMessageRepository;
import th.ac.mju.itsci.learnzy.repository.TutorChatMessageRepository;
import th.ac.mju.itsci.learnzy.repository.UserAccountRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/teacher/school")
public class SchoolController {
    private final ClassroomRepository classroomRepository;
    private final FaqCacheEntryRepository faqCacheRepository;
    private final UserAccountRepository userAccountRepository;
    private final TutorChatMessageRepository chatMessageRepository;
    private final TeacherMessageRepository teacherMessageRepository;
    private final StudentActivityRepository activityRepository;
    private final StudentGoalItemRepository goalItemRepository;
    private final StudentMaterialRequestRepository materialRequestRepository;
    private final AuthService authService;
    private final AssignmentSubmissionRepository assignmentSubmissionRepository;
    private final DailyQuotaUsageRepository dailyQuotaUsageRepository;
    private final MaterialLicenseRepository materialLicenseRepository;

    @Autowired
    public SchoolController(ClassroomRepository classroomRepository,
                            FaqCacheEntryRepository faqCacheRepository,
                            UserAccountRepository userAccountRepository,
                            TutorChatMessageRepository chatMessageRepository,
                            TeacherMessageRepository teacherMessageRepository,
                            StudentActivityRepository activityRepository,
                            StudentGoalItemRepository goalItemRepository,
                            StudentMaterialRequestRepository materialRequestRepository,
                            AuthService authService,
                            AssignmentSubmissionRepository assignmentSubmissionRepository,
                            DailyQuotaUsageRepository dailyQuotaUsageRepository,
                            MaterialLicenseRepository materialLicenseRepository) {
        this.classroomRepository = classroomRepository;
        this.faqCacheRepository = faqCacheRepository;
        this.userAccountRepository = userAccountRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.teacherMessageRepository = teacherMessageRepository;
        this.activityRepository = activityRepository;
        this.goalItemRepository = goalItemRepository;
        this.materialRequestRepository = materialRequestRepository;
        this.authService = authService;
        this.assignmentSubmissionRepository = assignmentSubmissionRepository;
        this.dailyQuotaUsageRepository = dailyQuotaUsageRepository;
        this.materialLicenseRepository = materialLicenseRepository;
    }

    public SchoolController(ClassroomRepository classroomRepository,
                            FaqCacheEntryRepository faqCacheRepository,
                            UserAccountRepository userAccountRepository,
                            TutorChatMessageRepository chatMessageRepository,
                            TeacherMessageRepository teacherMessageRepository,
                            StudentActivityRepository activityRepository,
                            StudentGoalItemRepository goalItemRepository,
                            StudentMaterialRequestRepository materialRequestRepository,
                            AuthService authService) {
        this(classroomRepository, faqCacheRepository, userAccountRepository, chatMessageRepository,
                teacherMessageRepository, activityRepository, goalItemRepository,
                materialRequestRepository, authService, null, null, null);
    }

    @GetMapping
    public SchoolConfig get(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId", required = false) Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom room = resolveScopedClassroom(caller, classroomId);
        if (room == null) return new SchoolConfig(null, "", "", "", "ม.5", "", "", "",
                "ครูประจำวิชา", "", "", "", "", "", "", "", 2, null);
        authService.verifyClassroomAccess(caller, room);
        return toConfig(room);
    }

    @PutMapping
    @Transactional
    public SchoolConfig save(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId", required = false) Long classroomId,
            @RequestBody(required = false) SchoolConfig request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        if (request == null || blank(request.subjectName()) || (request.ownerTeacherId() == null && blank(request.teacherName()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุรายวิชาและเลือกครูประจำวิชา");
        }
        if (length(request.schoolName(), 160) || length(request.subjectName(), 120)
                || length(request.schoolSubjects(), 2_000) || length(request.gradeLevel(), 40)
                || length(request.roomName(), 80) || length(request.teacherName(), 120)
                || length(request.teacherBio(), 2_000) || length(request.teacherAvatarData(), 450_000)
                || length(request.schoolScope(), 2_000) || length(request.lessonScope(), 4_000)
                || length(request.learningObjectives(), 4_000) || length(request.curriculumReference(), 100_000)
                || length(request.coreProblemSet(), 8_000) || length(request.customRules(), 8_000)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ข้อมูลบางช่องยาวเกินกำหนด");
        }
        String validatedAvatar = authService.validateAvatarData(request.teacherAvatarData());

        Classroom room = classroomId == null
                ? resolveScopedClassroom(caller, null)
                : classroomRepository.findById(classroomId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        if (room == null) {
            room = new Classroom();
            room.setPersonaTone("เป็นกันเอง ชวนคิด และให้กำลังใจ");
            room.setScaffoldingLevel(2);
            room.setSchoolName(clean(caller.getSchoolName()));
            if ("TEACHER".equalsIgnoreCase(caller.getRole())) {
                room.setOwnerTeacherId(caller.getId());
            }
        } else {
            authService.verifyClassroomAccess(caller, room);
        }

        boolean isAdmin = "ADMIN".equalsIgnoreCase(caller.getRole());
        if (isAdmin && !blank(request.schoolName())) {
            String nextSchool = clean(request.schoolName());
            String currentSchool = clean(caller.getSchoolName());
            if (!nextSchool.equals(currentSchool)) {
                classroomRepository.updateAllSchoolName(nextSchool);
                userAccountRepository.updateAllSchoolName(nextSchool);
                caller.setSchoolName(nextSchool);
            }
            room.setSchoolName(nextSchool);
        } else if (blank(room.getSchoolName())) {
            room.setSchoolName(clean(caller.getSchoolName()));
        }
        room.setSubjectName(request.subjectName().trim());
        room.setSchoolSubjects(clean(request.schoolSubjects()));
        room.setGradeLevel(clean(request.gradeLevel()));
        room.setRoomName(clean(request.roomName()));
        if (isAdmin && request.ownerTeacherId() != null) {
            UserAccount assigned = userAccountRepository.findById(request.ownerTeacherId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "ไม่พบครูที่เลือกในโรงเรียน"));
            if (!"TEACHER".equalsIgnoreCase(assigned.getRole())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "เลือกได้เฉพาะบัญชีครูผู้สอนเท่านั้น");
            }
            authService.verifySameSchool(caller, assigned.getSchoolName());
            room.setOwnerTeacherId(assigned.getId());
            room.setTeacherName(assigned.getDisplayName());
        } else if (isAdmin && !blank(request.teacherName())) {
            room.setTeacherName(request.teacherName().trim());
        }
        room.setTeacherBio(clean(request.teacherBio()));
        room.setTeacherAvatarData(validatedAvatar);
        room.setSchoolScope(clean(request.schoolScope()));
        room.setLessonScope(clean(request.lessonScope()));
        room.setLearningObjectives(clean(request.learningObjectives()));
        room.setCurriculumReference(clean(request.curriculumReference()));
        if (request.coreProblemSet() != null) {
            room.setCoreProblemSet(clean(request.coreProblemSet()));
        }
        if (request.customRules() != null) {
            room.setCustomRules(clean(request.customRules()));
        }
        if (request.scaffoldingLevel() != null) {
            int level = request.scaffoldingLevel();
            if (level < 1 || level > 3) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "scaffoldingLevel ต้องอยู่ระหว่าง 1 ถึง 3");
            }
            room.setScaffoldingLevel(level);
        }
        Classroom saved = classroomRepository.save(room);
        faqCacheRepository.deleteByClassroomId(saved.getId());
        return toConfig(saved);
    }

    private Classroom resolveScopedClassroom(UserAccount caller, Long classroomId) {
        if (classroomId != null) {
            return classroomRepository.findById(classroomId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        }
        if ("TEACHER".equalsIgnoreCase(caller.getRole())) {
            return classroomRepository.findByOwnerTeacherIdOrderByIdAsc(caller.getId()).stream().findFirst().orElse(null);
        }
        return classroomRepository.findFirstByOrderByIdAsc().orElse(null);
    }

    @GetMapping("/curriculum-presets")
    public List<Map<String, String>> curriculumPresets() {
        return List.of(
                Map.of(
                        "key", "math-m5",
                        "title", "คณิตศาสตร์ ม.5 (หลักสูตรแกนกลางฯ 2551 ปรับปรุง 2560)",
                        "subjectName", "คณิตศาสตร์",
                        "gradeLevel", "ม.5",
                        "lessonScope", "เลขยกกำลัง, ฟังก์ชันเอกซ์โพเนนเชียลและลอการิทึม, ฟังก์ชันตรีโกณมิติ, ลำดับและอนุกรม",
                        "learningObjectives", "เข้าใจความหมายและสมบัติของฟังก์ชัน เลขยกกำลัง ตรีโกณมิติ และลำดับอนุกรม พร้อมประยุกต์แก้ปัญหาอย่างเป็นขั้นตอน",
                        "curriculumReference", "สาระที่ 1 จำนวนและพีชคณิต มาตรฐาน ค 1.1 เข้าใจความหลากหลายของการแสดงจำนวน ระบบจำนวน การดำเนินการของจำนวน ผลที่เกิดขึ้นจากการดำเนินการ สมบัติของการดำเนินการ และนำไปใช้ (ค 1.1 ม.5/1 เข้าใจความหมายและใช้สมบัติเกี่ยวกับการบวก การคูณ การเท่ากัน และการไม่เท่ากันของจำนวนจริงในรูปกรณฑ์และเลขยกกำลัง; ค 1.2 ม.5/1 ใช้ฟังก์ชันและกราฟของฟังก์ชันอธิบายสถานการณ์ที่กำหนด; ค 1.2 ม.5/2 เข้าใจและนำความรู้เกี่ยวกับลำดับและอนุกรมไปใช้)",
                        "coreProblemSet", "1. หาผลบวก 10 พจน์แรกของลำดับเลขคณิตที่มีพจน์แรกเท่ากับ 4 และผลต่างร่วมเท่ากับ 3\n2. แก้สมการเอกซ์โพเนนเชียล 2^(x+1) = 32 พร้อมอธิบายขั้นตอนการใช้สมบัติเลขยกกำลัง"
                ),
                Map.of(
                        "key", "math-m3",
                        "title", "คณิตศาสตร์ ม.3 (หลักสูตรแกนกลางฯ)",
                        "subjectName", "คณิตศาสตร์",
                        "gradeLevel", "ม.3",
                        "lessonScope", "อสมการเชิงเส้นตัวแปรเดียว, สมการกำลังสองตัวแปรเดียว, ระบบสมการเชิงเส้นสองตัวแปร, ความน่าจะเป็น, สถิติ",
                        "learningObjectives", "วิเคราะห์และแก้สมการ อสมการ และประยุกต์สถิติและความน่าจะเป็นในการตัดสินใจอย่างมีเหตุผล",
                        "curriculumReference", "มาตรฐาน ค 1.3 ม.3/1 เข้าใจและใช้สมบัติของการไม่เท่ากันเพื่อวิเคราะห์และแก้ปัญหาโดยใช้อสมการเชิงเส้นตัวแปรเดียว; ค 1.3 ม.3/2 ประยุกต์ใช้สมการกำลังสองตัวแปรเดียวในการแก้ปัญหาคณิตศาสตร์; ค 3.1 ม.3/1 เข้าใจและใช้ความรู้ทางสถิติในการนำเสนอและวิเคราะห์ข้อมูล; ค 3.2 ม.3/1 เข้าใจเกี่ยวกับการทดลองสุ่มและนำผลที่ได้ไปหาความน่าจะเป็นของเหตุการณ์",
                        "coreProblemSet", "1. แก้สมการกำลังสอง x² - 5x + 6 = 0 โดยวิธีแยกตัวประกอบและตรวจสอบคำตอบ\n2. กล่องใบหนึ่งมีลูกบอลสีแดง 3 ลูก สีน้ำเงิน 5 ลูก สุ่มหยิบ 1 ลูก จงหาความน่าจะเป็นที่จะได้ลูกบอลสีแดง"
                ),
                Map.of(
                        "key", "sci-m4-6",
                        "title", "วิทยาศาสตร์กายภาพ / ฟิสิกส์ ม.ปลาย (หลักสูตรแกนกลางฯ)",
                        "subjectName", "วิทยาศาสตร์",
                        "gradeLevel", "ม.5",
                        "lessonScope", "การเคลื่อนที่และแรง, งานและพลังงาน, คลื่นและเสียง, ไฟฟ้าและแม่เหล็ก",
                        "learningObjectives", "อธิบายปรากฏการณ์ทางฟิสิกส์โดยใช้กฎการเคลื่อนที่ พลังงาน และคลื่น พร้อมคำนวณและให้เหตุผลเชิงวิทยาศาสตร์",
                        "curriculumReference", "สาระที่ 2 วิทยาศาสตร์กายภาพ มาตรฐาน ว 2.2 เข้าใจธรรมชาติของแรงในชีวิตประจำวัน ผลของแรงที่กระทำต่อวัตถุ ลักษณะการเคลื่อนที่แบบต่าง ๆ ของวัตถุ รวมทั้งนำความรู้ไปใช้ประโยชน์; มาตรฐาน ว 2.3 เข้าใจความหมายของพลังงาน การเปลี่ยนแปลงและการถ่ายโอนพลังงาน ปฏิสัมพันธ์ระหว่างสสารและพลังงาน",
                        "coreProblemSet", "1. วัตถุมวล 10 กิโลกรัมวางบนพื้นราบที่มีสัมประสิทธิ์ความเสียดทานสถิต 0.4 และจลน์ 0.25 จงหาแรงเสียดทานสถิตสูงสุด (g = 10 m/s²)\n2. ออกแรง 50 นิวตัน ดึงวัตถุมวล 10 กิโลกรัมบนพื้นฝืดที่มีแรงเสียดทานจลน์ 20 นิวตัน จงหาความเร่งของวัตถุ"
                ),
                Map.of(
                        "key", "chem-m4-6",
                        "title", "เคมี ม.ปลาย (หลักสูตรแกนกลางฯ 2551 ปรับปรุง 2560)",
                        "subjectName", "เคมี",
                        "gradeLevel", "ม.5",
                        "lessonScope", "ปริมาณสารสัมพันธ์, แก๊สและสมบัติของแก๊ส, อัตราการเกิดปฏิกิริยาเคมี, สมดุลเคมี, กรด-เบส",
                        "learningObjectives", "คำนวณความเข้มข้นของสารละลาย ปริมาณสารสัมพันธ์ และวิเคราะห์ปัจจัยที่มีผลต่ออัตราการเกิดปฏิกิริยาและสมดุลเคมี",
                        "curriculumReference", "สาระเคมี มาตรฐาน ว 2.1 เข้าใจสมบัติของสสาร องค์ประกอบของสสาร ความสัมพันธ์ระหว่างสมบัติของสสารกับโครงสร้างและแรงยึดเหนี่ยวระหว่างอนุภาค หลักและธรรมชาติของการเปลี่ยนแปลงสถานะของสสาร การเกิดสารละลาย และการเกิดปฏิกิริยาเคมี",
                        "coreProblemSet", "1. คำนวณจำนวนโมลของน้ำ (H₂O) ที่มีมวล 36 กรัม (กำหนดมวลโมเลกุล H = 1, O = 16)\n2. อธิบายผลของการเพิ่มอุณหภูมิต่ออัตราการเกิดปฏิกิริยาเคมีโดยใช้ทฤษฎีการชน"
                ),
                Map.of(
                        "key", "computing-m4-6",
                        "title", "วิทยาการคำนวณ ม.ปลาย (หลักสูตรแกนกลางฯ)",
                        "subjectName", "วิทยาการคำนวณ",
                        "gradeLevel", "ม.5",
                        "lessonScope", "แนวคิดเชิงคำนวณ, การออกแบบอัลกอริทึม, วิทยาการข้อมูล, การใช้เทคโนโลยีสารสนเทศอย่างปลอดภัย",
                        "learningObjectives", "ประยุกต์แนวคิดเชิงคำนวณในการแก้ปัญหา วิเคราะห์ข้อมูล และรู้เท่าทันเทคโนโลยีดิจิทัล",
                        "curriculumReference", "สาระที่ 4 เทคโนโลยี มาตรฐาน ว 4.2 เข้าใจและใช้แนวคิดเชิงคำนวณในการแก้ปัญหาที่พบในชีวิตจริงอย่างเป็นขั้นตอนและเป็นระบบ ใช้เทคโนโลยีสารสนเทศและการสื่อสารในการเรียนรู้ การทำงาน และการแก้ปัญหาได้อย่างมีประสิทธิภาพ รู้เท่าทัน และมีจริยธรรม",
                        "coreProblemSet", "1. ออกแบบขั้นตอนวิธี (Algorithm) สำหรับหาค่ามากที่สุดจากชุดตัวเลข 5 จำนวน โดยระบุขั้นตอนการแยกย่อยปัญหา\n2. วิเคราะห์ความเสี่ยงของข้อมูลส่วนบุคคลตาม พ.ร.บ. PDPA เมื่อมีการเก็บข้อมูลผู้ใช้ในแอปพลิเคชัน"
                ),
                Map.of(
                        "key", "english-m4-6",
                        "title", "ภาษาอังกฤษ ม.ปลาย (หลักสูตรแกนกลางฯ)",
                        "subjectName", "ภาษาอังกฤษ",
                        "gradeLevel", "ม.5",
                        "lessonScope", "Reading Comprehension, Academic Vocabulary, Grammar in Context, Paragraph Writing",
                        "learningObjectives", "จับใจความสำคัญ วิเคราะห์โครงสร้างประโยค และเขียนสื่อสารแสดงเหตุผลเป็นภาษาอังกฤษได้อย่างถูกต้อง",
                        "curriculumReference", "สาระที่ 1 ภาษาเพื่อการสื่อสาร มาตรฐาน ต 1.1 เข้าใจและตีความเรื่องที่ฟังและอ่านจากสื่อประเภทต่าง ๆ และแสดงความคิดเห็นอย่างมีเหตุผล; มาตรฐาน ต 1.2 มีทักษะการสื่อสารทางภาษาในการแลกเปลี่ยนข้อมูลข่าวสาร แสดงความรู้สึกและความคิดเห็นอย่างมีประสิทธิภาพ",
                        "coreProblemSet", "1. เขียนประโยค Conditionals (If-Clause Type 2) 1 ประโยคเพื่ออธิบายเหตุการณ์สมมติในปัจจุบันพร้อมเหตุผล\n2. สรุปใจความสำคัญ (Main Idea) จากย่อหน้าสั้น ๆ โดยใช้คำศัพท์ของตนเอง"
                ),
                Map.of(
                        "key", "uni-ai-data",
                        "title", "ระดับอุดมศึกษา: AI & Data Science เบื้องต้น (Track 1 University)",
                        "subjectName", "ปัญญาประดิษฐ์และวิทยาการข้อมูล",
                        "gradeLevel", "อุดมศึกษา",
                        "lessonScope", "พื้นฐาน Machine Learning, การประเมินโมเดลและ Overfitting, Prompt Engineering เชิงระบบ, จริยธรรม AI และ PDPA",
                        "learningObjectives", "วิเคราะห์การเลือกใช้โมเดล AI ให้เหมาะกับโจทย์จริง ประเมินประสิทธิภาพโมเดล และออกแบบระบบ AI อย่างมีความรับผิดชอบตามหลัก PDPA",
                        "curriculumReference", "กรอบมาตรฐานคุณวุฒิระดับอุดมศึกษา (TQF) สาขาวิทยาการคอมพิวเตอร์และเทคโนโลยีสารสนเทศ — การประยุกต์ใช้ปัญญาประดิษฐ์เชิงปฏิบัติและการพัฒนานวัตกรรมอย่างมีจริยธรรม",
                        "coreProblemSet", "1. อธิบายความแตกต่างระหว่าง Overfitting และ Underfitting พร้อมยกตัวอย่างวิธีแก้ไขเมื่อโมเดลจำข้อสอบฝึกหัดมากเกินไป\n2. เปรียบเทียบเกณฑ์ Precision และ Recall ว่าสถานการณ์ใดควรให้ความสำคัญกับค่าใดมากกว่ากัน"
                )
        );
    }

    // PDPA Section 5.5: ปิดปีการศึกษา — ลบประวัติแชตส่วนตัวและตัดข้อมูลระบุตัวตนออกจากสถิติภาพรวม (เฉพาะ ADMIN)
    @PostMapping("/pdpa/archive-academic-year")
    @Transactional
    public Map<String, Object> archiveAcademicYearPdpa(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId", required = false) Long classroomId) {
        UserAccount admin = authService.requireUser(authHeader, "ADMIN");
        List<Long> targetRoomIds;
        if (classroomId != null) {
            Classroom room = classroomRepository.findById(classroomId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
            authService.verifyClassroomAccess(admin, room);
            targetRoomIds = List.of(room.getId());
        } else {
            targetRoomIds = classroomRepository.findAll().stream()
                    .map(Classroom::getId)
                    .toList();
        }

        if (targetRoomIds.isEmpty()) {
            Map<String, Object> emptyRes = new LinkedHashMap<>();
            emptyRes.put("classroomCount", 0);
            emptyRes.put("deletedChatMessages", 0);
            emptyRes.put("deletedTeacherMessages", 0);
            emptyRes.put("anonymizedActivities", 0);
            emptyRes.put("anonymizedSubmissions", 0);
            emptyRes.put("deletedQuotaRecords", 0L);
            emptyRes.put("deactivatedExpiredLicenses", 0);
            emptyRes.put("archivedAt", Instant.now().toString());
            emptyRes.put("message", "ไม่พบห้องเรียนที่ต้องปิดปีการศึกษา");
            return emptyRes;
        }

        long deletedChats = chatMessageRepository.deleteByClassroomIdIn(targetRoomIds);
        long deletedTeacherMsgs = teacherMessageRepository.deleteByClassroomIdIn(targetRoomIds);
        materialRequestRepository.deleteByDocumentClassroomIdIn(targetRoomIds);

        long deletedQuotaRecords = dailyQuotaUsageRepository != null
                ? dailyQuotaUsageRepository.deleteByClassroomIdIn(targetRoomIds)
                : 0L;

        Set<Long> targetRoomSet = new HashSet<>(targetRoomIds);
        int anonymizedSubmissions = 0;
        if (assignmentSubmissionRepository != null) {
            List<AssignmentSubmission> allSubs = assignmentSubmissionRepository.findAll();
            List<AssignmentSubmission> modifiedSubs = new ArrayList<>();
            if (allSubs != null) {
                for (AssignmentSubmission sub : allSubs) {
                    if (sub.getClassroomId() != null && targetRoomSet.contains(sub.getClassroomId())) {
                        if (!"นักเรียนไม่ระบุตัวตน".equals(sub.getStudentName())
                                || sub.getTextAnswer() != null
                                || sub.getLinkUrl() != null
                                || sub.getFileData() != null
                                || sub.getFileName() != null) {
                            sub.setStudentName("นักเรียนไม่ระบุตัวตน");
                            sub.setTextAnswer(null);
                            sub.setLinkUrl(null);
                            sub.setFileData(null);
                            sub.setFileName(null);
                            sub.setFileMimeType(null);
                            modifiedSubs.add(sub);
                            anonymizedSubmissions++;
                        }
                    }
                }
            }
            if (!modifiedSubs.isEmpty()) {
                assignmentSubmissionRepository.saveAll(modifiedSubs);
            }
        }

        int deactivatedExpiredLicenses = 0;
        if (materialLicenseRepository != null) {
            LocalDateTime now = LocalDateTime.now();
            List<MaterialLicense> allLicenses = materialLicenseRepository.findAll();
            List<MaterialLicense> expiredLicenses = new ArrayList<>();
            if (allLicenses != null) {
                for (MaterialLicense license : allLicenses) {
                    boolean matchesScope = classroomId == null
                            || (license.getTargetClassroomId() != null && targetRoomSet.contains(license.getTargetClassroomId()));
                    if (matchesScope && license.isActive() && license.isExpiredAt(now)) {
                        license.setActive(false);
                        expiredLicenses.add(license);
                        deactivatedExpiredLicenses++;
                    }
                }
            }
            if (!expiredLicenses.isEmpty()) {
                materialLicenseRepository.saveAll(expiredLicenses);
            }
        }

        int anonymizedCount = 0;
        for (Long rid : targetRoomIds) {
            faqCacheRepository.deleteByClassroomId(rid);
            List<StudentActivity> activities = activityRepository.findByClassroomIdOrderByUpdatedAtDesc(rid);
            for (StudentActivity act : activities) {
                if (act.getStudentId() != null || (act.getStudentName() != null && !act.getStudentName().startsWith("STU-ANON-"))) {
                    act.setStudentId(null);
                    act.setStudentName("STU-ANON-" + act.getId());
                    act.setRiskFlagsJson(null);
                    act.setRiskEventsJson(null);
                    act.setWeaknessSummary(null);
                    act.setUpdatedAt(LocalDateTime.now());
                    anonymizedCount++;
                }
            }
            if (!activities.isEmpty()) {
                activityRepository.saveAll(activities);
            }
            List<StudentGoalItem> goals = goalItemRepository.findByClassroomIdOrderByXpDesc(rid);
            for (StudentGoalItem goal : goals) {
                if (goal.getStudentId() != null || (goal.getStudentName() != null && !goal.getStudentName().startsWith("STU-ANON-"))) {
                    goal.setStudentId(null);
                    goal.setStudentName("STU-ANON-" + goal.getId());
                    goal.setUpdatedAt(LocalDateTime.now());
                }
            }
            if (!goals.isEmpty()) {
                goalItemRepository.saveAll(goals);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("classroomCount", targetRoomIds.size());
        result.put("deletedChatMessages", deletedChats);
        result.put("deletedTeacherMessages", deletedTeacherMsgs);
        result.put("anonymizedActivities", anonymizedCount);
        result.put("anonymizedSubmissions", anonymizedSubmissions);
        result.put("deletedQuotaRecords", deletedQuotaRecords);
        result.put("deactivatedExpiredLicenses", deactivatedExpiredLicenses);
        result.put("archivedAt", Instant.now().toString());
        result.put("message", "ดำเนินการลบประวัติแชตส่วนตัวและตัดข้อมูลระบุตัวตน (Anonymize) ตามนโยบาย PDPA เรียบร้อยแล้ว");
        return result;
    }

    private SchoolConfig toConfig(Classroom room) {
        return new SchoolConfig(room.getId(), value(room.getSchoolName()), value(room.getSubjectName()),
                value(room.getSchoolSubjects()), value(room.getGradeLevel()), value(room.getRoomName()),
                value(room.getCustomRules()), value(room.getPersonaTone()), value(room.getTeacherName()),
                value(room.getTeacherBio()), value(room.getTeacherAvatarData()), value(room.getSchoolScope()),
                value(room.getLessonScope()), value(room.getLearningObjectives()), value(room.getCurriculumReference()),
                value(room.getCoreProblemSet()), room.getScaffoldingLevel(), room.getOwnerTeacherId());
    }

    private boolean blank(String value) { return value == null || value.isBlank(); }
    private boolean length(String value, int max) { return value != null && value.length() > max; }
    private String clean(String value) { return value == null ? "" : value.trim(); }
    private String value(String value) { return value == null ? "" : value; }

    public record SchoolConfig(
            Long classroomId,
            String schoolName,
            String subjectName,
            String schoolSubjects,
            String gradeLevel,
            String roomName,
            String customRules,
            String personaTone,
            String teacherName,
            String teacherBio,
            String teacherAvatarData,
            String schoolScope,
            String lessonScope,
            String learningObjectives,
            String curriculumReference,
            String coreProblemSet,
            Integer scaffoldingLevel,
            Long ownerTeacherId) {}
}
