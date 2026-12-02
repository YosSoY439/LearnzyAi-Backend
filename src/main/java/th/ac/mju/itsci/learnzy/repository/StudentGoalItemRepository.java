package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.StudentGoalItem;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface StudentGoalItemRepository extends JpaRepository<StudentGoalItem, Long> {
    Optional<StudentGoalItem> findFirstByStudentIdAndClassroomId(Long studentId, Long classroomId);
    Optional<StudentGoalItem> findFirstByStudentId(Long studentId);
    Optional<StudentGoalItem> findFirstByStudentNameAndClassroomId(String studentName, Long classroomId);
    Optional<StudentGoalItem> findFirstByStudentName(String studentName);
    List<StudentGoalItem> findByClassroomIdOrderByXpDesc(Long classroomId);
    List<StudentGoalItem> findByClassroomIdInOrderByXpDesc(Collection<Long> classroomIds);
}
