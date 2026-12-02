package th.ac.mju.itsci.learnzy.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "teacher_messages", indexes = {
    @Index(name = "idx_tmsg_room_student_created", columnList = "classroomId, studentId, createdAt"),
    @Index(name = "idx_tmsg_room_name_created", columnList = "classroomId, studentName, createdAt")
})
public class TeacherMessage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long studentId;

    @Column(nullable = false, length = 120)
    private String studentName;

    @Column(length = 40)
    private String gradeLevel;

    private Long classroomId;

    @Column(nullable = false, length = 20)
    private String sender;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String messageText;

    @Column(length = 255)
    private String attachmentName;

    @Column(length = 120)
    private String attachmentMimeType;

    @Column(length = 20)
    private String attachmentKind; // IMAGE, DOCUMENT

    @Lob
    @Column(columnDefinition = "LONGBLOB")
    private byte[] attachmentData;

    private LocalDateTime createdAt = LocalDateTime.now();

    private LocalDateTime readAt;

    private Boolean unsent = false;

    private LocalDateTime unsentAt;

    private Boolean deletedByTeacher = false;

    private Boolean deletedByStudent = false;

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
    public String getSender() { return sender; }
    public void setSender(String sender) { this.sender = sender; }
    public String getMessageText() { return messageText; }
    public void setMessageText(String messageText) { this.messageText = messageText; }
    public String getAttachmentName() { return attachmentName; }
    public void setAttachmentName(String attachmentName) { this.attachmentName = attachmentName; }
    public String getAttachmentMimeType() { return attachmentMimeType; }
    public void setAttachmentMimeType(String attachmentMimeType) { this.attachmentMimeType = attachmentMimeType; }
    public String getAttachmentKind() { return attachmentKind; }
    public void setAttachmentKind(String attachmentKind) { this.attachmentKind = attachmentKind; }
    public byte[] getAttachmentData() { return attachmentData; }
    public void setAttachmentData(byte[] attachmentData) { this.attachmentData = attachmentData; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getReadAt() { return readAt; }
    public void setReadAt(LocalDateTime readAt) { this.readAt = readAt; }
    public boolean isUnsent() { return Boolean.TRUE.equals(unsent); }
    public void setUnsent(boolean unsent) { this.unsent = unsent; }
    public LocalDateTime getUnsentAt() { return unsentAt; }
    public void setUnsentAt(LocalDateTime unsentAt) { this.unsentAt = unsentAt; }
    public boolean isDeletedByTeacher() { return Boolean.TRUE.equals(deletedByTeacher); }
    public void setDeletedByTeacher(boolean deletedByTeacher) { this.deletedByTeacher = deletedByTeacher; }
    public boolean isDeletedByStudent() { return Boolean.TRUE.equals(deletedByStudent); }
    public void setDeletedByStudent(boolean deletedByStudent) { this.deletedByStudent = deletedByStudent; }
}
