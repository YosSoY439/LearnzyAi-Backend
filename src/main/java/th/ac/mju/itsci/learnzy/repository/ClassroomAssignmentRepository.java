package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.ClassroomAssignment;

import java.util.Collection;
import java.util.List;

public interface ClassroomAssignmentRepository extends JpaRepository<ClassroomAssignment, Long> {
    List<ClassroomAssignment> findByClassroomIdOrderByCreatedAtDesc(Long classroomId);
    List<ClassroomAssignment> findByClassroomIdInOrderByCreatedAtDesc(Collection<Long> classroomIds);
    void deleteByClassroomId(Long classroomId);
}
