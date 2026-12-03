package th.ac.mju.itsci.learnzy.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "classrooms", indexes = {
    @Index(name = "idx_classroom_owner", columnList = "ownerTeacherId"),
    @Index(name = "idx_classroom_school", columnList = "schoolName")
})
public class Classroom {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String subjectName;       // ชื่อวิชา เช่น สถิติพื้นฐาน

    @Column(nullable = false)
    private String personaTone;       // บุคลิกครู เช่น "ใจดีคอยให้กำลังใจ", "เข้มงวดเน้นเหตุผล"

    private int scaffoldingLevel = 2; // ระดับการใบ้ (1=ถามกลับอย่างเดียว, 2=ยกตัวอย่าง, 3=ชี้จุดผิด)

    @Column(columnDefinition = "TEXT")
    private String customRules;       // กติกาเหล็กเฉพาะวิชาที่ครูตั้งเพิ่ม

    @Column(length = 160)
    private String schoolName;

    @Column(length = 40)
    private String gradeLevel;

    @Column(length = 80)
    private String roomName;

    @Column(columnDefinition = "TEXT")
    private String schoolSubjects;

    @Column(length = 120)
    private String teacherName;

    @Column(columnDefinition = "TEXT")
    private String teacherBio;

    @Column(columnDefinition = "LONGTEXT")
    private String teacherAvatarData;

    @Column(columnDefinition = "TEXT")
    private String schoolScope;

    @Column(columnDefinition = "TEXT")
    private String lessonScope;

    @Column(columnDefinition = "TEXT")
    private String learningObjectives;

    @Column(columnDefinition = "LONGTEXT")
    private String curriculumReference;

    @Column(columnDefinition = "TEXT")
    private String coreProblemSet; // โจทย์กลางประจำบทที่ครูตั้งไว้ เพื่อให้ AI แปลงบริบทตามความสนใจผู้เรียนแต่ละคน

    private Long ownerTeacherId;

    @Column(unique = true, length = 16)
    private String joinCode;

    // true = ล็อกห้อง (ต้องให้ครูอนุมัติก่อนเข้า), false = เปิดอิสระ (ใครก็ได้ที่มีบัญชีเข้าเรียนได้ทันที)
    private Boolean locked = Boolean.TRUE;

    private LocalDateTime createdAt = LocalDateTime.now();

    // --- Getters และ Setters ---
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getSubjectName() { return subjectName; }
    public void setSubjectName(String subjectName) { this.subjectName = subjectName; }

    public String getPersonaTone() { return personaTone; }
    public void setPersonaTone(String personaTone) { this.personaTone = personaTone; }

    public int getScaffoldingLevel() { return scaffoldingLevel; }
    public void setScaffoldingLevel(int scaffoldingLevel) { this.scaffoldingLevel = scaffoldingLevel; }

    public String getCustomRules() { return customRules; }
    public void setCustomRules(String customRules) { this.customRules = customRules; }

    public String getSchoolName() { return schoolName; }
    public void setSchoolName(String schoolName) { this.schoolName = schoolName; }

    public String getGradeLevel() { return gradeLevel; }
    public void setGradeLevel(String gradeLevel) { this.gradeLevel = gradeLevel; }

    public String getRoomName() { return roomName; }
    public void setRoomName(String roomName) { this.roomName = roomName; }

    public String getSchoolSubjects() { return schoolSubjects; }
    public void setSchoolSubjects(String schoolSubjects) { this.schoolSubjects = schoolSubjects; }

    public String getTeacherName() { return teacherName; }
    public void setTeacherName(String teacherName) { this.teacherName = teacherName; }

    public String getTeacherBio() { return teacherBio; }
    public void setTeacherBio(String teacherBio) { this.teacherBio = teacherBio; }

    public String getTeacherAvatarData() { return teacherAvatarData; }
    public void setTeacherAvatarData(String teacherAvatarData) { this.teacherAvatarData = teacherAvatarData; }

    public String getSchoolScope() { return schoolScope; }
    public void setSchoolScope(String schoolScope) { this.schoolScope = schoolScope; }

    public String getLessonScope() { return lessonScope; }
    public void setLessonScope(String lessonScope) { this.lessonScope = lessonScope; }

    public String getLearningObjectives() { return learningObjectives; }
    public void setLearningObjectives(String learningObjectives) { this.learningObjectives = learningObjectives; }

    public String getCurriculumReference() { return curriculumReference; }
    public void setCurriculumReference(String curriculumReference) { this.curriculumReference = curriculumReference; }

    public String getCoreProblemSet() { return coreProblemSet; }
    public void setCoreProblemSet(String coreProblemSet) { this.coreProblemSet = coreProblemSet; }

    public Long getOwnerTeacherId() { return ownerTeacherId; }
    public void setOwnerTeacherId(Long ownerTeacherId) { this.ownerTeacherId = ownerTeacherId; }

    public String getJoinCode() { return joinCode; }
    public void setJoinCode(String joinCode) { this.joinCode = joinCode; }

    public boolean isLocked() { return !Boolean.FALSE.equals(locked); }
    public Boolean rawLocked() { return locked; }
    public void setLocked(Boolean locked) { this.locked = locked == null ? Boolean.TRUE : locked; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
