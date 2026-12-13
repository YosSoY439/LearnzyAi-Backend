package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import th.ac.mju.itsci.learnzy.entity.StudentActivity;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface StudentActivityRepository extends JpaRepository<StudentActivity, Long> {
    Optional<StudentActivity> findFirstByStudentIdAndClassroomId(Long studentId, Long classroomId);
    List<StudentActivity> findByStudentId(Long studentId);
    Optional<StudentActivity> findFirstByStudentId(Long studentId);
    Optional<StudentActivity> findFirstByStudentName(String studentName);
    Optional<StudentActivity> findFirstByStudentNameAndClassroomId(String studentName, Long classroomId);
    List<StudentActivity> findByClassroomIdOrderByUpdatedAtDesc(Long classroomId);
    List<StudentActivity> findByClassroomIdInOrderByUpdatedAtDesc(Collection<Long> classroomIds);

    // Atomic heartbeat update: only touches student-owned telemetry counters, never overwrites server-computed risk/progress.
    @Modifying
    @Query("update StudentActivity a set " +
            "a.pasteCount = case when :pasteCount > a.pasteCount then :pasteCount else a.pasteCount end, " +
            "a.editCount = case when :editCount > a.editCount then :editCount else a.editCount end, " +
            "a.deleteCount = case when :deleteCount > a.deleteCount then :deleteCount else a.deleteCount end, " +
            "a.answerCount = case when :answerCount > a.answerCount then :answerCount else a.answerCount end, " +
            "a.tabSwitchCount = case when :tabSwitchCount > a.tabSwitchCount then :tabSwitchCount else a.tabSwitchCount end, " +
            "a.activeSeconds = case when :activeSeconds > a.activeSeconds then :activeSeconds else a.activeSeconds end, " +
            "a.hintRequestCount = case when :hintRequestCount > a.hintRequestCount then :hintRequestCount else a.hintRequestCount end, " +
            "a.updatedAt = :updatedAt " +
            "where a.id = :id")
    int updateStudentHeartbeat(@Param("id") Long id,
                               @Param("pasteCount") int pasteCount,
                               @Param("editCount") int editCount,
                               @Param("deleteCount") int deleteCount,
                               @Param("answerCount") int answerCount,
                               @Param("tabSwitchCount") int tabSwitchCount,
                               @Param("activeSeconds") long activeSeconds,
                               @Param("hintRequestCount") int hintRequestCount,
                               @Param("updatedAt") LocalDateTime updatedAt);
}
