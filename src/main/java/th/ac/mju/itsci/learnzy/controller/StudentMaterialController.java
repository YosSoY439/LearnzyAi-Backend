package th.ac.mju.itsci.learnzy.controller;

import org.springframework.beans.factory.annotation.Autowired;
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
import th.ac.mju.itsci.learnzy.service.PdfWatermarkUtil;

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
    private final PdfWatermarkUtil pdfWatermarkUtil;

    @Autowired
    public StudentMaterialController(CourseDocumentRepository documentRepository,
                                     StudentMaterialRequestRepository requestRepository,
                                     ClassroomRepository classroomRepository,
                                     ClassroomStudentRepository classroomStudentRepository,
                                     AuthService authService,
                                     PdfWatermarkUtil pdfWatermarkUtil) {
        this.documentRepository = documentRepository;
        this.requestRepository = requestRepository;
        this.classroomRepository = classroomRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.authService = authService;
        this.pdfWatermarkUtil = pdfWatermarkUtil;
    }

    public StudentMaterialController(CourseDocumentRepository documentRepository,
                                     StudentMaterialRequestRepository requestRepository,
                                     ClassroomRepository classroomRepository,
                                     ClassroomStudentRepository classroomStudentRepository,
                                     AuthService authService) {
        this(documentRepository, requestRepository, classroomRepository, classroomStudentRepository, authService, null);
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
        CourseDocumentRepository.DocumentAccessMeta meta = requireVisibleDocumentMeta(user, documentId, classroomId);
        String studentName = resolveAuthenticatedName(user);
        if (!requestRepository.existsByStudentNameAndDocumentId(studentName, documentId)) {
            StudentMaterialRequest request = new StudentMaterialRequest();
            request.setStudentName(studentName);
            request.setDocument(documentRepository.getReferenceById(documentId));
            requestRepository.save(request);
        }
        return new DocumentRequestResponse(documentId, meta.getFileName(), true);
    }

    @GetMapping("/{documentId}/view")
    public ResponseEntity<byte[]> view(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("documentId") Long documentId) {
        UserAccount user = authService.requireUser(authHeader, "STUDENT", "TEACHER", "ADMIN");
        CourseDocument document = documentRepository.findWithClassroomById(documentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบเอกสาร"));
        verifyRoomMembership(user, document.getClassroom());
        byte[] pdfBytes = document.getFileData();
        if (pdfWatermarkUtil != null && pdfBytes != null && pdfBytes.length > 0) {
            String label = "UID-" + user.getId()
                    + (user.getUsername() != null && !user.getUsername().isBlank() ? " " + user.getUsername() : "")
                    + " Room-" + document.getClassroom().getId();
            pdfBytes = PdfWatermarkUtil.stampWatermark(pdfBytes, label);
        }
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CACHE_CONTROL, "no-store, private")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(document.getFileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(pdfBytes);
    }

    private CourseDocumentRepository.DocumentAccessMeta requireVisibleDocumentMeta(
            UserAccount user, Long documentId, Long classroomId) {
        CourseDocumentRepository.DocumentAccessMeta meta = documentRepository.findAccessMetaById(documentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบเอกสาร"));
        if (classroomId != null && !classroomId.equals(meta.getClassroomId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบเอกสารในวิชานี้");
        }
        Classroom roomRef = new Classroom();
        roomRef.setId(meta.getClassroomId());
        roomRef.setOwnerTeacherId(meta.getOwnerTeacherId());
        verifyRoomMembership(user, roomRef);
        return meta;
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
