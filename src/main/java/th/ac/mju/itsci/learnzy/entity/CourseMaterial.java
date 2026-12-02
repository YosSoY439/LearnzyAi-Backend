package th.ac.mju.itsci.learnzy.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "course_materials", indexes = {
    @Index(name = "idx_material_classroom", columnList = "classroom_id"),
    @Index(name = "idx_material_document", columnList = "documentId")
})
public class CourseMaterial {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long documentId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "classroom_id", nullable = false)
    private Classroom classroom;

    // Retained to migrate older persona-linked rows; all new materials belong to the classroom.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "persona_id")
    private AiPersona persona;

    @Column(nullable = false)
    private String fileName;

    private int pageNumber;

    @Column(columnDefinition = "MEDIUMTEXT", nullable = false)
    private String contentChunk;

    // เก็บ URI ของไฟล์บน Gemini File API (ใช้อ่านรูปภาพ/สูตรคณิตศาสตร์ใน PDF)
    @Column(length = 512)
    private String geminiFileUri;

    private LocalDateTime fileUploadedAt;

    // เก็บค่า Embedding Vector (รูปแบบ JSON Array) สำหรับทำ Vector Search
    @Column(columnDefinition = "LONGTEXT")
    private String embeddingJson;

    // --- Getters และ Setters ---
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }

    public Classroom getClassroom() { return classroom; }
    public void setClassroom(Classroom classroom) { this.classroom = classroom; }

    public AiPersona getPersona() { return persona; }
    public void setPersona(AiPersona persona) { this.persona = persona; }

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    public int getPageNumber() { return pageNumber; }
    public void setPageNumber(int pageNumber) { this.pageNumber = pageNumber; }

    public String getContentChunk() { return contentChunk; }
    public void setContentChunk(String contentChunk) { this.contentChunk = contentChunk; }

    public String getGeminiFileUri() { return geminiFileUri; }
    public void setGeminiFileUri(String geminiFileUri) { this.geminiFileUri = geminiFileUri; }

    public LocalDateTime getFileUploadedAt() { return fileUploadedAt; }
    public void setFileUploadedAt(LocalDateTime fileUploadedAt) { this.fileUploadedAt = fileUploadedAt; }

    public String getEmbeddingJson() { return embeddingJson; }
    public void setEmbeddingJson(String embeddingJson) { this.embeddingJson = embeddingJson; }
}
