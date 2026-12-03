package th.ac.mju.itsci.learnzy.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.CourseDocument;
import th.ac.mju.itsci.learnzy.entity.CourseMaterial;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.CourseDocumentRepository;
import th.ac.mju.itsci.learnzy.repository.CourseMaterialRepository;
import th.ac.mju.itsci.learnzy.repository.FaqCacheEntryRepository;
import th.ac.mju.itsci.learnzy.repository.StudentMaterialRequestRepository;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class MaterialIngestionService {

    public static final int MAX_PDF_PAGES = 150;
    private static final int MAX_PAGE_CHARS = 50_000;

    private final ClassroomRepository classroomRepository;
    private final CourseMaterialRepository materialRepository;
    private final CourseDocumentRepository documentRepository;
    private final StudentMaterialRequestRepository materialRequestRepository;
    private final FaqCacheEntryRepository faqCacheRepository;
    private final GeminiService geminiService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final ConcurrentHashMap<String, Object> refreshLocks = new ConcurrentHashMap<>();

    public MaterialIngestionService(
            ClassroomRepository classroomRepository,
            CourseMaterialRepository materialRepository,
            CourseDocumentRepository documentRepository,
            StudentMaterialRequestRepository materialRequestRepository,
            FaqCacheEntryRepository faqCacheRepository,
            GeminiService geminiService,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate) {
        this.classroomRepository = classroomRepository;
        this.materialRepository = materialRepository;
        this.documentRepository = documentRepository;
        this.materialRequestRepository = materialRequestRepository;
        this.faqCacheRepository = faqCacheRepository;
        this.geminiService = geminiService;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
    }

    public int uploadAndExtractPdf(Long classroomId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาแนบไฟล์ PDF ที่ไม่ว่างเปล่า");
        }
        if (file.getSize() > 25L * 1024 * 1024) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "ไฟล์ PDF ต้องมีขนาดไม่เกิน 25 MB");
        }

        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน ID: " + classroomId));
        String rawName = file.getOriginalFilename() != null ? file.getOriginalFilename().trim().replaceAll("[\\r\\n]", "") : "document.pdf";
        if (rawName.isBlank()) rawName = "document.pdf";
        String originalFileName = rawName.length() > 200 ? rawName.substring(rawName.length() - 200) : rawName;

        byte[] fileBytes;
        try {
            fileBytes = file.getBytes();
        } catch (IOException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "ไม่สามารถอ่านข้อมูลไฟล์ที่อัปโหลดได้: " + e.getMessage());
        }

        if (fileBytes.length < 5
                || !new String(fileBytes, 0, 5, java.nio.charset.StandardCharsets.US_ASCII).equals("%PDF-")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ไฟล์ที่เลือกไม่ใช่ PDF ที่ถูกต้อง");
        }

        // 1. Validate & extract text BEFORE uploading to Gemini so corrupt/huge PDFs never create orphan uploads.
        List<PageChunk> extractedPages = new ArrayList<>();
        int totalPages;
        try (PDDocument document = Loader.loadPDF(fileBytes)) {
            totalPages = document.getNumberOfPages();
            if (totalPages <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ไฟล์ PDF ไม่มีหน้าเอกสาร");
            }
            if (totalPages > MAX_PDF_PAGES) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "ไฟล์ PDF มีจำนวนหน้าเกินกำหนด (รองรับสูงสุด " + MAX_PDF_PAGES + " หน้า)");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= totalPages; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String pageText = stripper.getText(document).trim();
                if (!pageText.isEmpty()) {
                    if (pageText.length() > MAX_PAGE_CHARS) {
                        pageText = pageText.substring(0, MAX_PAGE_CHARS);
                    }
                    extractedPages.add(new PageChunk(page, pageText));
                }
            }
        } catch (ResponseStatusException rse) {
            throw rse;
        } catch (IOException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "ไฟล์ PDF เสียหายหรือรูปแบบไม่ถูกต้อง: " + e.getMessage());
        }

        // 2. Upload validated PDF to Gemini File API & compute embeddings outside DB transaction.
        String geminiFileUri = geminiService.uploadPdfToGemini(fileBytes, "LearnZy supporting material.pdf");
        LocalDateTime uploadedTime = LocalDateTime.now();

        List<CourseMaterial> savedChunks = new ArrayList<>();
        for (PageChunk pageChunk : extractedPages) {
            String textForEmbedding = "ไฟล์: " + originalFileName + " หน้า " + pageChunk.pageNumber() + "\n" + pageChunk.text();
            List<Double> vector = geminiService.generateEmbedding(textForEmbedding);
            String embeddingJson = !vector.isEmpty() ? objectMapper.writeValueAsString(vector) : null;

            CourseMaterial material = new CourseMaterial();
            material.setClassroom(classroom);
            material.setPersona(null);
            material.setFileName(originalFileName);
            material.setPageNumber(pageChunk.pageNumber());
            material.setContentChunk(pageChunk.text());
            material.setGeminiFileUri(geminiFileUri);
            material.setFileUploadedAt(uploadedTime);
            material.setEmbeddingJson(embeddingJson);
            savedChunks.add(material);
        }

        if (savedChunks.isEmpty() && totalPages > 0) {
            CourseMaterial imageOnlyMaterial = new CourseMaterial();
            imageOnlyMaterial.setClassroom(classroom);
            imageOnlyMaterial.setPersona(null);
            imageOnlyMaterial.setFileName(originalFileName);
            imageOnlyMaterial.setPageNumber(1);
            imageOnlyMaterial.setContentChunk("(เอกสารรูปแบบภาพสแกน/สมการ — อ่านเนื้อหาโดยตรงจากไฟล์ PDF แนบ)");
            imageOnlyMaterial.setGeminiFileUri(geminiFileUri);
            imageOnlyMaterial.setFileUploadedAt(uploadedTime);
            savedChunks.add(imageOnlyMaterial);
        }

        CourseDocument sourceDocument = new CourseDocument();
        sourceDocument.setClassroom(classroom);
        sourceDocument.setPersona(null);
        sourceDocument.setFileName(originalFileName);
        sourceDocument.setFileData(fileBytes);
        sourceDocument.setUploadedAt(uploadedTime);
        transactionTemplate.executeWithoutResult(status -> {
            CourseDocument persistedDoc = documentRepository.save(sourceDocument);
            for (CourseMaterial chunk : savedChunks) {
                chunk.setDocumentId(persistedDoc.getId());
            }
            materialRepository.saveAll(savedChunks);
        });
        return savedChunks.size();
    }

    @Transactional
    public void deleteDocumentAndChunks(Long documentId, Long classroomId, String fileName) {
        materialRequestRepository.deleteByDocumentId(documentId);
        materialRequestRepository.flush();
        List<CourseMaterial> linkedChunks = materialRepository.findByDocumentId(documentId);
        if (!linkedChunks.isEmpty()) {
            materialRepository.deleteByDocumentId(documentId);
        } else if (fileName != null) {
            materialRepository.deleteByClassroomIdAndFileNameAndDocumentIdIsNull(classroomId, fileName);
        }
        materialRepository.flush();
        documentRepository.deleteById(documentId);
        documentRepository.flush();
    }

    @Transactional
    public void clearFaqCache(Long classroomId) {
        faqCacheRepository.deleteByClassroomId(classroomId);
    }

    // ต่ออายุไฟล์ PDF บน Gemini File API อัตโนมัติหากอัปโหลดเกิน 46 ชั่วโมง พร้อม single-flight lock + re-check DB กันอัปโหลดซ้ำ
    public void refreshExpiredGeminiFileUris(Long classroomId, List<CourseMaterial> materials) {
        if (classroomId == null || materials == null || materials.isEmpty() || !geminiService.isApiKeyConfigured()) {
            return;
        }
        LocalDateTime cutoff = LocalDateTime.now().minusHours(46);
        Map<String, String> refreshedByFileName = new HashMap<>();

        for (CourseMaterial material : materials) {
            boolean expired = material.getGeminiFileUri() == null
                    || material.getGeminiFileUri().isBlank()
                    || material.getFileUploadedAt() == null
                    || material.getFileUploadedAt().isBefore(cutoff);
            if (!expired) continue;

            String fileName = material.getFileName();
            if (fileName == null || fileName.isBlank()) continue;

            String newUri = refreshedByFileName.get(fileName);
            if (newUri == null) {
                if (refreshLocks.size() > 500) refreshLocks.clear();
                String lockKey = classroomId + ":" + fileName;
                Object lock = refreshLocks.computeIfAbsent(lockKey, k -> new Object());
                synchronized (lock) {
                    // Re-check DB inside lock so concurrent threads skip uploading if the first thread already refreshed it.
                    List<CourseMaterial> latestSameFile = materialRepository.findByClassroomId(classroomId).stream()
                            .filter(m -> fileName.equals(m.getFileName()))
                            .toList();
                    CourseMaterial alreadyFresh = latestSameFile.stream()
                            .filter(m -> m.getGeminiFileUri() != null && !m.getGeminiFileUri().isBlank()
                                    && m.getFileUploadedAt() != null && m.getFileUploadedAt().isAfter(cutoff))
                            .findFirst()
                            .orElse(null);
                    if (alreadyFresh != null) {
                        newUri = alreadyFresh.getGeminiFileUri();
                        refreshedByFileName.put(fileName, newUri);
                    } else {
                        Optional<CourseDocument> docOpt = material.getDocumentId() != null
                                ? documentRepository.findById(material.getDocumentId())
                                : documentRepository.findFirstByClassroomIdAndFileNameOrderByUploadedAtDesc(classroomId, fileName);
                        if (docOpt.isEmpty() || docOpt.get().getFileData() == null || docOpt.get().getFileData().length == 0) {
                            continue;
                        }
                        try {
                            newUri = geminiService.uploadPdfToGemini(docOpt.get().getFileData(),
                                    "LearnZy supporting material.pdf");
                            LocalDateTime refreshedAt = LocalDateTime.now();
                            for (CourseMaterial chunk : latestSameFile) {
                                chunk.setGeminiFileUri(newUri);
                                chunk.setFileUploadedAt(refreshedAt);
                            }
                            if (!latestSameFile.isEmpty()) {
                                materialRepository.saveAll(latestSameFile);
                            }
                            refreshedByFileName.put(fileName, newUri);
                        } catch (Exception ex) {
                            System.err.println("Failed refreshing Gemini File URI for classroom " + classroomId
                                    + " (" + fileName + "): " + ex.getMessage());
                            continue;
                        }
                    }
                }
            }
            material.setGeminiFileUri(newUri);
            material.setFileUploadedAt(LocalDateTime.now());
        }
    }

    private record PageChunk(int pageNumber, String text) {}
}
