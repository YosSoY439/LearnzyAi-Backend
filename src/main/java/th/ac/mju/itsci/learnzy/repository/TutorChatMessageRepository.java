package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import th.ac.mju.itsci.learnzy.entity.TutorChatMessage;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface TutorChatMessageRepository extends JpaRepository<TutorChatMessage, Long> {
    List<TutorChatMessage> findTop60ByStudentIdAndClassroomIdOrderByCreatedAtDesc(Long studentId, Long classroomId);
    List<TutorChatMessage> findTop60ByStudentNameAndClassroomIdOrderByCreatedAtDesc(String studentName, Long classroomId);
    List<TutorChatMessage> findTop120ByClassroomIdAndRoleAndCreatedAtAfterOrderByCreatedAtDesc(
            Long classroomId, String role, LocalDateTime after);
    void deleteByStudentIdAndClassroomId(Long studentId, Long classroomId);
    long deleteByClassroomIdIn(Collection<Long> classroomIds);

    @Modifying
    @Query("update TutorChatMessage m set m.hiddenByStudent = true where m.studentId = :studentId and m.classroomId = :classroomId and (m.hiddenByStudent = false or m.hiddenByStudent is null)")
    int hideForStudent(@Param("studentId") Long studentId, @Param("classroomId") Long classroomId);
}
