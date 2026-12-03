package th.ac.mju.itsci.learnzy.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import java.util.List;
import java.util.Optional;

public interface UserAccountRepository extends JpaRepository<UserAccount, Long> {
    // Projection omits LONGTEXT avatarData (up to 450KB/user) so school-wide roster/user lists stay fast and light on 512MB JVM.
    interface UserBasicView {
        Long getId();
        String getUsername();
        String getDisplayName();
        String getSchoolName();
        String getStudentCode();
        String getGradeLevel();
        String getInterests();
        boolean isPasswordless();
    }

    @Query("select u.id as id, u.username as username, u.displayName as displayName, u.schoolName as schoolName, " +
            "u.studentCode as studentCode, u.gradeLevel as gradeLevel, u.interests as interests, u.passwordless as passwordless " +
            "from UserAccount u where u.role = :role order by u.displayName asc")
    List<UserBasicView> findBasicByRoleOrderByDisplayNameAsc(@Param("role") String role);

    Optional<UserAccount> findByUsername(String username);

    boolean existsByUsername(String username);

    List<UserAccount> findByRoleOrderByDisplayNameAsc(String role);

    List<UserAccount> findByRoleAndStudentCodeIgnoreCase(String role, String studentCode);

    @Modifying
    @Query("update UserAccount u set u.schoolName = :schoolName")
    int updateAllSchoolName(@Param("schoolName") String schoolName);
}
