package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.ClassroomJoinRequest;

import java.util.List;
import java.util.Optional;

public interface ClassroomJoinRequestRepository extends JpaRepository<ClassroomJoinRequest, Long> {
    List<ClassroomJoinRequest> findByClassroomIdAndStatusOrderByRequestedAtDesc(Long classroomId, String status);
    List<ClassroomJoinRequest> findByStudentIdAndStatusOrderByRequestedAtDesc(Long studentId, String status);
    Optional<ClassroomJoinRequest> findByClassroomIdAndStudentId(Long classroomId, Long studentId);
    void deleteByClassroomId(Long classroomId);
    void deleteByStudentId(Long studentId);
}
