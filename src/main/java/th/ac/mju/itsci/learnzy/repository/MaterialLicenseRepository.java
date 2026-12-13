package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.MaterialLicense;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface MaterialLicenseRepository extends JpaRepository<MaterialLicense, Long> {
    List<MaterialLicense> findByLesseeTeacherIdOrderByGrantedAtDesc(Long lesseeTeacherId);
    List<MaterialLicense> findByTargetClassroomIdAndActiveTrueOrderByGrantedAtDesc(Long targetClassroomId);
    List<MaterialLicense> findByListingIdIn(Collection<Long> listingIds);
    List<MaterialLicense> findByListingId(Long listingId);
    Optional<MaterialLicense> findFirstByDocumentIdAndTargetClassroomIdAndActiveTrue(Long documentId, Long targetClassroomId);
    Optional<MaterialLicense> findFirstByListingIdAndTargetClassroomIdAndActiveTrue(Long listingId, Long targetClassroomId);
}
