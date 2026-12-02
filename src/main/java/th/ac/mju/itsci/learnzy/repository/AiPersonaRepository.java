package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.AiPersona;

import java.util.List;
import java.util.Optional;

public interface AiPersonaRepository extends JpaRepository<AiPersona, Long> {
    Optional<AiPersona> findFirstByActiveTrueOrderByIdAsc();
    Optional<AiPersona> findFirstByClassroomIsNullAndActiveTrueOrderByIdAsc();
    List<AiPersona> findByClassroomIdOrderByIdAsc(Long classroomId);
    List<AiPersona> findByClassroomIsNullOrderByIdAsc();
    Optional<AiPersona> findFirstByClassroomIdAndActiveTrueOrderByIdAsc(Long classroomId);
    void deleteByClassroomId(Long classroomId);
}
