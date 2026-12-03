package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import java.util.List;
import java.util.Optional;

public interface ClassroomRepository extends JpaRepository<Classroom, Long> {
    Optional<Classroom> findFirstByOrderByIdAsc();
    Optional<Classroom> findByJoinCodeIgnoreCase(String joinCode);
    boolean existsByJoinCodeIgnoreCase(String joinCode);
    List<Classroom> findByOwnerTeacherIdOrderByIdAsc(Long ownerTeacherId);
    List<Classroom> findBySchoolNameIgnoreCaseOrderByIdAsc(String schoolName);
    List<Classroom> findByLockedFalseOrderByIdAsc();
    long countByOwnerTeacherId(Long ownerTeacherId);
}
