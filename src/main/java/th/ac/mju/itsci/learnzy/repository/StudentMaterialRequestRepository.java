package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.StudentMaterialRequest;

import java.util.Collection;

public interface StudentMaterialRequestRepository extends JpaRepository<StudentMaterialRequest, Long> {
    boolean existsByStudentNameAndDocumentId(String studentName, Long documentId);
    void deleteByDocumentId(Long documentId);
    void deleteByDocumentClassroomIdIn(Collection<Long> classroomIds);
}
