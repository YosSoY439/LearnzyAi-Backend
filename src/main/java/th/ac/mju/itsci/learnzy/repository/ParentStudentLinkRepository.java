package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.ParentStudentLink;

import java.util.List;
import java.util.Optional;

public interface ParentStudentLinkRepository extends JpaRepository<ParentStudentLink, Long> {
    Optional<ParentStudentLink> findByInviteCodeIgnoreCase(String inviteCode);

    List<ParentStudentLink> findByStudentIdOrderByCreatedAtDesc(Long studentId);

    List<ParentStudentLink> findByParentUserIdAndPdpaConsentAcceptedTrueOrderByLinkedAtDesc(Long parentUserId);

    Optional<ParentStudentLink> findFirstByStudentIdAndParentUserIdAndPdpaConsentAcceptedTrue(
            Long studentId, Long parentUserId);

    boolean existsByInviteCodeIgnoreCase(String inviteCode);
}
