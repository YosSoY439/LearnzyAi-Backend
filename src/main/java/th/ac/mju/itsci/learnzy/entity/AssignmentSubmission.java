package th.ac.mju.itsci.learnzy.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;

@Entity
@Table(
    name = "assignment_submissions",
    uniqueConstraints = @UniqueConstraint(name = "uk_submission_assignment_student", columnNames = {"assignmentId", "studentId"}),
    indexes = {
        @Index(name = "idx_submission_assignment", columnList = "assignmentId"),
        @Index(name = "idx_submission_student", columnList = "studentId")
    }
)
public class AssignmentSubmission {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long assignmentId;

    @Column(nullable = false)
    private Long classroomId;

    @Column(nullable = false)
    private Long studentId;

    @Column(length = 120)
    private String studentName = "";

    @Column(columnDefinition = "TEXT")
    private String textAnswer;

    @Column(length = 500)
    private String linkUrl;

    @Column(length = 255)
    private String fileName;

    @Column(length = 120)
    private String fileMimeType;

    @Lob
    @Column(columnDefinition = "LONGBLOB")
    private byte[] fileData;

    @Column(nullable = false, length = 20)
    private String status = "SUBMITTED"; // SUBMITTED, LATE, GRADED

    private Integer score;

    @Column(columnDefinition = "TEXT")
    private String teacherFeedback;

    @Column(columnDefinition = "TEXT")
    private String aiDraftFeedback;

    @Column(nullable = false)
    private LocalDateTime submittedAt = LocalDateTime.now();

    private LocalDateTime gradedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getAssignmentId() { return assignmentId; }
    public void setAssignmentId(Long assignmentId) { this.assignmentId = assignmentId; }

    public Long getClassroomId() { return classroomId; }
    public void setClassroomId(Long classroomId) { this.classroomId = classroomId; }

    public Long getStudentId() { return studentId; }
    public void setStudentId(Long studentId) { this.studentId = studentId; }

    public String getStudentName() { return studentName == null ? "" : studentName; }
    public void setStudentName(String studentName) { this.studentName = studentName == null ? "" : studentName; }

    public String getTextAnswer() { return textAnswer; }
    public void setTextAnswer(String textAnswer) { this.textAnswer = textAnswer; }

    public String getLinkUrl() { return linkUrl; }
    public void setLinkUrl(String linkUrl) { this.linkUrl = linkUrl; }

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    public String getFileMimeType() { return fileMimeType; }
    public void setFileMimeType(String fileMimeType) { this.fileMimeType = fileMimeType; }

    public byte[] getFileData() { return fileData; }
    public void setFileData(byte[] fileData) { this.fileData = fileData; }

    public String getStatus() { return status == null ? "SUBMITTED" : status; }
    public void setStatus(String status) { this.status = status == null ? "SUBMITTED" : status; }

    public Integer getScore() { return score; }
    public void setScore(Integer score) { this.score = score; }

    public String getTeacherFeedback() { return teacherFeedback; }
    public void setTeacherFeedback(String teacherFeedback) { this.teacherFeedback = teacherFeedback; }

    public String getAiDraftFeedback() { return aiDraftFeedback; }
    public void setAiDraftFeedback(String aiDraftFeedback) { this.aiDraftFeedback = aiDraftFeedback; }

    public LocalDateTime getSubmittedAt() { return submittedAt; }
    public void setSubmittedAt(LocalDateTime submittedAt) { this.submittedAt = submittedAt; }

    public LocalDateTime getGradedAt() { return gradedAt; }
    public void setGradedAt(LocalDateTime gradedAt) { this.gradedAt = gradedAt; }
}
