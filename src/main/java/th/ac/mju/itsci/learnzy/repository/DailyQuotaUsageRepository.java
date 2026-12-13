package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.DailyQuotaUsage;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface DailyQuotaUsageRepository extends JpaRepository<DailyQuotaUsage, Long> {
    Optional<DailyQuotaUsage> findFirstByUsageDateAndClassroomIdAndStudentId(
            LocalDate usageDate, Long classroomId, Long studentId);

    List<DailyQuotaUsage> findByUsageDateAndClassroomId(LocalDate usageDate, Long classroomId);

    long deleteByClassroomIdIn(Collection<Long> classroomIds);
}
