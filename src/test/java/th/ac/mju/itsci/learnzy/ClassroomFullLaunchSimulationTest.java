package th.ac.mju.itsci.learnzy;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.controller.AssignmentController;
import th.ac.mju.itsci.learnzy.controller.AuthController;
import th.ac.mju.itsci.learnzy.controller.ChatbotController;
import th.ac.mju.itsci.learnzy.controller.QuotaController;
import th.ac.mju.itsci.learnzy.controller.SchoolUserController;
import th.ac.mju.itsci.learnzy.controller.StudentGoalItemController;
import th.ac.mju.itsci.learnzy.controller.StudentMaterialController;
import th.ac.mju.itsci.learnzy.controller.TeacherAnalyticsController;
import th.ac.mju.itsci.learnzy.controller.TeacherStudentController;
import th.ac.mju.itsci.learnzy.entity.AiPersona;
import th.ac.mju.itsci.learnzy.entity.AssignmentSubmission;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.ClassroomAssignment;
import th.ac.mju.itsci.learnzy.entity.ClassroomJoinRequest;
import th.ac.mju.itsci.learnzy.entity.ClassroomStudent;
import th.ac.mju.itsci.learnzy.entity.CourseDocument;
import th.ac.mju.itsci.learnzy.entity.CourseMaterial;
import th.ac.mju.itsci.learnzy.entity.DailyQuotaUsage;
import th.ac.mju.itsci.learnzy.entity.FaqCacheEntry;
import th.ac.mju.itsci.learnzy.entity.StudentActivity;
import th.ac.mju.itsci.learnzy.entity.StudentGoalItem;
import th.ac.mju.itsci.learnzy.entity.TutorChatMessage;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.AiPersonaRepository;
import th.ac.mju.itsci.learnzy.repository.AssignmentSubmissionRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomAssignmentRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomJoinRequestRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomStudentRepository;
import th.ac.mju.itsci.learnzy.repository.CourseDocumentRepository;
import th.ac.mju.itsci.learnzy.repository.CourseMaterialRepository;
import th.ac.mju.itsci.learnzy.repository.DailyQuotaUsageRepository;
import th.ac.mju.itsci.learnzy.repository.FaqCacheEntryRepository;
import th.ac.mju.itsci.learnzy.repository.StudentActivityRepository;
import th.ac.mju.itsci.learnzy.repository.StudentGoalItemRepository;
import th.ac.mju.itsci.learnzy.repository.StudentMaterialRequestRepository;
import th.ac.mju.itsci.learnzy.repository.TutorChatMessageRepository;
import th.ac.mju.itsci.learnzy.repository.UserAccountRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;
import th.ac.mju.itsci.learnzy.service.BehaviorRiskService;
import th.ac.mju.itsci.learnzy.service.DailyQuotaService;
import th.ac.mju.itsci.learnzy.service.GeminiService;
import th.ac.mju.itsci.learnzy.service.MaterialIngestionService;
import th.ac.mju.itsci.learnzy.service.PdfWatermarkUtil;
import th.ac.mju.itsci.learnzy.service.RateLimitService;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Full 1-teacher + 35-student classroom launch-day end-to-end simulation using
 * real Spring controllers/services and stateful in-memory repositories (zero MySQL).
 */
class ClassroomFullLaunchSimulationTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void fullClassroomLaunchDaySimulationEndToEnd() throws Exception {
        InMemoryWorld world = new InMemoryWorld();

        // Real services
        RateLimitService rateLimitService = new RateLimitService();
        AuthService authService = new AuthService(world.userRepo, objectMapper);
        BehaviorRiskService behaviorRiskService = new BehaviorRiskService();
        PdfWatermarkUtil pdfWatermarkUtil = new PdfWatermarkUtil();
        DailyQuotaService dailyQuotaService = new DailyQuotaService(
                world.quotaRepo, world.enrollmentRepo, world.userRepo);

        // Mocked Gemini + Ingestion (offline, zero network)
        GeminiService geminiService = mock(GeminiService.class);
        when(geminiService.isApiKeyConfigured()).thenReturn(true);
        when(geminiService.generateQueryEmbedding(anyString(), anyInt())).thenReturn(List.of());
        when(geminiService.getAiMetrics()).thenReturn(Map.of(
                "totalPromptTokens", 1200L,
                "totalOutputTokens", 450L,
                "totalCachedTokens", 400L,
                "faqCacheHits", 0L,
                "contextCacheHits", 1L,
                "contextCacheMisses", 1L,
                "simpleRoutedCount", 2L,
                "standardRoutedCount", 3L,
                "complexRoutedCount", 0L
        ));
        MaterialIngestionService ingestionService = mock(MaterialIngestionService.class);

        // Real controllers
        AuthController authController = new AuthController(
                authService, world.userRepo, world.classroomRepo,
                world.enrollmentRepo, world.joinRequestRepo, rateLimitService);
        TeacherStudentController teacherStudentController = new TeacherStudentController(
                world.classroomRepo, world.enrollmentRepo, world.joinRequestRepo,
                world.userRepo, mock(SchoolUserController.class), authService);
        AssignmentController assignmentController = new AssignmentController(
                world.assignmentRepo, world.submissionRepo, world.classroomRepo,
                world.enrollmentRepo, world.userRepo, authService, geminiService);
        StudentMaterialController studentMaterialController = new StudentMaterialController(
                world.documentRepo, world.materialRequestRepo, world.classroomRepo,
                world.enrollmentRepo, authService, pdfWatermarkUtil);
        ChatbotController chatbotController = new ChatbotController(
                world.classroomRepo, world.enrollmentRepo, world.materialRepo,
                geminiService, ingestionService, world.personaRepo,
                world.faqRepo, world.chatRepo, world.activityRepo,
                world.goalRepo, behaviorRiskService, rateLimitService,
                authService, objectMapper, dailyQuotaService);
        StudentGoalItemController goalItemController = new StudentGoalItemController(
                world.goalRepo, world.classroomRepo, world.enrollmentRepo,
                world.userRepo, authService, geminiService, rateLimitService, objectMapper);
        TeacherAnalyticsController analyticsController = new TeacherAnalyticsController(
                world.classroomRepo, world.activityRepo, world.goalRepo,
                world.materialRepo, world.enrollmentRepo, world.userRepo,
                world.chatRepo, geminiService, authService, rateLimitService, objectMapper);
        QuotaController quotaController = new QuotaController(
                dailyQuotaService, world.classroomRepo, world.enrollmentRepo, authService);

        // Seed 1 teacher + 1 unlocked classroom + active AiPersona + CourseDocument/Materials
        UserAccount teacherAccount = authService.createTeacherAccount(
                "teacher_somchai", "pass1234", "สมชาย", "โรงเรียนสาธิต LearnZy");
        AuthService.AuthResult teacherLogin = authService.login("teacher_somchai", "pass1234");
        String teacherBearer = "Bearer " + teacherLogin.token();

        Classroom room = new Classroom();
        room.setSubjectName("ฟิสิกส์");
        room.setGradeLevel("ม.5");
        room.setRoomName("ม.5/1");
        room.setSchoolName("โรงเรียนสาธิต LearnZy");
        room.setPersonaTone("อบอุ่น ชวนคิดทีละขั้น");
        room.setLessonScope("กฎการเคลื่อนที่ของนิวตัน, แรงเสียดทาน");
        room.setScaffoldingLevel(2);
        room.setOwnerTeacherId(teacherAccount.getId());
        room.setJoinCode("654321");
        room.setLocked(false);
        room = world.classroomRepo.save(room);
        final Long classroomId = room.getId();

