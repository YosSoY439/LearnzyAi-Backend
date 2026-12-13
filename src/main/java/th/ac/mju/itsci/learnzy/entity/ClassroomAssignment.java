package th.ac.mju.itsci.learnzy.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

@Entity
@Table(name = "classroom_assignments", indexes = {
    @Index(name = "idx_assignment_classroom", columnList = "classroomId")
})
public class ClassroomAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long classroomId;

    private Long ownerTeacherId;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description = "";

    @Column(columnDefinition = "TEXT")
    private String rubric = "";

    private int maxScore = 100;

    private LocalDateTime dueAt;

    @Column(length = 120)
    private String allowedFileTypes = "PDF,DOCX,PPTX,IMAGE,LINK";

    @Column(length = 255)
    private String attachmentFileName;

    @Column(length = 120)
    private String attachmentMimeType;

    @Lob
    @Column(columnDefinition = "LONGBLOB")
    private byte[] attachmentData;

    @Column(length = 500)
    private String attachmentLinkUrl;

    @Column(nullable = false, length = 20)
    private String status = "OPEN"; // OPEN, CLOSED

    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getClassroomId() { return classroomId; }
    public void setClassroomId(Long classroomId) { this.classroomId = classroomId; }

    public Long getOwnerTeacherId() { return ownerTeacherId; }
    public void setOwnerTeacherId(Long ownerTeacherId) { this.ownerTeacherId = ownerTeacherId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description == null ? "" : description; }
    public void setDescription(String description) { this.description = description == null ? "" : description; }

    public String getRubric() { return rubric == null ? "" : rubric; }
    public void setRubric(String rubric) { this.rubric = rubric == null ? "" : rubric; }

    public int getMaxScore() { return maxScore; }
    public void setMaxScore(int maxScore) { this.maxScore = maxScore; }

    public LocalDateTime getDueAt() { return dueAt; }
    public void setDueAt(LocalDateTime dueAt) { this.dueAt = dueAt; }

    public String getAllowedFileTypes() { return allowedFileTypes == null ? "PDF,DOCX,PPTX,IMAGE,LINK" : allowedFileTypes; }
    public void setAllowedFileTypes(String allowedFileTypes) { this.allowedFileTypes = allowedFileTypes; }

    public String getAttachmentFileName() { return attachmentFileName; }
    public void setAttachmentFileName(String attachmentFileName) { this.attachmentFileName = attachmentFileName; }

    public String getAttachmentMimeType() { return attachmentMimeType; }
    public void setAttachmentMimeType(String attachmentMimeType) { this.attachmentMimeType = attachmentMimeType; }

    public byte[] getAttachmentData() { return attachmentData; }
    public void setAttachmentData(byte[] attachmentData) { this.attachmentData = attachmentData; }

    public String getAttachmentLinkUrl() { return attachmentLinkUrl; }
    public void setAttachmentLinkUrl(String attachmentLinkUrl) { this.attachmentLinkUrl = attachmentLinkUrl; }

    public String getStatus() { return status == null ? "OPEN" : status; }
    public void setStatus(String status) { this.status = status == null ? "OPEN" : status; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
