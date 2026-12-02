package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.ClassroomStudent;
import java.util.Collection;
import java.util.List;

public interface ClassroomStudentRepository extends JpaRepository<ClassroomStudent, Long> {
    List<ClassroomStudent> findByClassroomIdOrderByEnrolledAtDesc(Long classroomId);
    List<ClassroomStudent> findByStudentId(Long studentId);
    List<ClassroomStudent> findByStudentIdIn(Collection<Long> studentIds);
    boolean existsByClassroomIdAndStudentId(Long classroomId, Long studentId);
    void deleteByClassroomIdAndStudentId(Long classroomId, Long studentId);
    void deleteByClassroomId(Long classroomId);
    void deleteByStudentId(Long studentId);
}
