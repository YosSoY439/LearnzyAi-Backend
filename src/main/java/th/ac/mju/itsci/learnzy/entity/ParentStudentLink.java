package th.ac.mju.itsci.learnzy.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "parent_student_links", indexes = {
    @Index(name = "idx_parent_link_student", columnList = "studentId"),
    @Index(name = "idx_parent_link_parent", columnList = "parentUserId")
})
public class ParentStudentLink {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long studentId;

    @Column(length = 120)
    private String studentName = "";

    private Long parentUserId;

    @Column(nullable = false, unique = true, length = 16)
    private String inviteCode;

    private boolean pdpaConsentAccepted = false;

    private boolean parentPremiumActive = false;

    private int premiumDailyQuota = 0;

    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    private LocalDateTime linkedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getStudentId() { return studentId; }
    public void setStudentId(Long studentId) { this.studentId = studentId; }

    public String getStudentName() { return studentName == null ? "" : studentName; }
    public void setStudentName(String studentName) { this.studentName = studentName == null ? "" : studentName; }

    public Long getParentUserId() { return parentUserId; }
    public void setParentUserId(Long parentUserId) { this.parentUserId = parentUserId; }

    public String getInviteCode() { return inviteCode; }
    public void setInviteCode(String inviteCode) { this.inviteCode = inviteCode; }

    public boolean isPdpaConsentAccepted() { return pdpaConsentAccepted; }
    public void setPdpaConsentAccepted(boolean pdpaConsentAccepted) { this.pdpaConsentAccepted = pdpaConsentAccepted; }

    public boolean isParentPremiumActive() { return parentPremiumActive; }
    public void setParentPremiumActive(boolean parentPremiumActive) { this.parentPremiumActive = parentPremiumActive; }

    public int getPremiumDailyQuota() { return premiumDailyQuota; }
    public void setPremiumDailyQuota(int premiumDailyQuota) { this.premiumDailyQuota = Math.max(0, premiumDailyQuota); }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt == null ? LocalDateTime.now() : createdAt; }

    public LocalDateTime getLinkedAt() { return linkedAt; }
    public void setLinkedAt(LocalDateTime linkedAt) { this.linkedAt = linkedAt; }
}
