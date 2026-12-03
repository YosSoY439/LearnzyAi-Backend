package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import java.util.List;
import java.util.Optional;

public interface UserAccountRepository extends JpaRepository<UserAccount, Long> {
    Optional<UserAccount> findByUsername(String username);

    boolean existsByUsername(String username);

    List<UserAccount> findByRoleOrderByDisplayNameAsc(String role);

    List<UserAccount> findByRoleAndStudentCodeIgnoreCase(String role, String studentCode);

    @Modifying
    @Query("update UserAccount u set u.schoolName = :schoolName")
    int updateAllSchoolName(@Param("schoolName") String schoolName);
}
