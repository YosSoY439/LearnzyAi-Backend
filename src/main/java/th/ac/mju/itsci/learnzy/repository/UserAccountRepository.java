package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import java.util.List;
import java.util.Optional;

public interface UserAccountRepository extends JpaRepository<UserAccount, Long> {
    Optional<UserAccount> findByUsername(String username);

    boolean existsByUsername(String username);

    List<UserAccount> findByRoleOrderByDisplayNameAsc(String role);

    List<UserAccount> findByRoleAndSchoolNameIgnoreCaseOrderByDisplayNameAsc(String role, String schoolName);

    List<UserAccount> findBySchoolNameIgnoreCase(String schoolName);

    List<UserAccount> findByRoleAndStudentCodeIgnoreCase(String role, String studentCode);
}
