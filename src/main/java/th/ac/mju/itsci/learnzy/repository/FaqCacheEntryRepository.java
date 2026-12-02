package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.FaqCacheEntry;
import java.util.Optional;

public interface FaqCacheEntryRepository extends JpaRepository<FaqCacheEntry, Long> {
    Optional<FaqCacheEntry> findFirstByClassroomIdAndPersonaKeyAndQuestionHash(
            Long classroomId, String personaKey, String questionHash);

    void deleteByClassroomId(Long classroomId);
}
