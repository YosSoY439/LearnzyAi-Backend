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
import th.ac.mju.itsci.learnzy.controller.AuthController;
import th.ac.mju.itsci.learnzy.controller.ChatbotController;
import th.ac.mju.itsci.learnzy.controller.ParentController;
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

class LearnZyQuotaAndParentTests {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void quotaWarningAt80PercentWithoutLockingBonus() {
        DailyQuotaUsageRepository quotaRepo = mock(DailyQuotaUsageRepository.class);
        ParentStudentLinkRepository linkRepo = mock(ParentStudentLinkRepository.class);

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
        when(linkRepo.findByStudentIdOrderByCreatedAtDesc(20L)).thenReturn(List.of());

        DailyQuotaService service = new DailyQuotaService(quotaRepo, linkRepo);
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
        ParentStudentLinkRepository linkRepo = mock(ParentStudentLinkRepository.class);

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
        when(linkRepo.findByStudentIdOrderByCreatedAtDesc(80L)).thenReturn(List.of());

        DailyQuotaService quotaService = new DailyQuotaService(quotaRepo, linkRepo);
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
        ParentStudentLinkRepository linkRepo = mock(ParentStudentLinkRepository.class);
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
        when(linkRepo.findByStudentIdOrderByCreatedAtDesc(80L)).thenReturn(List.of());

        DailyQuotaService quotaService = new DailyQuotaService(quotaRepo, linkRepo, enrollmentRepo, userRepo);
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
        ParentStudentLinkRepository linkRepo = mock(ParentStudentLinkRepository.class);

        DailyQuotaUsage usage = new DailyQuotaUsage();
        usage.setUsageDate(LocalDate.now());
        usage.setClassroomId(90L);
        usage.setStudentId(80L);
        usage.setCoreTurnsUsed(30);

        when(quotaRepo.findFirstByUsageDateAndClassroomIdAndStudentId(LocalDate.now(), 90L, 80L))
                .thenReturn(Optional.of(usage));
        when(quotaRepo.findByUsageDateAndClassroomId(LocalDate.now(), 90L))
                .thenReturn(List.of(usage));
        when(linkRepo.findByStudentIdOrderByCreatedAtDesc(80L)).thenReturn(List.of());

        CourseMaterial slide = new CourseMaterial();
        slide.setFileName("บทที่1-แรง.pdf");
        slide.setPageNumber(3);
        slide.setContentChunk("กฎการเคลื่อนที่ข้อที่ 1 ของนิวตัน: วัตถุจะรักษาสภาพหยุดนิ่งหรือเคลื่อนที่ด้วยความเร็วคงตัว");

        DailyQuotaService quotaService = new DailyQuotaService(quotaRepo, linkRepo);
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
    void parentPremiumGrantsPersonalQuotaBypass() {
        DailyQuotaUsageRepository quotaRepo = mock(DailyQuotaUsageRepository.class);
        ParentStudentLinkRepository linkRepo = mock(ParentStudentLinkRepository.class);

        DailyQuotaUsage studentUsage = new DailyQuotaUsage();
        studentUsage.setUsageDate(LocalDate.now());
        studentUsage.setClassroomId(10L);
        studentUsage.setStudentId(20L);
        studentUsage.setCoreTurnsUsed(30);

        DailyQuotaUsage roomTotalUsage = new DailyQuotaUsage();
        roomTotalUsage.setUsageDate(LocalDate.now());
        roomTotalUsage.setClassroomId(10L);
        roomTotalUsage.setStudentId(21L);
        roomTotalUsage.setCoreTurnsUsed(370);

        ParentStudentLink activePremiumLink = new ParentStudentLink();
        activePremiumLink.setId(1L);
        activePremiumLink.setStudentId(20L);
        activePremiumLink.setParentUserId(500L);
        activePremiumLink.setPdpaConsentAccepted(true);
        activePremiumLink.setParentPremiumActive(true);
        activePremiumLink.setPremiumDailyQuota(30);

        when(quotaRepo.findFirstByUsageDateAndClassroomIdAndStudentId(LocalDate.now(), 10L, 20L))
                .thenReturn(Optional.of(studentUsage));
        when(quotaRepo.findByUsageDateAndClassroomId(LocalDate.now(), 10L))
                .thenReturn(List.of(studentUsage, roomTotalUsage));
        when(linkRepo.findByStudentIdOrderByCreatedAtDesc(20L)).thenReturn(List.of(activePremiumLink));

        DailyQuotaService service = new DailyQuotaService(quotaRepo, linkRepo);
        DailyQuotaService.QuotaStatusView status = service.getStudentQuotaStatus(10L, 20L, "น้องบี");

        assertTrue(status.hasParentPremium());
        assertEquals(30, status.parentPremiumQuota());
        assertEquals(60, status.studentLimit());
        assertEquals(400, status.classroomUsed());
        assertFalse(status.reviewModeOnly(), "Parent Premium must bypass classroom 400/400 and base 30/30 limit");
        assertFalse(status.bonusLockedByReserve());
    }

