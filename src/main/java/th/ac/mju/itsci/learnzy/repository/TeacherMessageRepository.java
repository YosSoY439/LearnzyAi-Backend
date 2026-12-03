package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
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

    @Modifying
    @Query("update TeacherMessage m set m.readAt = :now where m.classroomId = :classroomId and m.sender = 'TEACHER' " +
            "and m.readAt is null and (m.unsent = false or m.unsent is null) and (m.deletedByStudent = false or m.deletedByStudent is null) " +
            "and (m.studentId = :studentId or (m.studentId is null and lower(m.studentName) = lower(:studentName)))")
    int markTeacherMessagesReadForStudent(@Param("classroomId") Long classroomId,
                                          @Param("studentId") Long studentId,
                                          @Param("studentName") String studentName,
                                          @Param("now") LocalDateTime now);

    @Modifying
    @Query("update TeacherMessage m set m.readAt = :now where m.classroomId = :classroomId and m.sender = 'STUDENT' " +
            "and m.readAt is null and (m.unsent = false or m.unsent is null) and (m.deletedByTeacher = false or m.deletedByTeacher is null) " +
            "and lower(m.studentName) = lower(:studentName)")
    int markStudentMessagesReadForTeacher(@Param("classroomId") Long classroomId,
                                          @Param("studentName") String studentName,
                                          @Param("now") LocalDateTime now);

    @Modifying
    @Query("update TeacherMessage m set m.readAt = :now where m.classroomId = :classroomId and m.sender = 'STUDENT' " +
            "and m.readAt is null and (m.unsent = false or m.unsent is null) and (m.deletedByTeacher = false or m.deletedByTeacher is null) " +
            "and m.studentId = :studentId")
    int markStudentMessagesReadForTeacherByStudentId(@Param("classroomId") Long classroomId,
                                                     @Param("studentId") Long studentId,
                                                     @Param("now") LocalDateTime now);

    @Query("select m.id from TeacherMessage m where m.classroomId = :classroomId and m.sender = 'STUDENT' " +
            "and (m.unsent = false or m.unsent is null) and (m.deletedByTeacher = false or m.deletedByTeacher is null) " +
            "and m.studentId = :studentId order by m.createdAt desc")
    List<Long> findLatestStudentMessageIdsByStudentId(@Param("classroomId") Long classroomId,
                                                      @Param("studentId") Long studentId,
                                                      Pageable pageable);

    @Query("select m.id from TeacherMessage m where m.classroomId = :classroomId and m.sender = 'STUDENT' " +
            "and (m.unsent = false or m.unsent is null) and (m.deletedByTeacher = false or m.deletedByTeacher is null) " +
            "and lower(m.studentName) = lower(:studentName) order by m.createdAt desc")
    List<Long> findLatestStudentMessageIds(@Param("classroomId") Long classroomId,
                                           @Param("studentName") String studentName,
                                           Pageable pageable);

    @Query("select m.id from TeacherMessage m where m.classroomId = :classroomId and m.sender = 'TEACHER' " +
            "and (m.unsent = false or m.unsent is null) and (m.deletedByStudent = false or m.deletedByStudent is null) " +
            "and (m.studentId = :studentId or (m.studentId is null and lower(m.studentName) = lower(:studentName))) " +
            "order by m.createdAt desc")
    List<Long> findLatestTeacherMessageIdsForStudent(@Param("classroomId") Long classroomId,
                                                     @Param("studentId") Long studentId,
                                                     @Param("studentName") String studentName,
                                                     Pageable pageable);

    @Modifying
    @Query("update TeacherMessage m set m.readAt = null where m.id = :id")
    int markMessageUnreadById(@Param("id") Long id);

    long deleteByClassroomIdIn(Collection<Long> classroomIds);
}
