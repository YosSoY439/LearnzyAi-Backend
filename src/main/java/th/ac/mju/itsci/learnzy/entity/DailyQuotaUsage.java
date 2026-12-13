package th.ac.mju.itsci.learnzy.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "daily_quota_usages", indexes = {
    @Index(name = "idx_quota_date_room_student", columnList = "usageDate, classroomId, studentId"),
    @Index(name = "idx_quota_date_room", columnList = "usageDate, classroomId")
})
public class DailyQuotaUsage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private LocalDate usageDate = LocalDate.now();

    @Column(nullable = false)
    private Long classroomId;

    @Column(nullable = false)
    private Long studentId;

    @Column(length = 120)
    private String studentName = "";

    private int coreTurnsUsed = 0;

    private int bonusTurnsUsed = 0;

    private int extraReserveApproved = 0;

    private int parentPremiumBonus = 0;

    private LocalDateTime updatedAt = LocalDateTime.now();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public LocalDate getUsageDate() { return usageDate; }
    public void setUsageDate(LocalDate usageDate) { this.usageDate = usageDate == null ? LocalDate.now() : usageDate; }

    public Long getClassroomId() { return classroomId; }
    public void setClassroomId(Long classroomId) { this.classroomId = classroomId; }

    public Long getStudentId() { return studentId; }
    public void setStudentId(Long studentId) { this.studentId = studentId; }

    public String getStudentName() { return studentName == null ? "" : studentName; }
    public void setStudentName(String studentName) { this.studentName = studentName == null ? "" : studentName; }

    public int getCoreTurnsUsed() { return coreTurnsUsed; }
    public void setCoreTurnsUsed(int coreTurnsUsed) { this.coreTurnsUsed = Math.max(0, coreTurnsUsed); }

    public int getBonusTurnsUsed() { return bonusTurnsUsed; }
    public void setBonusTurnsUsed(int bonusTurnsUsed) { this.bonusTurnsUsed = Math.max(0, bonusTurnsUsed); }

    public int getExtraReserveApproved() { return extraReserveApproved; }
    public void setExtraReserveApproved(int extraReserveApproved) { this.extraReserveApproved = Math.max(0, extraReserveApproved); }

    public int getParentPremiumBonus() { return parentPremiumBonus; }
    public void setParentPremiumBonus(int parentPremiumBonus) { this.parentPremiumBonus = Math.max(0, parentPremiumBonus); }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt == null ? LocalDateTime.now() : updatedAt; }
}
