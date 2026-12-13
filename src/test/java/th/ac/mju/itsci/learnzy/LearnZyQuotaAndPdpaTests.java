package th.ac.mju.itsci.learnzy;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.controller.ChatbotController;
import th.ac.mju.itsci.learnzy.controller.QuotaController;
import th.ac.mju.itsci.learnzy.controller.SchoolController;
import th.ac.mju.itsci.learnzy.controller.StudentMaterialController;
import th.ac.mju.itsci.learnzy.entity.*;
import th.ac.mju.itsci.learnzy.repository.*;
import th.ac.mju.itsci.learnzy.service.*;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class LearnZyQuotaAndPdpaTests {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void quotaWarningAt80PercentWithoutLockingBonus() {
        DailyQuotaUsageRepository quotaRepo = mock(DailyQuotaUsageRepository.class);

        DailyQuotaUsage usage = new DailyQuotaUsage();
        usage.setUsageDate(LocalDate.now());
        usage.setClassroomId(10L);
        usage.setStudentId(20L);
        usage.setCoreTurnsUsed(24);
        usage.setBonusTurnsUsed(0);

        when(quotaRepo.findFirstByUsageDateAndClassroomIdAndStudentId(LocalDate.now(), 10L, 20L))
                .thenReturn(Optional.of(usage));
        when(quotaRepo.findByUsageDateAndClassroomId(LocalDate.now(), 10L))
                .thenReturn(List.of(usage));

        DailyQuotaService service = new DailyQuotaService(quotaRepo);
        DailyQuotaService.QuotaStatusView status = service.getStudentQuotaStatus(10L, 20L, "น้องเอ");

        assertEquals(24, status.studentUsed());
        assertEquals(30, status.studentLimit());
        assertEquals(80, status.studentPercent());
        assertTrue(status.warning80());
        assertFalse(status.bonusLockedByReserve());
        assertFalse(status.reviewModeOnly());
    }

    @Test
    void quota85PercentLocksBonusModeWith429() {
        DailyQuotaUsageRepository quotaRepo = mock(DailyQuotaUsageRepository.class);

        DailyQuotaUsage usage = new DailyQuotaUsage();
        usage.setUsageDate(LocalDate.now());
        usage.setClassroomId(90L);
        usage.setStudentId(80L);
        usage.setCoreTurnsUsed(26);
        usage.setBonusTurnsUsed(0);

        when(quotaRepo.findFirstByUsageDateAndClassroomIdAndStudentId(LocalDate.now(), 90L, 80L))
                .thenReturn(Optional.of(usage));
        when(quotaRepo.findByUsageDateAndClassroomId(LocalDate.now(), 90L))
                .thenReturn(List.of(usage));

        DailyQuotaService quotaService = new DailyQuotaService(quotaRepo);
        GeminiService geminiService = mock(GeminiService.class);
        ChatbotController controller = chatbotController(geminiService, quotaService, List.of());

        ChatbotController.ChatRequest bonusReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "ขอลองโจทย์โบนัสสายอาชีพหน่อยครับ")),
                90L, null, "น้องเกม", "ม.4", 0,
                false, 0, 1, 5, 0, 0, 0, 0, null,
                "BONUS", null, null, false, "AUTO");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.chat("Bearer stu80", bonusReq));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatusCode());
        assertNotNull(ex.getReason());
        assertTrue(ex.getReason().contains("15%"));
        verifyNoInteractions(geminiService);
    }

    @Test
    void teacherApproveReserveUnlocksBonusMode() {
        DailyQuotaUsageRepository quotaRepo = mock(DailyQuotaUsageRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        UserAccountRepository userRepo = mock(UserAccountRepository.class);

        Classroom room = new Classroom();
        room.setId(90L);
        room.setOwnerTeacherId(10L);
        room.setSubjectName("ฟิสิกส์");
        room.setGradeLevel("ม.4");

        UserAccount teacher = user(10L, "TEACHER", "โรงเรียน ก");
        AuthService authService = mock(AuthService.class);
        when(authService.requireUser("Bearer t10", "TEACHER", "ADMIN")).thenReturn(teacher);
        doNothing().when(authService).verifyClassroomAccess(teacher, room);
        when(classroomRepo.findById(90L)).thenReturn(Optional.of(room));
        when(enrollmentRepo.existsByClassroomIdAndStudentId(90L, 80L)).thenReturn(true);

        DailyQuotaUsage usage = new DailyQuotaUsage();
        usage.setUsageDate(LocalDate.now());
        usage.setClassroomId(90L);
        usage.setStudentId(80L);
        usage.setStudentName("น้องเกม");
        usage.setCoreTurnsUsed(26);
        usage.setBonusTurnsUsed(0);

        when(quotaRepo.findFirstByUsageDateAndClassroomIdAndStudentId(LocalDate.now(), 90L, 80L))
                .thenReturn(Optional.of(usage));
        when(quotaRepo.findByUsageDateAndClassroomId(LocalDate.now(), 90L))
                .thenReturn(List.of(usage));
        when(quotaRepo.save(any(DailyQuotaUsage.class))).thenAnswer(inv -> inv.getArgument(0));

        DailyQuotaService quotaService = new DailyQuotaService(quotaRepo, enrollmentRepo, userRepo);
        QuotaController quotaController = new QuotaController(quotaService, classroomRepo, enrollmentRepo, authService);

        assertThrows(ResponseStatusException.class, () -> quotaController.approveReserve(
                "Bearer t10", new QuotaController.ApproveReserveRequest(90L, 80L, 25)));

        DailyQuotaService.StudentQuotaRow row = quotaController.approveReserve(
                "Bearer t10", new QuotaController.ApproveReserveRequest(90L, 80L, 5));
        assertEquals(35, row.studentLimit());
        assertEquals(5, row.extraReserveApproved());
        assertFalse(row.bonusLockedByReserve());

        GeminiService geminiService = mock(GeminiService.class);
        when(geminiService.askChatbotRouted(anyString(), any(), anyString()))
                .thenReturn(new GeminiService.ChatGenerationResult(
                        "ลองคิดเรื่องแรงเสียดทานดูนะครับ\n[[LEARNZY_META:{\"topic\":\"แรงและการเคลื่อนที่\",\"masteryDelta\":0,\"hintLevel\":0,\"selfSolved\":false,\"aiRiskFlag\":\"NONE\",\"aiRiskNote\":\"\",\"quickQuiz\":null,\"suggestedActions\":[],\"suggestedQuestions\":[]}]]",
                        "FLASH_LITE", false));
        ChatbotController chatController = chatbotController(geminiService, quotaService, List.of());

        ChatbotController.ChatRequest bonusReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "ขอลองโจทย์โบนัสสายอาชีพหน่อยครับ")),
                90L, null, "น้องเกม", "ม.4", 0,
                false, 0, 1, 5, 0, 0, 0, 0, null,
                "BONUS", null, null, false, "AUTO");
        Map<String, Object> response = chatController.chat("Bearer stu80", bonusReq);

        assertNotNull(response.get("quotaStatus"));
        DailyQuotaService.QuotaStatusView afterStatus = (DailyQuotaService.QuotaStatusView) response.get("quotaStatus");
        assertEquals(27, afterStatus.studentUsed());
        assertEquals(1, usage.getBonusTurnsUsed());
    }

    @Test
    void quota100PercentTriggersReviewModeWithoutCallingGemini() {
        DailyQuotaUsageRepository quotaRepo = mock(DailyQuotaUsageRepository.class);

        DailyQuotaUsage usage = new DailyQuotaUsage();
        usage.setUsageDate(LocalDate.now());
        usage.setClassroomId(90L);
        usage.setStudentId(80L);
        usage.setCoreTurnsUsed(30);

        when(quotaRepo.findFirstByUsageDateAndClassroomIdAndStudentId(LocalDate.now(), 90L, 80L))
                .thenReturn(Optional.of(usage));
        when(quotaRepo.findByUsageDateAndClassroomId(LocalDate.now(), 90L))
                .thenReturn(List.of(usage));

        CourseMaterial slide = new CourseMaterial();
        slide.setFileName("บทที่1-แรง.pdf");
        slide.setPageNumber(3);
        slide.setContentChunk("กฎการเคลื่อนที่ข้อที่ 1 ของนิวตัน: วัตถุจะรักษาสภาพหยุดนิ่งหรือเคลื่อนที่ด้วยความเร็วคงตัว");

        DailyQuotaService quotaService = new DailyQuotaService(quotaRepo);
        GeminiService geminiService = mock(GeminiService.class);
        ChatbotController controller = chatbotController(geminiService, quotaService, List.of(slide));

        ChatbotController.ChatRequest req = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "ช่วยอธิบายกฎข้อที่ 1 หน่อยครับ")),
                90L, null, "น้องเกม", "ม.4", 0,
                false, 0, 1, 5, 0, 0, 0, 0, null);

        Map<String, Object> response = controller.chat("Bearer stu80", req);
        assertEquals(Boolean.TRUE, response.get("reviewModeTriggered"));
        assertEquals("REVIEW_MODE", response.get("routingTier"));
        String reply = String.valueOf(response.get("reply"));
        assertTrue(reply.contains("บทที่1-แรง.pdf"));
        assertTrue(reply.contains("งานที่ได้รับมอบหมาย"));
        DailyQuotaService.QuotaStatusView qs = (DailyQuotaService.QuotaStatusView) response.get("quotaStatus");
        assertTrue(qs.reviewModeOnly());
        verifyNoInteractions(geminiService);
    }

    @Test
    void studentMaterialViewStampsWatermarkWithNoStoreHeader() throws Exception {
        byte[] samplePdf;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 700);
                cs.showText("Newton Laws Slide");
                cs.endText();
            }
            doc.save(out);
            samplePdf = out.toByteArray();
        }

        CourseDocumentRepository docRepo = mock(CourseDocumentRepository.class);
        ClassroomStudentRepository enrollRepo = mock(ClassroomStudentRepository.class);
        AuthService authService = mock(AuthService.class);

        Classroom room = new Classroom();
        room.setId(90L);
        CourseDocument document = new CourseDocument();
        document.setId(300L);
        document.setClassroom(room);
        document.setFileName("slides.pdf");
        document.setFileData(samplePdf);

        UserAccount student = user(80L, "STUDENT", "โรงเรียน ก");
        student.setUsername("stu_game80");
        when(authService.requireUser("Bearer stu80", "STUDENT", "TEACHER", "ADMIN")).thenReturn(student);
        when(docRepo.findWithClassroomById(300L)).thenReturn(Optional.of(document));
        when(enrollRepo.existsByClassroomIdAndStudentId(90L, 80L)).thenReturn(true);

        StudentMaterialController controller = new StudentMaterialController(
                docRepo, mock(StudentMaterialRequestRepository.class), mock(ClassroomRepository.class),
                enrollRepo, authService, new PdfWatermarkUtil());

        ResponseEntity<byte[]> resp = controller.view("Bearer stu80", 300L);
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertEquals("no-store, private", resp.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL));
        assertNotNull(resp.getBody());

        try (PDDocument stamped = Loader.loadPDF(resp.getBody())) {
            String extracted = new PDFTextStripper().getText(stamped);
            assertTrue(extracted.contains("LearnZy Licensed"));
            assertTrue(extracted.contains("stu_game80"));
            assertTrue(extracted.contains("DO NOT REDISTRIBUTE"));
        }
    }

    @Test
    void pdpaArchiveAnonymizesSubmissionsAndCleansQuotaAndExpiredLicenses() {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        FaqCacheEntryRepository faqRepo = mock(FaqCacheEntryRepository.class);
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        TutorChatMessageRepository chatRepo = mock(TutorChatMessageRepository.class);
        TeacherMessageRepository teacherMsgRepo = mock(TeacherMessageRepository.class);
        StudentActivityRepository activityRepo = mock(StudentActivityRepository.class);
        StudentGoalItemRepository goalRepo = mock(StudentGoalItemRepository.class);
        StudentMaterialRequestRepository reqRepo = mock(StudentMaterialRequestRepository.class);
        AssignmentSubmissionRepository subRepo = mock(AssignmentSubmissionRepository.class);
        DailyQuotaUsageRepository quotaRepo = mock(DailyQuotaUsageRepository.class);
        MaterialLicenseRepository licenseRepo = mock(MaterialLicenseRepository.class);
        AuthService authService = mock(AuthService.class);

        UserAccount admin = user(1L, "ADMIN", "โรงเรียน ก");
        Classroom room = new Classroom();
        room.setId(90L);
        when(authService.requireUser("Bearer admin1", "ADMIN")).thenReturn(admin);
        when(classroomRepo.findById(90L)).thenReturn(Optional.of(room));
        doNothing().when(authService).verifyClassroomAccess(admin, room);

        AssignmentSubmission sub = new AssignmentSubmission();
        sub.setId(10L);
        sub.setAssignmentId(5L);
        sub.setClassroomId(90L);
        sub.setStudentId(80L);
        sub.setStudentName("นายสมชาย ใจดี");
        sub.setTextAnswer("คำตอบเรียงความส่วนตัว");
        sub.setLinkUrl("https://example.com/work");
        sub.setFileName("homework.pdf");
        sub.setFileMimeType("application/pdf");
        sub.setFileData("secret-bytes".getBytes(StandardCharsets.UTF_8));
        sub.setStatus("GRADED");
        sub.setScore(95);

        MaterialLicense expiredLicense = new MaterialLicense();
        expiredLicense.setId(20L);
        expiredLicense.setTargetClassroomId(90L);
        expiredLicense.setActive(true);
        expiredLicense.setExpiresAt(LocalDateTime.now().minusDays(2));

        MaterialLicense activeLicense = new MaterialLicense();
        activeLicense.setId(21L);
        activeLicense.setTargetClassroomId(90L);
        activeLicense.setActive(true);
        activeLicense.setExpiresAt(LocalDateTime.now().plusDays(90));

        when(chatRepo.deleteByClassroomIdIn(List.of(90L))).thenReturn(12L);
        when(teacherMsgRepo.deleteByClassroomIdIn(List.of(90L))).thenReturn(3L);
        when(quotaRepo.deleteByClassroomIdIn(List.of(90L))).thenReturn(7L);
        when(subRepo.findAll()).thenReturn(List.of(sub));
        when(licenseRepo.findAll()).thenReturn(List.of(expiredLicense, activeLicense));
        when(activityRepo.findByClassroomIdOrderByUpdatedAtDesc(90L)).thenReturn(List.of());
        when(goalRepo.findByClassroomIdOrderByXpDesc(90L)).thenReturn(List.of());

        SchoolController controller = new SchoolController(
                classroomRepo, faqRepo, userRepo, chatRepo, teacherMsgRepo,
                activityRepo, goalRepo, reqRepo, authService,
                subRepo, quotaRepo, licenseRepo);

        Map<String, Object> result = controller.archiveAcademicYearPdpa("Bearer admin1", 90L);
        assertEquals(1, result.get("anonymizedSubmissions"));
        assertEquals(7L, result.get("deletedQuotaRecords"));
        assertEquals(1, result.get("deactivatedExpiredLicenses"));

        assertEquals("นักเรียนไม่ระบุตัวตน", sub.getStudentName());
        assertNull(sub.getTextAnswer());
        assertNull(sub.getLinkUrl());
        assertNull(sub.getFileData());
        assertNull(sub.getFileName());
        assertEquals(95, sub.getScore());
        assertEquals("GRADED", sub.getStatus());

        assertFalse(expiredLicense.isActive());
        assertTrue(activeLicense.isActive());
    }

    @Test
    void chatStillSucceedsWhenQuotaRecordUsageThrowsDatabaseError() {
        DailyQuotaUsageRepository quotaRepo = mock(DailyQuotaUsageRepository.class);
        when(quotaRepo.findFirstByUsageDateAndClassroomIdAndStudentId(LocalDate.now(), 90L, 80L))
                .thenReturn(Optional.empty());
        when(quotaRepo.findByUsageDateAndClassroomId(LocalDate.now(), 90L))
                .thenReturn(List.of());
        when(quotaRepo.save(any(DailyQuotaUsage.class)))
                .thenThrow(new RuntimeException("Field 'parent_premium_bonus' doesn't have a default value"));

        DailyQuotaService quotaService = new DailyQuotaService(quotaRepo);
        GeminiService geminiService = mock(GeminiService.class);
        when(geminiService.askChatbotRouted(anyString(), any(), anyString()))
                .thenReturn(new GeminiService.ChatGenerationResult(
                        "ขั้นตอนแรก ลองกำหนดตัวแปรรับค่าราคาสินค้าก่อนดีไหมครับ\n[[LEARNZY_META:{\"topic\":\"อัลกอริทึม\",\"masteryDelta\":0,\"hintLevel\":0,\"selfSolved\":false,\"aiRiskFlag\":\"NONE\",\"aiRiskNote\":\"\",\"quickQuiz\":null,\"suggestedActions\":[],\"suggestedQuestions\":[]}]]",
                        "FLASH_LITE", false));

        ChatbotController controller = chatbotController(geminiService, quotaService, List.of());
        ChatbotController.ChatRequest req = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "ช่วยชวนคิดขั้นตอนแรกหน่อยครับ")),
                90L, null, "น้องเกม", "ม.4", 0,
                false, 0, 1, 5, 0, 0, 0, 0, null);

        Map<String, Object> response = assertDoesNotThrow(() -> controller.chat("Bearer stu80", req));
        assertTrue(String.valueOf(response.get("reply")).contains("ขั้นตอนแรก"));
        assertNull(response.get("quotaStatus"));
    }

    @Test
    void classroomDailyLimit1200Matches80And85And100PercentThresholds() {
        assertEquals(1200, DailyQuotaService.CLASSROOM_DAILY_LIMIT);

        DailyQuotaUsageRepository quotaRepo = mock(DailyQuotaUsageRepository.class);
        DailyQuotaService service = new DailyQuotaService(quotaRepo);

        DailyQuotaUsage studentUsage = new DailyQuotaUsage();
        studentUsage.setUsageDate(LocalDate.now());
        studentUsage.setClassroomId(90L);
        studentUsage.setStudentId(80L);
        studentUsage.setCoreTurnsUsed(5);

        DailyQuotaUsage classBatch = new DailyQuotaUsage();
        classBatch.setUsageDate(LocalDate.now());
        classBatch.setClassroomId(90L);
        classBatch.setStudentId(81L);

        when(quotaRepo.findFirstByUsageDateAndClassroomIdAndStudentId(LocalDate.now(), 90L, 80L))
                .thenReturn(Optional.of(studentUsage));
        when(quotaRepo.findByUsageDateAndClassroomId(LocalDate.now(), 90L))
                .thenReturn(List.of(studentUsage, classBatch));

        // 80% of 1200 = 960 -> warning80 only
        classBatch.setCoreTurnsUsed(955);
        DailyQuotaService.QuotaStatusView at80 = service.getStudentQuotaStatus(90L, 80L, "น้องเกม");
        assertEquals(1200, at80.classroomLimit());
        assertEquals(80, at80.classroomPercent());
        assertTrue(at80.warning80());
        assertFalse(at80.bonusLockedByReserve());
        assertFalse(at80.reviewModeOnly());

        // 85% of 1200 = 1020 -> bonusLockedByReserve
        classBatch.setCoreTurnsUsed(1015);
        DailyQuotaService.QuotaStatusView at85 = service.getStudentQuotaStatus(90L, 80L, "น้องเกม");
        assertEquals(85, at85.classroomPercent());
        assertTrue(at85.bonusLockedByReserve());
        assertFalse(at85.reviewModeOnly());

        // 100% of 1200 = 1200 -> reviewModeOnly
        classBatch.setCoreTurnsUsed(1195);
        DailyQuotaService.QuotaStatusView at100 = service.getStudentQuotaStatus(90L, 80L, "น้องเกม");
        assertEquals(100, at100.classroomPercent());
        assertTrue(at100.reviewModeOnly());
    }

    private ChatbotController chatbotController(GeminiService geminiService,
                                                DailyQuotaService dailyQuotaService,
                                                List<CourseMaterial> materials) {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        CourseMaterialRepository materialRepo = mock(CourseMaterialRepository.class);
        TutorChatMessageRepository chatRepo = mock(TutorChatMessageRepository.class);
        StudentActivityRepository activityRepo = mock(StudentActivityRepository.class);
        StudentGoalItemRepository goalRepo = mock(StudentGoalItemRepository.class);
        FaqCacheEntryRepository faqRepo = mock(FaqCacheEntryRepository.class);
        AuthService authService = mock(AuthService.class);

        Classroom room = new Classroom();
        room.setId(90L);
        room.setSubjectName("ฟิสิกส์");
        room.setGradeLevel("ม.4");
        room.setLessonScope("แรงและการเคลื่อนที่");
        room.setScaffoldingLevel(2);

        UserAccount student = user(80L, "STUDENT", "โรงเรียน ก");
        student.setDisplayName("น้องเกม");

        when(classroomRepo.findById(90L)).thenReturn(Optional.of(room));
        when(enrollmentRepo.existsByClassroomIdAndStudentId(90L, 80L)).thenReturn(true);
        when(materialRepo.findByClassroomId(90L)).thenReturn(materials);
        when(authService.requireUser("Bearer stu80", "STUDENT", "TEACHER", "ADMIN")).thenReturn(student);
        when(authService.findTeacherDisplayNameByUserId(any())).thenReturn("ครูฟิสิกส์");
        when(chatRepo.findTop60ByStudentIdAndClassroomIdOrderByCreatedAtDesc(80L, 90L)).thenReturn(List.of());
        when(chatRepo.findTop120ByClassroomIdAndRoleAndCreatedAtAfterOrderByCreatedAtDesc(any(), any(), any()))
                .thenReturn(List.of());
        when(activityRepo.findFirstByStudentIdAndClassroomId(80L, 90L)).thenReturn(Optional.empty());
        when(activityRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(goalRepo.findFirstByStudentIdAndClassroomId(80L, 90L)).thenReturn(Optional.empty());
        when(geminiService.generateQueryEmbedding(anyString(), anyInt())).thenReturn(List.of());

        return new ChatbotController(
                classroomRepo,
                enrollmentRepo,
                materialRepo,
                geminiService,
                mock(MaterialIngestionService.class),
                mock(AiPersonaRepository.class),
                faqRepo,
                chatRepo,
                activityRepo,
                goalRepo,
                new BehaviorRiskService(),
                new RateLimitService(),
                authService,
                objectMapper,
                dailyQuotaService);
    }

    private static UserAccount user(Long id, String role, String school) {
        UserAccount u = new UserAccount();
        u.setId(id);
        u.setRole(role);
        u.setSchoolName(school);
        u.setDisplayName("User " + id);
        return u;
    }
}
