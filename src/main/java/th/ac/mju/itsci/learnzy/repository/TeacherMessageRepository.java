package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import th.ac.mju.itsci.learnzy.entity.TeacherMessage;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface TeacherMessageRepository extends JpaRepository<TeacherMessage, Long> {
    // Projection omits attachmentData LONGBLOB so polling 300 messages never exhausts JVM heap.
    interface MessageSummary {
        Long getId();
        Long getStudentId();
        String getStudentName();
        String getGradeLevel();
        Long getClassroomId();
        String getSender();
        String getMessageText();
        String getAttachmentName();
        String getAttachmentMimeType();
        String getAttachmentKind();
        LocalDateTime getCreatedAt();
        LocalDateTime getReadAt();
        Boolean getUnsent();
        LocalDateTime getUnsentAt();
        Boolean getDeletedByTeacher();
        Boolean getDeletedByStudent();
    }

    @Query("select m.id as id, m.studentId as studentId, m.studentName as studentName, m.gradeLevel as gradeLevel, " +
            "m.classroomId as classroomId, m.sender as sender, m.messageText as messageText, " +
            "m.attachmentName as attachmentName, m.attachmentMimeType as attachmentMimeType, m.attachmentKind as attachmentKind, " +
            "m.createdAt as createdAt, m.readAt as readAt, m.unsent as unsent, m.unsentAt as unsentAt, " +
            "m.deletedByTeacher as deletedByTeacher, m.deletedByStudent as deletedByStudent " +
            "from TeacherMessage m where m.classroomId = :classroomId and (m.studentId = :studentId or (m.studentId is null and lower(m.studentName) = lower(:studentName))) " +
            "order by m.createdAt desc")
    List<MessageSummary> findRecentForStudentInClassroom(@Param("classroomId") Long classroomId,
                                                         @Param("studentId") Long studentId,
                                                         @Param("studentName") String studentName,
                                                         Pageable pageable);

    @Query("select m.id as id, m.studentId as studentId, m.studentName as studentName, m.gradeLevel as gradeLevel, " +
            "m.classroomId as classroomId, m.sender as sender, m.messageText as messageText, " +
            "m.attachmentName as attachmentName, m.attachmentMimeType as attachmentMimeType, m.attachmentKind as attachmentKind, " +
            "m.createdAt as createdAt, m.readAt as readAt, m.unsent as unsent, m.unsentAt as unsentAt, " +
            "m.deletedByTeacher as deletedByTeacher, m.deletedByStudent as deletedByStudent " +
            "from TeacherMessage m where m.classroomId = :classroomId and lower(m.studentName) = lower(:studentName) " +
            "order by m.createdAt desc")
    List<MessageSummary> findRecentByStudentNameInClassroom(@Param("classroomId") Long classroomId,
                                                            @Param("studentName") String studentName,
                                                            Pageable pageable);

    @Query("select m.id as id, m.studentId as studentId, m.studentName as studentName, m.gradeLevel as gradeLevel, " +
            "m.classroomId as classroomId, m.sender as sender, m.messageText as messageText, " +
            "m.attachmentName as attachmentName, m.attachmentMimeType as attachmentMimeType, m.attachmentKind as attachmentKind, " +
            "m.createdAt as createdAt, m.readAt as readAt, m.unsent as unsent, m.unsentAt as unsentAt, " +
            "m.deletedByTeacher as deletedByTeacher, m.deletedByStudent as deletedByStudent " +
            "from TeacherMessage m where m.classroomId = :classroomId order by m.createdAt desc")
    List<MessageSummary> findRecentSummariesByClassroomId(@Param("classroomId") Long classroomId, Pageable pageable);

    @Query("select m.id as id, m.studentId as studentId, m.studentName as studentName, m.gradeLevel as gradeLevel, " +
            "m.classroomId as classroomId, m.sender as sender, m.messageText as messageText, " +
            "m.attachmentName as attachmentName, m.attachmentMimeType as attachmentMimeType, m.attachmentKind as attachmentKind, " +
            "m.createdAt as createdAt, m.readAt as readAt, m.unsent as unsent, m.unsentAt as unsentAt, " +
            "m.deletedByTeacher as deletedByTeacher, m.deletedByStudent as deletedByStudent " +
            "from TeacherMessage m where m.classroomId in :classroomIds order by m.createdAt desc")
    List<MessageSummary> findRecentSummariesByClassroomIdIn(@Param("classroomIds") Collection<Long> classroomIds, Pageable pageable);

    List<TeacherMessage> findByStudentIdAndClassroomIdAndSenderOrderByCreatedAtAsc(Long studentId, Long classroomId, String sender);
    List<TeacherMessage> findByStudentNameAndClassroomIdAndSenderOrderByCreatedAtAsc(String studentName, Long classroomId, String sender);
    long deleteByClassroomIdIn(Collection<Long> classroomIds);
}
