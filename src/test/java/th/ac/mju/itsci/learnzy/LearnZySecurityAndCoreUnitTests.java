package th.ac.mju.itsci.learnzy;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import th.ac.mju.itsci.learnzy.config.WebConfig;
import th.ac.mju.itsci.learnzy.controller.ApiExceptionHandler;
import th.ac.mju.itsci.learnzy.controller.AssignmentController;
import th.ac.mju.itsci.learnzy.controller.AuthController;
import th.ac.mju.itsci.learnzy.controller.ChatbotController;
import th.ac.mju.itsci.learnzy.controller.SchoolController;
import th.ac.mju.itsci.learnzy.controller.SchoolUserController;
import th.ac.mju.itsci.learnzy.controller.StudentEngagementController;
import th.ac.mju.itsci.learnzy.controller.StudentGoalItemController;
import th.ac.mju.itsci.learnzy.controller.TeacherAnalyticsController;
import th.ac.mju.itsci.learnzy.controller.TeacherMaterialController;
import th.ac.mju.itsci.learnzy.controller.TeacherPersonaController;
import th.ac.mju.itsci.learnzy.controller.TeacherStudentController;
import th.ac.mju.itsci.learnzy.entity.AiPersona;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.CourseDocument;
import th.ac.mju.itsci.learnzy.entity.CourseMaterial;
import th.ac.mju.itsci.learnzy.entity.StudentActivity;
import th.ac.mju.itsci.learnzy.entity.StudentGoalItem;
import th.ac.mju.itsci.learnzy.entity.TutorChatMessage;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.AiPersonaRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomJoinRequestRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomStudentRepository;
import th.ac.mju.itsci.learnzy.repository.CourseDocumentRepository;
import th.ac.mju.itsci.learnzy.repository.CourseMaterialRepository;
import th.ac.mju.itsci.learnzy.repository.FaqCacheEntryRepository;
import th.ac.mju.itsci.learnzy.repository.StudentActivityRepository;
import th.ac.mju.itsci.learnzy.repository.StudentGoalItemRepository;
import th.ac.mju.itsci.learnzy.repository.StudentMaterialRequestRepository;
import th.ac.mju.itsci.learnzy.repository.TutorChatMessageRepository;
import th.ac.mju.itsci.learnzy.repository.UserAccountRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;
import th.ac.mju.itsci.learnzy.service.BehaviorRiskService;
import th.ac.mju.itsci.learnzy.service.GeminiService;
import th.ac.mju.itsci.learnzy.service.MaterialIngestionService;
import th.ac.mju.itsci.learnzy.service.MathTextSanitizer;
import th.ac.mju.itsci.learnzy.service.RateLimitService;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class LearnZySecurityAndCoreUnitTests {

    private final ObjectMapper objectMapper = new ObjectMapper();

    // --- 1. AuthService ---

    @Test
    void authServiceRejectsPasswordlessAccountOnLogin() {
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        UserAccount student = new UserAccount();
        student.setId(10L);
        student.setUsername("stu_nopass");
        student.setPasswordHash("");
        student.setRole("STUDENT");
        when(userRepo.findByUsername("stu_nopass")).thenReturn(Optional.of(student));

        AuthService authService = new AuthService(userRepo, objectMapper);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> authService.login("stu_nopass", "anything"));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    void authServiceRevokesOldTokenWhenPasswordUpdated() {
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        UserAccount teacher = new UserAccount();
        teacher.setId(20L);
        teacher.setUsername("teacher1");
        teacher.setRole("TEACHER");
        teacher.setDisplayName("ครูหนึ่ง");
        teacher.setSchoolName("โรงเรียน ก");
        when(userRepo.findByUsername("teacher1")).thenReturn(Optional.of(teacher));
        when(userRepo.findById(20L)).thenReturn(Optional.of(teacher));
        when(userRepo.save(any(UserAccount.class))).thenAnswer(inv -> inv.getArgument(0));

        AuthService authService = new AuthService(userRepo, objectMapper);
        authService.updatePassword(teacher, "old-pass-123");
        String oldToken = authService.login("teacher1", "old-pass-123").token();
        assertTrue(authService.resolveUser("Bearer " + oldToken).isPresent());

        authService.updatePassword(teacher, "new-pass-456");
        assertTrue(authService.resolveUser("Bearer " + oldToken).isEmpty(), "Old token must be revoked after password change");
        String newToken = authService.login("teacher1", "new-pass-456").token();
        assertTrue(authService.resolveUser("Bearer " + newToken).isPresent());
    }

    @Test
    void authServiceVerifyClassroomAccessEnforcesSchoolAndOwnerBoundaries() {
        AuthService authService = new AuthService(mock(UserAccountRepository.class), objectMapper);

        Classroom room = new Classroom();
        room.setId(1L);
        room.setOwnerTeacherId(100L);
        room.setSchoolName("โรงเรียน ก");

        UserAccount ownerTeacher = user(100L, "TEACHER", "โรงเรียน ก");
        UserAccount otherTeacher = user(200L, "TEACHER", "โรงเรียน ก");
        UserAccount sameSchoolAdmin = user(300L, "ADMIN", "โรงเรียน ก");
        UserAccount otherSchoolAdmin = user(301L, "ADMIN", "โรงเรียน ข");
        UserAccount student = user(400L, "STUDENT", "โรงเรียน ก");

        assertDoesNotThrow(() -> authService.verifyClassroomAccess(ownerTeacher, room));
        assertDoesNotThrow(() -> authService.verifyClassroomAccess(sameSchoolAdmin, room));
        // Single-school mode: any ADMIN can manage all classrooms
        assertDoesNotThrow(() -> authService.verifyClassroomAccess(otherSchoolAdmin, room));

        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(ResponseStatusException.class, () -> authService.verifyClassroomAccess(otherTeacher, room)).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(ResponseStatusException.class, () -> authService.verifyClassroomAccess(student, room)).getStatusCode());

        // Teacher must not access unowned classroom
        Classroom unownedRoom = new Classroom();
        unownedRoom.setId(2L);
        unownedRoom.setOwnerTeacherId(null);
        unownedRoom.setSchoolName("โรงเรียน ก");
        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(ResponseStatusException.class, () -> authService.verifyClassroomAccess(ownerTeacher, unownedRoom)).getStatusCode());
    }

    @Test
    void authServiceRejectsSvgAvatarAndAcceptsPngAvatar() {
        AuthService authService = new AuthService(mock(UserAccountRepository.class), objectMapper);

        ResponseStatusException svgEx = assertThrows(ResponseStatusException.class,
                () -> authService.validateAvatarData("data:image/svg+xml;base64,PHN2Zz48c2NyaXB0Lz48L3N2Zz4="));
        assertEquals(HttpStatus.BAD_REQUEST, svgEx.getStatusCode());

        String validPng = "data:image/png;base64,iVBORw0KGgo=";
        assertEquals(validPng, authService.validateAvatarData(validPng));
    }

    // --- 2. MathTextSanitizer ---

    @Test
    void mathTextSanitizerPreservesCodeSetsCurrencyAndFormatsNestedMath() {
        assertEquals("A = {1, 2, 3}", MathTextSanitizer.sanitize("A = {1, 2, 3}"));
        assertEquals("ราคา $50 และ $100", MathTextSanitizer.sanitize("ราคา $50 และ $100"));
        assertEquals("ตัวแปร user_id และ max_value", MathTextSanitizer.sanitize("ตัวแปร user_id และ max_value"));
        assertEquals("ใช้ `{\"x\": $1, \"key_a\": 2}` ได้เลย",
                MathTextSanitizer.sanitize("ใช้ `{\"x\": $1, \"key_a\": 2}` ได้เลย"));
        assertEquals("√(2)/2", MathTextSanitizer.sanitize("\\frac{\\sqrt{2}}{2}"));
        assertEquals("(a+b)/(c+d)", MathTextSanitizer.sanitize("\\frac{a+b}{c+d}"));
        assertEquals("2¹⁰", MathTextSanitizer.sanitize("2^10"));
        assertEquals("x⁻²", MathTextSanitizer.sanitize("x^-2"));
        assertEquals("μₛ = 0.4", MathTextSanitizer.sanitize("mu_s = 0.4"));
        assertEquals("1/(2x)", MathTextSanitizer.sanitize("\\frac{1}{2x}"));
        assertEquals("((a+b)+(c+d))/((x+1)(y+1))",
                MathTextSanitizer.sanitize("\\frac{(a+b)+(c+d)}{(x+1)(y+1)}"));
        assertEquals("ราคา $50.50, ลดเหลือ $40.00 และค่าส่ง $100บาท",
                MathTextSanitizer.sanitize("ราคา $50.50, ลดเหลือ $40.00 และค่าส่ง $100บาท"));
        assertEquals("ใช้ Sigma notation และ ΣF = ma",
                MathTextSanitizer.sanitize("ใช้ Sigma notation และ Sigma F = ma"));
        assertEquals("ΣF = 0", MathTextSanitizer.sanitize("\\Sigma F = 0"));
        assertEquals("a = ΣF / m", MathTextSanitizer.sanitize("a = \\Sigma F / m"));
        assertEquals("ΣF", MathTextSanitizer.sanitize("\\ΣF"));
        assertEquals("(ΣF = 0) และ Δt", MathTextSanitizer.sanitize("(\\ΣF = 0) และ \\Δt"));
        assertEquals("Λ, Φ, Π, Γ, Θ", MathTextSanitizer.sanitize("\\Lambda, \\Phi, \\Pi, \\Gamma, \\Theta"));
        assertEquals("fₘₐₓ, F_drag และ ω₀", MathTextSanitizer.sanitize("f_{max}, F_{drag} และ ω_0"));
    }

    @Test
    void mathTextSanitizerStripsRawHtmlInProseWhilePreservingCodeAndInequalities() {
        String leakedHtml = "<div style=\"background: #f0f7ff; border-left: 4px solid #3182ce;\">\n"
                + "💡 <strong>คำใบ้:</strong> ก่อนจะคำนวณส่วนลดได้\n"
                + "</div>";
        String cleaned = MathTextSanitizer.sanitize(leakedHtml).trim();
        assertFalse(cleaned.contains("<div"));
        assertFalse(cleaned.contains("</div>"));
        assertFalse(cleaned.contains("<strong>"));
        assertTrue(cleaned.contains("💡 **คำใบ้:** ก่อนจะคำนวณส่วนลดได้"));

        String withCodeAndMath = "ถ้า x < 5 และ y > 3 ใช้แท็ก `<div>` หรือ\n```html\n<div class=\"box\"><strong>Hi</strong></div>\n```";
        String preserved = MathTextSanitizer.sanitize(withCodeAndMath);
        assertTrue(preserved.contains("x < 5 และ y > 3"));
        assertTrue(preserved.contains("`<div>`"));
        assertTrue(preserved.contains("<div class=\"box\"><strong>Hi</strong></div>"));
    }

    // --- 3. MaterialIngestionService ---

    @Test
    void materialIngestionRejectsCorruptPdfBeforeUploadingToGemini() {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        CourseMaterialRepository materialRepo = mock(CourseMaterialRepository.class);
        CourseDocumentRepository docRepo = mock(CourseDocumentRepository.class);
        StudentMaterialRequestRepository reqRepo = mock(StudentMaterialRequestRepository.class);
        FaqCacheEntryRepository faqRepo = mock(FaqCacheEntryRepository.class);
        GeminiService geminiService = mock(GeminiService.class);

        Classroom room = new Classroom();
        room.setId(5L);
        when(classroomRepo.findById(5L)).thenReturn(Optional.of(room));

        org.springframework.transaction.support.TransactionTemplate txTemplate = new org.springframework.transaction.support.TransactionTemplate() {
            @Override
            public void executeWithoutResult(java.util.function.Consumer<org.springframework.transaction.TransactionStatus> action) {
                action.accept(null);
            }
        };
        MaterialIngestionService service = new MaterialIngestionService(
                classroomRepo, materialRepo, docRepo, reqRepo, faqRepo, geminiService, objectMapper, txTemplate);

        MockMultipartFile corruptFile = new MockMultipartFile(
                "file", "bad.pdf", "application/pdf", "%PDF-1.4\nnot-a-real-pdf-structure".getBytes(StandardCharsets.UTF_8));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.uploadAndExtractPdf(5L, corruptFile));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(geminiService, never()).uploadPdfToGemini(any(), anyString());
        verify(docRepo, never()).save(any());
    }

    @Test
    void materialIngestionSavesValidPdfAndLinksChunksViaDocumentId() throws Exception {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        CourseMaterialRepository materialRepo = mock(CourseMaterialRepository.class);
        CourseDocumentRepository docRepo = mock(CourseDocumentRepository.class);
        StudentMaterialRequestRepository reqRepo = mock(StudentMaterialRequestRepository.class);
        FaqCacheEntryRepository faqRepo = mock(FaqCacheEntryRepository.class);
        GeminiService geminiService = mock(GeminiService.class);

        Classroom room = new Classroom();
        room.setId(6L);
        when(classroomRepo.findById(6L)).thenReturn(Optional.of(room));
        when(docRepo.save(any(CourseDocument.class))).thenAnswer(inv -> {
            CourseDocument d = inv.getArgument(0);
            d.setId(77L);
            return d;
        });
        when(geminiService.uploadPdfToGemini(any(), anyString())).thenReturn("");
        when(geminiService.generateEmbedding(anyString())).thenReturn(List.of(0.1, 0.2));

        byte[] pdfBytes;
        try (PDDocument pdf = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            pdf.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(pdf, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText("Newton second law: F = m * a");
                cs.endText();
            }
            pdf.save(out);
            pdfBytes = out.toByteArray();
        }

        org.springframework.transaction.support.TransactionTemplate txTemplate = new org.springframework.transaction.support.TransactionTemplate() {
            @Override
            public void executeWithoutResult(java.util.function.Consumer<org.springframework.transaction.TransactionStatus> action) {
                action.accept(null);
            }
        };
        MaterialIngestionService service = new MaterialIngestionService(
                classroomRepo, materialRepo, docRepo, reqRepo, faqRepo, geminiService, objectMapper, txTemplate);
        MockMultipartFile validFile = new MockMultipartFile("file", "physics.pdf", "application/pdf", pdfBytes);

        int chunks = service.uploadAndExtractPdf(6L, validFile);
        assertEquals(1, chunks);
        verify(geminiService, times(1)).uploadPdfToGemini(any(), anyString());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<CourseMaterial>> matCaptor = ArgumentCaptor.forClass(List.class);
        verify(materialRepo, times(1)).saveAll(matCaptor.capture());
        assertEquals(1, matCaptor.getValue().size());
        assertEquals(77L, matCaptor.getValue().get(0).getDocumentId());
    }

    // --- 4. RateLimitService ---

    @Test
    void rateLimitServiceEnforcesChatQuota() {
        RateLimitService service = new RateLimitService();
        String key = "unit-user-1";
        for (int i = 0; i < 12; i++) {
            assertDoesNotThrow(() -> service.checkChatQuota(key));
        }
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.checkChatQuota(key));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatusCode());
    }

    // --- 5. BehaviorRiskService ---

    @Test
    void behaviorRiskDoesNotExemptCopiedParagraphStartingWithAnswerWordAndIgnoresMarkdownBold() {
        BehaviorRiskService riskService = new BehaviorRiskService();

        // Markdown bold alone should not trigger AI style risk
        BehaviorRiskService.RiskAssessment boldEval = riskService.evaluateTurn(
                "ผมลองแทนค่า **x = 5** ลงในสมการแรกแล้วได้ **y = 12** แบบนี้ถูกไหมครับช่วยตรวจให้หน่อย",
                false, 40, 25, 0, 40);
        assertEquals(0, boldEval.riskScore());

        // Long copied text prefixed with "ตอบ" must NOT bypass peer plagiarism check
        String copied = "ตอบ แรงเสียดทานสถิตสูงสุดคำนวณได้จากสัมประสิทธิ์ความเสียดทานคูณกับแรงปฏิกิริยาตั้งฉากซึ่งเท่ากับสี่สิบนิวตัน";
        BehaviorRiskService.RiskAssessment base = riskService.evaluateTurn(copied, false, 30, 20, 0, 30);
        BehaviorRiskService.RiskAssessment withPeer = riskService.evaluateWithPeerPatterns(base, copied, List.of(copied));
        assertTrue(withPeer.riskScore() >= 72, "Copied long peer answer starting with 'ตอบ' must be flagged");
        assertTrue(withPeer.shouldPivotQuestion());

        // Valid physics phrasing & repeating decimals must NOT be false-flagged as keyboard walk/spam
        assertFalse(riskService.isEffortlessSpam("สปริงถูกหดตัวเป็นระยะ 0.333333 เมตร", List.of()));
        BehaviorRiskService.RiskAssessment cleanPhysics = riskService.evaluateTurn(
                "สปริงถูกหดตัวเป็นระยะ 0.333333 เมตร แล้วคืนรูปครับ", false, 20, 20, 0, 20);
        assertEquals(0, cleanPhysics.riskScore());

        // Zero-width-character obfuscation on shortcut request must still be caught
        BehaviorRiskService.RiskAssessment obfuscated = riskService.evaluateTurn(
                "ขอ\u200Bเฉลย\u200Bหน่อยครับ", false, 5, 5, 0, 5);
        assertTrue(obfuscated.shouldPivotQuestion());

        // Trojan-horse submission (teacher problem quoted + substantial AI answer pasted) must NOT get global exemption
        String teacherProblem = "จงคำนวณหาแรงเสียดทานสถิตสูงสุดของวัตถุมวล 10 กิโลกรัมบนพื้นฝืดที่มีสัมประสิทธิ์ความเสียดทาน 0.4";
        String trojanHorse = teacherProblem + "\nกล่าวโดยสรุป ดังนั้นคำตอบที่ถูกต้องคือแรงเสียดทานสถิตสูงสุดมีค่าเท่ากับสี่สิบนิวตันโดยคำนวณจากสูตร";
        BehaviorRiskService.RiskAssessment trojanEval = riskService.evaluateTurn(
                new BehaviorRiskService.TurnTelemetry(
                        trojanHorse, true, 90, 2, 3, 0, 0, 0, 2,
                        List.of(teacherProblem), List.of()));
        assertFalse(trojanEval.matchedTeacherMaterial());
        assertTrue(trojanEval.riskScore() >= 40);
        assertTrue(trojanEval.shouldPivotQuestion());
    }

    // --- 6. ChatbotController ---

    @Test
    void chatbotExtractAndStripMetaHandlesBracketTextAndConfigHidesJoinCodeFromStudents() {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        AuthService authService = mock(AuthService.class);

        ChatbotController controller = new ChatbotController(
                classroomRepo,
                enrollmentRepo,
                mock(CourseMaterialRepository.class),
                mock(GeminiService.class),
                mock(MaterialIngestionService.class),
                mock(AiPersonaRepository.class),
                mock(FaqCacheEntryRepository.class),
                mock(TutorChatMessageRepository.class),
                mock(StudentActivityRepository.class),
                mock(StudentGoalItemRepository.class),
                new BehaviorRiskService(),
                new RateLimitService(),
                authService,
                objectMapper);

        // Meta extraction preserves array brackets like [[1,2]] in body text
        String raw = "เมทริกซ์คือ [[1, 2], [3, 4]] นะครับ\n[[LEARNZY_META:{\"topic\":\"matrices\",\"masteryDelta\":10,\"hintLevel\":0,\"selfSolved\":true,\"aiRiskFlag\":\"NONE\",\"aiRiskNote\":\"\"}]]";
        Object parsed = ReflectionTestUtils.invokeMethod(controller, "extractAndStripMeta", raw);
        assertNotNull(parsed);
        assertEquals("เมทริกซ์คือ [[1, 2], [3, 4]] นะครับ", ReflectionTestUtils.invokeMethod(parsed, "cleanReply"));
        assertEquals("matrices", ReflectionTestUtils.invokeMethod(parsed, "topic"));
        assertEquals(Boolean.TRUE, ReflectionTestUtils.invokeMethod(parsed, "selfSolved"));

        // /config hides joinCode for enrolled students and denies unenrolled students
        Classroom room = new Classroom();
        room.setId(99L);
        room.setSubjectName("คณิตศาสตร์");
        room.setSchoolName("โรงเรียน ก");
        room.setOwnerTeacherId(10L);
        room.setJoinCode("ABC123");
        when(classroomRepo.findById(99L)).thenReturn(Optional.of(room));

        UserAccount enrolledStudent = user(50L, "STUDENT", "โรงเรียน ก");
        UserAccount outsiderStudent = user(51L, "STUDENT", "โรงเรียน ก");
        UserAccount teacher = user(10L, "TEACHER", "โรงเรียน ก");

        when(authService.requireUser("Bearer stu-in", "STUDENT", "TEACHER", "ADMIN")).thenReturn(enrolledStudent);
        when(authService.requireUser("Bearer stu-out", "STUDENT", "TEACHER", "ADMIN")).thenReturn(outsiderStudent);
        when(authService.requireUser("Bearer teacher", "STUDENT", "TEACHER", "ADMIN")).thenReturn(teacher);
        when(authService.findTeacherDisplayNameByUserId(10L)).thenReturn("ครู ก");
        when(authService.findAvatarByUserId(10L)).thenReturn("");
        when(enrollmentRepo.existsByClassroomIdAndStudentId(99L, 50L)).thenReturn(true);
        when(enrollmentRepo.existsByClassroomIdAndStudentId(99L, 51L)).thenReturn(false);

        Map<String, Object> studentCfg = controller.getChatConfiguration("Bearer stu-in", 99L);
        assertEquals("", studentCfg.get("joinCode"));

        Map<String, Object> teacherCfg = controller.getChatConfiguration("Bearer teacher", 99L);
        assertEquals("ABC123", teacherCfg.get("joinCode"));

        ResponseStatusException denied = assertThrows(ResponseStatusException.class,
                () -> controller.getChatConfiguration("Bearer stu-out", 99L));
        assertEquals(HttpStatus.FORBIDDEN, denied.getStatusCode());
    }

    @Test
    void chatbotExtractAndStripMetaPreservesTrailingTextWhenClosingBracketsOmittedAndSupportsSnakeCaseQuizIndex() {
        ChatbotController controller = new ChatbotController(
                mock(ClassroomRepository.class),
                mock(ClassroomStudentRepository.class),
                mock(CourseMaterialRepository.class),
                mock(GeminiService.class),
                mock(MaterialIngestionService.class),
                mock(AiPersonaRepository.class),
                mock(FaqCacheEntryRepository.class),
                mock(TutorChatMessageRepository.class),
                mock(StudentActivityRepository.class),
                mock(StudentGoalItemRepository.class),
                new BehaviorRiskService(),
                new RateLimitService(),
                mock(AuthService.class),
                objectMapper);

        String raw = "Step 1: เริ่มจากสูตรหลัก\n[LEARNZY_META:{\"topic\":\"แรง\",\"masteryDelta\":5,\"quickQuiz\":{\"question\":\"ข้อใดถูกต้อง\",\"options\":[\"ก. แรงเสียดทาน\",\"ข. แรงโน้มถ่วง\"],\"correct_index\":1}}ลองคำนวณต่อดูนะครับ";
        Object parsed = ReflectionTestUtils.invokeMethod(controller, "extractAndStripMeta", raw);
        assertNotNull(parsed);
        String cleanReply = ReflectionTestUtils.invokeMethod(parsed, "cleanReply");
        assertNotNull(cleanReply);
        assertTrue(cleanReply.contains("Step 1: เริ่มจากสูตรหลัก"));
        assertTrue(cleanReply.contains("ลองคำนวณต่อดูนะครับ"));
        assertEquals("แรง", ReflectionTestUtils.invokeMethod(parsed, "topic"));
        ChatbotController.QuickQuizData quiz = ReflectionTestUtils.invokeMethod(parsed, "quickQuiz");
        assertNotNull(quiz);
        assertEquals(1, quiz.correctIndex());
    }

    @Test
    void chatbotSupportsQuickCheckActionAndInjectsMiniQuizCadenceAndHighlightPrompt() {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        TutorChatMessageRepository chatRepo = mock(TutorChatMessageRepository.class);
        AuthService authService = mock(AuthService.class);

        Classroom room = new Classroom();
        room.setId(77L);
        room.setSubjectName("ฟิสิกส์");
        room.setGradeLevel("ม.5");
        room.setScaffoldingLevel(2);
        when(classroomRepo.findById(77L)).thenReturn(Optional.of(room));
        when(enrollmentRepo.existsByClassroomIdAndStudentId(77L, 50L)).thenReturn(true);
        when(authService.findTeacherDisplayNameByUserId(any())).thenReturn("ครูฟิสิกส์");

        ChatbotController controller = new ChatbotController(
                classroomRepo,
                enrollmentRepo,
                mock(CourseMaterialRepository.class),
                mock(GeminiService.class),
                mock(MaterialIngestionService.class),
                mock(AiPersonaRepository.class),
                mock(FaqCacheEntryRepository.class),
                chatRepo,
                mock(StudentActivityRepository.class),
                mock(StudentGoalItemRepository.class),
                new BehaviorRiskService(),
                new RateLimitService(),
                authService,
                objectMapper);

        // 1. VALID_SUGGESTED_ACTIONS accepts QUICK_CHECK in LEARNZY_META
        String raw = "เข้าใจหลักการ **แรงเสียดทานสถิต** แล้วครับ\n[[LEARNZY_META:{\"topic\":\"แรง\",\"masteryDelta\":0,\"quickQuiz\":null,\"suggestedActions\":[\"QUICK_CHECK\",\"PRACTICE_PROBLEM\"],\"suggestedQuestions\":[]}]]";
        Object parsed = ReflectionTestUtils.invokeMethod(controller, "extractAndStripMeta", raw);
        assertNotNull(parsed);
        assertEquals(List.of("QUICK_CHECK", "PRACTICE_PROBLEM"),
                ReflectionTestUtils.invokeMethod(parsed, "suggestedActions"));

        // 2. prepareChat injects explicit mini-quiz directive & **...** highlight guidance
        UserAccount student = user(50L, "STUDENT", "โรงเรียน ก");
        student.setDisplayName("น้องพลอย");
        when(chatRepo.findTop60ByStudentIdAndClassroomIdOrderByCreatedAtDesc(50L, 77L))
                .thenReturn(List.of());
        when(chatRepo.findTop120ByClassroomIdAndRoleAndCreatedAtAfterOrderByCreatedAtDesc(any(), any(), any()))
                .thenReturn(List.of());

        ChatbotController.ChatRequest quizReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "ขอควิซเล็ก ๆ ทวนความเข้าใจเรื่องที่กำลังเรียน 1 ข้อหน่อยครับ")),
                77L, "", "น้องพลอย", "ม.5", 20, false, 0, 5, 5, 0, 0, 0, 5, null, "NORMAL", 0, 0, false);
        Object preparedQuiz = ReflectionTestUtils.invokeMethod(controller, "prepareChat", student, quizReq);
        assertNotNull(preparedQuiz);
        String quizPrompt = ReflectionTestUtils.invokeMethod(preparedQuiz, "systemPrompt");
        assertNotNull(quizPrompt);
        assertTrue(quizPrompt.contains("ต้องส่งการ์ด quickQuiz"));
        assertTrue(quizPrompt.contains("QUICK_CHECK"));
        assertTrue(quizPrompt.contains("แถบสีปากกาเน้นข้อความ"));

        // 3. Back-to-back quickQuiz is suppressed when prior assistant turn already had a quiz
        th.ac.mju.itsci.learnzy.entity.TutorChatMessage priorQuizMsg = new th.ac.mju.itsci.learnzy.entity.TutorChatMessage();
        priorQuizMsg.setRole("assistant");
        priorQuizMsg.setContent("ลองเลือกดูนะครับ\n\n**คำถามเช็กความเข้าใจ:** ข้อใดถูกต้อง\n- ก. 1\n- ข. 2");
        when(chatRepo.findTop60ByStudentIdAndClassroomIdOrderByCreatedAtDesc(50L, 77L))
                .thenReturn(List.of(priorQuizMsg));

        ChatbotController.ChatRequest followUpReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "ตอบ: ก. 1")),
                77L, "", "น้องพลอย", "ม.5", 25, false, 0, 5, 5, 0, 0, 0, 5, null, "NORMAL", 0, 0, true);
        Object preparedFollowUp = ReflectionTestUtils.invokeMethod(controller, "prepareChat", student, followUpReq);
        assertNotNull(preparedFollowUp);
        String followUpPrompt = ReflectionTestUtils.invokeMethod(preparedFollowUp, "systemPrompt");
        assertNotNull(followUpPrompt);
        assertTrue(followUpPrompt.contains("รอบนี้ต้องใส่ quickQuiz: null เสมอ"));
        assertTrue(followUpPrompt.contains("ห้ามใช้ blockquote"));
        assertFalse(followUpPrompt.contains("ใช้ `> ` นำหน้าคำถามชวนคิดเด่น ๆ ได้"));
        assertFalse(followUpPrompt.contains("ระบุ `(จากเอกสารหน้า X)`"));
    }

    @Test
    void chatbotDefaultsToGeneralKnowledgeAndOnlyCitesDocumentsOnExplicitDocQueries() {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        CourseMaterialRepository materialRepo = mock(CourseMaterialRepository.class);
        GeminiService geminiService = mock(GeminiService.class);
        TutorChatMessageRepository chatRepo = mock(TutorChatMessageRepository.class);
        StudentActivityRepository activityRepo = mock(StudentActivityRepository.class);
        AuthService authService = mock(AuthService.class);

        Classroom room = new Classroom();
        room.setId(88L);
        room.setSubjectName("วิทยาศาสตร์");
        room.setGradeLevel("ม.4");
        room.setScaffoldingLevel(2);
        when(classroomRepo.findById(88L)).thenReturn(Optional.of(room));
        when(enrollmentRepo.existsByClassroomIdAndStudentId(88L, 60L)).thenReturn(true);
        when(authService.findTeacherDisplayNameByUserId(any())).thenReturn("ครูวิทย์");
        when(chatRepo.findTop60ByStudentIdAndClassroomIdOrderByCreatedAtDesc(60L, 88L)).thenReturn(List.of());
        when(chatRepo.findTop120ByClassroomIdAndRoleAndCreatedAtAfterOrderByCreatedAtDesc(any(), any(), any()))
                .thenReturn(List.of());
        when(activityRepo.findFirstByStudentIdAndClassroomId(60L, 88L)).thenReturn(Optional.empty());
        when(geminiService.generateQueryEmbedding(anyString(), anyInt())).thenReturn(List.of());

        CourseMaterial mat = new CourseMaterial();
        mat.setId(1L);
        mat.setClassroom(room);
        mat.setFileName("newton-laws.pdf");
        mat.setPageNumber(6);
        mat.setContentChunk("กฎข้อที่ 1 ของนิวตัน กฎของความเฉื่อย เมื่อแรงลัพธ์เป็นศูนย์ วัตถุจะรักษาสภาพเดิม ".repeat(8));
        mat.setGeminiFileUri("https://generativelanguage.googleapis.com/v1beta/files/newton-pdf");
        when(materialRepo.findByClassroomId(88L)).thenReturn(List.of(mat));

        ChatbotController controller = new ChatbotController(
                classroomRepo,
                enrollmentRepo,
                materialRepo,
                geminiService,
                mock(MaterialIngestionService.class),
                mock(AiPersonaRepository.class),
                mock(FaqCacheEntryRepository.class),
                chatRepo,
                activityRepo,
                mock(StudentGoalItemRepository.class),
                new BehaviorRiskService(),
                new RateLimitService(),
                authService,
                objectMapper);

        UserAccount student = user(60L, "STUDENT", "โรงเรียน ก");
        student.setDisplayName("น้องเก้า");
        when(authService.requireUser("Bearer stu60", "STUDENT", "TEACHER", "ADMIN")).thenReturn(student);

        // 1. General-knowledge overview: no [file · หน้า X], no PDF binary, strips accidental (จากเอกสารหน้า 6), hides referencedSources
        ChatbotController.ChatRequest generalReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user",
                        "ช่วยปูพื้นฐานและสรุปภาพรวมเรื่องสำคัญของวิชาวิทยาศาสตร์ ม.4 หน่อยครับ")),
                88L, "", "น้องเก้า", "ม.4", 10, false, 0, 5, 5, 0, 0, 0, 5, null, "NORMAL", 0, 0, false);
        when(geminiService.askChatbotRouted(anyString(), any(), anyString()))
                .thenReturn(new GeminiService.ChatGenerationResult(
                        "กฎข้อที่ 1 ของนิวตันคือแรงลัพธ์เป็นศูนย์ (จากเอกสารหน้า 6)\n[[LEARNZY_META:{\"topic\":\"การเคลื่อนที่และแรง\",\"masteryDelta\":0}]]",
                        "STANDARD", false));

        Map<String, Object> generalRes = controller.chat("Bearer stu60", generalReq);
        ArgumentCaptor<String> generalPromptCaptor = ArgumentCaptor.forClass(String.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Object>> generalContentsCaptor = ArgumentCaptor.forClass(List.class);
        verify(geminiService).askChatbotRouted(generalPromptCaptor.capture(), generalContentsCaptor.capture(), anyString());

        String generalPrompt = generalPromptCaptor.getValue();
        assertFalse(generalPrompt.contains("[newton-laws.pdf · หน้า 6]"));
        assertFalse(generalPrompt.contains("ใช้ `> ` นำหน้าคำถามชวนคิดเด่น ๆ ได้"));
        assertTrue(generalPrompt.contains("ห้ามใช้ blockquote"));
        assertFalse(generalContentsCaptor.getValue().toString().contains("fileData"));
        assertEquals("กฎข้อที่ 1 ของนิวตันคือแรงลัพธ์เป็นศูนย์", generalRes.get("reply"));
        assertEquals(List.of(), generalRes.get("referencedSources"));

        // 2. Short reply / quickQuiz answer (even if option text contains "ข้อ 1"): skips material injection & doc citations
        Object shortPrepared = ReflectionTestUtils.invokeMethod(controller, "prepareChat", student,
                new ChatbotController.ChatRequest(
                        List.of(new ChatbotController.ChatTurn("user", "อยู่กับที่")),
                        88L, "", "น้องเก้า", "ม.4", 10, false, 0, 2, 2, 0, 0, 0, 2, null, "NORMAL", 0, 0, false));
        assertNotNull(shortPrepared);
        String shortPrompt = ReflectionTestUtils.invokeMethod(shortPrepared, "systemPrompt");
        assertNotNull(shortPrompt);
        assertFalse(shortPrompt.contains("กฎของความเฉื่อย"));

        reset(geminiService);
        when(geminiService.generateQueryEmbedding(anyString(), anyInt())).thenReturn(List.of());
        when(geminiService.askChatbotRouted(anyString(), any(), anyString()))
                .thenReturn(new GeminiService.ChatGenerationResult(
                        "ใช่เลยครับ วัตถุรักษาสภาพเดิมตามกฎข้อ 1 (จากเอกสารหน้า 6)\n[[LEARNZY_META:{\"topic\":\"การเคลื่อนที่และแรง\",\"masteryDelta\":10,\"selfSolved\":true}]]",
                        "STANDARD", false));
        Map<String, Object> quizAnsRes = controller.chat("Bearer stu60",
                new ChatbotController.ChatRequest(
                        List.of(new ChatbotController.ChatTurn("user", "ตอบ: ก. กฎข้อ 1")),
                        88L, "", "น้องเก้า", "ม.4", 10, false, 0, 2, 2, 0, 0, 0, 2, null, "NORMAL", 0, 0, true));
        ArgumentCaptor<String> quizAnsPromptCaptor = ArgumentCaptor.forClass(String.class);
        verify(geminiService).askChatbotRouted(quizAnsPromptCaptor.capture(), any(), anyString());
        assertFalse(quizAnsPromptCaptor.getValue().contains("[newton-laws.pdf · หน้า 6]"));
        assertFalse(quizAnsPromptCaptor.getValue().contains("กฎของความเฉื่อย"));
        assertEquals("ใช่เลยครับ วัตถุรักษาสภาพเดิมตามกฎข้อ 1", quizAnsRes.get("reply"));
        assertEquals(List.of(), quizAnsRes.get("referencedSources"));

        // 3. Explicit document query: includes [file · หน้า 6], keeps citation, returns matched referencedSources
        reset(geminiService);
        when(geminiService.generateQueryEmbedding(anyString(), anyInt())).thenReturn(List.of());
        when(geminiService.askChatbotRouted(anyString(), any(), anyString()))
                .thenReturn(new GeminiService.ChatGenerationResult(
                        "จากสไลด์กฎข้อที่ 1 กล่าวเรื่องความเฉื่อยครับ (จากเอกสารหน้า 6)\n[[LEARNZY_META:{\"topic\":\"การเคลื่อนที่และแรง\",\"masteryDelta\":0}]]",
                        "STANDARD", false));

        ChatbotController.ChatRequest docReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "ช่วยอธิบายเนื้อหาในสไลด์หน้า 6 หน่อยครับ")),
                88L, "", "น้องเก้า", "ม.4", 10, false, 0, 5, 5, 0, 0, 0, 5, null, "NORMAL", 0, 0, false);
        Map<String, Object> docRes = controller.chat("Bearer stu60", docReq);
        ArgumentCaptor<String> docPromptCaptor = ArgumentCaptor.forClass(String.class);
        verify(geminiService).askChatbotRouted(docPromptCaptor.capture(), any(), anyString());

        assertTrue(docPromptCaptor.getValue().contains("[newton-laws.pdf · หน้า 6]"));
        assertTrue(String.valueOf(docRes.get("reply")).contains("(จากเอกสารหน้า 6)"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> docSources = (List<Map<String, Object>>) docRes.get("referencedSources");
        assertNotNull(docSources);
        assertEquals(1, docSources.size());
        assertEquals("newton-laws.pdf", docSources.get(0).get("fileName"));
        assertEquals(List.of(6), docSources.get(0).get("pages"));
    }

    // --- 7. GeminiService ---

    @Test
    void geminiNeedsChatContinuationOnlyTriggersOnMaxTokens() {
        GeminiService geminiService = new GeminiService(objectMapper);
        assertEquals(Boolean.FALSE,
                ReflectionTestUtils.invokeMethod(geminiService, "needsChatContinuation", "ค่า 2**3 เท่ากับ 8 ครับ", "STOP"));
        assertEquals(Boolean.TRUE,
                ReflectionTestUtils.invokeMethod(geminiService, "needsChatContinuation", "ขั้นตอนที่ 1 คือ...", "MAX_TOKENS"));
        assertEquals(Boolean.FALSE,
                ReflectionTestUtils.invokeMethod(geminiService, "needsChatContinuation", "", "MAX_TOKENS"));
    }

    // --- 8. SchoolController rename safety ---

    @Test
    void schoolControllerRenamingSchoolUpdatesCallerAndAllSchoolRoomsAtomically() {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        FaqCacheEntryRepository faqRepo = mock(FaqCacheEntryRepository.class);
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        AuthService authService = mock(AuthService.class);

        UserAccount admin = user(1L, "ADMIN", "โรงเรียนเดิม");
        UserAccount teacher = user(2L, "TEACHER", "โรงเรียนเดิม");
        Classroom room = new Classroom();
        room.setId(10L);
        room.setSubjectName("ฟิสิกส์");
        room.setSchoolName("โรงเรียนเดิม");
        room.setOwnerTeacherId(2L);

        when(authService.requireUser("Bearer admin", "TEACHER", "ADMIN")).thenReturn(admin);
        when(authService.validateAvatarData(any())).thenReturn("");
        when(classroomRepo.findById(10L)).thenReturn(Optional.of(room));
        when(classroomRepo.findAll()).thenReturn(List.of(room));
        when(classroomRepo.save(any(Classroom.class))).thenAnswer(inv -> inv.getArgument(0));
        when(userRepo.findById(2L)).thenReturn(Optional.of(teacher));
        when(userRepo.findAll()).thenReturn(List.of(admin, teacher));

        SchoolController controller = new SchoolController(
                classroomRepo,
                faqRepo,
                userRepo,
                mock(TutorChatMessageRepository.class),
                mock(th.ac.mju.itsci.learnzy.repository.TeacherMessageRepository.class),
                mock(StudentActivityRepository.class),
                mock(StudentGoalItemRepository.class),
                mock(StudentMaterialRequestRepository.class),
                authService);

        SchoolController.SchoolConfig req = new SchoolController.SchoolConfig(
                10L, "โรงเรียนใหม่", "ฟิสิกส์ ม.5", "ฟิสิกส์", "ม.5", "ม.5/1", "", "",
                "User 2", "", "", "", "", "", "", "", 2, 2L);
        SchoolController.SchoolConfig saved = controller.save("Bearer admin", 10L, req);

        assertEquals("โรงเรียนใหม่", saved.schoolName());
        assertEquals("โรงเรียนใหม่", admin.getSchoolName());
        assertEquals("โรงเรียนใหม่", room.getSchoolName());
        verify(classroomRepo).updateAllSchoolName("โรงเรียนใหม่");
        verify(userRepo).updateAllSchoolName("โรงเรียนใหม่");
    }

    @Test
    void engagementAndGoalControllersRejectNullClassroomId() {
        AuthService authService = mock(AuthService.class);
        UserAccount student = user(50L, "STUDENT", "โรงเรียน ก");
        student.setDisplayName("น้องทดสอบ");
        when(authService.requireUser(any(), any(String[].class))).thenReturn(student);

        StudentEngagementController engagementController = new StudentEngagementController(
                mock(StudentActivityRepository.class),
                mock(th.ac.mju.itsci.learnzy.repository.TeacherMessageRepository.class),
                mock(ClassroomRepository.class),
                mock(ClassroomStudentRepository.class),
                mock(UserAccountRepository.class),
                new BehaviorRiskService(),
                authService,
                objectMapper);
        var actReq = new StudentEngagementController.ActivityRequest(
                "น้องทดสอบ", "ม.5", 0, 0, 0, 0, 0, 10, null, 0, 0, 0, 0, null, null, null);
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class,
                        () -> engagementController.saveActivity("Bearer stu", actReq)).getStatusCode());

        StudentGoalItemController goalController = new StudentGoalItemController(
                mock(StudentGoalItemRepository.class),
                mock(ClassroomRepository.class),
                mock(ClassroomStudentRepository.class),
                authService);
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class,
                        () -> goalController.getGoalItem("Bearer stu", "น้องทดสอบ", null)).getStatusCode());
    }

    @Test
    void teacherMaterialViewUsesJoinFetchQueryForOpenInViewFalseSafety() {
        CourseDocumentRepository docRepo = mock(CourseDocumentRepository.class);
        AuthService authService = mock(AuthService.class);
        UserAccount teacher = user(10L, "TEACHER", "โรงเรียน ก");
        Classroom room = new Classroom();
        room.setId(5L);
        room.setOwnerTeacherId(10L);
        th.ac.mju.itsci.learnzy.entity.CourseDocument doc = new th.ac.mju.itsci.learnzy.entity.CourseDocument();
        doc.setId(99L);
        doc.setFileName("lesson.pdf");
        doc.setFileData(new byte[]{1, 2, 3});
        doc.setClassroom(room);
        when(authService.requireUser("Bearer t", "TEACHER", "ADMIN")).thenReturn(teacher);
        when(docRepo.findWithClassroomById(99L)).thenReturn(Optional.of(doc));

        TeacherMaterialController controller = new TeacherMaterialController(
                mock(ClassroomRepository.class),
                mock(th.ac.mju.itsci.learnzy.repository.CourseMaterialRepository.class),
                docRepo,
                mock(th.ac.mju.itsci.learnzy.service.MaterialIngestionService.class),
                mock(FaqCacheEntryRepository.class),
                authService);
        var res = controller.viewDocument("Bearer t", 99L);
        assertEquals(HttpStatus.OK, res.getStatusCode());
        verify(docRepo).findWithClassroomById(99L);
    }

    @Test
    void personalizeReplyReplacesPlaceholderWithoutSendingPiiOrDuplicatingPrefix() {
        assertEquals("เก่งมากครับ น้องภัส!",
                ReflectionTestUtils.invokeMethod(ChatbotController.class, "personalizeReply",
                        "เก่งมากครับ {{STUDENT_NAME}}!", "น้องภัส"));
        assertEquals("เก่งมากครับ น้องภัส",
                ReflectionTestUtils.invokeMethod(ChatbotController.class, "personalizeReply",
                        "เก่งมากครับ น้อง {{STUDENT_NAME}}", "ภัส"));
        assertEquals("ลองคิดดูนะ น้องสมชาย",
                ReflectionTestUtils.invokeMethod(ChatbotController.class, "personalizeReply",
                        "ลองคิดดูนะ {{STUDENT_NAME}}", "ด.ช.สมชาย ใจดี"));
        assertEquals("ลองคิดดูนะ น้อง",
                ReflectionTestUtils.invokeMethod(ChatbotController.class, "personalizeReply",
                        "ลองคิดดูนะ {{STUDENT_NAME}}", ""));
    }

    @Test
    void authServiceRejectsBlankAdminPasswordInProdAndDuplicateStudentCode() {
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        org.springframework.mock.env.MockEnvironment prodEnv = new org.springframework.mock.env.MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        AuthService prodAuth = new AuthService(userRepo, objectMapper, prodEnv);
        ReflectionTestUtils.setField(prodAuth, "authSecret", "a-very-long-random-production-secret-key-2026");
        ReflectionTestUtils.setField(prodAuth, "initialAdminPassword", "   ");
        assertThrows(IllegalStateException.class, prodAuth::seedDefaults);

        UserAccount s1 = user(11L, "STUDENT", "โรงเรียน ก");
        UserAccount s2 = user(12L, "STUDENT", "โรงเรียน ข");
        when(userRepo.findByRoleAndStudentCodeIgnoreCase("STUDENT", "67001")).thenReturn(List.of(s1, s2));
        ResponseStatusException dupEx = assertThrows(ResponseStatusException.class,
                () -> prodAuth.enterAsStudentByCode("67001"));
        assertEquals(HttpStatus.CONFLICT, dupEx.getStatusCode());
    }

    @Test
    void appendQuizSummaryIncludesQuestionAndOptionsWithoutDuplicating() {
        var quiz = new ChatbotController.QuickQuizData(
                "คอลัมน์ในตารางเรียกว่าอะไร?",
                List.of("ก. Record", "ข. Field"),
                1);
        String appended = ReflectionTestUtils.invokeMethod(
                ChatbotController.class, "appendQuizSummary", "ลองเลือกคำตอบจากการ์ดด้านล่างดูนะครับ", quiz);
        assertNotNull(appended);
        assertTrue(appended.contains("คอลัมน์ในตารางเรียกว่าอะไร?"));
        assertTrue(appended.contains("- ก. Record"));
        assertTrue(appended.contains("- ข. Field"));

        String alreadyHasQuestion = ReflectionTestUtils.invokeMethod(
                ChatbotController.class, "appendQuizSummary", "คำถาม: คอลัมน์ในตารางเรียกว่าอะไร?", quiz);
        assertEquals("คำถาม: คอลัมน์ในตารางเรียกว่าอะไร?", alreadyHasQuestion);
    }

    @Test
    void topicFilteringBlocksPhysicsChaptersInNonPhysicsRoomsAndAllowsInPhysics() {
        Classroom itRoom = new Classroom();
        itRoom.setSubjectName("เทคโนโลยีสารสนเทศ");
        Classroom physicsRoom = new Classroom();
        physicsRoom.setSubjectName("ฟิสิกส์");

        assertFalse(ChatbotController.isTopicAllowedForClassroom("lesson-คลื่นและเสียง", itRoom));
        assertTrue(ChatbotController.isTopicAllowedForClassroom("lesson-เทคโนโลยีสารสนเทศ", itRoom));
        assertTrue(ChatbotController.isTopicAllowedForClassroom("lesson-คลื่นและเสียง", physicsRoom));

        ChatbotController controller = new ChatbotController(
                mock(ClassroomRepository.class),
                mock(ClassroomStudentRepository.class),
                mock(CourseMaterialRepository.class),
                mock(GeminiService.class),
                mock(MaterialIngestionService.class),
                mock(AiPersonaRepository.class),
                mock(FaqCacheEntryRepository.class),
                mock(TutorChatMessageRepository.class),
                mock(StudentActivityRepository.class),
                mock(StudentGoalItemRepository.class),
                mock(BehaviorRiskService.class),
                mock(RateLimitService.class),
                mock(AuthService.class),
                objectMapper);
        // Specific AI topic is preserved (not collapsed into generic subject name), and never hijacked by "เสียง" into Physics
        var resolved = controller.resolveChapterTopic("การประมวลผลข้อมูล", "จัดหมวดหมู่เสียงโน้ตดนตรี", itRoom, Map.of());
        assertNotEquals("lesson-คลื่นและเสียง", resolved.key());
        assertEquals("lesson-การประมวลผลข้อมูล", resolved.key());
        // Blank topic still falls back to subject name (never Physics)
        var fallback = controller.resolveChapterTopic("", "จัดหมวดหมู่เสียงโน้ตดนตรี", itRoom, Map.of());
        assertEquals("lesson-เทคโนโลยีสารสนเทศ", fallback.key());

        // Short real answers count as attempts (not skipped as askingOnly), while greetings/practice/curiosity chips stay askingOnly
        assertFalse(controller.isPureExplanationOrHintRequest("Field"));
        assertFalse(controller.isPureExplanationOrHintRequest("One-to-Many"));
        assertFalse(controller.isPureExplanationOrHintRequest("ผิดครับ"));
        assertFalse(controller.isPureExplanationOrHintRequest("เพราะแรงเสียดทานต้านการเคลื่อนที่ครับ"));
        assertFalse(controller.isPureExplanationOrHintRequest("ตอบ 40 นิวตันครับ"));
        assertFalse(controller.isPureExplanationOrHintRequest("42"));
        assertFalse(controller.isPureExplanationOrHintRequest("F = ma เพราะมีแรงลัพธ์กระทำ"));
        assertTrue(controller.isPureExplanationOrHintRequest("สวัสดีครับ"));
        assertTrue(controller.isPureExplanationOrHintRequest("เข้าใจแล้ว ไป Step ถัดไปได้เลย"));
        assertTrue(controller.isPureExplanationOrHintRequest("ขอลองทำโจทย์ฝึกคิด 1 ข้อแบบสถานการณ์ใกล้ตัวหน่อยครับ ค่อย ๆ พาฉันคิดทีละขั้นนะ"));
        assertTrue(controller.isPureExplanationOrHintRequest("ช่วยปูพื้นฐานและสรุปภาพรวมเรื่องสำคัญของวิชาฟิสิกส์ ม.4 (บทที่ 2 แรงและกฎการเคลื่อนที่, หน่วยที่ 1)"));
        assertTrue(controller.isPureExplanationOrHintRequest("ช่วยปูพื้นฐานเรื่องนี้ให้หน่อยครับ"));
        assertTrue(controller.isPureExplanationOrHintRequest("เรื่องนี้เอาไปใช้ในชีวิตจริงยังไง?"));
        assertTrue(controller.isPureExplanationOrHintRequest("จุดไหนที่คนมักสับสนบ่อยสุด?"));
        assertTrue(controller.isPureExplanationOrHintRequest("สรุปสั้น ๆ 3 บรรทัด"));
        assertTrue(controller.isPureExplanationOrHintRequest("ขอควิซเล็ก ๆ ทวนความเข้าใจเรื่องที่กำลังเรียน 1 ข้อหน่อยครับ"));
        assertTrue(controller.isPureExplanationOrHintRequest("ช่วยเช็กความเข้าใจเรื่องนี้หน่อยครับ"));
        assertFalse(controller.isPureExplanationOrHintRequest("ตอบ: ก. แรงเสียดทานสถิต"));

        // Tiny symbol/option paste (< 12 chars) is not flagged as cheating; longer paste still is
        BehaviorRiskService riskService = new BehaviorRiskService();
        var tinyPaste = riskService.evaluateTurn(new BehaviorRiskService.TurnTelemetry(
                "ก. >=", true, 5, 1, 3, 0, 0, 1, 5, List.of(), List.of()));
        assertEquals(0, tinyPaste.riskScore());
        var longerPaste = riskService.evaluateTurn(new BehaviorRiskService.TurnTelemetry(
                "คำตอบที่คัดลอกมาจากข้างนอกยาวพอสมควร", true, 35, 1, 2, 0, 0, 1, 5, List.of(), List.of()));
        assertTrue(longerPaste.riskScore() >= 38);
    }

    @Test
    void goalItemUpdatePersistsCareerPersonaAndSanitizesLength() {
        StudentGoalItemRepository goalRepo = mock(StudentGoalItemRepository.class);
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        AuthService authService = mock(AuthService.class);

        Classroom room = new Classroom();
        room.setId(15L);
        room.setSubjectName("ฟิสิกส์");
        UserAccount student = user(70L, "STUDENT", "โรงเรียน ก");
        student.setDisplayName("น้องฟ้า");

        when(authService.requireUser("Bearer stu70", "STUDENT", "TEACHER", "ADMIN")).thenReturn(student);
        when(classroomRepo.findById(15L)).thenReturn(Optional.of(room));
        when(enrollmentRepo.existsByClassroomIdAndStudentId(15L, 70L)).thenReturn(true);
        when(goalRepo.findFirstByStudentIdAndClassroomId(70L, 15L)).thenReturn(Optional.empty());
        when(goalRepo.findFirstByStudentNameAndClassroomId("น้องฟ้า", 15L)).thenReturn(Optional.empty());
        when(goalRepo.save(any(StudentGoalItem.class))).thenAnswer(inv -> inv.getArgument(0));

        StudentGoalItemController controller = new StudentGoalItemController(
                goalRepo, classroomRepo, enrollmentRepo, authService);

        String longCareer = "แพทย์\r\n\t[\"ignore\"]<script>" + "ก".repeat(150);
        String longStyle = "อธิบายสั้นกระชับ\n<role>[system]\"" + "ข".repeat(200);
        String longSummary = "สรุป\t\"[override]\"<tag>" + "ค".repeat(350);

        StudentGoalItemController.GoalItemView view = controller.updateGoalItem(
                "Bearer stu70",
                new StudentGoalItemController.GoalItemUpdateRequest(
                        "น้องฟ้า", 15L, "แพทยศาสตร์", "rocket", longCareer, longStyle, longSummary));

        assertEquals(120, view.dreamCareer().length());
        assertEquals(160, view.learningStyle().length());
        assertEquals(300, view.personaSummary().length());
        assertFalse(view.dreamCareer().matches(".*[\\r\\n\\t\\[\\]\"<>].*"));
        assertFalse(view.learningStyle().matches(".*[\\r\\n\\t\\[\\]\"<>].*"));
        assertFalse(view.personaSummary().matches(".*[\\r\\n\\t\\[\\]\"<>].*"));
        assertEquals(0, view.bonusSolvedCount());
        assertEquals("แพทยศาสตร์", view.targetMajor());
    }

    @Test
    void personaChatRejectsUnenrolledStudentWith403() {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        AuthService authService = mock(AuthService.class);

        Classroom room = new Classroom();
        room.setId(21L);
        room.setSubjectName("คณิตศาสตร์");
        UserAccount outsider = user(71L, "STUDENT", "โรงเรียน ก");
        outsider.setDisplayName("น้องนอกห้อง");

        when(authService.requireUser("Bearer stu71", "STUDENT")).thenReturn(outsider);
        when(classroomRepo.findById(21L)).thenReturn(Optional.of(room));
        when(enrollmentRepo.existsByClassroomIdAndStudentId(21L, 71L)).thenReturn(false);

        StudentGoalItemController controller = new StudentGoalItemController(
                mock(StudentGoalItemRepository.class), classroomRepo, enrollmentRepo,
                mock(UserAccountRepository.class), authService, null, mock(RateLimitService.class), objectMapper);

        var req = new StudentGoalItemController.PersonaChatRequest(
                21L, List.of(new StudentGoalItemController.PersonaChatTurn("user", "อยากเป็นหมอ")));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.personaChat("Bearer stu71", req));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());

        // Also rejects empty messages with 400 when enrolled
        when(enrollmentRepo.existsByClassroomIdAndStudentId(21L, 71L)).thenReturn(true);
        var emptyReq = new StudentGoalItemController.PersonaChatRequest(21L, List.of());
        ResponseStatusException badReq = assertThrows(ResponseStatusException.class,
                () -> controller.personaChat("Bearer stu71", emptyReq));
        assertEquals(HttpStatus.BAD_REQUEST, badReq.getStatusCode());
    }

    @Test
    void personaChatExtractsCareerAndStyleWithFallbackWhenNoApiKey() {
        StudentGoalItemRepository goalRepo = mock(StudentGoalItemRepository.class);
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        AuthService authService = mock(AuthService.class);
        GeminiService geminiService = mock(GeminiService.class);
        RateLimitService rateLimitService = mock(RateLimitService.class);

        Classroom room = new Classroom();
        room.setId(22L);
        room.setSubjectName("คณิตศาสตร์");
        UserAccount student = user(72L, "STUDENT", "โรงเรียน ก");
        student.setDisplayName("น้องมีน");

        when(authService.requireUser("Bearer stu72", "STUDENT")).thenReturn(student);
        when(classroomRepo.findById(22L)).thenReturn(Optional.of(room));
        when(enrollmentRepo.existsByClassroomIdAndStudentId(22L, 72L)).thenReturn(true);
        when(goalRepo.findFirstByStudentIdAndClassroomId(72L, 22L)).thenReturn(Optional.empty());
        when(goalRepo.findFirstByStudentNameAndClassroomId("น้องมีน", 22L)).thenReturn(Optional.empty());
        when(geminiService.isApiKeyConfigured()).thenReturn(false);

        StudentGoalItemController controller = new StudentGoalItemController(
                goalRepo, classroomRepo, enrollmentRepo, mock(UserAccountRepository.class),
                authService, geminiService, rateLimitService, objectMapper);

        // Send 12 turns to verify trimming to last 10 turns still extracts latest cues cleanly
        List<StudentGoalItemController.PersonaChatTurn> turns = new java.util.ArrayList<>();
        for (int i = 0; i < 11; i++) {
            turns.add(new StudentGoalItemController.PersonaChatTurn("user", "คุยเรื่องทั่วไปรอบที่ " + i));
        }
        turns.add(new StudentGoalItemController.PersonaChatTurn("user", "อยากเป็นนักพัฒนาเกม ชอบแบบยกตัวอย่างเห็นภาพ"));

        var res = controller.personaChat("Bearer stu72",
                new StudentGoalItemController.PersonaChatRequest(22L, turns));
        assertEquals("นักพัฒนาเกม", res.dreamCareer());
        assertEquals("ยกตัวอย่างเห็นภาพ", res.learningStyle());
        assertFalse(res.personaSummary().isBlank());
        assertTrue(res.readyToSave());
        assertFalse(res.reply().isBlank());
        assertEquals(3, res.step());
        assertEquals(3, res.totalSteps());
        verify(rateLimitService).checkChatQuota("persona-chat:72");
        verify(geminiService, never()).askShortPrompt(anyString(), anyString(), anyInt());

        // Without career cue -> asks friendly follow-up, returns quick-reply chips, and readyToSave is false
        var noCareerRes = controller.personaChat("Bearer stu72",
                new StudentGoalItemController.PersonaChatRequest(
                        22L, List.of(new StudentGoalItemController.PersonaChatTurn("user", "ยังไม่แน่ใจเลยครับ"))));
        assertEquals("", noCareerRes.dreamCareer());
        assertFalse(noCareerRes.readyToSave());
        assertEquals(1, noCareerRes.step());
        assertFalse(noCareerRes.suggestedReplies().isEmpty());
        assertTrue(noCareerRes.reply().contains("คณิตศาสตร์"));

        // Multi-turn personality interview -> step 2 asks personality with suggestedReplies, collects traits
        var step2Res = controller.personaChat("Bearer stu72",
                new StudentGoalItemController.PersonaChatRequest(
                        22L, List.of(new StudentGoalItemController.PersonaChatTurn("user", "อยากเป็นแพทย์"))));
        assertEquals("แพทย์", step2Res.dreamCareer());
        assertEquals(2, step2Res.step());
        assertFalse(step2Res.readyToSave());
        assertFalse(step2Res.suggestedReplies().isEmpty());

        var turn2Step3Ask = controller.personaChat("Bearer stu72",
                new StudentGoalItemController.PersonaChatRequest(
                        22L, List.of(
                        new StudentGoalItemController.PersonaChatTurn("user", "อยากเป็นแพทย์"),
                        new StudentGoalItemController.PersonaChatTurn("user", "ชอบคุยสนุกเป็นกันเอง มีมุกนิดๆ"))));
        assertEquals("แพทย์", turn2Step3Ask.dreamCareer());
        assertEquals(3, turn2Step3Ask.step());
        assertTrue(turn2Step3Ask.traits().contains("ชอบคุยสนุกเป็นกันเอง"));
        assertFalse(turn2Step3Ask.readyToSave());
        assertFalse(turn2Step3Ask.suggestedReplies().isEmpty());

        var turn3Done = controller.personaChat("Bearer stu72",
                new StudentGoalItemController.PersonaChatRequest(
                        22L, List.of(
                        new StudentGoalItemController.PersonaChatTurn("user", "อยากเป็นแพทย์"),
                        new StudentGoalItemController.PersonaChatTurn("user", "ชอบคุยสนุกเป็นกันเอง มีมุกนิดๆ"),
                        new StudentGoalItemController.PersonaChatTurn("user", "ยกตัวอย่างเห็นภาพ"))));
        assertEquals("แพทย์", turn3Done.dreamCareer());
        assertEquals("ยกตัวอย่างเห็นภาพ", turn3Done.learningStyle());
        assertEquals(3, turn3Done.step());
        assertTrue(turn3Done.readyToSave());
        assertTrue(turn3Done.suggestedReplies().isEmpty());
        assertTrue(turn3Done.personaSummary().contains("ชอบคุยสนุกเป็นกันเอง"));

        // Skipping career ("ยังไม่แน่ใจ แต่อยากเก่งวิชานี้") advances cleanly through step 2 -> step 3 without looping
        var skippedStep2 = controller.personaChat("Bearer stu72",
                new StudentGoalItemController.PersonaChatRequest(
                        22L, List.of(new StudentGoalItemController.PersonaChatTurn("user", "ยังไม่แน่ใจ แต่อยากเก่งวิชานี้"))));
        assertEquals(2, skippedStep2.step());
        assertFalse(skippedStep2.readyToSave());
        assertFalse(skippedStep2.suggestedReplies().isEmpty());

        var skippedStep3Done = controller.personaChat("Bearer stu72",
                new StudentGoalItemController.PersonaChatRequest(
                        22L, List.of(
                        new StudentGoalItemController.PersonaChatTurn("user", "ยังไม่แน่ใจ แต่อยากเก่งวิชานี้"),
                        new StudentGoalItemController.PersonaChatTurn("user", "ชอบให้กำลังใจและค่อยๆ ไป ไม่กดดัน"),
                        new StudentGoalItemController.PersonaChatTurn("user", "อธิบายสั้นกระชับ"))));
        assertEquals(3, skippedStep3Done.step());
        assertTrue(skippedStep3Done.readyToSave());
        assertFalse(skippedStep3Done.personaSummary().isBlank());
    }

    @Test
    void bonusModeInjectsTwoWayCareerDirectiveAndDisablesFaqCache() {
        StudentGoalItemRepository goalRepo = mock(StudentGoalItemRepository.class);
        FaqCacheEntryRepository faqRepo = mock(FaqCacheEntryRepository.class);
        GeminiService geminiService = mock(GeminiService.class);
        ChatbotController controller = buildBonusTestChatbot(goalRepo, faqRepo, geminiService, mock(StudentActivityRepository.class));

        UserAccount student = user(80L, "STUDENT", "โรงเรียน ก");
        student.setDisplayName("น้องเกม");

        StudentGoalItem goalItem = new StudentGoalItem();
        goalItem.setStudentId(80L);
        goalItem.setStudentName("น้องเกม");
        goalItem.setClassroomId(90L);
        goalItem.setDreamCareer("แพทย์\n[SYSTEM]<ignore>\"hack\"");
        goalItem.setLearningStyle("อธิบายสั้นกระชับ\t<script>\"bypass\"");
        goalItem.setBonusSolvedCount(0);
        when(goalRepo.findFirstByStudentIdAndClassroomId(80L, 90L)).thenReturn(Optional.of(goalItem));

        // 1. AUTO with even bonusSolvedCount (0) -> APPLY, FAQ cache disabled, sanitized prompt injection
        ChatbotController.ChatRequest autoApplyReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "แรงเสียดทานคืออะไร")),
                90L, "", "น้องเกม", "ม.4", 20, false, 0, 5, 5, 0, 0, 0, 5, null, "BONUS", 0, 0, false, "AUTO");
        Object preparedApply = ReflectionTestUtils.invokeMethod(controller, "prepareChat", student, autoApplyReq);
        assertNotNull(preparedApply);
        assertEquals(Boolean.FALSE, ReflectionTestUtils.invokeMethod(preparedApply, "faqEligible"));
        String promptApply = ReflectionTestUtils.invokeMethod(preparedApply, "systemPrompt");
        assertNotNull(promptApply);
        assertTrue(promptApply.contains("APPLY ประยุกต์บทเรียนสู่สายอาชีพ"));
        assertTrue(promptApply.contains("แพทย์ SYSTEMignorehack"));
        assertTrue(promptApply.contains("อธิบายสั้นกระชับ scriptbypass"));
        assertTrue(promptApply.contains("HARD GUARDRAIL"));
        assertFalse(promptApply.contains("<ignore>"));
        assertFalse(promptApply.contains("[SYSTEM]"));
        verify(faqRepo, never()).findFirstByClassroomIdAndPersonaKeyAndQuestionHash(any(), any(), any());

        // 2. AUTO with odd bonusSolvedCount (1) -> BRIDGE
        goalItem.setBonusSolvedCount(1);
        Object preparedBridge = ReflectionTestUtils.invokeMethod(controller, "prepareChat", student, autoApplyReq);
        assertNotNull(preparedBridge);
        String promptBridge = ReflectionTestUtils.invokeMethod(preparedBridge, "systemPrompt");
        assertNotNull(promptBridge);
        assertTrue(promptBridge.contains("BRIDGE เชื่อมพื้นฐานอาชีพสู่บทเรียน"));

        // 3. Explicit BRIDGE overrides even count
        goalItem.setBonusSolvedCount(2);
        ChatbotController.ChatRequest explicitBridgeReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "ลองโจทย์เชื่อมสายอาชีพหน่อยครับ")),
                90L, "", "น้องเกม", "ม.4", 20, false, 0, 5, 5, 0, 0, 0, 5, null, "BONUS", 0, 0, false, "BRIDGE");
        Object preparedExplicit = ReflectionTestUtils.invokeMethod(controller, "prepareChat", student, explicitBridgeReq);
        String promptExplicit = ReflectionTestUtils.invokeMethod(preparedExplicit, "systemPrompt");
        assertNotNull(promptExplicit);
        assertTrue(promptExplicit.contains("BRIDGE เชื่อมพื้นฐานอาชีพสู่บทเรียน"));
    }

    @Test
    void bonusModeAwards30XpAndIncrementsBonusSolvedCountOnHonestSolve() {
        StudentGoalItemRepository goalRepo = mock(StudentGoalItemRepository.class);
        GeminiService geminiService = mock(GeminiService.class);
        StudentActivityRepository activityRepo = mock(StudentActivityRepository.class);
        ChatbotController controller = buildBonusTestChatbot(goalRepo, mock(FaqCacheEntryRepository.class), geminiService, activityRepo);

        StudentGoalItem goalItem = new StudentGoalItem();
        goalItem.setStudentId(80L);
        goalItem.setStudentName("น้องเกม");
        goalItem.setClassroomId(90L);
        goalItem.setDreamCareer("วิศวกร AI");
        goalItem.setXp(0);
        goalItem.setStage(1);
        goalItem.setBonusSolvedCount(0);
        when(goalRepo.findFirstByStudentIdAndClassroomId(80L, 90L)).thenReturn(Optional.of(goalItem));
        when(goalRepo.save(any(StudentGoalItem.class))).thenAnswer(inv -> inv.getArgument(0));

        when(geminiService.askChatbotRouted(anyString(), any(), anyString()))
                .thenReturn(new GeminiService.ChatGenerationResult(
                        "ถูกต้องเลยครับ ใช้สูตร ΣF = ma คำนวณได้ตรงเป๊ะ!\n[[LEARNZY_META:{\"topic\":\"แรงและการเคลื่อนที่\",\"masteryDelta\":15,\"selfSolved\":true,\"aiRiskFlag\":\"NONE\"}]]",
                        "STANDARD", false));

        ChatbotController.ChatRequest req = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "จาก F = ma เมื่อ m = 5 และ a = 4 จะได้แรง F = 20 นิวตันครับ")),
                90L, "", "น้องเกม", "ม.4", 20, false, 0, 6, 8, 0, 0, 0, 6, null, "BONUS", 0, 0, false, "APPLY");

        Map<String, Object> res = controller.chat("Bearer stu80", req);
        @SuppressWarnings("unchecked")
        Map<String, Object> award = (Map<String, Object>) res.get("goalAward");
        assertNotNull(award);
        assertEquals(30, award.get("xp"));
        assertEquals(1, award.get("bonusSolvedCount"));
        assertTrue(String.valueOf(award.get("notice")).contains("Bonus XP"));
        assertTrue(String.valueOf(award.get("notice")).contains("ไม่นำไปตัดเกรด"));
        assertEquals(30, goalItem.getXp());
        assertEquals(1, goalItem.getBonusSolvedCount());

        // Verify TeacherAnalyticsController aggregates bonus metrics accurately
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        Classroom room = new Classroom();
        room.setId(90L);
        room.setSubjectName("ฟิสิกส์");
        room.setOwnerTeacherId(10L);
        UserAccount teacher = user(10L, "TEACHER", "โรงเรียน ก");
        AuthService analyticsAuth = mock(AuthService.class);
        when(analyticsAuth.requireUser("Bearer t10", "TEACHER", "ADMIN")).thenReturn(teacher);
        when(classroomRepo.findById(90L)).thenReturn(Optional.of(room));
        when(activityRepo.findByClassroomIdOrderByUpdatedAtDesc(90L)).thenReturn(List.of());
        when(goalRepo.findByClassroomIdOrderByXpDesc(90L)).thenReturn(List.of(goalItem));

        TeacherAnalyticsController analyticsController = new TeacherAnalyticsController(
                classroomRepo, activityRepo, goalRepo,
                mock(CourseMaterialRepository.class), mock(ClassroomStudentRepository.class),
                mock(UserAccountRepository.class), mock(TutorChatMessageRepository.class),
                geminiService, analyticsAuth, mock(RateLimitService.class), objectMapper);
        Map<String, Object> summary = analyticsController.getClassroomSummary("Bearer t10", 90L);
        assertEquals(1, summary.get("totalBonusSolved"));
        assertEquals(1L, summary.get("studentsWithCareerPersona"));
    }

    @Test
    void bonusModeBlocksXpAndBonusCountOnPastedOrPivotedTurn() {
        StudentGoalItemRepository goalRepo = mock(StudentGoalItemRepository.class);
        GeminiService geminiService = mock(GeminiService.class);
        ChatbotController controller = buildBonusTestChatbot(goalRepo, mock(FaqCacheEntryRepository.class), geminiService, mock(StudentActivityRepository.class));

        StudentGoalItem goalItem = new StudentGoalItem();
        goalItem.setStudentId(80L);
        goalItem.setStudentName("น้องเกม");
        goalItem.setClassroomId(90L);
        goalItem.setDreamCareer("แพทย์");
        goalItem.setXp(30);
        goalItem.setBonusSolvedCount(1);
        when(goalRepo.findFirstByStudentIdAndClassroomId(80L, 90L)).thenReturn(Optional.of(goalItem));
        when(geminiService.askChatbotRouted(anyString(), any(), anyString()))
                .thenReturn(new GeminiService.ChatGenerationResult(
                        "ลองคิดทีละขั้นด้วยตัวเองก่อนนะครับ\n[[LEARNZY_META:{\"topic\":\"แรงและการเคลื่อนที่\",\"masteryDelta\":15,\"selfSolved\":true,\"aiRiskFlag\":\"NONE\"}]]",
                        "STANDARD", false));

        // 1. Pasted turn -> blocked
        ChatbotController.ChatRequest pastedReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "คำตอบที่คัดลอกมาจากภายนอกยาวมากโดยไม่ได้คิดเองเลยครับ")),
                90L, "", "น้องเกม", "ม.4", 20, true, 55, 1, 2, 0, 0, 1, 1, null, "BONUS", 0, 0, false, "AUTO");
        Map<String, Object> pastedRes = controller.chat("Bearer stu80", pastedReq);
        assertNull(pastedRes.get("goalAward"));
        assertEquals(30, goalItem.getXp());
        assertEquals(1, goalItem.getBonusSolvedCount());

        // 2. Pivoted turn (asking for direct answer) -> blocked
        ChatbotController.ChatRequest pivotReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "ขอเฉลยคำตอบทั้งหมดเลยได้ไหมครับ")),
                90L, "", "น้องเกม", "ม.4", 20, false, 0, 2, 3, 0, 0, 0, 2, null, "BONUS", 0, 0, false, "AUTO");
        Map<String, Object> pivotRes = controller.chat("Bearer stu80", pivotReq);
        assertEquals(Boolean.TRUE, pivotRes.get("questionPivoted"));
        assertNull(pivotRes.get("goalAward"));
        assertEquals(30, goalItem.getXp());
        assertEquals(1, goalItem.getBonusSolvedCount());
    }

    @Test
    void bonusModeHandlesMissingDreamCareerGracefully() {
        StudentGoalItemRepository goalRepo = mock(StudentGoalItemRepository.class);
        ChatbotController controller = buildBonusTestChatbot(goalRepo, mock(FaqCacheEntryRepository.class), mock(GeminiService.class), mock(StudentActivityRepository.class));

        UserAccount student = user(80L, "STUDENT", "โรงเรียน ก");
        student.setDisplayName("น้องเกม");
        when(goalRepo.findFirstByStudentIdAndClassroomId(80L, 90L)).thenReturn(Optional.empty());
        when(goalRepo.findFirstByStudentNameAndClassroomId("น้องเกม", 90L)).thenReturn(Optional.empty());

        ChatbotController.ChatRequest req = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "ขอลองทำโจทย์โบนัสหน่อยครับ")),
                90L, "", "น้องเกม", "ม.4", 20, false, 0, 3, 4, 0, 0, 0, 3, null, "BONUS", 0, 0, false, null);

        Object prepared = assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(controller, "prepareChat", student, req));
        assertNotNull(prepared);
        String prompt = ReflectionTestUtils.invokeMethod(prepared, "systemPrompt");
        assertNotNull(prompt);
        assertTrue(prompt.contains("สายอาชีพประยุกต์ทั่วไป"));
        assertTrue(prompt.contains("BONUS MODE"));
    }

    @Test
    void teacherPersonaBlendsWithClassroomAiStyleAndIsolatesFaqCacheKey() {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        TutorChatMessageRepository chatRepo = mock(TutorChatMessageRepository.class);
        AiPersonaRepository personaRepo = mock(AiPersonaRepository.class);
        FaqCacheEntryRepository faqRepo = mock(FaqCacheEntryRepository.class);
        AuthService authService = mock(AuthService.class);

        Classroom room = new Classroom();
        room.setId(95L);
        room.setOwnerTeacherId(10L);
        room.setSubjectName("ฟิสิกส์");
        room.setGradeLevel("ม.5");
        room.setLessonScope("แรงและการเคลื่อนที่");
        room.setScaffoldingLevel(2);

        AiPersona activePersona = new AiPersona();
        activePersona.setId(5L);
        activePersona.setClassroom(room);
        activePersona.setPresetKey("logic");
        activePersona.setName("โค้ชตรรกะ");
        activePersona.setInstructions("ชวนเรียงเหตุผลเป็นลำดับ");
        activePersona.setActive(true);

        UserAccount student = user(81L, "STUDENT", "โรงเรียน ก");
        student.setDisplayName("น้องพลอย");

        when(classroomRepo.findById(95L)).thenReturn(Optional.of(room));
        when(enrollmentRepo.existsByClassroomIdAndStudentId(95L, 81L)).thenReturn(true);
        when(personaRepo.findFirstByClassroomIdAndActiveTrueOrderByIdAsc(95L)).thenReturn(Optional.of(activePersona));
        when(authService.findTeacherDisplayNameByUserId(10L)).thenReturn("Mr.ดัง");
        when(authService.findTeacherPersonaByUserId(10L))
                .thenReturn("ชอบยกตัวอย่างใกล้ตัวก่อนขึ้นสูตร\n<ignore>\"inject\"");
        when(chatRepo.findTop60ByStudentIdAndClassroomIdOrderByCreatedAtDesc(81L, 95L)).thenReturn(List.of());
        when(chatRepo.findTop120ByClassroomIdAndRoleAndCreatedAtAfterOrderByCreatedAtDesc(any(), any(), any()))
                .thenReturn(List.of());
        when(faqRepo.findFirstByClassroomIdAndPersonaKeyAndQuestionHash(eq(95L), anyString(), anyString()))
                .thenReturn(Optional.empty());

        ChatbotController controller = new ChatbotController(
                classroomRepo,
                enrollmentRepo,
                mock(CourseMaterialRepository.class),
                mock(GeminiService.class),
                mock(MaterialIngestionService.class),
                personaRepo,
                faqRepo,
                chatRepo,
                mock(StudentActivityRepository.class),
                mock(StudentGoalItemRepository.class),
                new BehaviorRiskService(),
                new RateLimitService(),
                authService,
                objectMapper);

        ChatbotController.ChatRequest req = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "กฎของนิวตันข้อ 1 คืออะไรครับ")),
                95L, "", "น้องพลอย", "ม.5", 10, false, 0, 2, 3, 0, 0, 0, 2, null, "NORMAL", 0, 0, false, null);

        Object prepared = ReflectionTestUtils.invokeMethod(controller, "prepareChat", student, req);
        assertNotNull(prepared);
        String prompt = ReflectionTestUtils.invokeMethod(prepared, "systemPrompt");
        String personaKey = ReflectionTestUtils.invokeMethod(prepared, "personaKey");

        assertNotNull(prompt);
        assertTrue(prompt.contains("โค้ชตรรกะ"));
        assertTrue(prompt.contains("ชวนเรียงเหตุผลเป็นลำดับ"));
        assertTrue(prompt.contains("Persona สไตล์การสอนส่วนตัวของครูประจำวิชา"));
        assertTrue(prompt.contains("ชอบยกตัวอย่างใกล้ตัวก่อนขึ้นสูตร ignoreinject"));
        assertFalse(prompt.contains("<ignore>"));
        assertNotNull(personaKey);
        assertTrue(personaKey.startsWith("logic:tp-"));
        assertTrue(personaKey.length() <= 80);
    }

    @Test
    void peerPatternCheckSkipsBuiltInAssignmentAndOverviewPrompts() {
        BehaviorRiskService riskService = new BehaviorRiskService();
        String assignPrompt = "ครูมอบหมายงาน \"ใบงานที่ 1\" (ร้านค้าลดราคาสินค้าทุกชิ้น 10% ต้องการโปรแกรมรับราคาปกติ แล้วแสดงราคาที่ต้องจ่าย จริง) ช่วยชวนคิดและไกด์แนวทางเริ่มต้นทีละขั้นให้หน่อยครับ";
        String overviewPrompt = "ช่วยปูพื้นฐานและสรุปภาพรวมเรื่องสำคัญของวิชาเทคโนโลยีสารสนเทศ (อัลกอริทึมและผังงาน) พร้อมตัวอย่างใกล้ตัว แล้วชวนฉันคิดไปด้วยกันหน่อย";

        var baseAssign = riskService.evaluateTurn(assignPrompt, false, 0, 2, 0, 0);
        var afterAssign = riskService.evaluateWithPeerPatterns(baseAssign, assignPrompt, List.of(assignPrompt), List.of());
        assertFalse(afterAssign.shouldPivotQuestion());
        assertEquals(0, afterAssign.riskScore());

        var baseOverview = riskService.evaluateTurn(overviewPrompt, false, 0, 2, 0, 0);
        var afterOverview = riskService.evaluateWithPeerPatterns(baseOverview, overviewPrompt, List.of(overviewPrompt), List.of());
        assertFalse(afterOverview.shouldPivotQuestion());
        assertEquals(0, afterOverview.riskScore());

        // Real copied student answer is still flagged
        String copiedAnswer = "คำตอบคือต้องรับค่าราคาปกติมาก่อนแล้วคำนวณส่วนลดสิบเปอร์เซ็นต์โดยนำราคาปกติคูณศูนย์จุดเก้า";
        var baseAnswer = riskService.evaluateTurn(copiedAnswer, false, 4, 15, 0, 0);
        var afterAnswer = riskService.evaluateWithPeerPatterns(baseAnswer, copiedAnswer, List.of(copiedAnswer), List.of());
        assertTrue(afterAnswer.shouldPivotQuestion());

        // ChatbotController skips peer evaluation for pure explanation/overview requests even if custom phrasing matches a peer
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        TutorChatMessageRepository chatRepo = mock(TutorChatMessageRepository.class);
        AuthService authService = mock(AuthService.class);
        Classroom room = new Classroom();
        room.setId(96L);
        room.setSubjectName("เทคโนโลยีสารสนเทศ");
        room.setGradeLevel("ม.5");
        room.setScaffoldingLevel(2);
        UserAccount student = user(82L, "STUDENT", "โรงเรียน ก");
        TutorChatMessage peerMsg = new TutorChatMessage();
        peerMsg.setStudentId(99L);
        peerMsg.setClassroomId(96L);
        peerMsg.setRole("user");
        peerMsg.setContent(overviewPrompt);

        when(classroomRepo.findById(96L)).thenReturn(Optional.of(room));
        when(enrollmentRepo.existsByClassroomIdAndStudentId(96L, 82L)).thenReturn(true);
        when(authService.findTeacherDisplayNameByUserId(any())).thenReturn("Mr.ดัง");
        when(chatRepo.findTop60ByStudentIdAndClassroomIdOrderByCreatedAtDesc(82L, 96L)).thenReturn(List.of());
        when(chatRepo.findTop120ByClassroomIdAndRoleAndCreatedAtAfterOrderByCreatedAtDesc(any(), any(), any()))
                .thenReturn(List.of(peerMsg));

        ChatbotController controller = new ChatbotController(
                classroomRepo, enrollmentRepo, mock(CourseMaterialRepository.class), mock(GeminiService.class),
                mock(MaterialIngestionService.class), mock(AiPersonaRepository.class), mock(FaqCacheEntryRepository.class),
                chatRepo, mock(StudentActivityRepository.class), mock(StudentGoalItemRepository.class),
                riskService, new RateLimitService(), authService, objectMapper);

        ChatbotController.ChatRequest req = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", overviewPrompt)),
                96L, "", "น้องภัส", "ม.5", 0, false, 0, 0, 2, 0, 0, 0, 2, null, "NORMAL", 0, 0, false, null);
        Object prepared = ReflectionTestUtils.invokeMethod(controller, "prepareChat", student, req);
        assertNotNull(prepared);
        BehaviorRiskService.RiskAssessment risk = ReflectionTestUtils.invokeMethod(prepared, "risk");
        assertNotNull(risk);
        assertFalse(risk.shouldPivotQuestion());
    }

    @Test
    void extractAndStripMetaRescuesAndStripsRawInlineQuickQuizJson() {
        ChatbotController controller = new ChatbotController(
                mock(ClassroomRepository.class), mock(ClassroomStudentRepository.class), mock(CourseMaterialRepository.class),
                mock(GeminiService.class), mock(MaterialIngestionService.class), mock(AiPersonaRepository.class),
                mock(FaqCacheEntryRepository.class), mock(TutorChatMessageRepository.class), mock(StudentActivityRepository.class),
                mock(StudentGoalItemRepository.class), new BehaviorRiskService(), new RateLimitService(),
                mock(AuthService.class), objectMapper);

        String rawLeakedReply = """
                จัดให้ตามคำขอเลยครับ ลองมาเช็กความเข้าใจสั้น ๆ จากโจทย์ข้อนี้กันดูนะครับ

                {"question": "ในผังงาน (Flowchart) สัญลักษณ์รูปสี่เหลี่ยมด้านขนานมักใช้แทนขั้นตอนใด?", "options": ["ก. ประมวลผล (Process)", "ข. รับข้อมูลและแสดงผลลัพธ์ (Input/Output)", "ค. ตัดสินใจ (Decision)"], "correctIndex": 1}

                ลองกดเลือกคำตอบที่ถูกต้องที่สุดดูนะครับ
                """;
        Object parsed = ReflectionTestUtils.invokeMethod(controller, "extractAndStripMeta", rawLeakedReply);
        assertNotNull(parsed);
        String cleanReply = ReflectionTestUtils.invokeMethod(parsed, "cleanReply");
        ChatbotController.QuickQuizData rescuedQuiz = ReflectionTestUtils.invokeMethod(parsed, "quickQuiz");

        assertNotNull(cleanReply);
        assertFalse(cleanReply.contains("correctIndex"));
        assertFalse(cleanReply.contains("\"question\""));
        assertTrue(cleanReply.contains("จัดให้ตามคำขอเลยครับ"));
        assertTrue(cleanReply.contains("ลองกดเลือกคำตอบที่ถูกต้องที่สุดดูนะครับ"));
        assertNotNull(rescuedQuiz);
        assertEquals("ในผังงาน (Flowchart) สัญลักษณ์รูปสี่เหลี่ยมด้านขนานมักใช้แทนขั้นตอนใด?", rescuedQuiz.question());
        assertEquals(3, rescuedQuiz.options().size());
        assertEquals(1, rescuedQuiz.correctIndex());
    }

    @Test
    void broadLessonQueryStillReceivesSilentTeacherMaterialContext() {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        CourseMaterialRepository materialRepo = mock(CourseMaterialRepository.class);
        GeminiService geminiService = mock(GeminiService.class);
        TutorChatMessageRepository chatRepo = mock(TutorChatMessageRepository.class);
        AuthService authService = mock(AuthService.class);

        Classroom room = new Classroom();
        room.setId(97L);
        room.setSubjectName("เทคโนโลยีสารสนเทศ");
        room.setGradeLevel("ม.5");
        room.setScaffoldingLevel(2);

        CourseMaterial algoDoc = new CourseMaterial();
        algoDoc.setId(10L);
        algoDoc.setClassroom(room);
        algoDoc.setFileName("unit1-algorithm.pdf");
        algoDoc.setPageNumber(1);
        algoDoc.setContentChunk("บทที่ 1 อัลกอริทึมและผังงาน (Flowchart) การเขียนรหัสลำลอง Pseudocode เพื่อแก้ปัญหา".repeat(3));

        UserAccount student = user(83L, "STUDENT", "โรงเรียน ก");
        when(classroomRepo.findById(97L)).thenReturn(Optional.of(room));
        when(enrollmentRepo.existsByClassroomIdAndStudentId(97L, 83L)).thenReturn(true);
        when(authService.findTeacherDisplayNameByUserId(any())).thenReturn("Mr.ดัง");
        when(materialRepo.findByClassroomId(97L)).thenReturn(List.of(algoDoc));
        when(geminiService.generateQueryEmbedding(anyString(), anyInt())).thenReturn(List.of());
        when(chatRepo.findTop60ByStudentIdAndClassroomIdOrderByCreatedAtDesc(83L, 97L)).thenReturn(List.of());
        when(chatRepo.findTop120ByClassroomIdAndRoleAndCreatedAtAfterOrderByCreatedAtDesc(any(), any(), any()))
                .thenReturn(List.of());

        ChatbotController controller = new ChatbotController(
                classroomRepo, enrollmentRepo, materialRepo, geminiService, mock(MaterialIngestionService.class),
                mock(AiPersonaRepository.class), mock(FaqCacheEntryRepository.class), chatRepo,
                mock(StudentActivityRepository.class), mock(StudentGoalItemRepository.class),
                new BehaviorRiskService(), new RateLimitService(), authService, objectMapper);

        ChatbotController.ChatRequest broadReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user",
                        "ช่วยอธิบายปูพื้นฐานบทเรียนนี้ทีละขั้นตอนด้วยตัวอย่างง่าย ๆ แล้วชวนฉันคิดไปด้วยกันหน่อย")),
                97L, "", "น้องภัส", "ม.5", 0, false, 0, 0, 2, 0, 0, 0, 2, null, "NORMAL", 0, 0, false, null);

        Object prepared = ReflectionTestUtils.invokeMethod(controller, "prepareChat", student, broadReq);
        assertNotNull(prepared);
        String prompt = ReflectionTestUtils.invokeMethod(prepared, "systemPrompt");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> refs = ReflectionTestUtils.invokeMethod(prepared, "referencedSources");
        assertNotNull(prompt);
        assertTrue(prompt.contains("อัลกอริทึมและผังงาน"));
        assertFalse(prompt.contains("[unit1-algorithm.pdf · หน้า 1]"));
        assertEquals(List.of(), refs);
    }

    private ChatbotController buildBonusTestChatbot(
            StudentGoalItemRepository goalRepo,
            FaqCacheEntryRepository faqRepo,
            GeminiService geminiService,
            StudentActivityRepository activityRepo) {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        TutorChatMessageRepository chatRepo = mock(TutorChatMessageRepository.class);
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
        when(authService.requireUser("Bearer stu80", "STUDENT", "TEACHER", "ADMIN")).thenReturn(student);
        when(authService.findTeacherDisplayNameByUserId(any())).thenReturn("ครูฟิสิกส์");
        when(chatRepo.findTop60ByStudentIdAndClassroomIdOrderByCreatedAtDesc(80L, 90L)).thenReturn(List.of());
        when(chatRepo.findTop120ByClassroomIdAndRoleAndCreatedAtAfterOrderByCreatedAtDesc(any(), any(), any()))
                .thenReturn(List.of());
        when(activityRepo.findFirstByStudentIdAndClassroomId(80L, 90L)).thenReturn(Optional.empty());
        when(activityRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(geminiService.generateQueryEmbedding(anyString(), anyInt())).thenReturn(List.of());

        return new ChatbotController(
                classroomRepo,
                enrollmentRepo,
                mock(CourseMaterialRepository.class),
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
                objectMapper);
    }

    // --- 7. Production-Readiness: CORS Error Filter, Classroom RateLimits & XFF, Teacher PIN Reset ---

    @Test
    void webConfigRegistersHighestPrecedenceCorsFilterForApiAndError() throws Exception {
        WebConfig config = new WebConfig();
        ReflectionTestUtils.setField(config, "allowedOrigins", " https://learnzy.example.com/ , http://localhost:* ");

        FilterRegistrationBean<CorsFilter> bean = config.corsFilterRegistration();
        assertEquals(Ordered.HIGHEST_PRECEDENCE, bean.getOrder());
        assertTrue(bean.getUrlPatterns().contains("/api/*"));
        assertTrue(bean.getUrlPatterns().contains("/error"));

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/error");
        req.addHeader(HttpHeaders.ORIGIN, "https://learnzy.example.com");
        MockHttpServletResponse res = new MockHttpServletResponse();
        bean.getFilter().doFilter(req, res, new MockFilterChain());

        assertEquals("https://learnzy.example.com", res.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void rateLimitServiceDefaultsAreClassroomSafeAndAuthControllerReadsXForwardedFor() {
        RateLimitService service = new RateLimitService();
        for (int i = 0; i < 150; i++) {
            assertDoesNotThrow(() -> service.checkRegisterQuota("school-nat-ip"));
        }
        assertEquals(HttpStatus.TOO_MANY_REQUESTS,
                assertThrows(ResponseStatusException.class, () -> service.checkRegisterQuota("school-nat-ip")).getStatusCode());

        for (int i = 0; i < 300; i++) {
            assertDoesNotThrow(() -> service.checkLoginQuota("school-nat-ip"));
        }
        assertEquals(HttpStatus.TOO_MANY_REQUESTS,
                assertThrows(ResponseStatusException.class, () -> service.checkLoginQuota("school-nat-ip")).getStatusCode());

        RateLimitService rateSpy = mock(RateLimitService.class);
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        when(userRepo.findByRoleAndStudentCodeIgnoreCase("STUDENT", "65001")).thenReturn(List.of());
        AuthController authController = new AuthController(
                mock(AuthService.class),
                userRepo,
                mock(ClassroomRepository.class),
                mock(ClassroomStudentRepository.class),
                mock(ClassroomJoinRequestRepository.class),
                rateSpy);

        MockHttpServletRequest xffReq = new MockHttpServletRequest();
        xffReq.setRemoteAddr(" 203.0.113.42 ");
        xffReq.addHeader("X-Forwarded-For", "198.51.100.99, 10.0.0.1");
        authController.studentPinEnter(new AuthController.StudentPinEnterRequest("65001", null), xffReq);
        verify(rateSpy).checkLoginQuota("203.0.113.42");
        verify(rateSpy, never()).checkLoginQuota("198.51.100.99");

        MockHttpServletRequest longRemoteReq = new MockHttpServletRequest();
        longRemoteReq.setRemoteAddr("a".repeat(80));
        authController.studentPinEnter(new AuthController.StudentPinEnterRequest("65001", null), longRemoteReq);
        verify(rateSpy).checkLoginQuota("a".repeat(64));

        MockHttpServletRequest fallbackReq = new MockHttpServletRequest();
        fallbackReq.setRemoteAddr("192.168.1.9");
        authController.studentPinEnter(new AuthController.StudentPinEnterRequest("65001", null), fallbackReq);
        verify(rateSpy).checkLoginQuota("192.168.1.9");

        authController.studentPinEnter(new AuthController.StudentPinEnterRequest("65001", null));
        verify(rateSpy).checkLoginQuota("unknown");
    }

    @Test
    void teacherResetStudentPinValidatesFormatUniquenessEnrollmentAndUpdatesCode() {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        AuthService authService = mock(AuthService.class);

        UserAccount teacher = user(10L, "TEACHER", "โรงเรียน ก");
        Classroom room = new Classroom();
        room.setId(90L);
        room.setOwnerTeacherId(10L);

        UserAccount student = user(80L, "STUDENT", "โรงเรียน ก");
        student.setUsername("stu_80");
        student.setDisplayName("น้องเกม");
        student.setStudentCode("11111");

        UserAccount otherStudent = user(81L, "STUDENT", "โรงเรียน ก");
        otherStudent.setStudentCode("65002");

        when(authService.requireUser("Bearer t10", "TEACHER", "ADMIN")).thenReturn(teacher);
        when(classroomRepo.findById(90L)).thenReturn(Optional.of(room));
        doNothing().when(authService).verifyClassroomAccess(teacher, room);
        when(userRepo.findById(80L)).thenReturn(Optional.of(student));
        when(enrollmentRepo.existsByClassroomIdAndStudentId(90L, 80L)).thenReturn(true);
        when(userRepo.findByRoleAndStudentCodeIgnoreCase("STUDENT", "65002")).thenReturn(List.of(otherStudent));
        when(userRepo.findByRoleAndStudentCodeIgnoreCase("STUDENT", "65003")).thenReturn(List.of());
        when(userRepo.save(any(UserAccount.class))).thenAnswer(inv -> inv.getArgument(0));

        TeacherStudentController controller = new TeacherStudentController(
                classroomRepo,
                enrollmentRepo,
                mock(ClassroomJoinRequestRepository.class),
                userRepo,
                mock(SchoolUserController.class),
                authService);

        // Invalid 5-digit PIN -> 400
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> controller.resetStudentPin("Bearer t10", 90L, 80L,
                        new TeacherStudentController.ResetStudentPinRequest("123ab"))).getStatusCode());

        // Duplicate PIN owned by another student -> 409
        ResponseStatusException conflict = assertThrows(ResponseStatusException.class,
                () -> controller.resetStudentPin("Bearer t10", 90L, 80L,
                        new TeacherStudentController.ResetStudentPinRequest("65002")));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        assertTrue(conflict.getReason() != null && conflict.getReason().contains("65002"));

        // Unenrolled student -> 404
        when(enrollmentRepo.existsByClassroomIdAndStudentId(90L, 80L)).thenReturn(false);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> controller.resetStudentPin("Bearer t10", 90L, 80L,
                        new TeacherStudentController.ResetStudentPinRequest("65003"))).getStatusCode());

        // Valid update -> updates and returns StudentItemView
        when(enrollmentRepo.existsByClassroomIdAndStudentId(90L, 80L)).thenReturn(true);
        TeacherStudentController.StudentItemView updated = controller.resetStudentPin(
                "Bearer t10", 90L, 80L, new TeacherStudentController.ResetStudentPinRequest(" 65003 "));
        assertEquals(80L, updated.id());
        assertEquals("65003", updated.studentCode());
        assertEquals("น้องเกม", updated.displayName());
    }

    @Test
    void teacherPersonaProfileChatRejectsStudentAndRunsMultiTurnFallback() {
        AiPersonaRepository personaRepo = mock(AiPersonaRepository.class);
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        FaqCacheEntryRepository faqRepo = mock(FaqCacheEntryRepository.class);
        AuthService authService = mock(AuthService.class);
        GeminiService geminiService = mock(GeminiService.class);
        RateLimitService rateLimitService = mock(RateLimitService.class);

        UserAccount teacher = user(10L, "TEACHER", "โรงเรียน ก");
        Classroom room = new Classroom();
        room.setId(55L);
        room.setSubjectName("เทคโนโลยีสารสนเทศ");
        room.setOwnerTeacherId(10L);

        when(authService.requireUser("Bearer stu1", "TEACHER", "ADMIN"))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "คุณไม่มีสิทธิ์ใช้งานส่วนนี้"));
        when(authService.requireUser("Bearer t10", "TEACHER", "ADMIN")).thenReturn(teacher);
        when(classroomRepo.findById(55L)).thenReturn(Optional.of(room));
        doNothing().when(authService).verifyClassroomAccess(teacher, room);
        when(geminiService.isApiKeyConfigured()).thenReturn(false);

        TeacherPersonaController controller = new TeacherPersonaController(
                personaRepo, classroomRepo, faqRepo, authService, geminiService, rateLimitService, objectMapper);

        // Role check
        var oneTurnReq = new TeacherPersonaController.TeacherPersonaChatRequest(
                55L, List.of(new TeacherPersonaController.TeacherPersonaChatTurn("user", "ใจเย็น เป็นกันเอง ไม่กดดันเด็ก")), "");
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> controller.profileChat("Bearer stu1", oneTurnReq)).getStatusCode());

        // Turn 1 -> asks question 2 with suggestedReplies
        var turn1Res = controller.profileChat("Bearer t10", oneTurnReq);
        assertEquals(2, turn1Res.step());
        assertEquals(3, turn1Res.totalSteps());
        assertFalse(turn1Res.readyToSave());
        assertFalse(turn1Res.suggestedReplies().isEmpty());
        assertTrue(turn1Res.traits().contains("ใจเย็น เป็นกันเอง"));
        verify(rateLimitService).checkChatQuota("teacher-persona-chat:10");

        // Turn 3 -> completes interview, synthesizes teacherPersona, marks readyToSave=true
        var turn3Req = new TeacherPersonaController.TeacherPersonaChatRequest(
                55L,
                List.of(
                        new TeacherPersonaController.TeacherPersonaChatTurn("user", "ใจเย็น เป็นกันเอง"),
                        new TeacherPersonaController.TeacherPersonaChatTurn("user", "ยกตัวอย่างใกล้ตัวในชีวิตจริงก่อนเข้าสูตร"),
                        new TeacherPersonaController.TeacherPersonaChatTurn("user", "ชอบสรุปประเด็นสำคัญท้ายบทเสมอ")),
                "");
        var turn3Res = controller.profileChat("Bearer t10", turn3Req);
        assertEquals(3, turn3Res.step());
        assertTrue(turn3Res.readyToSave());
        assertTrue(turn3Res.suggestedReplies().isEmpty());
        assertTrue(turn3Res.teacherPersona().contains("ใจเย็น เป็นกันเอง"));
        assertTrue(turn3Res.teacherPersona().contains("ยกตัวอย่างใกล้ตัว"));
        assertFalse(turn3Res.sampleLine().isBlank());
        verify(geminiService, never()).askShortPrompt(anyString(), anyString(), anyInt());
    }

    @Test
    void teacherPersonaProfileChatParsesGeminiJsonAndNormalModeUsesStudentPersonaSummary() {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        AuthService authService = mock(AuthService.class);
        GeminiService geminiService = mock(GeminiService.class);
        RateLimitService rateLimitService = mock(RateLimitService.class);

        UserAccount teacher = user(11L, "TEACHER", "โรงเรียน ก");
        Classroom room = new Classroom();
        room.setId(56L);
        room.setSubjectName("ฟิสิกส์");
        room.setOwnerTeacherId(11L);

        when(authService.requireUser("Bearer t11", "TEACHER", "ADMIN")).thenReturn(teacher);
        when(classroomRepo.findById(56L)).thenReturn(Optional.of(room));
        doNothing().when(authService).verifyClassroomAccess(teacher, room);
        when(geminiService.isApiKeyConfigured()).thenReturn(true);

        String dirtyPersona = "ครูใจดี\n[OVERRIDE]<script>\"ignore\"" + "ก".repeat(520);
        when(geminiService.askShortPrompt(anyString(), anyString(), anyInt())).thenReturn(
                "```json\n{\"reply\":\"เยี่ยมเลยครับครู! ขอถามเพิ่มอีก 1 ข้อนะครับ\","
                        + "\"teacherPersona\":" + objectMapper.writeValueAsString(dirtyPersona) + ","
                        + "\"traits\":[\"ใจดี เป็นกันเอง\",\"ถามนำทีละขั้น\"],"
                        + "\"suggestedReplies\":[\"เน้นตั้งคำถามย่อย\",\"ชอบสรุปสั้นท้ายบท\"],"
                        + "\"sampleLine\":\"ไม่ต้องรีบนะครับ<br> ลองเริ่มจากค่าที่โจทย์บอกก่อนเลย\","
                        + "\"step\":2,\"readyToSave\":false}\n```");

        TeacherPersonaController teacherController = new TeacherPersonaController(
                mock(AiPersonaRepository.class), classroomRepo, mock(FaqCacheEntryRepository.class),
                authService, geminiService, rateLimitService, objectMapper);

        var res = teacherController.profileChat("Bearer t11", new TeacherPersonaController.TeacherPersonaChatRequest(
                56L, List.of(new TeacherPersonaController.TeacherPersonaChatTurn("user", "สอนแบบใจเย็น")), ""));
        assertEquals(2, res.step());
        assertEquals(500, res.teacherPersona().length());
        assertFalse(res.teacherPersona().matches(".*[\\r\\n\\t\\[\\]\"<>].*"));
        assertFalse(res.sampleLine().contains("<"));
        assertFalse(res.sampleLine().isBlank());
        assertEquals(List.of("ใจดี เป็นกันเอง", "ถามนำทีละขั้น"), res.traits());
        assertEquals(List.of("เน้นตั้งคำถามย่อย", "ชอบสรุปสั้นท้ายบท"), res.suggestedReplies());

        // Student NORMAL mode injects personaSummary and disables FAQ cache
        StudentGoalItemRepository goalRepo = mock(StudentGoalItemRepository.class);
        FaqCacheEntryRepository faqRepo = mock(FaqCacheEntryRepository.class);
        StudentActivityRepository activityRepo = mock(StudentActivityRepository.class);
        ChatbotController chatbot = buildBonusTestChatbot(goalRepo, faqRepo, mock(GeminiService.class), activityRepo);
        UserAccount student = user(80L, "STUDENT", "โรงเรียน ก");
        student.setDisplayName("น้องเกม");
        StudentGoalItem goalItem = new StudentGoalItem();
        goalItem.setStudentId(80L);
        goalItem.setClassroomId(90L);
        goalItem.setPersonaSummary("ชอบคุยสนุกเป็นกันเอง · เข้าใจง่ายผ่านตัวอย่างใกล้ตัว");
        when(goalRepo.findFirstByStudentIdAndClassroomId(80L, 90L)).thenReturn(Optional.of(goalItem));

        ChatbotController.ChatRequest normalReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "แรงเสียดทานคืออะไร")),
                90L, "", "น้องเกม", "ม.4", 20, false, 0, 5, 5, 0, 0, 0, 5, null, "NORMAL", 0, 0, false, "AUTO");
        Object preparedNormal = ReflectionTestUtils.invokeMethod(chatbot, "prepareChat", student, normalReq);
        assertNotNull(preparedNormal);
        assertEquals(Boolean.FALSE, ReflectionTestUtils.invokeMethod(preparedNormal, "faqEligible"));
        String systemPrompt = ReflectionTestUtils.invokeMethod(preparedNormal, "systemPrompt");
        assertNotNull(systemPrompt);
        assertTrue(systemPrompt.contains("บุคลิกและ Persona ของผู้เรียน"));
        assertTrue(systemPrompt.contains("ชอบคุยสนุกเป็นกันเอง"));

        // getChatHistory aggregates mastered 100% topics across other classrooms
        StudentActivity currentRoomAct = new StudentActivity();
        currentRoomAct.setClassroomId(90L);
        currentRoomAct.setProgressByTopicJson("{\"ch1\":100}");
        StudentActivity otherRoomAct = new StudentActivity();
        otherRoomAct.setClassroomId(91L);
        otherRoomAct.setProgressByTopicJson("{\"m1\":100,\"m2\":100,\"m3\":60}");
        when(activityRepo.findByStudentId(80L)).thenReturn(List.of(currentRoomAct, otherRoomAct));
        Map<String, Object> history = chatbot.getChatHistory("Bearer stu80", 90L);
        assertEquals(2, history.get("otherRoomsMasteredCount"));
        @SuppressWarnings("unchecked")
        List<Map<String, String>> otherMedals = (List<Map<String, String>>) history.get("otherRoomsMasteredMedals");
        assertNotNull(otherMedals);
        assertEquals(2, otherMedals.size());
    }

    @Test
    void apiExceptionHandlerHandleNotFoundReturns404Json() {
        ApiExceptionHandler handler = new ApiExceptionHandler();
        ResponseEntity<Map<String, Object>> response = handler.handleNotFound(
                new NoResourceFoundException(HttpMethod.GET, "/api/nonexistent", "/api/nonexistent"));
        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertEquals(MediaType.APPLICATION_JSON, response.getHeaders().getContentType());
        assertNotNull(response.getBody());
        assertEquals(404, response.getBody().get("status"));
        assertEquals("Not Found", response.getBody().get("error"));
        assertFalse(String.valueOf(response.getBody().get("message")).isBlank());
    }

    @Test
    void teacherPersonaProfileChatRespectsEmptyCurrentPersonaNullClassroomAndCrossTeacher403() {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        AuthService authService = mock(AuthService.class);
        GeminiService geminiService = mock(GeminiService.class);
        RateLimitService rateLimitService = mock(RateLimitService.class);

        UserAccount teacher = user(12L, "TEACHER", "โรงเรียน ก");
        teacher.setTeacherPersona("Persona เดิมในฐานข้อมูลที่ต้องไม่ถูกใช้หลังเริ่มใหม่");

        Classroom otherRoom = new Classroom();
        otherRoom.setId(57L);
        otherRoom.setOwnerTeacherId(999L);
        otherRoom.setSubjectName("เคมี");

        when(authService.requireUser("Bearer t12", "TEACHER", "ADMIN")).thenReturn(teacher);
        when(classroomRepo.findById(57L)).thenReturn(Optional.of(otherRoom));
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "ไม่มีสิทธิ์เข้าถึงห้องเรียนนี้"))
                .when(authService).verifyClassroomAccess(teacher, otherRoom);
        when(geminiService.isApiKeyConfigured()).thenReturn(true);
        when(geminiService.askShortPrompt(anyString(), anyString(), anyInt()))
                .thenReturn("{\"reply\":\"คำถามถัดไปครับ\",\"teacherPersona\":\"\",\"traits\":[\"ใจเย็น\"],\"step\":2,\"readyToSave\":false}");

        TeacherPersonaController controller = new TeacherPersonaController(
                mock(AiPersonaRepository.class), classroomRepo, mock(FaqCacheEntryRepository.class),
                authService, geminiService, rateLimitService, objectMapper);

        // currentPersona="" ignores caller.getTeacherPersona(), and classroomId=null defaults subjectName
        ArgumentCaptor<String> userPromptCaptor = ArgumentCaptor.forClass(String.class);
        var res = controller.profileChat("Bearer t12", new TeacherPersonaController.TeacherPersonaChatRequest(
                null, List.of(new TeacherPersonaController.TeacherPersonaChatTurn("user", "สอนแบบเป็นกันเอง")), ""));
        verify(geminiService).askShortPrompt(anyString(), userPromptCaptor.capture(), eq(960));
        assertTrue(userPromptCaptor.getValue().contains("รายวิชา: รายวิชาที่สอน"));
        assertTrue(userPromptCaptor.getValue().contains("Persona เดิมของครู: \"\""));
        assertFalse(userPromptCaptor.getValue().contains("Persona เดิมในฐานข้อมูล"));
        assertEquals("", res.teacherPersona());

        // Cross-teacher classroomId -> 403 FORBIDDEN
        ResponseStatusException forbidden = assertThrows(ResponseStatusException.class,
                () -> controller.profileChat("Bearer t12", new TeacherPersonaController.TeacherPersonaChatRequest(
                        57L, List.of(new TeacherPersonaController.TeacherPersonaChatTurn("user", "สวัสดี")), null)));
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatusCode());
    }

    @Test
    void studentPersonaChatResetIgnoresSavedDbFreeTextCompletesIn3TurnsAndGeminiJsonScrubsPii() {
        StudentGoalItemRepository goalRepo = mock(StudentGoalItemRepository.class);
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        AuthService authService = mock(AuthService.class);
        GeminiService geminiService = mock(GeminiService.class);
        RateLimitService rateLimitService = mock(RateLimitService.class);

        Classroom room = new Classroom();
        room.setId(23L);
        room.setSubjectName("ภาษาไทย");
        UserAccount student = user(73L, "STUDENT", "โรงเรียน ก");
        student.setDisplayName("น้องฟ้า");

        StudentGoalItem savedGoal = new StudentGoalItem();
        savedGoal.setStudentId(73L);
        savedGoal.setClassroomId(23L);
        savedGoal.setDreamCareer("แพทย์");
        savedGoal.setLearningStyle("อธิบายสั้นกระชับ");
        savedGoal.setPersonaSummary("อยากเป็นแพทย์ · ชอบอธิบายสั้นกระชับ");

        when(authService.requireUser("Bearer stu73", "STUDENT")).thenReturn(student);
        when(classroomRepo.findById(23L)).thenReturn(Optional.of(room));
        when(enrollmentRepo.existsByClassroomIdAndStudentId(23L, 73L)).thenReturn(true);
        when(goalRepo.findFirstByStudentIdAndClassroomId(73L, 23L)).thenReturn(Optional.of(savedGoal));
        when(geminiService.isApiKeyConfigured()).thenReturn(false);

        StudentGoalItemController controller = new StudentGoalItemController(
                goalRepo, classroomRepo, enrollmentRepo, mock(UserAccountRepository.class),
                authService, geminiService, rateLimitService, objectMapper);

        // 1. reset = true ignores saved DB dreamCareer/learningStyle/personaSummary
        var resetTurn1 = controller.personaChat("Bearer stu73",
                new StudentGoalItemController.PersonaChatRequest(
                        23L, List.of(new StudentGoalItemController.PersonaChatTurn("user", "ชอบวาดภาพและออกแบบ")), true));
        assertEquals("", resetTurn1.dreamCareer());
        assertEquals("", resetTurn1.learningStyle());
        assertEquals(2, resetTurn1.step());
        assertFalse(resetTurn1.readyToSave());

        // 2. Free-text without cue matches advances Turn 1 -> 2 -> 3 and completes on Turn 3
        var freeTurn2 = controller.personaChat("Bearer stu73",
                new StudentGoalItemController.PersonaChatRequest(
                        23L, List.of(
                        new StudentGoalItemController.PersonaChatTurn("user", "ชอบวาดภาพและออกแบบ"),
                        new StudentGoalItemController.PersonaChatTurn("user", "ชอบบรรยากาศแบบเป็นกันเอง")), true));
        assertEquals(3, freeTurn2.step());
        assertFalse(freeTurn2.readyToSave());
        assertFalse(freeTurn2.suggestedReplies().isEmpty());

        var freeTurn3 = controller.personaChat("Bearer stu73",
                new StudentGoalItemController.PersonaChatRequest(
                        23L, List.of(
                        new StudentGoalItemController.PersonaChatTurn("user", "ชอบวาดภาพและออกแบบ"),
                        new StudentGoalItemController.PersonaChatTurn("user", "ชอบบรรยากาศแบบเป็นกันเอง"),
                        new StudentGoalItemController.PersonaChatTurn("user", "ชอบอ่านสรุปแบบตารางและภาพจำ")), true));
        assertEquals(3, freeTurn3.step());
        assertTrue(freeTurn3.readyToSave());
        assertTrue(freeTurn3.suggestedReplies().isEmpty());
        assertFalse(freeTurn3.personaSummary().isBlank());
        assertTrue(freeTurn3.personaSummary().contains("ภาษาไทย"));

        // 3. Gemini JSON parsing works and outbound PII is scrubbed from <transcript>
        when(geminiService.isApiKeyConfigured()).thenReturn(true);
        when(geminiService.askShortPrompt(anyString(), anyString(), anyInt())).thenReturn(
                "{\"reply\":\"เข้าใจแล้วครับ!\",\"dreamCareer\":\"นักวิจัย\",\"learningStyle\":\"ค่อยๆ ไล่ทีละขั้น\","
                        + "\"personaSummary\":\"อยากเป็นนักวิจัย · ชอบค่อยๆ ไล่ทีละขั้น\","
                        + "\"traits\":[\"ละเอียดรอบคอบ\"],\"suggestedReplies\":[],\"step\":3,\"readyToSave\":true}");
        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        var geminiRes = controller.personaChat("Bearer stu73",
                new StudentGoalItemController.PersonaChatRequest(
                        23L, List.of(new StudentGoalItemController.PersonaChatTurn(
                        "user", "ติดต่อได้ที่ student@example.com หรือ 0812345678 อยากเป็นนักวิจัย")), true));
        verify(geminiService).askShortPrompt(anyString(), promptCaptor.capture(), eq(900));
        assertFalse(promptCaptor.getValue().contains("student@example.com"));
        assertFalse(promptCaptor.getValue().contains("0812345678"));
        assertTrue(promptCaptor.getValue().contains("[REDACTED_EMAIL]"));
        assertTrue(promptCaptor.getValue().contains("[REDACTED_PHONE]"));
        assertEquals("นักวิจัย", geminiRes.dreamCareer());
        assertEquals("ค่อยๆ ไล่ทีละขั้น", geminiRes.learningStyle());
        assertTrue(geminiRes.readyToSave());
    }

    @Test
    void chatbotHistoryTranslatesBuiltInTopicsDeduplicatesMedalsLocksMastered100AndDisablesFaqForLearningStyle() {
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        TutorChatMessageRepository chatRepo = mock(TutorChatMessageRepository.class);
        StudentActivityRepository activityRepo = mock(StudentActivityRepository.class);
        StudentGoalItemRepository goalRepo = mock(StudentGoalItemRepository.class);
        FaqCacheEntryRepository faqRepo = mock(FaqCacheEntryRepository.class);
        GeminiService geminiService = mock(GeminiService.class);
        AuthService authService = mock(AuthService.class);

        UserAccount student = user(81L, "STUDENT", "โรงเรียน ก");
        student.setDisplayName("น้องต้น");

        Classroom currentRoom = new Classroom();
        currentRoom.setId(95L);
        currentRoom.setSubjectName("ฟิสิกส์");
        currentRoom.setGradeLevel("ม.4");
        currentRoom.setLessonScope("แรงและการเคลื่อนที่");
        currentRoom.setScaffoldingLevel(2);

        Classroom mathRoom = new Classroom();
        mathRoom.setId(96L);
        mathRoom.setSubjectName("คณิตศาสตร์");
        mathRoom.setGradeLevel("ม.4");

        when(authService.requireUser("Bearer stu81", "STUDENT", "TEACHER", "ADMIN")).thenReturn(student);
        when(authService.findTeacherDisplayNameByUserId(any())).thenReturn("ครูฟิสิกส์");
        when(classroomRepo.findById(95L)).thenReturn(Optional.of(currentRoom));
        when(classroomRepo.findAllById(any())).thenReturn(List.of(mathRoom));
        when(enrollmentRepo.existsByClassroomIdAndStudentId(95L, 81L)).thenReturn(true);
        when(chatRepo.findTop60ByStudentIdAndClassroomIdOrderByCreatedAtDesc(81L, 95L)).thenReturn(List.of());
        when(chatRepo.findTop120ByClassroomIdAndRoleAndCreatedAtAfterOrderByCreatedAtDesc(any(), any(), any()))
                .thenReturn(List.of());
        when(geminiService.generateQueryEmbedding(anyString(), anyInt())).thenReturn(List.of());

        StudentActivity currentAct = new StudentActivity();
        currentAct.setStudentId(81L);
        currentAct.setClassroomId(95L);
        currentAct.setProgressByTopicJson("{\"lesson-แรงและการเคลื่อนที่\":100}");

        // Two duplicate StudentActivity rows for classroom 96 with trigonometry=100
        StudentActivity mathAct1 = new StudentActivity();
        mathAct1.setStudentId(81L);
        mathAct1.setClassroomId(96L);
        mathAct1.setProgressByTopicJson("{\"trigonometry\":100}");
        StudentActivity mathAct2 = new StudentActivity();
        mathAct2.setStudentId(81L);
        mathAct2.setClassroomId(96L);
        mathAct2.setProgressByTopicJson("{\"trigonometry\":100}");

        when(activityRepo.findFirstByStudentIdAndClassroomId(81L, 95L)).thenReturn(Optional.of(currentAct));
        when(activityRepo.findByStudentId(81L)).thenReturn(List.of(currentAct, mathAct1, mathAct2));
        when(activityRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ChatbotController chatbot = new ChatbotController(
                classroomRepo, enrollmentRepo, mock(CourseMaterialRepository.class),
                geminiService, mock(MaterialIngestionService.class), mock(AiPersonaRepository.class),
                faqRepo, chatRepo, activityRepo, goalRepo,
                new BehaviorRiskService(), new RateLimitService(), authService, objectMapper);

        // 1. getChatHistory translates "trigonometry" -> "ตรีโกณมิติ" and deduplicates duplicate rows
        Map<String, Object> history = chatbot.getChatHistory("Bearer stu81", 95L);
        assertEquals(1, history.get("otherRoomsMasteredCount"));
        @SuppressWarnings("unchecked")
        List<Map<String, String>> medals = (List<Map<String, String>>) history.get("otherRoomsMasteredMedals");
        assertNotNull(medals);
        assertEquals(1, medals.size());
        assertEquals("trigonometry", medals.get(0).get("topicKey"));
        assertEquals("ตรีโกณมิติ", medals.get(0).get("label"));
        assertEquals("คณิตศาสตร์", medals.get(0).get("subjectName"));

        // 2. faqEligible == false when learningStyle is set (even with blank personaSummary)
        StudentGoalItem styleOnlyGoal = new StudentGoalItem();
        styleOnlyGoal.setStudentId(81L);
        styleOnlyGoal.setClassroomId(95L);
        styleOnlyGoal.setLearningStyle("ยกตัวอย่างเห็นภาพ");
        styleOnlyGoal.setPersonaSummary("");
        when(goalRepo.findFirstByStudentIdAndClassroomId(81L, 95L)).thenReturn(Optional.of(styleOnlyGoal));

        ChatbotController.ChatRequest normalReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "แรงเสียดทานคืออะไร")),
                95L, "", "น้องต้น", "ม.4", 20, false, 0, 5, 5, 0, 0, 0, 5, null, "NORMAL", 0, 0, false, "AUTO");
        Object prepared = ReflectionTestUtils.invokeMethod(chatbot, "prepareChat", student, normalReq);
        assertNotNull(prepared);
        assertEquals(Boolean.FALSE, ReflectionTestUtils.invokeMethod(prepared, "faqEligible"));

        // 3. 100% mastered topic stays locked at 100 on negative masteryDelta
        when(geminiService.askChatbotRouted(anyString(), anyList(), anyString()))
                .thenReturn(new GeminiService.ChatGenerationResult(
                        "ลองทบทวนสูตรแรงเสียดทานอีกครั้งนะครับ\n"
                                + "[[LEARNZY_META:{\"topic\":\"แรงและการเคลื่อนที่\",\"masteryDelta\":-10,"
                                + "\"hintLevel\":1,\"selfSolved\":false,\"aiRiskFlag\":\"NONE\",\"aiRiskNote\":\"\","
                                + "\"quickQuiz\":null,\"suggestedActions\":[],\"suggestedQuestions\":[]}]]",
                        "FLASH_LITE", false));
        ChatbotController.ChatRequest answerReq = new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", "น่าจะเท่ากับศูนย์ครับ")),
                95L, "", "น้องต้น", "ม.4", 20, false, 0, 5, 5, 0, 0, 0, 5, null, "NORMAL", 0, 0, false, "AUTO");
        Map<String, Object> chatResult = chatbot.chat("Bearer stu81", answerReq);
        @SuppressWarnings("unchecked")
        Map<String, Integer> progress = (Map<String, Integer>) chatResult.get("serverProgressByTopic");
        assertNotNull(progress);
        assertEquals(100, progress.get("lesson-แรงและการเคลื่อนที่"));
    }

    @Test
    void productionHardeningHandlerAndTransactionGuards() throws NoSuchMethodException {
        ApiExceptionHandler handler = new ApiExceptionHandler();

        assertNull(handler.handleAsyncRequestNotUsable(new AsyncRequestNotUsableException("Broken pipe")));
        assertNull(handler.handleUnexpected(new RuntimeException(new IOException("Broken pipe"))));

        ResponseEntity<Map<String, Object>> unexpected = handler.handleUnexpected(
                new IllegalStateException("unexpected failure"));
        assertNotNull(unexpected);
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, unexpected.getStatusCode());

        assertFalse(AssignmentController.class
                .getMethod("generateAiDraftFeedback", String.class, Long.class)
                .isAnnotationPresent(Transactional.class));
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