        AiPersona activePersona = new AiPersona();
        activePersona.setName("ครูนักทดลอง");
        activePersona.setPresetKey("experimenter");
        activePersona.setInstructions("เน้นการสังเกตจากการทดลองในชีวิตประจำวันก่อนเข้าสูตร");
        activePersona.setActive(true);
        activePersona.setClassroom(room);
        world.personaRepo.save(activePersona);

        byte[] coursePdfBytes = createPdfBytes(
                "Physics Chapter 1: Newton Second Law F = m * a and friction force fs = mu_s * N.");
        CourseDocument courseDoc = new CourseDocument();
        courseDoc.setClassroom(room);
        courseDoc.setFileName("newton-laws-slide.pdf");
        courseDoc.setFileData(coursePdfBytes);
        courseDoc.setUploadedAt(LocalDateTime.now());
        courseDoc = world.documentRepo.save(courseDoc);

        CourseMaterial materialChunk = new CourseMaterial();
        materialChunk.setClassroom(room);
        materialChunk.setDocumentId(courseDoc.getId());
        materialChunk.setFileName("newton-laws-slide.pdf");
        materialChunk.setPageNumber(1);
        materialChunk.setContentChunk("กฎข้อที่ 2 ของนิวตัน: ΣF = ma แรงลัพธ์แปรผันตรงกับความเร่ง และแรงเสียดทาน f = μN");
        world.materialRepo.save(materialChunk);

        // =========================================================================
        // Step A: Teacher updates profile (PUT /api/auth/me)
        // =========================================================================
        AuthService.UserView updatedTeacher = authController.updateMe(
                teacherBearer,
                new AuthController.ProfileUpdateRequest(
                        "ครู",
                        "สมชาย ใจดี",
                        null,
                        null,
                        "ใจดี สอนสนุก เชื่อมโยงการทดลองรอบตัว"));
        assertEquals("ครู", updatedTeacher.titlePrefix());
        assertEquals("สมชาย ใจดี", updatedTeacher.displayName());
        assertEquals("ใจดี สอนสนุก เชื่อมโยงการทดลองรอบตัว", updatedTeacher.teacherPersona());
        Classroom refreshedRoom = world.classroomRepo.findById(classroomId).orElseThrow();
        assertEquals("ครูสมชาย ใจดี", refreshedRoom.getTeacherName());

        // =========================================================================
        // Step B: 35 students simultaneously register from the SAME school Wi-Fi IP
        // =========================================================================
        final int studentCount = 35;
        List<String> studentTokens = new ArrayList<>(studentCount);
        List<Long> studentIds = new ArrayList<>(studentCount);
        List<String> studentPins = new ArrayList<>(studentCount);
        for (int i = 1; i <= studentCount; i++) {
            studentPins.add(String.format("65%03d", i));
        }

