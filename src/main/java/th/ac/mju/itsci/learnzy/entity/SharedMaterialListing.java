package th.ac.mju.itsci.learnzy.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

@Entity
@Table(name = "shared_material_listings", indexes = {
    @Index(name = "idx_listing_active_created", columnList = "active, createdAt"),
    @Index(name = "idx_listing_owner", columnList = "ownerTeacherId")
})
public class SharedMaterialListing {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long documentId;

    private Long sourceClassroomId;

    private Long ownerTeacherId;

    @Column(length = 120)
    private String ownerTeacherName = "";

    @Column(nullable = false, length = 200)
    private String title;

    @Column(length = 120)
    private String subjectName = "";

    @Column(length = 60)
    private String gradeLevel = "";

    @Column(columnDefinition = "TEXT")
    private String description = "";

    private int pricePerStudentThb = 12;

    private boolean active = true;

    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }

    public Long getSourceClassroomId() { return sourceClassroomId; }
    public void setSourceClassroomId(Long sourceClassroomId) { this.sourceClassroomId = sourceClassroomId; }

    public Long getOwnerTeacherId() { return ownerTeacherId; }
    public void setOwnerTeacherId(Long ownerTeacherId) { this.ownerTeacherId = ownerTeacherId; }

    public String getOwnerTeacherName() { return ownerTeacherName == null ? "" : ownerTeacherName; }
    public void setOwnerTeacherName(String ownerTeacherName) { this.ownerTeacherName = ownerTeacherName == null ? "" : ownerTeacherName; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getSubjectName() { return subjectName == null ? "" : subjectName; }
    public void setSubjectName(String subjectName) { this.subjectName = subjectName == null ? "" : subjectName; }

    public String getGradeLevel() { return gradeLevel == null ? "" : gradeLevel; }
    public void setGradeLevel(String gradeLevel) { this.gradeLevel = gradeLevel == null ? "" : gradeLevel; }

    public String getDescription() { return description == null ? "" : description; }
    public void setDescription(String description) { this.description = description == null ? "" : description; }

    public int getPricePerStudentThb() { return pricePerStudentThb; }
    public void setPricePerStudentThb(int pricePerStudentThb) { this.pricePerStudentThb = pricePerStudentThb; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
