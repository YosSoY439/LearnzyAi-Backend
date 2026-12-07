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
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class MaterialIngestionService {

    public static final int MAX_PDF_PAGES = 150;
    private static final int MAX_PAGE_CHARS = 50_000;
    private static final int CHUNK_MAX_CHARS = 1_200;
    private static final int CHUNK_OVERLAP_CHARS = 200;
    private static final int MIN_AVG_CHARS_PER_PAGE = 40;
    private static final Pattern OCR_PAGE_PATTERN = Pattern.compile("(?i)\\[PAGE\\s+(\\d+)\\]");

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
                || !new String(fileBytes, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ไฟล์ที่เลือกไม่ใช่ PDF ที่ถูกต้อง");
        }

        // 1. Validate & extract text BEFORE uploading to Gemini so corrupt/huge PDFs never create orphan uploads.
        PdfExtraction extraction = extractPdfPagesWithPdfBox(fileBytes);

        // 2. Upload validated PDF to Gemini File API, OCR if scanned, & compute embeddings outside DB transaction.
        String geminiFileUri = geminiService.uploadPdfToGemini(fileBytes, "LearnZy supporting material.pdf");
        LocalDateTime uploadedTime = LocalDateTime.now();

        List<CourseMaterial> savedChunks = extractAndBuildChunks(
                classroom, originalFileName, extraction.totalPages(), extraction.pages(), geminiFileUri, uploadedTime);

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
            faqCacheRepository.deleteByClassroomId(classroomId);
        });
        return savedChunks.size();
    }

    public ReindexResult reindexDocument(Long documentId, Long classroomId) {
        CourseDocument doc = documentRepository.findWithClassroomById(documentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบเอกสาร"));
        Classroom classroom = doc.getClassroom();
        if (classroom == null || !classroom.getId().equals(classroomId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "ไม่มีสิทธิ์เข้าถึงเอกสารนี้");
        }

        byte[] fileBytes = doc.getFileData();
        if (fileBytes == null || fileBytes.length < 5
                || !new String(fileBytes, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ไฟล์เอกสารไม่ใช่ PDF ที่ถูกต้อง");
        }

        PdfExtraction extraction = extractPdfPagesWithPdfBox(fileBytes);
        String originalFileName = (doc.getFileName() == null || doc.getFileName().isBlank())
                ? "document.pdf" : doc.getFileName();

        List<CourseMaterial> existingChunks = materialRepository.findByDocumentId(documentId);
        LocalDateTime cutoff = LocalDateTime.now().minusHours(46);
        CourseMaterial freshChunk = existingChunks.stream()
                .filter(m -> m.getGeminiFileUri() != null && !m.getGeminiFileUri().isBlank()
                        && m.getFileUploadedAt() != null && m.getFileUploadedAt().isAfter(cutoff))
                .findFirst()
                .orElse(null);

        String geminiFileUri;
        LocalDateTime uploadedTime;
        if (freshChunk != null) {
            geminiFileUri = freshChunk.getGeminiFileUri();
            uploadedTime = freshChunk.getFileUploadedAt();
        } else {
            geminiFileUri = geminiService.uploadPdfToGemini(fileBytes, "LearnZy supporting material.pdf");
            uploadedTime = LocalDateTime.now();
        }

        List<CourseMaterial> newChunks = extractAndBuildChunks(
                classroom, originalFileName, extraction.totalPages(), extraction.pages(), geminiFileUri, uploadedTime);

        transactionTemplate.executeWithoutResult(status -> {
            if (!existingChunks.isEmpty()) {
                materialRepository.deleteByDocumentId(documentId);
            } else if (doc.getFileName() != null) {
                materialRepository.deleteByClassroomIdAndFileNameAndDocumentIdIsNull(classroomId, doc.getFileName());
            }
            materialRepository.flush();
            for (CourseMaterial chunk : newChunks) {
                chunk.setDocumentId(documentId);
            }
            materialRepository.saveAll(newChunks);
            faqCacheRepository.deleteByClassroomId(classroomId);
        });

        int vectorCount = (int) newChunks.stream()
                .filter(c -> c.getEmbeddingJson() != null && !c.getEmbeddingJson().isBlank())
                .count();
        return new ReindexResult(documentId, originalFileName, newChunks.size(), vectorCount);
    }

    private PdfExtraction extractPdfPagesWithPdfBox(byte[] fileBytes) {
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
        return new PdfExtraction(totalPages, extractedPages);
    }

    public List<CourseMaterial> extractAndBuildChunks(
            Classroom classroom,
            String originalFileName,
            int totalPages,
            List<PageChunk> pdfBoxPages,
            String geminiFileUri,
            LocalDateTime uploadedTime) {
        Map<Integer, PageChunk> pdfBoxByPage = new java.util.LinkedHashMap<>();
        if (pdfBoxPages != null) {
            for (PageChunk page : pdfBoxPages) {
                if (page != null && page.pageNumber() > 0) {
                    pdfBoxByPage.put(page.pageNumber(), page);
                }
            }
        }
        int maxPageNum = Math.max(totalPages, pdfBoxByPage.keySet().stream().mapToInt(Integer::intValue).max().orElse(0));
        boolean hasSparsePages = false;
        for (int p = 1; p <= maxPageNum; p++) {
            PageChunk chunk = pdfBoxByPage.get(p);
            if (chunk == null || chunk.text() == null || chunk.text().trim().length() < MIN_AVG_CHARS_PER_PAGE) {
                hasSparsePages = true;
                break;
            }
        }
        Map<Integer, PageChunk> ocrByPage = new java.util.LinkedHashMap<>();
        if (hasSparsePages && geminiFileUri != null && !geminiFileUri.isBlank()) {
            String ocrText = geminiService.extractScannedPdfText(geminiFileUri, originalFileName);
            if (ocrText != null && !ocrText.isBlank()) {
                for (PageChunk ocrPage : parseOcrPages(ocrText, totalPages)) {
                    if (ocrPage != null && ocrPage.pageNumber() > 0 && ocrPage.text() != null && !ocrPage.text().isBlank()) {
                        ocrByPage.put(ocrPage.pageNumber(), ocrPage);
                    }
                }
            }
        }
        List<PageChunk> effectivePages = new ArrayList<>();
        for (int p = 1; p <= maxPageNum; p++) {
            PageChunk pdfChunk = pdfBoxByPage.get(p);
            if (pdfChunk != null && pdfChunk.text() != null && pdfChunk.text().trim().length() >= MIN_AVG_CHARS_PER_PAGE) {
                effectivePages.add(pdfChunk);
            } else {
                PageChunk ocrChunk = ocrByPage.get(p);
                if (ocrChunk != null && ocrChunk.text() != null && !ocrChunk.text().isBlank()) {
                    effectivePages.add(ocrChunk);
                } else if (pdfChunk != null && pdfChunk.text() != null && !pdfChunk.text().isBlank()) {
                    effectivePages.add(pdfChunk);
                }
            }
        }
        for (Map.Entry<Integer, PageChunk> entry : ocrByPage.entrySet()) {
            if (entry.getKey() > maxPageNum && entry.getValue() != null && !entry.getValue().text().isBlank()) {
                effectivePages.add(entry.getValue());
            }
        }

        List<CourseMaterial> savedChunks = new ArrayList<>();
        for (PageChunk pageChunk : effectivePages) {
            for (String chunkText : splitIntoOverlappingChunks(pageChunk.text(), CHUNK_MAX_CHARS, CHUNK_OVERLAP_CHARS)) {
                String textForEmbedding = "ไฟล์: " + originalFileName + " หน้า " + pageChunk.pageNumber() + "\n" + chunkText;
                List<Double> vector = geminiService.generateDocumentEmbedding(textForEmbedding, originalFileName);
                String embeddingJson = (vector != null && !vector.isEmpty()) ? objectMapper.writeValueAsString(vector) : null;

                CourseMaterial material = new CourseMaterial();
                material.setClassroom(classroom);
                material.setPersona(null);
                material.setFileName(originalFileName);
                material.setPageNumber(pageChunk.pageNumber());
                material.setContentChunk(chunkText);
                material.setGeminiFileUri(geminiFileUri);
                material.setFileUploadedAt(uploadedTime);
                material.setEmbeddingJson(embeddingJson);
                savedChunks.add(material);
            }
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
        return savedChunks;
    }

    static List<String> splitIntoOverlappingChunks(String pageText, int maxChunkChars, int overlapChars) {
        if (pageText == null || pageText.isBlank()) {
            return List.of();
        }
        String trimmed = pageText.trim();
        int safeMax = Math.max(1, maxChunkChars);
        int safeOverlap = Math.max(0, Math.min(overlapChars, safeMax - 1));
        if (trimmed.length() <= safeMax + safeOverlap) {
            return List.of(trimmed);
        }

        List<String> chunks = new ArrayList<>();
        int len = trimmed.length();
        int start = 0;
        while (start < len) {
            if (len - start <= safeMax + safeOverlap) {
                String tail = trimmed.substring(start).trim();
                if (!tail.isEmpty()) {
                    chunks.add(tail);
                }
                break;
            }
            int hardEnd = Math.min(len, start + safeMax);
            int end = findSplitBoundary(trimmed, start, hardEnd);
            String piece = trimmed.substring(start, end).trim();
            if (!piece.isEmpty()) {
                chunks.add(piece);
            }
            if (end >= len) {
                break;
            }
            int rawNextStart = Math.max(0, end - safeOverlap);
            int nextStart = rawNextStart;
            if (rawNextStart > start && rawNextStart < end) {
                int ws = findNextTokenStart(trimmed, rawNextStart, end);
                if (ws > start && ws < end) {
                    nextStart = ws;
                }
            }
            if (nextStart <= start) {
                nextStart = Math.min(len, start + Math.max(1, safeMax - safeOverlap));
            }
            start = nextStart;
        }
        return chunks;
    }

    private static int findSplitBoundary(String text, int start, int hardEnd) {
        int minBoundary = start + Math.max(1, (hardEnd - start) / 2);
        int doubleNewline = text.lastIndexOf("\n\n", hardEnd);
        if (doubleNewline >= minBoundary) {
            return doubleNewline;
        }
        int newline = text.lastIndexOf('\n', hardEnd);
        if (newline >= minBoundary) {
            return newline;
        }
        for (int i = hardEnd; i >= minBoundary; i--) {
            if (i < text.length() && Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return hardEnd;
    }

    private static int findNextTokenStart(String text, int from, int limit) {
        for (int i = from; i < limit; i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                int next = i + 1;
                while (next < limit && Character.isWhitespace(text.charAt(next))) {
                    next++;
                }
                return next;
            }
        }
        return from;
    }

    static List<PageChunk> parseOcrPages(String ocrText, int totalPages) {
        if (ocrText == null || ocrText.isBlank()) {
            return List.of();
        }
        Matcher matcher = OCR_PAGE_PATTERN.matcher(ocrText);
        List<int[]> markers = new ArrayList<>();
        while (matcher.find()) {
            int pageNum = 1;
            try {
                pageNum = Math.max(1, Integer.parseInt(matcher.group(1)));
            } catch (NumberFormatException ignored) {
            }
            if (totalPages > 0) {
                pageNum = Math.min(pageNum, totalPages);
            }
            markers.add(new int[]{matcher.start(), matcher.end(), pageNum});
        }
        if (markers.isEmpty()) {
            String trimmed = ocrText.trim();
            if (trimmed.length() > MAX_PAGE_CHARS) {
                trimmed = trimmed.substring(0, MAX_PAGE_CHARS);
            }
            return List.of(new PageChunk(1, trimmed));
        }

        List<PageChunk> pages = new ArrayList<>();
        for (int i = 0; i < markers.size(); i++) {
            int contentStart = markers.get(i)[1];
            int contentEnd = (i + 1 < markers.size()) ? markers.get(i + 1)[0] : ocrText.length();
            String text = ocrText.substring(contentStart, contentEnd).trim();
            if (!text.isEmpty()) {
                if (text.length() > MAX_PAGE_CHARS) {
                    text = text.substring(0, MAX_PAGE_CHARS);
                }
                pages.add(new PageChunk(markers.get(i)[2], text));
            }
        }
        pages.sort(Comparator.comparingInt(PageChunk::pageNumber));
        return pages;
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

    public record PageChunk(int pageNumber, String text) {}
    public record ReindexResult(Long documentId, String fileName, int chunkCount, int vectorCount) {}
    private record PdfExtraction(int totalPages, List<PageChunk> pages) {}
}
