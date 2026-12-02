package th.ac.mju.itsci.learnzy.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "student_activity", indexes = {
    @Index(name = "idx_activity_student_room", columnList = "studentId, classroomId"),
    @Index(name = "idx_activity_room_updated", columnList = "classroomId, updatedAt")
})
public class StudentActivity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long studentId;

    @Column(nullable = false, length = 120)
    private String studentName;

    @Column(length = 40)
    private String gradeLevel;

    private Long classroomId;

    private int pasteCount;
    private int editCount;
    private int deleteCount;
    private int answerCount;
    private int tabSwitchCount;
    private long activeSeconds;

    private int hintRequestCount;
    private int cheatAlertCount;
    private int selfSolvedCount;
    private int riskScore;
    private int peakRiskScore;

    @Column(length = 20)
    private String riskLevel = "LOW";

    @Column(columnDefinition = "LONGTEXT")
    private String riskFlagsJson;

    @Column(columnDefinition = "LONGTEXT")
    private String riskEventsJson;

    @Column(columnDefinition = "LONGTEXT")
    private String hintSequenceJson;

    @Column(columnDefinition = "LONGTEXT")
    private String weaknessSummary;

    @Column(columnDefinition = "LONGTEXT")
    private String progressByTopicJson;

    private LocalDateTime updatedAt = LocalDateTime.now();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getStudentId() { return studentId; }
    public void setStudentId(Long studentId) { this.studentId = studentId; }
    public String getStudentName() { return studentName; }
    public void setStudentName(String studentName) { this.studentName = studentName; }
    public String getGradeLevel() { return gradeLevel; }
    public void setGradeLevel(String gradeLevel) { this.gradeLevel = gradeLevel; }
    public Long getClassroomId() { return classroomId; }
    public void setClassroomId(Long classroomId) { this.classroomId = classroomId; }
    public int getPasteCount() { return pasteCount; }
    public void setPasteCount(int pasteCount) { this.pasteCount = pasteCount; }
    public int getEditCount() { return editCount; }
    public void setEditCount(int editCount) { this.editCount = editCount; }
    public int getDeleteCount() { return deleteCount; }
    public void setDeleteCount(int deleteCount) { this.deleteCount = deleteCount; }
    public int getAnswerCount() { return answerCount; }
    public void setAnswerCount(int answerCount) { this.answerCount = answerCount; }
    public int getTabSwitchCount() { return tabSwitchCount; }
    public void setTabSwitchCount(int tabSwitchCount) { this.tabSwitchCount = tabSwitchCount; }
    public long getActiveSeconds() { return activeSeconds; }
    public void setActiveSeconds(long activeSeconds) { this.activeSeconds = activeSeconds; }
    public int getHintRequestCount() { return hintRequestCount; }
    public void setHintRequestCount(int hintRequestCount) { this.hintRequestCount = hintRequestCount; }
    public int getCheatAlertCount() { return cheatAlertCount; }
    public void setCheatAlertCount(int cheatAlertCount) { this.cheatAlertCount = cheatAlertCount; }
    public int getSelfSolvedCount() { return selfSolvedCount; }
    public void setSelfSolvedCount(int selfSolvedCount) { this.selfSolvedCount = selfSolvedCount; }
    public int getRiskScore() { return riskScore; }
    public void setRiskScore(int riskScore) { this.riskScore = riskScore; }
    public int getPeakRiskScore() { return peakRiskScore; }
    public void setPeakRiskScore(int peakRiskScore) { this.peakRiskScore = peakRiskScore; }
    public String getRiskLevel() { return riskLevel; }
    public void setRiskLevel(String riskLevel) { this.riskLevel = riskLevel; }
    public String getRiskFlagsJson() { return riskFlagsJson; }
    public void setRiskFlagsJson(String riskFlagsJson) { this.riskFlagsJson = riskFlagsJson; }
    public String getRiskEventsJson() { return riskEventsJson; }
    public void setRiskEventsJson(String riskEventsJson) { this.riskEventsJson = riskEventsJson; }
    public String getHintSequenceJson() { return hintSequenceJson; }
    public void setHintSequenceJson(String hintSequenceJson) { this.hintSequenceJson = hintSequenceJson; }
    public String getWeaknessSummary() { return weaknessSummary; }
    public void setWeaknessSummary(String weaknessSummary) { this.weaknessSummary = weaknessSummary; }
    public String getProgressByTopicJson() { return progressByTopicJson; }
    public void setProgressByTopicJson(String progressByTopicJson) { this.progressByTopicJson = progressByTopicJson; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
