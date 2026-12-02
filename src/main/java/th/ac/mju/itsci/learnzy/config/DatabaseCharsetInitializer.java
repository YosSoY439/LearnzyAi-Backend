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
        } catch (Exception ex) {
            System.err.println("Warning: utf8mb4 charset check skipped: " + ex.getMessage());
        }
    }
}
