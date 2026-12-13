package th.ac.mju.itsci.learnzy.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "student_goal_items", indexes = {
    @Index(name = "idx_goal_student_room", columnList = "studentId, classroomId"),
    @Index(name = "idx_goal_room_xp", columnList = "classroomId, xp")
})
public class StudentGoalItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long studentId;

    @Column(nullable = false, length = 120)
    private String studentName;

    private Long classroomId;

    @Column(nullable = false, length = 120)
    private String targetMajor = "คณะวิทยาศาสตร์ / วิศวกรรมศาสตร์";

    @Column(nullable = false, length = 30)
    private String itemTheme = "rocket"; // rocket, crystal, robot, tree

    @Column(length = 120)
    private String dreamCareer = "";

    @Column(length = 160)
    private String learningStyle = "";

    @Column(length = 300)
    private String personaSummary = "";

    @Column(columnDefinition = "integer default 0")
    private Integer bonusSolvedCount = 0;

    private int xp = 0;
    private int stage = 1;
    private int honestTurns = 0;
    private int weeklyStreak = 1;

    private LocalDateTime updatedAt = LocalDateTime.now();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getStudentId() { return studentId; }
    public void setStudentId(Long studentId) { this.studentId = studentId; }

    public String getStudentName() { return studentName; }
    public void setStudentName(String studentName) { this.studentName = studentName; }

    public Long getClassroomId() { return classroomId; }
    public void setClassroomId(Long classroomId) { this.classroomId = classroomId; }

    public String getTargetMajor() { return targetMajor; }
    public void setTargetMajor(String targetMajor) { this.targetMajor = targetMajor; }

    public String getItemTheme() { return itemTheme; }
    public void setItemTheme(String itemTheme) { this.itemTheme = itemTheme; }

    public String getDreamCareer() { return dreamCareer == null ? "" : dreamCareer; }
    public void setDreamCareer(String dreamCareer) { this.dreamCareer = dreamCareer == null ? "" : dreamCareer; }

    public String getLearningStyle() { return learningStyle == null ? "" : learningStyle; }
    public void setLearningStyle(String learningStyle) { this.learningStyle = learningStyle == null ? "" : learningStyle; }

    public String getPersonaSummary() { return personaSummary == null ? "" : personaSummary; }
    public void setPersonaSummary(String personaSummary) { this.personaSummary = personaSummary == null ? "" : personaSummary; }

    public int getBonusSolvedCount() { return bonusSolvedCount == null ? 0 : bonusSolvedCount; }
    public void setBonusSolvedCount(Integer bonusSolvedCount) { this.bonusSolvedCount = bonusSolvedCount == null ? 0 : Math.max(0, bonusSolvedCount); }

    public int getXp() { return xp; }
    public void setXp(int xp) { this.xp = xp; }

    public int getStage() { return stage; }
    public void setStage(int stage) { this.stage = stage; }

    public int getHonestTurns() { return honestTurns; }
    public void setHonestTurns(int honestTurns) { this.honestTurns = honestTurns; }

    public int getWeeklyStreak() { return weeklyStreak; }
    public void setWeeklyStreak(int weeklyStreak) { this.weeklyStreak = weeklyStreak; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
