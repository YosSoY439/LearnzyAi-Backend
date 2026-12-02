package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import th.ac.mju.itsci.learnzy.entity.CourseDocument;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface CourseDocumentRepository extends JpaRepository<CourseDocument, Long> {
    interface DocumentMeta {
        Long getId();
        String getFileName();
        LocalDateTime getUploadedAt();
    }

    @Query("select d.id as id, d.fileName as fileName, d.uploadedAt as uploadedAt " +
            "from CourseDocument d where d.classroom.id = :classroomId order by d.uploadedAt desc")
    List<DocumentMeta> findMetaByClassroomIdOrderByUploadedAtDesc(@Param("classroomId") Long classroomId);

    Optional<CourseDocument> findFirstByClassroomIdAndFileNameOrderByUploadedAtDesc(Long classroomId, String fileName);
    void deleteByClassroomId(Long classroomId);
}
