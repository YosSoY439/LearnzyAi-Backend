package th.ac.mju.itsci.learnzy.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "tutor_chat_messages", indexes = {
    @Index(name = "idx_tutor_student_room_created", columnList = "studentId, classroomId, createdAt"),
    @Index(name = "idx_tutor_room_role_created", columnList = "classroomId, role, createdAt")
})
public class TutorChatMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long studentId;

    @Column(nullable = false, length = 120)
    private String studentName;

    private Long classroomId;

    @Column(nullable = false, length = 20)
    private String role; // user, assistant

    @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String content;

    private boolean hasImage = false;

    @Column(length = 40)
    private String routingTier;

    private int riskScore = 0;

    private boolean questionPivoted = false;

    private Boolean hiddenByStudent = false;

    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getStudentId() { return studentId; }
    public void setStudentId(Long studentId) { this.studentId = studentId; }

    public String getStudentName() { return studentName; }
    public void setStudentName(String studentName) { this.studentName = studentName; }

    public Long getClassroomId() { return classroomId; }
    public void setClassroomId(Long classroomId) { this.classroomId = classroomId; }

    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public boolean isHasImage() { return hasImage; }
    public void setHasImage(boolean hasImage) { this.hasImage = hasImage; }

    public String getRoutingTier() { return routingTier; }
    public void setRoutingTier(String routingTier) { this.routingTier = routingTier; }

    public int getRiskScore() { return riskScore; }
    public void setRiskScore(int riskScore) { this.riskScore = riskScore; }

    public boolean isQuestionPivoted() { return questionPivoted; }
    public void setQuestionPivoted(boolean questionPivoted) { this.questionPivoted = questionPivoted; }

    public Boolean getHiddenByStudent() { return hiddenByStudent; }
    public void setHiddenByStudent(Boolean hiddenByStudent) { this.hiddenByStudent = hiddenByStudent; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
