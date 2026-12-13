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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.controller.AssignmentController;
import th.ac.mju.itsci.learnzy.controller.MaterialMarketplaceController;
import th.ac.mju.itsci.learnzy.entity.AssignmentSubmission;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.ClassroomAssignment;
import th.ac.mju.itsci.learnzy.entity.ClassroomStudent;
import th.ac.mju.itsci.learnzy.entity.CourseDocument;
import th.ac.mju.itsci.learnzy.entity.MaterialLicense;
import th.ac.mju.itsci.learnzy.entity.SharedMaterialListing;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.AssignmentSubmissionRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomAssignmentRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomStudentRepository;
import th.ac.mju.itsci.learnzy.repository.CourseDocumentRepository;
import th.ac.mju.itsci.learnzy.repository.MaterialLicenseRepository;
import th.ac.mju.itsci.learnzy.repository.SharedMaterialListingRepository;
import th.ac.mju.itsci.learnzy.repository.UserAccountRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;
import th.ac.mju.itsci.learnzy.service.GeminiService;
import th.ac.mju.itsci.learnzy.service.PdfWatermarkUtil;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class LearnZyAssignmentsAndMarketplaceTests {

    private final ObjectMapper objectMapper = new ObjectMapper();

    // --- Track 2: Assignments & Submissions ---

    @Test
    void assignmentCreationAndStudentSubmissionOnTimeVsLate() {
        AssignmentTestFixtures f = new AssignmentTestFixtures();
        Classroom room = room(1L, 100L);
        UserAccount teacher = user(100L, "TEACHER", "ครูสมชาย");
        UserAccount student = user(201L, "STUDENT", "นักเรียน เอ");

        doReturn(teacher).when(f.authService).requireUser("Bearer t", "TEACHER", "ADMIN");
        doReturn(student).when(f.authService).requireUser("Bearer s", "STUDENT");
        when(f.classroomRepo.findById(1L)).thenReturn(Optional.of(room));
        when(f.classroomStudentRepo.existsByClassroomIdAndStudentId(1L, 201L)).thenReturn(true);
        when(f.assignmentRepo.save(any(ClassroomAssignment.class))).thenAnswer(inv -> {
            ClassroomAssignment a = inv.getArgument(0);
            if (a.getId() == null) a.setId(10L);
            return a;
        });
        when(f.submissionRepo.save(any(AssignmentSubmission.class))).thenAnswer(inv -> {
            AssignmentSubmission s = inv.getArgument(0);
            if (s.getId() == null) s.setId(50L);
            return s;
        });

        MockMultipartFile attachment = new MockMultipartFile(
                "file", "worksheet.pdf", "application/pdf", "%PDF-1.4\ntest".getBytes(StandardCharsets.UTF_8));
        AssignmentController.AssignmentTeacherView created = f.controller.createAssignmentMultipart(
                "Bearer t", 1L, "ใบงานที่ 1", "อธิบายกฎของโอห์ม", "ความถูกต้อง 100%",
                50, LocalDateTime.now().plusDays(2).toString(), "PDF,LINK", "https://example.com/ref", attachment);

        assertEquals(10L, created.id());
        assertEquals(50, created.maxScore());
        assertTrue(created.hasAttachment());
        assertEquals("OPEN", created.status());

        // On-time submission -> SUBMITTED
        ClassroomAssignment openAssignment = new ClassroomAssignment();
        openAssignment.setId(10L);
        openAssignment.setClassroomId(1L);
        openAssignment.setMaxScore(50);
        openAssignment.setDueAt(LocalDateTime.now().plusHours(4));
        openAssignment.setStatus("OPEN");
        when(f.assignmentRepo.findById(10L)).thenReturn(Optional.of(openAssignment));
        when(f.submissionRepo.findByAssignmentIdAndStudentId(10L, 201L)).thenReturn(Optional.empty());

        MockMultipartFile studentFile = new MockMultipartFile(
                "file", "answer.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "docx-bytes".getBytes(StandardCharsets.UTF_8));
        AssignmentController.SubmissionView onTime = f.controller.submitAssignment(
                "Bearer s", 10L, "คำตอบของนักเรียน", "https://example.com/work", studentFile);
        assertEquals("SUBMITTED", onTime.status());
        assertTrue(onTime.hasFile());
        assertEquals("answer.docx", onTime.fileName());

        // Late submission -> LATE
        openAssignment.setDueAt(LocalDateTime.now().minusMinutes(5));
        AssignmentController.SubmissionView late = f.controller.submitAssignment(
                "Bearer s", 10L, "ส่งช้าครับ", null, null);
        assertEquals("LATE", late.status());
    }

    @Test
    void studentSubmissionRejectsGradedClosedInvalidFileOversizedFileAndJavascriptLink() {
        AssignmentTestFixtures f = new AssignmentTestFixtures();
        UserAccount student = user(201L, "STUDENT", "นักเรียน เอ");
        ClassroomAssignment assignment = new ClassroomAssignment();
        assignment.setId(11L);
        assignment.setClassroomId(1L);
        assignment.setStatus("OPEN");

        doReturn(student).when(f.authService).requireUser("Bearer s", "STUDENT");
        when(f.assignmentRepo.findById(11L)).thenReturn(Optional.of(assignment));
        when(f.classroomStudentRepo.existsByClassroomIdAndStudentId(1L, 201L)).thenReturn(true);

        // 1. Invalid extension (.exe) -> 400
        MockMultipartFile exeFile = new MockMultipartFile("file", "payload.exe", "application/octet-stream", new byte[]{1, 2});
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class,
                        () -> f.controller.submitAssignment("Bearer s", 11L, null, null, exeFile)).getStatusCode());

        // 2. Path traversal filename -> 400
        MockMultipartFile traversalFile = new MockMultipartFile("file", "../secret.pdf", "application/pdf", new byte[]{1, 2});
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class,
                        () -> f.controller.submitAssignment("Bearer s", 11L, null, null, traversalFile)).getStatusCode());

        // 3. Oversized file (>15MB) -> 400
        MockMultipartFile hugeFile = new MockMultipartFile(
                "file", "huge.pdf", "application/pdf", new byte[(int) AssignmentController.MAX_FILE_BYTES + 1]);
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class,
                        () -> f.controller.submitAssignment("Bearer s", 11L, null, null, hugeFile)).getStatusCode());

        // 4. javascript: link -> 400
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class,
                        () -> f.controller.submitAssignment("Bearer s", 11L, null, "javascript:alert(1)", null)).getStatusCode());

        // 5. Empty submission -> 400
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class,
                        () -> f.controller.submitAssignment("Bearer s", 11L, "   ", "  ", null)).getStatusCode());

        // 6. Already GRADED -> 409 CONFLICT
        AssignmentSubmission graded = new AssignmentSubmission();
        graded.setId(99L);
        graded.setAssignmentId(11L);
        graded.setClassroomId(1L);
        graded.setStudentId(201L);
        graded.setStatus("GRADED");
        when(f.submissionRepo.findByAssignmentIdAndStudentId(11L, 201L)).thenReturn(Optional.of(graded));
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class,
                        () -> f.controller.submitAssignment("Bearer s", 11L, "แก้ไขใหม่", null, null)).getStatusCode());

        // 7. CLOSED assignment -> 400
        assignment.setStatus("CLOSED");
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class,
                        () -> f.controller.submitAssignment("Bearer s", 11L, "ส่งงาน", null, null)).getStatusCode());
    }

    @Test
    void gradingEnforcesBoundsAndAiDraftRemainsStrictlyAdvisory() {
        AssignmentTestFixtures f = new AssignmentTestFixtures();
        Classroom room = room(1L, 100L);
        UserAccount teacher = user(100L, "TEACHER", "ครูสมชาย");
        ClassroomAssignment assignment = new ClassroomAssignment();
        assignment.setId(20L);
        assignment.setClassroomId(1L);
        assignment.setTitle("การบ้านบทที่ 2");
        assignment.setRubric("แสดงวิธีทำครบถ้วน");
        assignment.setMaxScore(20);

        AssignmentSubmission submission = new AssignmentSubmission();
        submission.setId(77L);
        submission.setAssignmentId(20L);
        submission.setClassroomId(1L);
        submission.setStudentId(201L);
        submission.setStudentName("นักเรียน เอ");
        submission.setTextAnswer("F = ma = 10 * 2 = 20 N");
        submission.setStatus("SUBMITTED");
        submission.setScore(null);

        doReturn(teacher).when(f.authService).requireUser("Bearer t", "TEACHER", "ADMIN");
        when(f.classroomRepo.findById(1L)).thenReturn(Optional.of(room));
        when(f.assignmentRepo.findById(20L)).thenReturn(Optional.of(assignment));
        when(f.submissionRepo.findById(77L)).thenReturn(Optional.of(submission));
        when(f.submissionRepo.save(any(AssignmentSubmission.class))).thenAnswer(inv -> inv.getArgument(0));
        when(f.geminiService.isApiKeyConfigured()).thenReturn(false);

        // AI Draft with missing API key -> Thai fallback, score & status untouched
        Map<String, Object> draftResult = f.controller.generateAiDraftFeedback("Bearer t", 77L);
        assertEquals(77L, draftResult.get("submissionId"));
        String aiDraft = (String) draftResult.get("aiDraftFeedback");
        assertNotNull(aiDraft);
        assertFalse(aiDraft.isBlank());
        assertNotNull(draftResult.get("ethicsNotice"));
        assertNull(submission.getScore(), "AI draft must never set score");
        assertEquals("SUBMITTED", submission.getStatus(), "AI draft must never modify status");
        assertNull(submission.getGradedAt(), "AI draft must never set gradedAt");

        // AI Draft with configured API key -> calls GeminiService.askShortPrompt, still never modifies score/status
        when(f.geminiService.isApiKeyConfigured()).thenReturn(true);
        when(f.geminiService.askShortPrompt(anyString(), anyString(), anyInt()))
                .thenReturn("คำตอบถูกต้องตามสูตร F=ma แนะนำให้ชมเชยและตรวจหน่วยอีกครั้ง");
        Map<String, Object> geminiDraft = f.controller.generateAiDraftFeedback("Bearer t", 77L);
        assertEquals("คำตอบถูกต้องตามสูตร F=ma แนะนำให้ชมเชยและตรวจหน่วยอีกครั้ง", geminiDraft.get("aiDraftFeedback"));
        assertNull(submission.getScore());
        assertEquals("SUBMITTED", submission.getStatus());

        // Grade bounds: negative or > maxScore rejected with 400
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class,
                        () -> f.controller.gradeSubmission("Bearer t", 77L,
                                new AssignmentController.GradeSubmissionRequest(-1, "bad"))).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class,
                        () -> f.controller.gradeSubmission("Bearer t", 77L,
                                new AssignmentController.GradeSubmissionRequest(21, "too high"))).getStatusCode());

        // Valid grade 0..maxScore -> GRADED
        AssignmentController.SubmissionView graded = f.controller.gradeSubmission(
                "Bearer t", 77L, new AssignmentController.GradeSubmissionRequest(19, "ทำได้ดีมาก"));
        assertEquals("GRADED", graded.status());
        assertEquals(19, graded.score());
        assertEquals("ทำได้ดีมาก", graded.teacherFeedback());
        assertNotNull(graded.gradedAt());
    }

    @Test
    @SuppressWarnings("unchecked")
    void teacherSubmissionsEndpointCalculatesMissingStudentsCorrectly() {
        AssignmentTestFixtures f = new AssignmentTestFixtures();
        Classroom room = room(1L, 100L);
        UserAccount teacher = user(100L, "TEACHER", "ครูสมชาย");
        ClassroomAssignment assignment = new ClassroomAssignment();
        assignment.setId(30L);
        assignment.setClassroomId(1L);
        assignment.setTitle("แบบฝึกหัดท้ายบท");

        AssignmentSubmission submitted = new AssignmentSubmission();
        submitted.setId(88L);
        submitted.setAssignmentId(30L);
        submitted.setClassroomId(1L);
        submitted.setStudentId(201L);
        submitted.setStudentName("นักเรียน เอ");
        submitted.setStatus("SUBMITTED");

        ClassroomStudent cs1 = enrollment(1L, 201L);
        ClassroomStudent cs2 = enrollment(1L, 202L);
        ClassroomStudent cs3 = enrollment(1L, 203L);
        UserAccount missingB = user(202L, "STUDENT", "นักเรียน บี");
        missingB.setGradeLevel("ม.5");
        UserAccount missingC = user(203L, "STUDENT", "นักเรียน ซี");
        missingC.setGradeLevel("ม.6");

        doReturn(teacher).when(f.authService).requireUser("Bearer t", "TEACHER", "ADMIN");
        when(f.classroomRepo.findById(1L)).thenReturn(Optional.of(room));
        when(f.assignmentRepo.findById(30L)).thenReturn(Optional.of(assignment));
        when(f.submissionRepo.findByAssignmentIdOrderBySubmittedAtDesc(30L)).thenReturn(List.of(submitted));
        when(f.classroomStudentRepo.findByClassroomIdOrderByEnrolledAtDesc(1L)).thenReturn(List.of(cs1, cs2, cs3));
        when(f.userRepo.findAllById(List.of(202L, 203L))).thenReturn(List.of(missingB, missingC));

        Map<String, Object> result = f.controller.getAssignmentSubmissions("Bearer t", 30L);
        List<AssignmentController.SubmissionView> submissions =
                (List<AssignmentController.SubmissionView>) result.get("submissions");
        List<AssignmentController.MissingStudentView> missing =
                (List<AssignmentController.MissingStudentView>) result.get("missingStudents");

        assertEquals(1, submissions.size());
        assertEquals(2, missing.size());
        assertEquals(List.of(202L, 203L),
                missing.stream().map(AssignmentController.MissingStudentView::studentId).toList());
        assertEquals("ม.5", missing.get(0).gradeLevel());
    }

    @Test
    void analyzeAssignmentFileExtractsDocxAndPdfWithAiOrFallback() throws Exception {
        AssignmentTestFixtures f = new AssignmentTestFixtures();
        Classroom room = room(1L, 100L);
        room.setSubjectName("วิทยาการคำนวณ");
        room.setGradeLevel("ม.5");
        UserAccount teacher = user(100L, "TEACHER", "ครูสมชาย");

        doReturn(teacher).when(f.authService).requireUser("Bearer t", "TEACHER", "ADMIN");
        when(f.classroomRepo.findById(1L)).thenReturn(Optional.of(room));

        // 1. Real DOCX zip with word/document.xml -> AI returns structured JSON
        byte[] docxBytes;
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry("word/document.xml"));
            String xml = "<w:document><w:body><w:p><w:r><w:t>Worksheet 1: Calculate 10% discount from price</w:t></w:r></w:p></w:body></w:document>";
            zos.write(xml.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.finish();
            docxBytes = baos.toByteArray();
        }
        when(f.geminiService.isApiKeyConfigured()).thenReturn(true);
        when(f.geminiService.askShortPrompt(anyString(), anyString(), anyInt()))
                .thenReturn("{\"suggestedTitle\":\"ใบงานคำนวณส่วนลด 10%\",\"suggestedDescription\":\"ข้อ 1 เขียนโปรแกรมรับราคาปกติและคำนวณราคาหลังลด 10%\",\"suggestedRubric\":\"ความถูกต้อง 60% ขั้นตอน 40%\",\"suggestedMaxScore\":30,\"keyQuestions\":[\"รับราคาปกติอย่างไร\"]}");

        MockMultipartFile docxFile = new MockMultipartFile(
                "file", "discount-lab.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", docxBytes);
        AssignmentController.WorksheetAnalysisView docxResult =
                f.controller.analyzeWorksheetFile("Bearer t", 1L, docxFile);
        assertTrue(docxResult.analyzedByAi());
        assertEquals("ใบงานคำนวณส่วนลด 10%", docxResult.suggestedTitle());
        assertEquals(30, docxResult.suggestedMaxScore());
        assertEquals(1, docxResult.keyQuestions().size());
        assertTrue(docxResult.extractedTextPreview().contains("Calculate 10% discount"));

        // 2. Real PDF without AI key -> deterministic fallback extracts PDF text
        byte[] pdfBytes;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText("Flowchart Exercise 1: Draw a flowchart for calculating discount price.");
                cs.endText();
            }
            doc.save(out);
            pdfBytes = out.toByteArray();
        }
        when(f.geminiService.isApiKeyConfigured()).thenReturn(false);
        MockMultipartFile pdfFile = new MockMultipartFile("file", "flowchart-sheet.pdf", "application/pdf", pdfBytes);
        AssignmentController.WorksheetAnalysisView pdfResult =
                f.controller.analyzeWorksheetFile("Bearer t", 1L, pdfFile);
        assertFalse(pdfResult.analyzedByAi());
        assertEquals("flowchart-sheet", pdfResult.suggestedTitle());
        assertTrue(pdfResult.suggestedDescription().contains("Flowchart Exercise 1"));
    }

    @Test
    void downloadAssignmentAttachmentInlineServesInlineDispositionAndWatermarksPdfForStudent() throws Exception {
        AssignmentTestFixtures f = new AssignmentTestFixtures();
        Classroom room = room(1L, 100L);
        UserAccount student = user(201L, "STUDENT", "น้องเก้า");

        byte[] rawPdf;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            rawPdf = out.toByteArray();
        }

        ClassroomAssignment assignment = new ClassroomAssignment();
        assignment.setId(44L);
        assignment.setClassroomId(1L);
        assignment.setAttachmentFileName("sheet.pdf");
        assignment.setAttachmentMimeType("application/pdf");
        assignment.setAttachmentData(rawPdf);

        doReturn(student).when(f.authService).requireUser("Bearer s", "STUDENT", "TEACHER", "ADMIN");
        when(f.classroomRepo.findById(1L)).thenReturn(Optional.of(room));
        when(f.assignmentRepo.findById(44L)).thenReturn(Optional.of(assignment));
        when(f.classroomStudentRepo.existsByClassroomIdAndStudentId(1L, 201L)).thenReturn(true);

        ResponseEntity<byte[]> inlineRes = f.controller.downloadAssignmentAttachment("Bearer s", 44L, true);
        assertEquals(HttpStatus.OK, inlineRes.getStatusCode());
        assertTrue(inlineRes.getHeaders().getContentDisposition().isInline());
        assertNotNull(inlineRes.getBody());
        try (PDDocument loaded = Loader.loadPDF(inlineRes.getBody())) {
            String stampedText = new PDFTextStripper().getText(loaded);
            assertTrue(stampedText.contains("UID-201"));
        }

        ResponseEntity<byte[]> dlRes = f.controller.downloadAssignmentAttachment("Bearer s", 44L, false);
        assertTrue(dlRes.getHeaders().getContentDisposition().isAttachment());
    }

    @Test
    void updateAssignmentAttachmentReplacesAndRemovesFile() {
        AssignmentTestFixtures f = new AssignmentTestFixtures();
        Classroom room = room(1L, 100L);
        UserAccount teacher = user(100L, "TEACHER", "ครูสมชาย");
        ClassroomAssignment assignment = new ClassroomAssignment();
        assignment.setId(55L);
        assignment.setClassroomId(1L);
        assignment.setTitle("ใบงานเดิม");

        doReturn(teacher).when(f.authService).requireUser("Bearer t", "TEACHER", "ADMIN");
        when(f.classroomRepo.findById(1L)).thenReturn(Optional.of(room));
        when(f.assignmentRepo.findById(55L)).thenReturn(Optional.of(assignment));
        when(f.assignmentRepo.save(any(ClassroomAssignment.class))).thenAnswer(inv -> inv.getArgument(0));

        MockMultipartFile imageFile = new MockMultipartFile(
                "file", "diagram.png", "image/png", new byte[]{1, 2, 3, 4});
        AssignmentController.AssignmentTeacherView replaced =
                f.controller.updateAssignmentAttachment("Bearer t", 55L, imageFile, false);
        assertTrue(replaced.hasAttachment());
        assertEquals("diagram.png", replaced.attachmentFileName());
        assertEquals("image/png", replaced.attachmentMimeType());

        AssignmentController.AssignmentTeacherView removed =
                f.controller.updateAssignmentAttachment("Bearer t", 55L, null, true);
        assertFalse(removed.hasAttachment());
        assertNull(removed.attachmentFileName());
    }

    // --- Track 5A: Material Marketplace & PDF Watermark ---

    @Test
    void marketplacePublishEnforcesPriceBounds9To15AndOwnership() {
        MarketplaceTestFixtures f = new MarketplaceTestFixtures();
        UserAccount owner = user(100L, "TEACHER", "ครูเจ้าของสื่อ");
        Classroom room = room(1L, 100L);
        room.setSubjectName("ฟิสิกส์");
        room.setGradeLevel("ม.5");

        CourseDocument doc = new CourseDocument();
        doc.setId(5L);
        doc.setClassroom(room);
        doc.setFileName("physics-notes.pdf");
        doc.setFileData(createSimplePdfBytes("Physics Chapter 1"));

        doReturn(owner).when(f.authService).requireUser("Bearer t", "TEACHER", "ADMIN");
        doReturn(user(999L, "TEACHER", "ครูคนอื่น")).when(f.authService).requireUser("Bearer other", "TEACHER", "ADMIN");
        when(f.documentRepo.findWithClassroomById(5L)).thenReturn(Optional.of(doc));
        when(f.listingRepo.findFirstByDocumentIdAndActiveTrue(5L)).thenReturn(Optional.empty());
        when(f.listingRepo.save(any(SharedMaterialListing.class))).thenAnswer(inv -> {
            SharedMaterialListing l = inv.getArgument(0);
            l.setId(70L);
            return l;
        });

        // Non-owner teacher -> 403 FORBIDDEN
        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(ResponseStatusException.class,
                        () -> f.controller.publishMaterial("Bearer other",
                                new MaterialMarketplaceController.PublishMaterialRequest(5L, "สรุปฟิสิกส์", "ดีมาก", 12)))
                        .getStatusCode());

        // Out of bounds: 8 and 16 -> 400
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class,
                        () -> f.controller.publishMaterial("Bearer t",
                                new MaterialMarketplaceController.PublishMaterialRequest(5L, "สรุปฟิสิกส์", "ดีมาก", 8)))
                        .getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class,
                        () -> f.controller.publishMaterial("Bearer t",
                                new MaterialMarketplaceController.PublishMaterialRequest(5L, "สรุปฟิสิกส์", "ดีมาก", 16)))
                        .getStatusCode());

        // Valid bounds: 9 and 15
        MaterialMarketplaceController.ListingView listing9 = f.controller.publishMaterial("Bearer t",
                new MaterialMarketplaceController.PublishMaterialRequest(5L, "สรุปฟิสิกส์", "ครบทุกบท", 9));
        assertEquals(9, listing9.pricePerStudentThb());
        assertEquals("ฟิสิกส์", listing9.subjectName());

        MaterialMarketplaceController.ListingView listing15 = f.controller.publishMaterial("Bearer t",
                new MaterialMarketplaceController.PublishMaterialRequest(5L, "สรุปฟิสิกส์เข้มข้น", "ครบทุกบท", 15));
        assertEquals(15, listing15.pricePerStudentThb());
    }

    @Test
    void marketplaceRentComputes75To25SplitAnd180DayExpiryAndRejectsExpiredViewWith403() {
        MarketplaceTestFixtures f = new MarketplaceTestFixtures();
        UserAccount lesseeTeacher = user(200L, "TEACHER", "ครูผู้เช่า");
        UserAccount enrolledStudent = user(301L, "STUDENT", "นักเรียนในห้อง");
        Classroom targetRoom = room(2L, 200L);

        SharedMaterialListing listing = new SharedMaterialListing();
        listing.setId(70L);
        listing.setDocumentId(5L);
        listing.setOwnerTeacherId(100L);
        listing.setTitle("คู่มือแคลคูลัส");
        listing.setPricePerStudentThb(11);
        listing.setActive(true);

        byte[] originalPdf = createSimplePdfBytes("Calculus Lesson 1");
        CourseDocument doc = new CourseDocument();
        doc.setId(5L);
        doc.setFileName("calculus.pdf");
        doc.setFileData(originalPdf);

        doReturn(lesseeTeacher).when(f.authService).requireUser("Bearer t2", "TEACHER", "ADMIN");
        doReturn(enrolledStudent).when(f.authService).requireUser("Bearer stu", "STUDENT", "TEACHER", "ADMIN");
        when(f.listingRepo.findById(70L)).thenReturn(Optional.of(listing));
        when(f.classroomRepo.findById(2L)).thenReturn(Optional.of(targetRoom));
        when(f.classroomStudentRepo.findByClassroomIdOrderByEnrolledAtDesc(2L))
                .thenReturn(List.of(enrollment(2L, 301L), enrollment(2L, 302L), enrollment(2L, 303L)));
        when(f.classroomStudentRepo.existsByClassroomIdAndStudentId(2L, 301L)).thenReturn(true);
        when(f.documentRepo.findById(5L)).thenReturn(Optional.of(doc));
        when(f.licenseRepo.save(any(MaterialLicense.class))).thenAnswer(inv -> {
            MaterialLicense lic = inv.getArgument(0);
            lic.setId(90L);
            return lic;
        });

        MaterialMarketplaceController.LicenseView rented = f.controller.rentMaterial(
                "Bearer t2", new MaterialMarketplaceController.RentMaterialRequest(70L, 2L));

        // 3 students * 11 THB = 33 THB; round(33 * 0.75) = 25 THB teacher share; 33 - 25 = 8 THB platform fee
        assertEquals(3, rented.enrolledStudentCount());
        assertEquals(33, rented.totalFeeThb());
        assertEquals(25, rented.teacherShareThb());
        assertEquals(8, rented.platformFeeThb());
        assertFalse(rented.expired());
        assertEquals(rented.grantedAt().plusDays(180), rented.expiresAt());

        // Active, non-expired license serves watermarked PDF inline with no-store & nosniff
        MaterialLicense activeLicense = new MaterialLicense();
        activeLicense.setId(90L);
        activeLicense.setListingId(70L);
        activeLicense.setDocumentId(5L);
        activeLicense.setLesseeTeacherId(200L);
        activeLicense.setTargetClassroomId(2L);
        activeLicense.setGrantedAt(LocalDateTime.now().minusDays(10));
        activeLicense.setExpiresAt(LocalDateTime.now().plusDays(170));
        activeLicense.setActive(true);
        when(f.licenseRepo.findById(90L)).thenReturn(Optional.of(activeLicense));

        ResponseEntity<byte[]> viewResp = f.controller.viewLicensedPdf("Bearer stu", 90L);
        assertEquals(HttpStatus.OK, viewResp.getStatusCode());
        assertEquals("nosniff", viewResp.getHeaders().getFirst("X-Content-Type-Options"));
        assertTrue(viewResp.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL).contains("no-store"));
        assertTrue(viewResp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION).startsWith("inline"));
        assertNotNull(viewResp.getBody());
        assertTrue(viewResp.getBody().length > originalPdf.length);

        // Expired after 180 days -> 403 FORBIDDEN
        activeLicense.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(ResponseStatusException.class,
                        () -> f.controller.viewLicensedPdf("Bearer stu", 90L)).getStatusCode());
    }

    @Test
    void pdfWatermarkUtilStampsRealPdfCleanlyAndHandlesNonAsciiAndMalformedInput() throws Exception {
        byte[] original = createSimplePdfBytes("Original Course Content");
        byte[] stamped = PdfWatermarkUtil.stampWatermark(original, "Room#2 Lic#90 ภาษาไทย");

        assertNotNull(stamped);
        assertNotEquals(original.length, stamped.length);
        try (PDDocument loaded = Loader.loadPDF(stamped)) {
            assertEquals(1, loaded.getNumberOfPages());
            String extractedText = new PDFTextStripper().getText(loaded);
            assertTrue(extractedText.contains("Original Course Content"));
            assertTrue(extractedText.contains("LearnZy Licensed | Room#2 Lic#90 | DO NOT REDISTRIBUTE"));
        }

        byte[] malformed = "not-a-pdf".getBytes(StandardCharsets.UTF_8);
        assertSame(malformed, PdfWatermarkUtil.stampWatermark(malformed, "Room#1"));
    }

    private static byte[] createSimplePdfBytes(String bodyText) {
        try (PDDocument doc = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 700);
                cs.showText(bodyText);
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static Classroom room(Long id, Long ownerTeacherId) {
        Classroom c = new Classroom();
        c.setId(id);
        c.setOwnerTeacherId(ownerTeacherId);
        c.setSubjectName("คณิตศาสตร์");
        c.setPersonaTone("ใจดี");
        return c;
    }

    private static UserAccount user(Long id, String role, String displayName) {
        UserAccount u = new UserAccount();
        u.setId(id);
        u.setUsername("user_" + id);
        u.setRole(role);
        u.setDisplayName(displayName);
        return u;
    }

    private static ClassroomStudent enrollment(Long classroomId, Long studentId) {
        ClassroomStudent cs = new ClassroomStudent();
        cs.setClassroomId(classroomId);
        cs.setStudentId(studentId);
        return cs;
    }

    private final class AssignmentTestFixtures {
        final ClassroomAssignmentRepository assignmentRepo = mock(ClassroomAssignmentRepository.class);
        final AssignmentSubmissionRepository submissionRepo = mock(AssignmentSubmissionRepository.class);
        final ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        final ClassroomStudentRepository classroomStudentRepo = mock(ClassroomStudentRepository.class);
        final UserAccountRepository userRepo = mock(UserAccountRepository.class);
        final AuthService authService = spy(new AuthService(userRepo, objectMapper));
        final GeminiService geminiService = mock(GeminiService.class);
        final AssignmentController controller = new AssignmentController(
                assignmentRepo, submissionRepo, classroomRepo, classroomStudentRepo,
                userRepo, authService, geminiService);
    }

    private final class MarketplaceTestFixtures {
        final SharedMaterialListingRepository listingRepo = mock(SharedMaterialListingRepository.class);
        final MaterialLicenseRepository licenseRepo = mock(MaterialLicenseRepository.class);
        final CourseDocumentRepository documentRepo = mock(CourseDocumentRepository.class);
        final ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        final ClassroomStudentRepository classroomStudentRepo = mock(ClassroomStudentRepository.class);
        final UserAccountRepository userRepo = mock(UserAccountRepository.class);
        final AuthService authService = spy(new AuthService(userRepo, objectMapper));
        final MaterialMarketplaceController controller = new MaterialMarketplaceController(
                listingRepo, licenseRepo, documentRepo, classroomRepo, classroomStudentRepo, authService);
    }
}