        ExecutorService pool = Executors.newFixedThreadPool(studentCount);
        try {
            CountDownLatch ready = new CountDownLatch(studentCount);
            CountDownLatch start = new CountDownLatch(1);
            List<Callable<Map<String, Object>>> tasks = new ArrayList<>();
            for (int i = 0; i < studentCount; i++) {
                final int idx = i;
                tasks.add(() -> {
                    MockHttpServletRequest req = new MockHttpServletRequest();
                    req.setRemoteAddr("203.0.113.10");
                    req.addHeader("X-Forwarded-For", "198.51.100." + (idx + 1));
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return authController.studentPinRegister(
                            new AuthController.StudentPinRegisterRequest(
                                    studentPins.get(idx),
                                    "นักเรียนคนที่ " + (idx + 1),
                                    "ม.5",
                                    "654321"),
                            req);
                });
            }
            List<Future<Map<String, Object>>> futures = new ArrayList<>();
            for (Callable<Map<String, Object>> task : tasks) {
                futures.add(pool.submit(task));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            for (Future<Map<String, Object>> future : futures) {
                Map<String, Object> res = future.get(10, TimeUnit.SECONDS);
                assertEquals("REGISTERED", res.get("status"));
                assertEquals("AUTO_JOINED", res.get("joinStatus"));
                assertEquals(classroomId, res.get("joinedClassroomId"));
                String token = String.valueOf(res.get("token"));
                AuthService.UserView userView = (AuthService.UserView) res.get("user");
                assertNotNull(token);
                assertNotNull(userView);
                studentTokens.add(token);
                studentIds.add(userView.id());
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(studentCount, studentIds.size());
        assertEquals(studentCount, world.enrollmentRepo.findByClassroomIdOrderByEnrolledAtDesc(classroomId).size());

        // Duplicate PIN -> 409 CONFLICT
        MockHttpServletRequest schoolIpReq = new MockHttpServletRequest();
        schoolIpReq.setRemoteAddr("203.0.113.10");
        ResponseStatusException dupPinEx = assertThrows(ResponseStatusException.class,
                () -> authController.studentPinRegister(
                        new AuthController.StudentPinRegisterRequest("65001", "เด็กซ้ำ", "ม.5", "654321"),
                        schoolIpReq));
        assertEquals(HttpStatus.CONFLICT, dupPinEx.getStatusCode());

        // Invalid PIN -> 400 BAD_REQUEST
        ResponseStatusException badPinEx = assertThrows(ResponseStatusException.class,
                () -> authController.studentPinRegister(
                        new AuthController.StudentPinRegisterRequest("12ab", "เด็กผิด", "ม.5", "654321"),
                        schoolIpReq));
        assertEquals(HttpStatus.BAD_REQUEST, badPinEx.getStatusCode());

        // Existing PIN login via studentPinEnter -> LOGGED_IN + ENROLLED
        Map<String, Object> enterRes = authController.studentPinEnter(
                new AuthController.StudentPinEnterRequest("65001", "654321"), schoolIpReq);
        assertEquals("LOGGED_IN", enterRes.get("status"));
        assertEquals("ENROLLED", enterRes.get("joinStatus"));
        String student1Bearer = "Bearer " + enterRes.get("token");
        Long student1Id = ((AuthService.UserView) enterRes.get("user")).id();

        // Pick another student (student2) who is NOT student1
        Long student2Id = studentIds.stream().filter(id -> !id.equals(student1Id)).findFirst().orElseThrow();
        UserAccount student2Account = world.userRepo.findById(student2Id).orElseThrow();
        String student2Pin = student2Account.getStudentCode();
        Map<String, Object> enterStu2 = authController.studentPinEnter(
                new AuthController.StudentPinEnterRequest(student2Pin, "654321"), schoolIpReq);
        String student2Bearer = "Bearer " + enterStu2.get("token");

        Long student3Id = studentIds.stream()
                .filter(id -> !id.equals(student1Id) && !id.equals(student2Id))
                .findFirst().orElseThrow();
        UserAccount student3Account = world.userRepo.findById(student3Id).orElseThrow();
        Map<String, Object> enterStu3 = authController.studentPinEnter(
                new AuthController.StudentPinEnterRequest(student3Account.getStudentCode(), "654321"), schoolIpReq);
        String student3Bearer = "Bearer " + enterStu3.get("token");

        // =========================================================================
        // Step C: Teacher resets student1's forgotten PIN
        // =========================================================================
        // 409 on collision with student2's PIN
        ResponseStatusException resetCollision = assertThrows(ResponseStatusException.class,
                () -> teacherStudentController.resetStudentPin(
                        teacherBearer, classroomId, student1Id,
                        new TeacherStudentController.ResetStudentPinRequest(student2Pin)));
        assertEquals(HttpStatus.CONFLICT, resetCollision.getStatusCode());

        // 400 on invalid format
        ResponseStatusException resetBadFormat = assertThrows(ResponseStatusException.class,
                () -> teacherStudentController.resetStudentPin(
                        teacherBearer, classroomId, student1Id,
                        new TeacherStudentController.ResetStudentPinRequest("99x12")));
        assertEquals(HttpStatus.BAD_REQUEST, resetBadFormat.getStatusCode());

        // 200 on valid new PIN
        TeacherStudentController.StudentItemView resetView = teacherStudentController.resetStudentPin(
                teacherBearer, classroomId, student1Id,
                new TeacherStudentController.ResetStudentPinRequest(" 65901 "));
        assertEquals(student1Id, resetView.id());
        assertEquals("65901", resetView.studentCode());

        Map<String, Object> reLoginWithNewPin = authController.studentPinEnter(
                new AuthController.StudentPinEnterRequest("65901", "654321"), schoolIpReq);
        assertEquals("LOGGED_IN", reLoginWithNewPin.get("status"));
        student1Bearer = "Bearer " + reLoginWithNewPin.get("token");

        // =========================================================================
        // Step D: Teacher analyzes PDF & DOCX worksheets, creates assignment & updates attachment
        // =========================================================================
        when(geminiService.askShortPrompt(anyString(), anyString(), anyInt()))
                .thenReturn("{\"suggestedTitle\":\"ใบงานกฎข้อ 2 ของนิวตัน\","
                        + "\"suggestedDescription\":\"แสดงวิธีทำโจทย์กฎข้อ 2 ของนิวตันจากใบงาน\","
                        + "\"suggestedRubric\":\"ตั้งสมการ ΣF = ma ถูกต้องและใส่หน่วยครบ\","
                        + "\"suggestedMaxScore\":20,"
                        + "\"keyQuestions\":[\"หามวลและแรงลัพธ์\"]}");

        byte[] worksheetPdfBytes = createPdfBytes(
                "Newton Law Worksheet: Calculate net force F = m * a for mass 5 kg accelerating at 2 m/s^2.");
        MockMultipartFile worksheetPdf = new MockMultipartFile(
                "file", "newton-worksheet.pdf", MediaType.APPLICATION_PDF_VALUE, worksheetPdfBytes);
        AssignmentController.WorksheetAnalysisView pdfAnalysis =
                assignmentController.analyzeWorksheetFile(teacherBearer, classroomId, worksheetPdf);
        assertTrue(pdfAnalysis.analyzedByAi());
        assertEquals("ใบงานกฎข้อ 2 ของนิวตัน", pdfAnalysis.suggestedTitle());
        assertEquals(20, pdfAnalysis.suggestedMaxScore());
        assertTrue(pdfAnalysis.extractedTextPreview().contains("Newton Law Worksheet"));

        byte[] worksheetDocxBytes = createDocxBytes(
                "DOCX Worksheet Question 1: Explain static friction and kinetic friction with examples.");
        MockMultipartFile worksheetDocx = new MockMultipartFile(
                "file",
                "friction-worksheet.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                worksheetDocxBytes);
        AssignmentController.WorksheetAnalysisView docxAnalysis =
                assignmentController.analyzeWorksheetFile(teacherBearer, classroomId, worksheetDocx);
        assertTrue(docxAnalysis.analyzedByAi());
        assertTrue(docxAnalysis.extractedTextPreview().contains("DOCX Worksheet Question 1"));

        AssignmentController.AssignmentTeacherView createdAssignment =
                assignmentController.createAssignmentMultipart(
                        teacherBearer,
                        classroomId,
                        "ใบงานกฎข้อ 2 ของนิวตัน",
                        "ห้ามคัดลอกคำตอบเพื่อน ให้แสดงวิธีคำนวณ F = ma ทีละขั้นตอน",
                        "ตั้งสมการถูกต้อง 10 คะแนน คำนวณพร้อมหน่วย 10 คะแนน",
                        20,
                        LocalDateTime.now().plusDays(2).toString(),
                        "PDF,DOCX,LINK",
                        "https://example.com/newton-guide",
                        worksheetPdf);
        Long assignmentId = createdAssignment.id();
        assertNotNull(assignmentId);
        assertTrue(createdAssignment.hasAttachment());
        assertEquals("newton-worksheet.pdf", createdAssignment.attachmentFileName());

        byte[] revisedPdfBytes = createPdfBytes(
                "Revised Newton Law Worksheet v2: Solve F = m * a for m = 8 kg and a = 3 m/s^2.");
        MockMultipartFile revisedPdf = new MockMultipartFile(
                "file", "newton-worksheet-v2.pdf", MediaType.APPLICATION_PDF_VALUE, revisedPdfBytes);
        AssignmentController.AssignmentTeacherView updatedAttachmentView =
                assignmentController.updateAssignmentAttachment(teacherBearer, assignmentId, revisedPdf, false);
        assertTrue(updatedAttachmentView.hasAttachment());
        assertEquals("newton-worksheet-v2.pdf", updatedAttachmentView.attachmentFileName());

        // =========================================================================
        // Step E: Student views watermarked Course Document & inline Assignment Attachment
        // =========================================================================
        ResponseEntity<byte[]> docViewResp = studentMaterialController.view(student1Bearer, courseDoc.getId());
        assertEquals(HttpStatus.OK, docViewResp.getStatusCode());
        assertEquals("no-store, private", docViewResp.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL));
        assertEquals("nosniff", docViewResp.getHeaders().getFirst("X-Content-Type-Options"));
        String docDisp = docViewResp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
        assertNotNull(docDisp);
        assertTrue(docDisp.contains("inline"));
        try (PDDocument stampedDoc = Loader.loadPDF(Objects.requireNonNull(docViewResp.getBody()))) {
            String text = new PDFTextStripper().getText(stampedDoc);
            assertTrue(text.contains("UID-" + student1Id), "Expected UID- watermark in CourseDocument PDF");
            assertTrue(text.contains("Room-" + classroomId));
            assertTrue(text.contains("LearnZy Licensed"));
        }

        ResponseEntity<byte[]> attachResp = assignmentController.downloadAssignmentAttachment(
                student1Bearer, assignmentId, true);
        assertEquals(HttpStatus.OK, attachResp.getStatusCode());
        assertEquals("private, no-store", attachResp.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL));
        String attachDisp = attachResp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
        assertNotNull(attachDisp);
        assertTrue(attachDisp.contains("inline"));
        try (PDDocument stampedAttach = Loader.loadPDF(Objects.requireNonNull(attachResp.getBody()))) {
            String text = new PDFTextStripper().getText(stampedAttach);
            assertTrue(text.contains("UID-" + student1Id), "Expected UID- watermark in Assignment Attachment PDF");
            assertTrue(text.contains("Room-" + classroomId));
        }

        // =========================================================================
        // Step F: AI Tutor (ChatbotController) checks
        // =========================================================================
        // F1: Two students sending identical assignment-tutor prompt -> ZERO false peer-copy alert
        when(geminiService.askChatbotRouted(anyString(), anyList(), anyString()))
                .thenReturn(new GeminiService.ChatGenerationResult(
                        "ได้เลยครับ ลองเริ่มจากการระบุมวล m และความเร่ง a จากโจทย์ก่อนนะครับ\n"
                                + "[[LEARNZY_META:{\"topic\":\"กฎการเคลื่อนที่ของนิวตัน\",\"masteryDelta\":0,"
                                + "\"hintLevel\":0,\"selfSolved\":false,\"aiRiskFlag\":\"NONE\",\"aiRiskNote\":\"\","
                                + "\"quickQuiz\":null,\"suggestedActions\":[\"HINT\"],\"suggestedQuestions\":[\"เริ่มตั้งสมการอย่างไร\"]}]]",
                        "FLASH_LITE", false));

        String sharedAssignmentPrompt = "ครูมอบหมายงาน \"ใบงานกฎข้อ 2 ของนิวตัน\" ช่วยติวและอธิบายแนวคิดการแก้โจทย์ทีละขั้นตอนหน่อยครับ";
        Map<String, Object> stu1AssignmentChat = chatbotController.chat(
                student1Bearer, chatReq(sharedAssignmentPrompt, classroomId, "NORMAL", null));
        assertEquals(Boolean.FALSE, stu1AssignmentChat.get("questionPivoted"));

        Map<String, Object> stu2AssignmentChat = chatbotController.chat(
                student2Bearer, chatReq(sharedAssignmentPrompt, classroomId, "NORMAL", null));
        assertEquals(Boolean.FALSE, stu2AssignmentChat.get("questionPivoted"),
                "Identical assignment tutor prompt must not trigger false peer-copy alert");
        assertEquals(0, ((Number) stu2AssignmentChat.get("riskScore")).intValue());

        // F2: Real copied answer between peers -> flagged!
        String copiedAnswer = "จากโจทย์จะได้ว่าแรงลัพธ์ที่กระทำต่อวัตถุมวลห้ากิโลกรัมเท่ากับมวลคูณความเร่งซึ่งมีค่าเท่ากับสิบนิวตันอย่างแน่นอน";
        chatbotController.chat(student1Bearer, chatReq(copiedAnswer, classroomId, "NORMAL", null));
        Map<String, Object> stu2CopiedChat = chatbotController.chat(
                student2Bearer, chatReq(copiedAnswer, classroomId, "NORMAL", null));
        assertEquals(Boolean.TRUE, stu2CopiedChat.get("questionPivoted"));
        assertTrue(((Number) stu2CopiedChat.get("riskScore")).intValue() >= 70);
        @SuppressWarnings("unchecked")
        List<String> copyReasons = (List<String>) stu2CopiedChat.get("riskReasons");
        assertTrue(copyReasons.stream().anyMatch(r -> r.contains("เพื่อนในห้องเรียน")));

        // F3: Broad overview query -> blends Teacher Persona + classroom active AiPersona + silent uploaded PDF content
        ArgumentCaptor<String> systemPromptCaptor = ArgumentCaptor.forClass(String.class);
        Map<String, Object> overviewChat = chatbotController.chat(
                student3Bearer,
                chatReq("ช่วยสรุปภาพรวมเนื้อหาสำคัญของวิชาฟิสิกส์ในบทนี้หน่อยครับ", classroomId, "NORMAL", null));
        verify(geminiService, atLeastOnce()).askChatbotRouted(systemPromptCaptor.capture(), anyList(), anyString());
        String overviewPrompt = systemPromptCaptor.getValue();
        assertTrue(overviewPrompt.contains("ครูสมชาย ใจดี"), "Should use teacher display name with prefix");
        assertTrue(overviewPrompt.contains("ใจดี สอนสนุก เชื่อมโยงการทดลองรอบตัว"), "Should blend teacherPersona");
        assertTrue(overviewPrompt.contains("ครูนักทดลอง"), "Should include active classroom AiPersona");
        assertTrue(overviewPrompt.contains("เน้นการสังเกตจากการทดลองในชีวิตประจำวันก่อนเข้าสูตร"));
        assertTrue(overviewPrompt.contains("ΣF = ma แรงลัพธ์แปรผันตรงกับความเร่ง"),
                "Should silently inject uploaded PDF contentChunk");
        assertFalse(overviewPrompt.contains("[newton-laws-slide.pdf · หน้า 1]"),
                "Broad overview should keep PDF supplement silent");
        assertEquals(List.of(), overviewChat.get("referencedSources"));

        // F4: Raw inline quickQuiz JSON leak rescued & stripped + HTML tags stripped cleanly
        when(geminiService.askChatbotRouted(anyString(), anyList(), anyString()))
                .thenReturn(new GeminiService.ChatGenerationResult(
                        "<div>กฎข้อที่หนึ่งของ <strong>นิวตัน</strong> คือ กฎของความเฉื่อยครับ</div>\n"
                                + "```json\n"
                                + "{\"question\":\"วัตถุที่อยู่นิ่งจะมีแรงลัพธ์เป็นเท่าใด?\",\"options\":[\"ก. 0 N\",\"ข. 10 N\",\"ค. 9.8 N\"],\"correctIndex\":0}\n"
                                + "```\n"
                                + "ลองกดเช็กความเข้าใจด้านล่างดูนะครับ\n"
                                + "[[LEARNZY_META:{\"topic\":\"กฎการเคลื่อนที่ของนิวตัน\",\"masteryDelta\":0,"
                                + "\"hintLevel\":0,\"selfSolved\":false,\"aiRiskFlag\":\"NONE\",\"aiRiskNote\":\"\","
                                + "\"quickQuiz\":null,\"suggestedActions\":[],\"suggestedQuestions\":[]}]]",
                        "FLASH_LITE", false));

        Map<String, Object> leakedQuizChat = chatbotController.chat(
                student3Bearer,
                chatReq("ขอทวนความเข้าใจกฎข้อ 1 หน่อยครับ", classroomId, "NORMAL", null));
        String cleanedReply = String.valueOf(leakedQuizChat.get("reply"));
        assertFalse(cleanedReply.contains("<div>"));
        assertFalse(cleanedReply.contains("</div>"));
        assertFalse(cleanedReply.contains("<strong>"));
        assertFalse(cleanedReply.contains("</strong>"));
        assertFalse(cleanedReply.contains("\"question\""));
        assertFalse(cleanedReply.contains("\"correctIndex\""));
        assertFalse(cleanedReply.contains("LEARNZY_META"));
        assertTrue(cleanedReply.contains("**นิวตัน**"));
        Object rescuedQuizObj = leakedQuizChat.get("quickQuiz");
        assertInstanceOf(ChatbotController.QuickQuizData.class, rescuedQuizObj);
        ChatbotController.QuickQuizData rescuedQuiz = (ChatbotController.QuickQuizData) rescuedQuizObj;
        assertEquals("วัตถุที่อยู่นิ่งจะมีแรงลัพธ์เป็นเท่าใด?", rescuedQuiz.question());
        assertEquals(3, rescuedQuiz.options().size());
        assertEquals(0, rescuedQuiz.correctIndex());

        // F5: Career Persona setup (StudentGoalItemController) + BONUS mode turn
        StudentGoalItemController.PersonaChatResponse personaChatResp = goalItemController.personaChat(
                student1Bearer,
                new StudentGoalItemController.PersonaChatRequest(
                        classroomId,
                        List.of(new StudentGoalItemController.PersonaChatTurn(
                                "user", "หนูอยากเป็นวิศวกร AI และชอบให้ยกตัวอย่างเห็นภาพค่ะ"))));
        // Deterministic fallback or AI response — save via PUT /api/student/goal-item
        assertNotNull(personaChatResp.reply());

        StudentGoalItemController.GoalItemView savedGoal = goalItemController.updateGoalItem(
                student1Bearer,
                new StudentGoalItemController.GoalItemUpdateRequest(
                        null, classroomId, "วิศวกรรมคอมพิวเตอร์", "robot",
                        "วิศวกร AI", "ยกตัวอย่างเห็นภาพ", "อยากเป็นวิศวกร AI · ชอบยกตัวอย่างเห็นภาพ"));
        assertEquals("วิศวกร AI", savedGoal.dreamCareer());
        assertEquals("ยกตัวอย่างเห็นภาพ", savedGoal.learningStyle());

        when(geminiService.askChatbotRouted(anyString(), anyList(), anyString()))
                .thenReturn(new GeminiService.ChatGenerationResult(
                        "ถูกต้องเลยครับ! ในระบบหุ่นยนต์ F = ma ช่วยคำนวณแรงขับของมอเตอร์ได้พอดี\n"
                                + "[[LEARNZY_META:{\"topic\":\"กฎการเคลื่อนที่ของนิวตัน\",\"masteryDelta\":15,"
                                + "\"hintLevel\":0,\"selfSolved\":true,\"aiRiskFlag\":\"NONE\",\"aiRiskNote\":\"\","
                                + "\"quickQuiz\":null,\"suggestedActions\":[\"PRACTICE_PROBLEM\"],\"suggestedQuestions\":[]}]]",
                        "FLASH_LITE", false));

        ArgumentCaptor<String> bonusPromptCaptor = ArgumentCaptor.forClass(String.class);
        Map<String, Object> bonusTurn = chatbotController.chat(
                student1Bearer,
                chatReq("ถ้าหุ่นยนต์มวล 5 kg ต้องการความเร่ง 2 m/s^2 แสดงว่า F = m * a = 10 N ใช่ไหมครับ",
                        classroomId, "BONUS", "APPLY"));
        verify(geminiService, atLeastOnce()).askChatbotRouted(bonusPromptCaptor.capture(), anyList(), anyString());
        String bonusPrompt = bonusPromptCaptor.getValue();
        assertTrue(bonusPrompt.contains("BONUS MODE"));
        assertTrue(bonusPrompt.contains("วิศวกร AI"));
        assertTrue(bonusPrompt.contains("ยกตัวอย่างเห็นภาพ"));
        assertEquals(Boolean.FALSE, bonusTurn.get("faqCached"));
        @SuppressWarnings("unchecked")
        Map<String, Object> goalAward = (Map<String, Object>) bonusTurn.get("goalAward");
        assertNotNull(goalAward);
        assertEquals(30, goalAward.get("xp"));
        assertEquals(1, goalAward.get("bonusSolvedCount"));

        Map<String, Object> summary = analyticsController.getClassroomSummary(teacherBearer, classroomId);
        assertEquals(1, ((Number) summary.get("totalBonusSolved")).intValue());
        assertEquals(1L, ((Number) summary.get("studentsWithCareerPersona")).longValue());

        // =========================================================================
        // Step G: Classroom load quota — 35 students x 10 turns = 350 turns
        // =========================================================================
        world.quotaStore.clear();
        for (Long sid : studentIds) {
            UserAccount stu = world.userRepo.findById(sid).orElseThrow();
            for (int t = 0; t < 10; t++) {
                dailyQuotaService.recordUsage(classroomId, sid, stu.getDisplayName(), false);
            }
        }
        DailyQuotaService.QuotaStatusView statusAfterLoad = dailyQuotaService.getStudentQuotaStatus(
                classroomId, student1Id, "นักเรียนคนที่ 1");
        assertEquals(350, statusAfterLoad.classroomUsed());
        assertEquals(DailyQuotaService.CLASSROOM_DAILY_LIMIT, statusAfterLoad.classroomLimit());
        assertEquals(10, statusAfterLoad.studentUsed());
        assertFalse(statusAfterLoad.reviewModeOnly());
        assertFalse(statusAfterLoad.bonusLockedByReserve());

        DailyQuotaService.TeacherClassroomQuotaView teacherQuotaView =
                quotaController.getTeacherQuota(teacherBearer, classroomId);
        assertEquals(350, teacherQuotaView.classroomStatus().classroomUsed());
        assertEquals(35, teacherQuotaView.students().size());

        // =========================================================================
        // Step H: Student submits assignment, teacher previews inline, AI draft (score == null),
        //         teacher grades submission, cross-student download throws 403
        // =========================================================================
        byte[] studentAnswerPdfBytes = createPdfBytes(
                "Student Solution: F = m * a = 8 kg * 3 m/s^2 = 24 N.");
        MockMultipartFile studentAnswerPdf = new MockMultipartFile(
                "file", "stu1-solution.pdf", MediaType.APPLICATION_PDF_VALUE, studentAnswerPdfBytes);
        AssignmentController.SubmissionView submitted = assignmentController.submitAssignment(
                student1Bearer,
                assignmentId,
                "F = m * a = 8 * 3 = 24 N",
                "https://example.com/stu1-work",
                studentAnswerPdf);
        assertEquals("SUBMITTED", submitted.status());
        assertTrue(submitted.hasFile());
        Long submissionId = submitted.id();

        ResponseEntity<byte[]> teacherPreview = assignmentController.downloadSubmissionFile(
                teacherBearer, submissionId, true);
        assertEquals(HttpStatus.OK, teacherPreview.getStatusCode());
        String previewDisp = teacherPreview.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
        assertNotNull(previewDisp);
        assertTrue(previewDisp.contains("inline"));
        assertArrayEquals(studentAnswerPdfBytes, teacherPreview.getBody());

        when(geminiService.askShortPrompt(anyString(), anyString(), anyInt()))
                .thenReturn("นักเรียนแทนค่าสูตร F = m * a ได้ถูกต้องชัดเจน ควรตรวจหน่วยเพิ่มเติมอีกเล็กน้อย");
        Map<String, Object> aiDraft = assignmentController.generateAiDraftFeedback(teacherBearer, submissionId);
        assertEquals(submissionId, aiDraft.get("submissionId"));
        assertNotNull(aiDraft.get("aiDraftFeedback"));
        AssignmentSubmission beforeGrade = world.submissionRepo.findById(submissionId).orElseThrow();
        assertNull(beforeGrade.getScore(), "AI draft must never set numeric score");
        assertEquals("SUBMITTED", beforeGrade.getStatus());

        AssignmentController.SubmissionView graded = assignmentController.gradeSubmission(
                teacherBearer,
                submissionId,
                new AssignmentController.GradeSubmissionRequest(19, "แสดงวิธีทำครบถ้วนและถูกต้อง"));
        assertEquals("GRADED", graded.status());
        assertEquals(19, graded.score());
        assertNotNull(graded.gradedAt());

        ResponseStatusException crossStudentDownload = assertThrows(ResponseStatusException.class,
                () -> assignmentController.downloadSubmissionFile(student2Bearer, submissionId, false));
        assertEquals(HttpStatus.FORBIDDEN, crossStudentDownload.getStatusCode());
    }

    private static ChatbotController.ChatRequest chatReq(
            String text, Long classroomId, String learningMode, String bonusDirection) {
        return new ChatbotController.ChatRequest(
                List.of(new ChatbotController.ChatTurn("user", text)),
                classroomId,
                null,
                "นักเรียน",
                "ม.5",
                0,
                false,
                0,
                1,
                5,
                0,
                0,
                0,
                0,
                null,
                learningMode,
                0,
                0,
                false,
                bonusDirection);
    }

    private static byte[] createPdfBytes(String text) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText(text);
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] createDocxBytes(String text) throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:body><w:p><w:r><w:t>" + text + "</w:t></w:r></w:p></w:body></w:document>";
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry("word/document.xml"));
            zos.write(xml.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.finish();
            return out.toByteArray();
        }
    }

    /**
     * Thread-safe in-memory Mockito-backed fake repositories for zero-MySQL end-to-end simulation.
     */
    private static final class InMemoryWorld {
        final AtomicLong seq = new AtomicLong(1);
        final ConcurrentHashMap<Long, UserAccount> userStore = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Classroom> classroomStore = new ConcurrentHashMap<>();
        final CopyOnWriteArrayList<ClassroomStudent> enrollmentStore = new CopyOnWriteArrayList<>();
        final CopyOnWriteArrayList<ClassroomJoinRequest> joinRequestStore = new CopyOnWriteArrayList<>();
        final ConcurrentHashMap<Long, ClassroomAssignment> assignmentStore = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, AssignmentSubmission> submissionStore = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, CourseDocument> documentStore = new ConcurrentHashMap<>();
        final CopyOnWriteArrayList<CourseMaterial> materialStore = new CopyOnWriteArrayList<>();
        final CopyOnWriteArrayList<AiPersona> personaStore = new CopyOnWriteArrayList<>();
        final CopyOnWriteArrayList<FaqCacheEntry> faqStore = new CopyOnWriteArrayList<>();
        final CopyOnWriteArrayList<TutorChatMessage> chatStore = new CopyOnWriteArrayList<>();
        final ConcurrentHashMap<Long, StudentActivity> activityStore = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, StudentGoalItem> goalStore = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, DailyQuotaUsage> quotaStore = new ConcurrentHashMap<>();

        final UserAccountRepository userRepo = mock(UserAccountRepository.class);
        final ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        final ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        final ClassroomJoinRequestRepository joinRequestRepo = mock(ClassroomJoinRequestRepository.class);
        final ClassroomAssignmentRepository assignmentRepo = mock(ClassroomAssignmentRepository.class);
        final AssignmentSubmissionRepository submissionRepo = mock(AssignmentSubmissionRepository.class);
        final CourseDocumentRepository documentRepo = mock(CourseDocumentRepository.class);
        final CourseMaterialRepository materialRepo = mock(CourseMaterialRepository.class);
        final AiPersonaRepository personaRepo = mock(AiPersonaRepository.class);
        final FaqCacheEntryRepository faqRepo = mock(FaqCacheEntryRepository.class);
        final TutorChatMessageRepository chatRepo = mock(TutorChatMessageRepository.class);
        final StudentActivityRepository activityRepo = mock(StudentActivityRepository.class);
        final StudentGoalItemRepository goalRepo = mock(StudentGoalItemRepository.class);
        final DailyQuotaUsageRepository quotaRepo = mock(DailyQuotaUsageRepository.class);
        final StudentMaterialRequestRepository materialRequestRepo = mock(StudentMaterialRequestRepository.class);

        InMemoryWorld() {
            stubUsers();
            stubClassrooms();
            stubEnrollments();
            stubJoinRequests();
            stubAssignments();
            stubSubmissions();
            stubDocumentsAndMaterials();
            stubPersonasAndFaq();
            stubChats();
            stubActivities();
            stubGoals();
            stubQuota();
        }

        private void stubUsers() {
            when(userRepo.save(any(UserAccount.class))).thenAnswer(inv -> {
                UserAccount u = inv.getArgument(0);
                if (u.getId() == null) u.setId(seq.getAndIncrement());
                userStore.put(u.getId(), u);
                return u;
            });
            when(userRepo.findById(any())).thenAnswer(inv -> Optional.ofNullable(userStore.get(inv.<Long>getArgument(0))));
            when(userRepo.findByUsername(anyString())).thenAnswer(inv -> {
                String username = inv.getArgument(0);
                return userStore.values().stream()
                        .filter(u -> username != null && username.equals(u.getUsername()))
                        .findFirst();
            });
            when(userRepo.existsByUsername(anyString())).thenAnswer(inv -> {
                String username = inv.getArgument(0);
                return userStore.values().stream()
                        .anyMatch(u -> username != null && username.equals(u.getUsername()));
            });
            when(userRepo.findByRoleAndStudentCodeIgnoreCase(anyString(), anyString())).thenAnswer(inv -> {
                String role = inv.getArgument(0);
                String code = inv.getArgument(1);
                return userStore.values().stream()
                        .filter(u -> role.equalsIgnoreCase(u.getRole())
                                && u.getStudentCode() != null
                                && u.getStudentCode().equalsIgnoreCase(code))
                        .toList();
            });
            when(userRepo.findByRoleOrderByDisplayNameAsc(anyString())).thenAnswer(inv -> {
                String role = inv.getArgument(0);
                return userStore.values().stream()
                        .filter(u -> role.equalsIgnoreCase(u.getRole()))
                        .sorted(Comparator.comparing(u -> u.getDisplayName() == null ? "" : u.getDisplayName()))
                        .toList();
            });
            when(userRepo.findAllById(any())).thenAnswer(inv -> {
                Iterable<Long> ids = inv.getArgument(0);
                List<UserAccount> out = new ArrayList<>();
                for (Long id : ids) {
                    UserAccount u = userStore.get(id);
                    if (u != null) out.add(u);
                }
                return out;
            });
        }

        private void stubClassrooms() {
            when(classroomRepo.save(any(Classroom.class))).thenAnswer(inv -> {
                Classroom c = inv.getArgument(0);
                if (c.getId() == null) c.setId(seq.getAndIncrement());
                classroomStore.put(c.getId(), c);
                return c;
            });
            when(classroomRepo.saveAll(any())).thenAnswer(inv -> {
                Iterable<Classroom> items = inv.getArgument(0);
                List<Classroom> saved = new ArrayList<>();
                for (Classroom c : items) {
                    if (c.getId() == null) c.setId(seq.getAndIncrement());
                    classroomStore.put(c.getId(), c);
                    saved.add(c);
                }
                return saved;
            });
            when(classroomRepo.findById(any())).thenAnswer(inv ->
                    Optional.ofNullable(classroomStore.get(inv.<Long>getArgument(0))));
            when(classroomRepo.findByJoinCodeIgnoreCase(anyString())).thenAnswer(inv -> {
                String code = inv.getArgument(0);
                return classroomStore.values().stream()
                        .filter(c -> c.getJoinCode() != null && c.getJoinCode().equalsIgnoreCase(code))
                        .findFirst();
            });
            when(classroomRepo.findByOwnerTeacherIdOrderByIdAsc(any())).thenAnswer(inv -> {
                Long ownerId = inv.getArgument(0);
                return classroomStore.values().stream()
                        .filter(c -> Objects.equals(ownerId, c.getOwnerTeacherId()))
                        .sorted(Comparator.comparingLong(Classroom::getId))
                        .toList();
            });
            when(classroomRepo.findAllById(any())).thenAnswer(inv -> {
                Iterable<Long> ids = inv.getArgument(0);
                List<Classroom> out = new ArrayList<>();
                for (Long id : ids) {
                    Classroom c = classroomStore.get(id);
                    if (c != null) out.add(c);
                }
                return out;
            });
        }

        private void stubEnrollments() {
            when(enrollmentRepo.save(any(ClassroomStudent.class))).thenAnswer(inv -> {
                ClassroomStudent cs = inv.getArgument(0);
                if (cs.getId() == null) cs.setId(seq.getAndIncrement());
                enrollmentStore.add(cs);
                return cs;
            });
            when(enrollmentRepo.existsByClassroomIdAndStudentId(any(), any())).thenAnswer(inv -> {
                Long roomId = inv.getArgument(0);
                Long studentId = inv.getArgument(1);
                return enrollmentStore.stream()
                        .anyMatch(e -> Objects.equals(roomId, e.getClassroomId())
                                && Objects.equals(studentId, e.getStudentId()));
            });
            when(enrollmentRepo.findByClassroomIdOrderByEnrolledAtDesc(any())).thenAnswer(inv -> {
                Long roomId = inv.getArgument(0);
                return enrollmentStore.stream()
                        .filter(e -> Objects.equals(roomId, e.getClassroomId()))
                        .toList();
            });
            when(enrollmentRepo.findByStudentIdIn(any())).thenAnswer(inv -> {
                Collection<Long> ids = inv.getArgument(0);
                return enrollmentStore.stream()
                        .filter(e -> ids.contains(e.getStudentId()))
                        .toList();
            });
        }

        private void stubJoinRequests() {
            when(joinRequestRepo.save(any(ClassroomJoinRequest.class))).thenAnswer(inv -> {
                ClassroomJoinRequest req = inv.getArgument(0);
                if (req.getId() == null) req.setId(seq.getAndIncrement());
                joinRequestStore.add(req);
                return req;
            });
            when(joinRequestRepo.findByClassroomIdAndStudentId(any(), any())).thenAnswer(inv -> {
                Long roomId = inv.getArgument(0);
                Long studentId = inv.getArgument(1);
                return joinRequestStore.stream()
                        .filter(r -> Objects.equals(roomId, r.getClassroomId())
                                && Objects.equals(studentId, r.getStudentId()))
                        .findFirst();
            });
        }

        private void stubAssignments() {
            when(assignmentRepo.save(any(ClassroomAssignment.class))).thenAnswer(inv -> {
                ClassroomAssignment a = inv.getArgument(0);
                if (a.getId() == null) a.setId(seq.getAndIncrement());
                assignmentStore.put(a.getId(), a);
                return a;
            });
            when(assignmentRepo.findById(any())).thenAnswer(inv ->
                    Optional.ofNullable(assignmentStore.get(inv.<Long>getArgument(0))));
            when(assignmentRepo.findByClassroomIdOrderByCreatedAtDesc(any())).thenAnswer(inv -> {
                Long roomId = inv.getArgument(0);
                return assignmentStore.values().stream()
                        .filter(a -> Objects.equals(roomId, a.getClassroomId()))
                        .sorted(Comparator.comparing(ClassroomAssignment::getCreatedAt).reversed())
                        .toList();
            });
        }

        private void stubSubmissions() {
            when(submissionRepo.save(any(AssignmentSubmission.class))).thenAnswer(inv -> {
                AssignmentSubmission s = inv.getArgument(0);
                if (s.getId() == null) s.setId(seq.getAndIncrement());
                submissionStore.put(s.getId(), s);
                return s;
            });
            when(submissionRepo.findById(any())).thenAnswer(inv ->
                    Optional.ofNullable(submissionStore.get(inv.<Long>getArgument(0))));
            when(submissionRepo.findByAssignmentIdAndStudentId(any(), any())).thenAnswer(inv -> {
                Long assignmentId = inv.getArgument(0);
                Long studentId = inv.getArgument(1);
                return submissionStore.values().stream()
                        .filter(s -> Objects.equals(assignmentId, s.getAssignmentId())
                                && Objects.equals(studentId, s.getStudentId()))
                        .findFirst();
            });
            when(submissionRepo.findByAssignmentIdOrderBySubmittedAtDesc(any())).thenAnswer(inv -> {
                Long assignmentId = inv.getArgument(0);
                return submissionStore.values().stream()
                        .filter(s -> Objects.equals(assignmentId, s.getAssignmentId()))
                        .toList();
            });
            when(submissionRepo.countByAssignmentId(any())).thenAnswer(inv -> {
                Long assignmentId = inv.getArgument(0);
                return submissionStore.values().stream()
                        .filter(s -> Objects.equals(assignmentId, s.getAssignmentId()))
                        .count();
            });
            when(submissionRepo.countByAssignmentIdAndStatus(any(), anyString())).thenAnswer(inv -> {
                Long assignmentId = inv.getArgument(0);
                String status = inv.getArgument(1);
                return submissionStore.values().stream()
                        .filter(s -> Objects.equals(assignmentId, s.getAssignmentId())
                                && status.equalsIgnoreCase(s.getStatus()))
                        .count();
            });
        }

        private void stubDocumentsAndMaterials() {
            when(documentRepo.save(any(CourseDocument.class))).thenAnswer(inv -> {
                CourseDocument d = inv.getArgument(0);
                if (d.getId() == null) d.setId(seq.getAndIncrement());
                documentStore.put(d.getId(), d);
                return d;
            });
            when(documentRepo.findWithClassroomById(any())).thenAnswer(inv ->
                    Optional.ofNullable(documentStore.get(inv.<Long>getArgument(0))));
            when(materialRepo.save(any(CourseMaterial.class))).thenAnswer(inv -> {
                CourseMaterial m = inv.getArgument(0);
                if (m.getId() == null) m.setId(seq.getAndIncrement());
                materialStore.add(m);
                return m;
            });
            when(materialRepo.findByClassroomId(any())).thenAnswer(inv -> {
                Long roomId = inv.getArgument(0);
                return materialStore.stream()
                        .filter(m -> m.getClassroom() != null && Objects.equals(roomId, m.getClassroom().getId()))
                        .toList();
            });
        }

        private void stubPersonasAndFaq() {
            when(personaRepo.save(any(AiPersona.class))).thenAnswer(inv -> {
                AiPersona p = inv.getArgument(0);
                if (p.getId() == null) p.setId(seq.getAndIncrement());
                personaStore.add(p);
                return p;
            });
            when(personaRepo.findFirstByClassroomIdAndActiveTrueOrderByIdAsc(any())).thenAnswer(inv -> {
                Long roomId = inv.getArgument(0);
                return personaStore.stream()
                        .filter(p -> p.isActive() && p.getClassroom() != null
                                && Objects.equals(roomId, p.getClassroom().getId()))
                        .findFirst();
            });
            when(personaRepo.findFirstByClassroomIsNullAndActiveTrueOrderByIdAsc()).thenAnswer(inv ->
                    personaStore.stream().filter(p -> p.isActive() && p.getClassroom() == null).findFirst());
            when(faqRepo.save(any(FaqCacheEntry.class))).thenAnswer(inv -> {
                FaqCacheEntry f = inv.getArgument(0);
                if (f.getId() == null) f.setId(seq.getAndIncrement());
                faqStore.removeIf(existing -> Objects.equals(existing.getId(), f.getId()));
                faqStore.add(f);
                return f;
            });
            when(faqRepo.findFirstByClassroomIdAndPersonaKeyAndQuestionHash(any(), anyString(), anyString()))
                    .thenAnswer(inv -> {
                        Long roomId = inv.getArgument(0);
                        String pKey = inv.getArgument(1);
                        String qHash = inv.getArgument(2);
                        return faqStore.stream()
                                .filter(f -> Objects.equals(roomId, f.getClassroomId())
                                        && Objects.equals(pKey, f.getPersonaKey())
                                        && Objects.equals(qHash, f.getQuestionHash()))
                                .findFirst();
                    });
        }

        private void stubChats() {
            when(chatRepo.save(any(TutorChatMessage.class))).thenAnswer(inv -> {
                TutorChatMessage m = inv.getArgument(0);
                if (m.getId() == null) m.setId(seq.getAndIncrement());
                if (m.getCreatedAt() == null) m.setCreatedAt(LocalDateTime.now());
                chatStore.add(m);
                return m;
            });
            when(chatRepo.findTop60ByStudentIdAndClassroomIdOrderByCreatedAtDesc(any(), any())).thenAnswer(inv -> {
                Long sid = inv.getArgument(0);
                Long roomId = inv.getArgument(1);
                List<TutorChatMessage> list = new ArrayList<>();
                for (int i = chatStore.size() - 1; i >= 0 && list.size() < 60; i--) {
                    TutorChatMessage m = chatStore.get(i);
                    if (Objects.equals(sid, m.getStudentId()) && Objects.equals(roomId, m.getClassroomId())) {
                        list.add(m);
                    }
                }
                return list;
            });
            when(chatRepo.findTop120ByClassroomIdAndRoleAndCreatedAtAfterOrderByCreatedAtDesc(any(), anyString(), any()))
                    .thenAnswer(inv -> {
                        Long roomId = inv.getArgument(0);
                        String role = inv.getArgument(1);
                        LocalDateTime after = inv.getArgument(2);
                        List<TutorChatMessage> list = new ArrayList<>();
                        for (int i = chatStore.size() - 1; i >= 0 && list.size() < 120; i--) {
                            TutorChatMessage m = chatStore.get(i);
                            if (Objects.equals(roomId, m.getClassroomId())
                                    && role.equalsIgnoreCase(m.getRole())
                                    && m.getCreatedAt() != null && m.getCreatedAt().isAfter(after)) {
                                list.add(m);
                            }
                        }
                        return list;
                    });
        }

        private void stubActivities() {
            when(activityRepo.save(any(StudentActivity.class))).thenAnswer(inv -> {
                StudentActivity a = inv.getArgument(0);
                if (a.getId() == null) a.setId(seq.getAndIncrement());
                activityStore.put(a.getId(), a);
                return a;
            });
            when(activityRepo.findFirstByStudentIdAndClassroomId(any(), any())).thenAnswer(inv -> {
                Long sid = inv.getArgument(0);
                Long roomId = inv.getArgument(1);
                return activityStore.values().stream()
                        .filter(a -> Objects.equals(sid, a.getStudentId()) && Objects.equals(roomId, a.getClassroomId()))
                        .findFirst();
            });
            when(activityRepo.findFirstByStudentNameAndClassroomId(anyString(), any())).thenAnswer(inv -> {
                String name = inv.getArgument(0);
                Long roomId = inv.getArgument(1);
                return activityStore.values().stream()
                        .filter(a -> Objects.equals(name, a.getStudentName()) && Objects.equals(roomId, a.getClassroomId()))
                        .findFirst();
            });
            when(activityRepo.findByClassroomIdOrderByUpdatedAtDesc(any())).thenAnswer(inv -> {
                Long roomId = inv.getArgument(0);
                return activityStore.values().stream()
                        .filter(a -> Objects.equals(roomId, a.getClassroomId()))
                        .toList();
            });
        }

        private void stubGoals() {
            when(goalRepo.save(any(StudentGoalItem.class))).thenAnswer(inv -> {
                StudentGoalItem g = inv.getArgument(0);
                if (g.getId() == null) g.setId(seq.getAndIncrement());
                goalStore.put(g.getId(), g);
                return g;
            });
            when(goalRepo.findFirstByStudentIdAndClassroomId(any(), any())).thenAnswer(inv -> {
                Long sid = inv.getArgument(0);
                Long roomId = inv.getArgument(1);
                return goalStore.values().stream()
                        .filter(g -> Objects.equals(sid, g.getStudentId()) && Objects.equals(roomId, g.getClassroomId()))
                        .findFirst();
            });
            when(goalRepo.findFirstByStudentNameAndClassroomId(anyString(), any())).thenAnswer(inv -> {
                String name = inv.getArgument(0);
                Long roomId = inv.getArgument(1);
                return goalStore.values().stream()
                        .filter(g -> Objects.equals(name, g.getStudentName()) && Objects.equals(roomId, g.getClassroomId()))
                        .findFirst();
            });
            when(goalRepo.findByClassroomIdOrderByXpDesc(any())).thenAnswer(inv -> {
                Long roomId = inv.getArgument(0);
                return goalStore.values().stream()
                        .filter(g -> Objects.equals(roomId, g.getClassroomId()))
                        .sorted(Comparator.comparingInt(StudentGoalItem::getXp).reversed())
                        .toList();
            });
        }

        private void stubQuota() {
            when(quotaRepo.save(any(DailyQuotaUsage.class))).thenAnswer(inv -> {
                DailyQuotaUsage q = inv.getArgument(0);
                if (q.getId() == null) q.setId(seq.getAndIncrement());
                quotaStore.put(q.getId(), q);
                return q;
            });
            when(quotaRepo.findFirstByUsageDateAndClassroomIdAndStudentId(any(), any(), any())).thenAnswer(inv -> {
                LocalDate date = inv.getArgument(0);
                Long roomId = inv.getArgument(1);
                Long sid = inv.getArgument(2);
                return quotaStore.values().stream()
                        .filter(q -> Objects.equals(date, q.getUsageDate())
                                && Objects.equals(roomId, q.getClassroomId())
                                && Objects.equals(sid, q.getStudentId()))
                        .findFirst();
            });
            when(quotaRepo.findByUsageDateAndClassroomId(any(), any())).thenAnswer(inv -> {
                LocalDate date = inv.getArgument(0);
                Long roomId = inv.getArgument(1);
                return quotaStore.values().stream()
                        .filter(q -> Objects.equals(date, q.getUsageDate())
                                && Objects.equals(roomId, q.getClassroomId()))
                        .toList();
            });
        }
    }
}
