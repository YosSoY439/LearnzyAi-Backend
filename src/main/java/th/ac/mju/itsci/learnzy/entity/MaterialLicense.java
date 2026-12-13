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
@Table(name = "material_licenses", indexes = {
    @Index(name = "idx_license_lessee", columnList = "lesseeTeacherId"),
    @Index(name = "idx_license_classroom", columnList = "targetClassroomId"),
    @Index(name = "idx_license_listing", columnList = "listingId")
})
public class MaterialLicense {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long listingId;

    @Column(nullable = false)
    private Long documentId;

    @Column(nullable = false)
    private Long lesseeTeacherId;

    @Column(nullable = false)
    private Long targetClassroomId;

    private int enrolledStudentCount;

    private int pricePerStudentThb;

    private int totalFeeThb;

    private int teacherShareThb;

    private int platformFeeThb;

    @Column(nullable = false)
    private LocalDateTime grantedAt = LocalDateTime.now();

    @Column(nullable = false)
    private LocalDateTime expiresAt = LocalDateTime.now().plusDays(180);

    private boolean active = true;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getListingId() { return listingId; }
    public void setListingId(Long listingId) { this.listingId = listingId; }

    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }

    public Long getLesseeTeacherId() { return lesseeTeacherId; }
    public void setLesseeTeacherId(Long lesseeTeacherId) { this.lesseeTeacherId = lesseeTeacherId; }

    public Long getTargetClassroomId() { return targetClassroomId; }
    public void setTargetClassroomId(Long targetClassroomId) { this.targetClassroomId = targetClassroomId; }

    public int getEnrolledStudentCount() { return enrolledStudentCount; }
    public void setEnrolledStudentCount(int enrolledStudentCount) { this.enrolledStudentCount = enrolledStudentCount; }

    public int getPricePerStudentThb() { return pricePerStudentThb; }
    public void setPricePerStudentThb(int pricePerStudentThb) { this.pricePerStudentThb = pricePerStudentThb; }

    public int getTotalFeeThb() { return totalFeeThb; }
    public void setTotalFeeThb(int totalFeeThb) { this.totalFeeThb = totalFeeThb; }

    public int getTeacherShareThb() { return teacherShareThb; }
    public void setTeacherShareThb(int teacherShareThb) { this.teacherShareThb = teacherShareThb; }

    public int getPlatformFeeThb() { return platformFeeThb; }
    public void setPlatformFeeThb(int platformFeeThb) { this.platformFeeThb = platformFeeThb; }

    public LocalDateTime getGrantedAt() { return grantedAt; }
    public void setGrantedAt(LocalDateTime grantedAt) { this.grantedAt = grantedAt; }

    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    public boolean isExpiredAt(LocalDateTime now) {
        LocalDateTime checkTime = now == null ? LocalDateTime.now() : now;
        return !active || expiresAt == null || checkTime.isAfter(expiresAt);
    }
}
