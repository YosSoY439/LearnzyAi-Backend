package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.CourseMaterial;
import java.util.List;

public interface CourseMaterialRepository extends JpaRepository<CourseMaterial, Long> {
    // ดึงเนื้อหา PDF ทั้งหมดของห้องเรียนนั้นมาให้ AI อ่านประกอบการสอน
    List<CourseMaterial> findByClassroomId(Long classroomId);
    List<CourseMaterial> findTop2ByClassroomIdOrderByIdAsc(Long classroomId);
    List<CourseMaterial> findByDocumentId(Long documentId);
    void deleteByClassroomId(Long classroomId);
    void deleteByClassroomIdAndFileName(Long classroomId, String fileName);
    void deleteByDocumentId(Long documentId);
}