    @Test
    void parentRegisterAndLinkEnforcePdpaConsent() {
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        ParentStudentLinkRepository linkRepo = mock(ParentStudentLinkRepository.class);
        AuthService authService = new AuthService(userRepo, objectMapper);

        ParentStudentLink pendingLink = new ParentStudentLink();
        pendingLink.setId(11L);
        pendingLink.setStudentId(80L);
        pendingLink.setStudentName("น้องเกม");
        pendingLink.setInviteCode("LZP-ABC123");

        when(linkRepo.findByInviteCodeIgnoreCase("LZP-ABC123")).thenReturn(Optional.of(pendingLink));
        when(linkRepo.save(any(ParentStudentLink.class))).thenAnswer(inv -> inv.getArgument(0));
        when(userRepo.existsByUsername("parent1")).thenReturn(false);
        when(userRepo.save(any(UserAccount.class))).thenAnswer(inv -> {
            UserAccount ua = inv.getArgument(0);
            ua.setId(501L);
            return ua;
        });

        AuthController authController = new AuthController(
                authService, userRepo, mock(ClassroomRepository.class),
                mock(ClassroomStudentRepository.class), mock(ClassroomJoinRequestRepository.class),
                new RateLimitService(), linkRepo);

        ResponseStatusException noConsentEx = assertThrows(ResponseStatusException.class,
                () -> authController.parentRegister(new AuthController.ParentRegisterRequest(
                        "parent1", "pass1234", "คุณแม่เอ", "LZP-ABC123", false)));
        assertEquals(HttpStatus.BAD_REQUEST, noConsentEx.getStatusCode());

        AuthService.AuthResult registered = authController.parentRegister(new AuthController.ParentRegisterRequest(
                "parent1", "pass1234", "คุณแม่เอ", "lzp-abc123", true));
        assertEquals("PARENT", registered.user().role());
        assertEquals(501L, pendingLink.getParentUserId());
        assertTrue(pendingLink.isPdpaConsentAccepted());
        assertNotNull(pendingLink.getLinkedAt());

        // Linking a second child via ParentController also enforces pdpaConsent == true
        ParentStudentLink secondPending = new ParentStudentLink();
        secondPending.setId(12L);
        secondPending.setStudentId(81L);
        secondPending.setStudentName("น้องบี");
        secondPending.setInviteCode("LZP-XYZ789");
        when(linkRepo.findByInviteCodeIgnoreCase("LZP-XYZ789")).thenReturn(Optional.of(secondPending));

        UserAccount parentUser = user(501L, "PARENT", "");
        AuthService mockAuth = mock(AuthService.class);
        when(mockAuth.requireUser("Bearer p501", "PARENT")).thenReturn(parentUser);
        ParentController parentController = new ParentController(
                linkRepo, userRepo, mock(ClassroomStudentRepository.class), mock(ClassroomRepository.class),
                mock(StudentActivityRepository.class), mock(StudentGoalItemRepository.class),
                null, mockAuth, objectMapper);

        ResponseStatusException linkNoConsent = assertThrows(ResponseStatusException.class,
                () -> parentController.linkChild("Bearer p501",
                        new ParentController.LinkChildRequest("LZP-XYZ789", false)));
        assertEquals(HttpStatus.BAD_REQUEST, linkNoConsent.getStatusCode());

        Map<String, Object> linked = parentController.linkChild("Bearer p501",
                new ParentController.LinkChildRequest("LZP-XYZ789", true));
        assertEquals(Boolean.TRUE, linked.get("linked"));
        assertEquals(81L, linked.get("studentId"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void parentDashboardReturnsProgressCareerAndNoChatMessages() {
        ParentStudentLinkRepository linkRepo = mock(ParentStudentLinkRepository.class);
        UserAccountRepository userRepo = mock(UserAccountRepository.class);
        ClassroomStudentRepository enrollmentRepo = mock(ClassroomStudentRepository.class);
        ClassroomRepository classroomRepo = mock(ClassroomRepository.class);
        StudentActivityRepository activityRepo = mock(StudentActivityRepository.class);
        StudentGoalItemRepository goalRepo = mock(StudentGoalItemRepository.class);
        DailyQuotaUsageRepository quotaRepo = mock(DailyQuotaUsageRepository.class);
        AuthService authService = mock(AuthService.class);

        UserAccount parent = user(500L, "PARENT", "");
        parent.setDisplayName("คุณพ่อใจดี");
        UserAccount child = user(80L, "STUDENT", "โรงเรียน ก");
        child.setDisplayName("น้องเกม");
        child.setGradeLevel("ม.5");

        ParentStudentLink link = new ParentStudentLink();
        link.setId(1L);
        link.setStudentId(80L);
        link.setStudentName("น้องเกม");
        link.setParentUserId(500L);
        link.setPdpaConsentAccepted(true);
        link.setParentPremiumActive(true);
        link.setPremiumDailyQuota(30);
        link.setLinkedAt(LocalDateTime.now());

        Classroom room = new Classroom();
        room.setId(90L);
        room.setSubjectName("ฟิสิกส์");
        room.setGradeLevel("ม.5");
        room.setRoomName("ม.5/1");
        room.setTeacherName("ครูสมชาย");
        room.setLessonScope("แรงและการเคลื่อนที่");

        ClassroomStudent enrollment = new ClassroomStudent();
        enrollment.setClassroomId(90L);
        enrollment.setStudentId(80L);

        StudentActivity act = new StudentActivity();
        act.setStudentId(80L);
        act.setClassroomId(90L);
        act.setProgressByTopicJson("{\"แรงและการเคลื่อนที่\": 80}");
        act.setSelfSolvedCount(7);
        act.setHintRequestCount(2);
        act.setActiveSeconds(1500);
        act.setWeaknessSummary("ควรทบทวนเรื่องแรงเสียดทานสถิต");

        StudentGoalItem goal = new StudentGoalItem();
        goal.setStudentId(80L);
        goal.setClassroomId(90L);
        goal.setDreamCareer("วิศวกรหุ่นยนต์");
        goal.setLearningStyle("ยกตัวอย่างเห็นภาพ");
        goal.setXp(160);
        goal.setStage(3);
        goal.setBonusSolvedCount(4);

        when(authService.requireUser("Bearer p500", "PARENT")).thenReturn(parent);
        when(linkRepo.findByParentUserIdAndPdpaConsentAcceptedTrueOrderByLinkedAtDesc(500L)).thenReturn(List.of(link));
        when(userRepo.findAllById(Set.of(80L))).thenReturn(List.of(child));
        when(enrollmentRepo.findByStudentId(80L)).thenReturn(List.of(enrollment));
        when(classroomRepo.findAllById(Set.of(90L))).thenReturn(List.of(room));
        when(activityRepo.findFirstByStudentIdAndClassroomId(80L, 90L)).thenReturn(Optional.of(act));
        when(goalRepo.findFirstByStudentIdAndClassroomId(80L, 90L)).thenReturn(Optional.of(goal));
        when(linkRepo.findByStudentIdOrderByCreatedAtDesc(80L)).thenReturn(List.of(link));
        when(quotaRepo.findFirstByUsageDateAndClassroomIdAndStudentId(LocalDate.now(), 90L, 80L))
                .thenReturn(Optional.empty());
        when(quotaRepo.findByUsageDateAndClassroomId(LocalDate.now(), 90L)).thenReturn(List.of());

        ClassroomAssignmentRepository assignRepo = mock(ClassroomAssignmentRepository.class);
        AssignmentSubmissionRepository subRepo = mock(AssignmentSubmissionRepository.class);
        ClassroomAssignment hw = new ClassroomAssignment();
        hw.setId(700L);
        hw.setClassroomId(90L);
        hw.setTitle("แบบฝึกหัดแรงเสียดทาน");
        hw.setMaxScore(20);
        hw.setDueAt(LocalDateTime.now().plusDays(3));
        AssignmentSubmission sub = new AssignmentSubmission();
        sub.setId(701L);
        sub.setAssignmentId(700L);
        sub.setClassroomId(90L);
        sub.setStudentId(80L);
        sub.setStatus("GRADED");
        sub.setScore(18);
        sub.setTextAnswer("คำตอบส่วนตัวของนักเรียน");
        when(assignRepo.findByClassroomIdOrderByCreatedAtDesc(90L)).thenReturn(List.of(hw));
        when(subRepo.findByClassroomIdAndStudentId(90L, 80L)).thenReturn(List.of(sub));

        DailyQuotaService quotaService = new DailyQuotaService(quotaRepo, linkRepo);
        ParentController controller = new ParentController(
                linkRepo, userRepo, enrollmentRepo, classroomRepo, activityRepo, goalRepo,
                quotaService, authService, objectMapper, assignRepo, subRepo);

        Map<String, Object> dashboard = controller.getParentDashboard("Bearer p500");
        assertEquals("คุณพ่อใจดี", dashboard.get("parentName"));
        assertTrue(String.valueOf(dashboard.get("pdpaNotice")).contains("PDPA"));

        List<Map<String, Object>> children = (List<Map<String, Object>>) dashboard.get("children");
        assertEquals(1, children.size());
        Map<String, Object> childData = children.get(0);
        assertEquals("น้องเกม", childData.get("studentName"));
        assertTrue(Boolean.TRUE.equals(childData.get("parentPremiumActive")));

        List<Map<String, Object>> classrooms = (List<Map<String, Object>>) childData.get("classrooms");
        assertEquals(1, classrooms.size());
        Map<String, Object> roomSummary = classrooms.get(0);
        assertEquals(80, roomSummary.get("progress"));
        assertEquals(7, roomSummary.get("selfSolvedCount"));
        assertEquals(2, roomSummary.get("hintRequestCount"));
        assertEquals(25L, roomSummary.get("activeMinutes"));
        assertEquals("ควรทบทวนเรื่องแรงเสียดทานสถิต", roomSummary.get("weaknessSummary"));
        assertEquals("วิศวกรหุ่นยนต์", roomSummary.get("dreamCareer"));
        assertEquals("ยกตัวอย่างเห็นภาพ", roomSummary.get("learningStyle"));
        assertEquals(160, roomSummary.get("xp"));
        assertEquals(3, roomSummary.get("stage"));
        assertEquals(4, roomSummary.get("bonusSolvedCount"));
        assertNotNull(roomSummary.get("assignments"));
        List<Map<String, Object>> assignments = (List<Map<String, Object>>) roomSummary.get("assignments");
        assertEquals(1, assignments.size());
        assertEquals("แบบฝึกหัดแรงเสียดทาน", assignments.get(0).get("title"));
        assertEquals("GRADED", assignments.get(0).get("status"));
        assertEquals(18, assignments.get(0).get("score"));
        assertEquals(20, assignments.get(0).get("maxScore"));
        assertFalse(assignments.get(0).containsKey("textAnswer"));
        assertNotNull(roomSummary.get("quotaStatus"));

        // Strictly zero chat message fields anywhere in dashboard payload
        for (String forbidden : List.of("messages", "chatMessages", "tutorMessages", "teacherMessages", "transcript")) {
            assertFalse(dashboard.containsKey(forbidden));
            assertFalse(childData.containsKey(forbidden));
            assertFalse(roomSummary.containsKey(forbidden));
        }
    }

    @Test
    void unlinkedParentGets403OnPremiumToggleAndStudentCanRevokeLink() {
        ParentStudentLinkRepository linkRepo = mock(ParentStudentLinkRepository.class);
        AuthService authService = mock(AuthService.class);

        UserAccount unlinkedParent = user(999L, "PARENT", "");
        UserAccount student = user(80L, "STUDENT", "โรงเรียน ก");
        when(authService.requireUser("Bearer p999", "PARENT")).thenReturn(unlinkedParent);
        when(authService.requireUser("Bearer stu80", "STUDENT")).thenReturn(student);
        when(linkRepo.findFirstByStudentIdAndParentUserIdAndPdpaConsentAcceptedTrue(80L, 999L))
                .thenReturn(Optional.empty());

        ParentStudentLink ownLink = new ParentStudentLink();
        ownLink.setId(55L);
        ownLink.setStudentId(80L);
        ownLink.setParentUserId(500L);
        ownLink.setInviteCode("LZP-OWN001");
        when(linkRepo.findById(55L)).thenReturn(Optional.of(ownLink));

        ParentStudentLink otherStudentLink = new ParentStudentLink();
        otherStudentLink.setId(56L);
        otherStudentLink.setStudentId(81L);
        otherStudentLink.setParentUserId(500L);
        otherStudentLink.setInviteCode("LZP-OTH001");
        when(linkRepo.findById(56L)).thenReturn(Optional.of(otherStudentLink));

        ParentController controller = new ParentController(
                linkRepo, mock(UserAccountRepository.class), mock(ClassroomStudentRepository.class),
                mock(ClassroomRepository.class), mock(StudentActivityRepository.class),
                mock(StudentGoalItemRepository.class), null, authService, objectMapper);

        ResponseStatusException forbiddenToggle = assertThrows(ResponseStatusException.class,
                () -> controller.toggleParentPremium("Bearer p999",
                        new ParentController.TogglePremiumRequest(80L, true)));
        assertEquals(HttpStatus.FORBIDDEN, forbiddenToggle.getStatusCode());

        ResponseStatusException forbiddenRevoke = assertThrows(ResponseStatusException.class,
                () -> controller.revokeParentLink("Bearer stu80", 56L));
        assertEquals(HttpStatus.FORBIDDEN, forbiddenRevoke.getStatusCode());

        Map<String, Object> revoked = controller.revokeParentLink("Bearer stu80", 55L);
        assertEquals(Boolean.TRUE, revoked.get("revoked"));
        verify(linkRepo).delete(ownLink);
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
