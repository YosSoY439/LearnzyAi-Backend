package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.StudentActivity;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface StudentActivityRepository extends JpaRepository<StudentActivity, Long> {
    Optional<StudentActivity> findFirstByStudentIdAndClassroomId(Long studentId, Long classroomId);
    Optional<StudentActivity> findFirstByStudentId(Long studentId);
    Optional<StudentActivity> findFirstByStudentName(String studentName);
    Optional<StudentActivity> findFirstByStudentNameAndClassroomId(String studentName, Long classroomId);
    List<StudentActivity> findByClassroomIdOrderByUpdatedAtDesc(Long classroomId);
    List<StudentActivity> findByClassroomIdInOrderByUpdatedAtDesc(Collection<Long> classroomIds);
}
