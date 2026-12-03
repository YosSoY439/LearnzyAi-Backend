package th.ac.mju.itsci.learnzy.controller;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.CourseDocument;
import th.ac.mju.itsci.learnzy.entity.StudentMaterialRequest;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomStudentRepository;
import th.ac.mju.itsci.learnzy.repository.CourseDocumentRepository;
import th.ac.mju.itsci.learnzy.repository.StudentMaterialRequestRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;

import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequestMapping("/api/student/materials")
public class StudentMaterialController {
    private final CourseDocumentRepository documentRepository;
    private final StudentMaterialRequestRepository requestRepository;
    private final ClassroomRepository classroomRepository;
    private final ClassroomStudentRepository classroomStudentRepository;
    private final AuthService authService;

    public StudentMaterialController(CourseDocumentRepository documentRepository,
                                     StudentMaterialRequestRepository requestRepository,
                                     ClassroomRepository classroomRepository,
                                     ClassroomStudentRepository classroomStudentRepository,
                                     AuthService authService) {
        this.documentRepository = documentRepository;
        this.requestRepository = requestRepository;
        this.classroomRepository = classroomRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.authService = authService;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<DocumentView> list(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId") Long classroomId) {
        UserAccount user = authService.requireUser(authHeader, "STUDENT", "TEACHER", "ADMIN");
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        verifyRoomMembership(user, classroom);
        return documentRepository.findMetaByClassroomIdOrderByUploadedAtDesc(classroom.getId()).stream()
                .map(doc -> new DocumentView(doc.getId(), doc.getFileName(), doc.getUploadedAt())).toList();
    }

    @PostMapping("/{documentId}/request")
    @Transactional
    public DocumentRequestResponse requestAccess(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("documentId") Long documentId,
            @RequestBody(required = false) DocumentRequestBody body) {
        UserAccount user = authService.requireUser(authHeader, "STUDENT", "TEACHER", "ADMIN");
        Long classroomId = body == null ? null : body.classroomId();
        CourseDocument document = requireVisibleDocument(user, documentId, classroomId);
        String studentName = resolveAuthenticatedName(user);
        if (!requestRepository.existsByStudentNameAndDocumentId(studentName, documentId)) {
            StudentMaterialRequest request = new StudentMaterialRequest();
            request.setStudentName(studentName);
            request.setDocument(document);
            requestRepository.save(request);
        }
        return new DocumentRequestResponse(documentId, document.getFileName(), true);
    }

    @GetMapping("/{documentId}/view")
    public ResponseEntity<byte[]> view(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("documentId") Long documentId) {
        UserAccount user = authService.requireUser(authHeader, "STUDENT", "TEACHER", "ADMIN");
        CourseDocument document = documentRepository.findById(documentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบเอกสาร"));
        verifyRoomMembership(user, document.getClassroom());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(document.getFileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(document.getFileData());
    }

    private CourseDocument requireVisibleDocument(UserAccount user, Long documentId, Long classroomId) {
        CourseDocument document = documentRepository.findById(documentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบเอกสาร"));
        if (classroomId != null && !classroomId.equals(document.getClassroom().getId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบเอกสารในวิชานี้");
        }
        verifyRoomMembership(user, document.getClassroom());
        return document;
    }

    private void verifyRoomMembership(UserAccount user, Classroom classroom) {
        if ("STUDENT".equalsIgnoreCase(user.getRole())) {
            if (!classroomStudentRepository.existsByClassroomIdAndStudentId(classroom.getId(), user.getId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "คุณไม่ได้ลงทะเบียนในห้องเรียนนี้");
            }
        } else {
            authService.verifyClassroomAccess(user, classroom);
        }
    }

    private String resolveAuthenticatedName(UserAccount user) {
        String name = user.getDisplayName() == null ? "" : user.getDisplayName().trim();
        return name.isBlank() ? user.getUsername() : name;
    }

    public record DocumentRequestBody(String studentName, Long classroomId) {}
    public record DocumentRequestResponse(Long documentId, String fileName, boolean accessGranted) {}
    public record DocumentView(Long id, String fileName, java.time.LocalDateTime uploadedAt) {}
}
