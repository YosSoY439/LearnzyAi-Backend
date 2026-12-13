package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.SharedMaterialListing;

import java.util.List;
import java.util.Optional;

public interface SharedMaterialListingRepository extends JpaRepository<SharedMaterialListing, Long> {
    List<SharedMaterialListing> findByActiveTrueOrderByCreatedAtDesc();
    List<SharedMaterialListing> findByOwnerTeacherIdOrderByCreatedAtDesc(Long ownerTeacherId);
    Optional<SharedMaterialListing> findFirstByDocumentIdAndActiveTrue(Long documentId);
    List<SharedMaterialListing> findByDocumentId(Long documentId);
}
