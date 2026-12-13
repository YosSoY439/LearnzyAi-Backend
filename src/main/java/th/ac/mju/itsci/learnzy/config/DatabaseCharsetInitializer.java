package th.ac.mju.itsci.learnzy.config;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.List;

/**
 * Ensures MySQL tables use utf8mb4 so 4-byte Unicode characters (emojis in AI replies or chat messages)
 * never trigger "Incorrect string value" errors during INSERT/UPDATE.
 */
@Component
public class DatabaseCharsetInitializer {

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    public DatabaseCharsetInitializer(DataSource dataSource, JdbcTemplate jdbcTemplate) {
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ensureUtf8Mb4() {
        try (Connection conn = dataSource.getConnection()) {
            String product = conn.getMetaData().getDatabaseProductName();
            if (product == null || !product.toLowerCase().contains("mysql")) {
                return;
            }
            String dbName = conn.getCatalog();
            if (dbName == null || dbName.isBlank() || !dbName.matches("^[A-Za-z0-9_]+$")) {
                return;
            }
            try {
                jdbcTemplate.execute("ALTER DATABASE `" + dbName + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
            } catch (Exception ignored) { }

            List<String> nonMb4Tables = jdbcTemplate.queryForList(
                    "SELECT DISTINCT TABLE_NAME FROM information_schema.COLUMNS "
                            + "WHERE TABLE_SCHEMA = ? AND CHARACTER_SET_NAME IS NOT NULL AND CHARACTER_SET_NAME <> 'utf8mb4'",
                    String.class,
                    dbName);

            for (String table : nonMb4Tables) {
                if (table == null || !table.matches("^[A-Za-z0-9_]+$")) continue;
                try {
                    jdbcTemplate.execute("ALTER TABLE `" + table + "` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
                    System.out.println("Converted table `" + table + "` to utf8mb4_unicode_ci");
                } catch (Exception ex) {
                    System.err.println("Warning: could not convert table `" + table + "` to utf8mb4: " + ex.getMessage());
                }
            }

            // Drop orphaned strict-mode NOT NULL column left over from removed Parent Premium feature
            Integer hasOrphanPremiumCol = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.COLUMNS "
                            + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = 'daily_quota_usages' AND COLUMN_NAME = 'parent_premium_bonus'",
                    Integer.class,
                    dbName);
            if (hasOrphanPremiumCol != null && hasOrphanPremiumCol > 0) {
                try {
                    jdbcTemplate.execute("ALTER TABLE daily_quota_usages DROP COLUMN parent_premium_bonus");
                    System.out.println("Dropped orphaned column daily_quota_usages.parent_premium_bonus");
                } catch (Exception ex) {
                    try {
                        jdbcTemplate.execute("ALTER TABLE daily_quota_usages MODIFY COLUMN parent_premium_bonus INT NULL DEFAULT 0");
                    } catch (Exception ignored) { }
                    System.err.println("Warning: could not drop daily_quota_usages.parent_premium_bonus: " + ex.getMessage());
                }
            }

            // Backfill NULL values and ensure default 0 for student_goal_items.bonus_solved_count
            Integer hasBonusCol = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.COLUMNS "
                            + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = 'student_goal_items' AND COLUMN_NAME = 'bonus_solved_count'",
                    Integer.class,
                    dbName);
            if (hasBonusCol != null && hasBonusCol > 0) {
                try {
                    jdbcTemplate.execute("UPDATE student_goal_items SET bonus_solved_count = 0 WHERE bonus_solved_count IS NULL");
                    jdbcTemplate.execute("ALTER TABLE student_goal_items MODIFY COLUMN bonus_solved_count INT NOT NULL DEFAULT 0");
                } catch (Exception ex) {
                    System.err.println("Warning: could not normalize student_goal_items.bonus_solved_count: " + ex.getMessage());
                }
            }
        } catch (Exception ex) {
            System.err.println("Warning: utf8mb4 charset check skipped: " + ex.getMessage());
        }
    }
}
