package th.ac.mju.itsci.learnzy.controller;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.CourseDocument;
import th.ac.mju.itsci.learnzy.entity.CourseMaterial;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.CourseDocumentRepository;
import th.ac.mju.itsci.learnzy.repository.CourseMaterialRepository;
import th.ac.mju.itsci.learnzy.repository.FaqCacheEntryRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;
import th.ac.mju.itsci.learnzy.service.MaterialIngestionService;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/teacher/materials")
public class TeacherMaterialController {
    private final ClassroomRepository classroomRepository;
    private final CourseMaterialRepository materialRepository;
    private final CourseDocumentRepository documentRepository;
    private final MaterialIngestionService materialIngestionService;
    private final FaqCacheEntryRepository faqCacheRepository;
    private final AuthService authService;

    public TeacherMaterialController(ClassroomRepository classroomRepository,
                                     CourseMaterialRepository materialRepository,
                                     CourseDocumentRepository documentRepository,
                                     MaterialIngestionService materialIngestionService,
                                     FaqCacheEntryRepository faqCacheRepository,
                                     AuthService authService) {
        this.classroomRepository = classroomRepository;
        this.materialRepository = materialRepository;
        this.documentRepository = documentRepository;
        this.materialIngestionService = materialIngestionService;
        this.faqCacheRepository = faqCacheRepository;
        this.authService = authService;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId") Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบรายวิชา"));
        authService.verifyClassroomAccess(caller, classroom);

        Map<Long, int[]> countsByDocId = new HashMap<>();
        Map<String, int[]> legacyCountsByFileName = new HashMap<>();
        for (CourseMaterial chunk : materialRepository.findByClassroomId(classroomId)) {
            boolean hasVector = chunk.getEmbeddingJson() != null && !chunk.getEmbeddingJson().isBlank();
            if (chunk.getDocumentId() != null) {
                int[] counts = countsByDocId.computeIfAbsent(chunk.getDocumentId(), k -> new int[2]);
                counts[0]++;
                if (hasVector) counts[1]++;
            } else if (chunk.getFileName() != null) {
                int[] counts = legacyCountsByFileName.computeIfAbsent(chunk.getFileName(), k -> new int[2]);
                counts[0]++;
                if (hasVector) counts[1]++;
            }
        }

        return documentRepository.findMetaByClassroomIdOrderByUploadedAtDesc(classroomId).stream()
                .map(document -> {
                    int[] counts = countsByDocId.getOrDefault(
                            document.getId(),
                            legacyCountsByFileName.getOrDefault(document.getFileName(), new int[2]));
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", document.getId());
                    item.put("fileName", document.getFileName());
                    item.put("uploadedAt", document.getUploadedAt());
                    item.put("chunkCount", counts[0]);
                    item.put("vectorCount", counts[1]);
                    return item;
                })
                .toList();
    }

    // Kept non-transactional so Gemini File API + per-page Embedding HTTP calls do not hold DB connections open.
    @PostMapping
    public ResponseEntity<Map<String, Object>> upload(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId") Long classroomId,
            @RequestParam("file") MultipartFile file) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบรายวิชา"));
        authService.verifyClassroomAccess(caller, classroom);
        int pagesRead = materialIngestionService.uploadAndExtractPdf(classroom.getId(), file);
        invalidateFaqCache(classroom.getId());
        Map<String, Object> result = new HashMap<>();
        result.put("message", "อ่านเอกสารประจำรายวิชาสำเร็จ");
        result.put("fileName", file.getOriginalFilename() == null ? "เอกสาร.pdf" : file.getOriginalFilename());
        result.put("pagesRead", pagesRead);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/{documentId}/view")
    public ResponseEntity<byte[]> viewDocument(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("documentId") Long documentId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        CourseDocument document = documentRepository.findWithClassroomById(documentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบเอกสาร"));
        authService.verifyClassroomAccess(caller, document.getClassroom());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(document.getFileName(), StandardCharsets.UTF_8).build().toString())
                .body(document.getFileData());
    }

    @PutMapping("/{documentId}")
    @Transactional
    public DocumentView rename(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("documentId") Long documentId,
            @RequestBody(required = false) RenameDocumentRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        CourseDocumentRepository.DocumentAccessMeta meta = requireAccessMeta(caller, documentId);

        String rawName = request == null || request.fileName() == null ? "" : request.fileName().trim().replaceAll("[\\r\\n]", "");
        if (rawName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุชื่อเอกสาร");
        }
        String newFileName = rawName.toLowerCase().endsWith(".pdf") ? rawName : rawName + ".pdf";
        if (newFileName.length() > 255) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ชื่อเอกสารยาวเกิน 255 ตัวอักษร");
        }

        String oldFileName = meta.getFileName();
        Long classroomId = meta.getClassroomId();
        documentRepository.updateFileNameById(documentId, newFileName);

        if (oldFileName != null && !oldFileName.equals(newFileName)) {
            List<CourseMaterial> matchingChunks = materialRepository.findByDocumentId(documentId);
            if (matchingChunks.isEmpty()) {
                matchingChunks = materialRepository.findByClassroomId(classroomId).stream()
                        .filter(chunk -> chunk.getDocumentId() == null && oldFileName.equals(chunk.getFileName()))
                        .toList();
            }
            if (!matchingChunks.isEmpty()) {
                matchingChunks.forEach(chunk -> chunk.setFileName(newFileName));
                materialRepository.saveAll(matchingChunks);
            }
        }
        faqCacheRepository.deleteByClassroomId(classroomId);
        return new DocumentView(meta.getId(), newFileName, meta.getUploadedAt());
    }

    // Ingest new PDF outside transaction first, then delete the replaced document cleanly.
    @PostMapping("/{documentId}/replace")
    public ResponseEntity<Map<String, Object>> replaceFile(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("documentId") Long documentId,
            @RequestParam("file") MultipartFile file) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        CourseDocumentRepository.DocumentAccessMeta meta = requireAccessMeta(caller, documentId);
        Long classroomId = meta.getClassroomId();
        String oldFileName = meta.getFileName();

        int pagesRead = materialIngestionService.uploadAndExtractPdf(classroomId, file);
        materialIngestionService.deleteDocumentAndChunks(documentId, classroomId, oldFileName);
        invalidateFaqCache(classroomId);
        Map<String, Object> result = new HashMap<>();
        result.put("message", "อัปเดตไฟล์เอกสารใหม่เรียบร้อยแล้ว");
        result.put("fileName", file.getOriginalFilename() == null ? "เอกสาร.pdf" : file.getOriginalFilename());
        result.put("pagesRead", pagesRead);
        return ResponseEntity.ok(result);
    }

    // Kept non-transactional so Gemini File API, OCR, and Embedding HTTP calls do not hold DB connections open.
    @PostMapping("/{documentId}/reindex")
    public ResponseEntity<Map<String, Object>> reindex(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("documentId") Long documentId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        CourseDocumentRepository.DocumentAccessMeta meta = requireAccessMeta(caller, documentId);
        MaterialIngestionService.ReindexResult result =
                materialIngestionService.reindexDocument(documentId, meta.getClassroomId());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("documentId", result.documentId());
        body.put("fileName", result.fileName());
        body.put("chunkCount", result.chunkCount());
        body.put("vectorCount", result.vectorCount());
        return ResponseEntity.ok(body);
    }

    @DeleteMapping("/{documentId}")
    @Transactional
    public Map<String, Object> delete(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("documentId") Long documentId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        CourseDocumentRepository.DocumentAccessMeta meta = requireAccessMeta(caller, documentId);
        Long classroomId = meta.getClassroomId();
        materialIngestionService.deleteDocumentAndChunks(documentId, classroomId, meta.getFileName());
        faqCacheRepository.deleteByClassroomId(classroomId);
        return Map.of("deleted", true, "documentId", documentId);
    }

    private CourseDocumentRepository.DocumentAccessMeta requireAccessMeta(UserAccount caller, Long documentId) {
        CourseDocumentRepository.DocumentAccessMeta meta = documentRepository.findAccessMetaById(documentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบเอกสาร"));
        Classroom roomRef = new Classroom();
        roomRef.setId(meta.getClassroomId());
        roomRef.setOwnerTeacherId(meta.getOwnerTeacherId());
        authService.verifyClassroomAccess(caller, roomRef);
        return meta;
    }

    private void invalidateFaqCache(Long classroomId) {
        materialIngestionService.clearFaqCache(classroomId);
    }

    public record RenameDocumentRequest(String fileName) {}
    public record DocumentView(Long id, String fileName, LocalDateTime uploadedAt) {}
}
