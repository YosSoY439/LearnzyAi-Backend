package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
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

    interface DocumentAccessMeta {
        Long getId();
        String getFileName();
        LocalDateTime getUploadedAt();
        Long getClassroomId();
        Long getOwnerTeacherId();
    }

    @EntityGraph(attributePaths = "classroom")
    @Query("select d from CourseDocument d where d.id = :id")
    Optional<CourseDocument> findWithClassroomById(@Param("id") Long id);

    @Query("select d.id as id, d.fileName as fileName, d.uploadedAt as uploadedAt, " +
            "d.classroom.id as classroomId, d.classroom.ownerTeacherId as ownerTeacherId " +
            "from CourseDocument d where d.id = :id")
    Optional<DocumentAccessMeta> findAccessMetaById(@Param("id") Long id);

    @Query("select d.id as id, d.fileName as fileName, d.uploadedAt as uploadedAt " +
            "from CourseDocument d where d.classroom.id = :classroomId order by d.uploadedAt desc")
    List<DocumentMeta> findMetaByClassroomIdOrderByUploadedAtDesc(@Param("classroomId") Long classroomId);

    @Modifying
    @Query("update CourseDocument d set d.fileName = :fileName where d.id = :id")
    int updateFileNameById(@Param("id") Long id, @Param("fileName") String fileName);

    Optional<CourseDocument> findFirstByClassroomIdAndFileNameOrderByUploadedAtDesc(Long classroomId, String fileName);
}
