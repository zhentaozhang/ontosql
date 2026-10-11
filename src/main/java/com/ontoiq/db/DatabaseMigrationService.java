package com.ontoiq.db;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 生产级数据库版本化迁移服务（Flyway 兼容规范）：
 * 1. 启动时扫描 classpath:db/migration/V*__*.sql 迁移脚本；
 * 2. 具备既有数据库 Baseline 接管保护：若接入已有表且无历史记录，自动基线标记，防止 DROP/TRUNCATE 冲毁数据；
 * 3. 基于 schema_version_history 表追踪迁移历史、耗时与执行状态；
 * 4. 校验历史脚本 SHA-256 校验和（防篡改）；
 * 5. 严格按版本号递增执行新迁移。
 */
@Service
public class DatabaseMigrationService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DatabaseMigrationService.class);
    private static final Pattern VERSION_PATTERN = Pattern.compile("^V([0-9_]+)__(.+)\\.sql$");

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    @Value("${ontoiq.migration.enabled:true}")
    private boolean migrationEnabled;

    @Value("${ontoiq.migration.baseline-on-existing:true}")
    private boolean baselineOnExisting = true;

    @Value("${ontoiq.migration.baseline-version:1.3}")
    private String baselineVersion = "1.3";

    @Value("${ontoiq.migration.url:}")
    private String migrationUrl;

    @Value("${ontoiq.migration.username:}")
    private String migrationUsername;

    @Value("${ontoiq.migration.password:}")
    private String migrationPassword;

    private DataSource migrationDataSource;
    private JdbcTemplate migrationJdbcTemplate;

    public DatabaseMigrationService(DataSource dataSource, JdbcTemplate jdbcTemplate) {
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
    }

    void setBaselineOnExisting(boolean baselineOnExisting) {
        this.baselineOnExisting = baselineOnExisting;
    }

    void setBaselineVersion(String baselineVersion) {
        this.baselineVersion = baselineVersion;
    }

    public void setMigrationDataSource(DataSource migrationDataSource) {
        this.migrationDataSource = migrationDataSource;
        this.migrationJdbcTemplate = migrationDataSource != null ? new JdbcTemplate(migrationDataSource) : null;
    }

    public synchronized DataSource getEffectiveDataSource() {
        if (this.migrationDataSource != null) {
            return this.migrationDataSource;
        }
        if (migrationUrl != null && !migrationUrl.trim().isEmpty()) {
            com.zaxxer.hikari.HikariDataSource ds = new com.zaxxer.hikari.HikariDataSource();
            ds.setJdbcUrl(migrationUrl.trim());
            if (migrationUsername != null && !migrationUsername.trim().isEmpty()) {
                ds.setUsername(migrationUsername.trim());
            }
            if (migrationPassword != null && !migrationPassword.trim().isEmpty()) {
                ds.setPassword(migrationPassword.trim());
            }
            ds.setPoolName("OntoIQ-Migration-Pool");
            ds.setMaximumPoolSize(2);
            this.migrationDataSource = ds;
            this.migrationJdbcTemplate = new JdbcTemplate(ds);
            return ds;
        }
        return this.dataSource;
    }

    public synchronized JdbcTemplate getEffectiveJdbcTemplate() {
        if (this.migrationJdbcTemplate != null) {
            return this.migrationJdbcTemplate;
        }
        if (migrationUrl != null && !migrationUrl.trim().isEmpty()) {
            getEffectiveDataSource();
            return this.migrationJdbcTemplate;
        }
        return this.jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!migrationEnabled) {
            log.info("数据库自动化迁移已根据配置跳过 (ontoiq.migration.enabled=false)");
            return;
        }
        try (Connection conn = getEffectiveDataSource().getConnection()) {
            migrate();
        } catch (SQLException e) {
            log.warn("无法连接数据库，跳过启动期数据库迁移: {}", e.getMessage());
        }
    }

    /**
     * 执行全量迁移流程
     */
    public synchronized MigrationSummary migrate() {
        initHistoryTable();
        List<MigrationScript> scripts = discoverScripts();
        baselineIfExistingDatabase(scripts);
        int appliedCount = 0;
        int skippedCount = 0;

        for (int rank = 0; rank < scripts.size(); rank++) {
            MigrationScript script = scripts.get(rank);
            String existingChecksum = findAppliedChecksum(script.version);

            if (existingChecksum != null) {
                if (!existingChecksum.equalsIgnoreCase(script.checksum)) {
                    throw new IllegalStateException(String.format(
                            "数据库迁移脚本校验和被篡改！版本: %s, 历史: %s, 当前: %s, 文件: %s",
                            script.version, existingChecksum, script.checksum, script.filename));
                }
                skippedCount++;
            } else {
                long start = System.currentTimeMillis();
                log.info("正在执行数据库迁移: {} ({})", script.version, script.description);
                executeScript(script.resource);
                long elapsed = System.currentTimeMillis() - start;

                recordMigration(rank + 1, script, (int) elapsed);
                appliedCount++;
                log.info("数据库迁移成功: {}，耗时 {} ms", script.version, elapsed);
            }
        }

        log.info("数据库版本迁移检查完成：新执行 {} 个，已存在 {} 个", appliedCount, skippedCount);
        return new MigrationSummary(appliedCount, skippedCount, scripts.size());
    }

    private void initHistoryTable() {
        getEffectiveJdbcTemplate().execute("""
            CREATE TABLE IF NOT EXISTS schema_version_history (
                installed_rank INT NOT NULL,
                version VARCHAR(50) NOT NULL,
                description VARCHAR(200) NOT NULL,
                type VARCHAR(20) NOT NULL,
                script VARCHAR(1000) NOT NULL,
                checksum VARCHAR(64) NOT NULL,
                installed_by VARCHAR(100) NOT NULL,
                installed_on TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
                execution_time INT NOT NULL,
                success BOOLEAN NOT NULL,
                PRIMARY KEY (version)
            ) ENGINE=InnoDB COMMENT='数据库架构版本迁移历史'
        """);
    }

    private String findAppliedChecksum(String version) {
        List<String> list = getEffectiveJdbcTemplate().query(
                "SELECT checksum FROM schema_version_history WHERE version = ?",
                (rs, rowNum) -> rs.getString("checksum"),
                version);
        return list.isEmpty() ? null : list.get(0);
    }

    private void recordMigration(int rank, MigrationScript script, int executionTime) {
        getEffectiveJdbcTemplate().update("""
            INSERT INTO schema_version_history
            (installed_rank, version, description, type, script, checksum, installed_by, execution_time, success)
            VALUES (?, ?, ?, 'SQL', ?, ?, 'ontoiq-migrator', ?, 1)
        """, rank, script.version, script.description, script.filename, script.checksum, executionTime);
    }

    private void baselineIfExistingDatabase(List<MigrationScript> scripts) {
        if (!baselineOnExisting) {
            return;
        }
        try {
            Integer count = getEffectiveJdbcTemplate().queryForObject("SELECT COUNT(*) FROM schema_version_history", Integer.class);
            if (count != null && count > 0) {
                return;
            }
        } catch (Exception e) {
            log.warn("检查 schema_version_history 迁移记录失败: {}", e.getMessage());
            return;
        }

        if (!checkExistingDatabaseTables()) {
            return;
        }

        log.warn("【安全保护】检测到目标数据库已存在既有业务/本体数据表（非全新空库），但 schema_version_history 尚无迁移版本记录！"
                + "自动执行 Baseline 接管（标记基线版本至 {}），跳过破坏性初始化脚本（如 DROP TABLE/TRUNCATE），确保生产数据安全！", baselineVersion);

        ComparableVersion targetBaseline = new ComparableVersion(baselineVersion);
        for (int rank = 0; rank < scripts.size(); rank++) {
            MigrationScript script = scripts.get(rank);
            if (new ComparableVersion(script.version).compareTo(targetBaseline) <= 0) {
                recordBaseline(rank + 1, script);
                log.info("已将既有版本标记为基线跳过: {} ({})", script.version, script.description);
            }
        }
    }

    protected boolean checkExistingDatabaseTables() {
        try (Connection conn = getEffectiveDataSource().getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            String catalog = conn.getCatalog();
            String schema = conn.getSchema();
            try (ResultSet rs = meta.getTables(catalog, schema, "%", new String[]{"TABLE"})) {
                while (rs.next()) {
                    String tableName = rs.getString("TABLE_NAME");
                    if (tableName != null && !tableName.equalsIgnoreCase("schema_version_history")) {
                        log.info("检测到既有用户数据表: {}", tableName);
                        return true;
                    }
                }
            }
            return false;
        } catch (Exception e) {
            log.warn("检测既有数据库表状态异常: {}", e.getMessage());
            return false;
        }
    }

    private void recordBaseline(int rank, MigrationScript script) {
        getEffectiveJdbcTemplate().update("""
            INSERT INTO schema_version_history
            (installed_rank, version, description, type, script, checksum, installed_by, execution_time, success)
            VALUES (?, ?, ?, 'BASELINE', ?, ?, 'ontoiq-baseline', 0, 1)
        """, rank, script.version, script.description, script.filename, script.checksum);
    }

    private void executeScript(Resource resource) {
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator();
        populator.setSqlScriptEncoding(StandardCharsets.UTF_8.name());
        populator.setContinueOnError(false);
        populator.setIgnoreFailedDrops(true);
        populator.addScript(resource);
        populator.execute(getEffectiveDataSource());
    }

    private List<MigrationScript> discoverScripts() {
        try {
            PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
            Resource[] resources = resolver.getResources("classpath:db/migration/V*__*.sql");
            List<MigrationScript> list = new ArrayList<>();

            for (Resource res : resources) {
                String filename = res.getFilename();
                if (filename == null) continue;
                Matcher m = VERSION_PATTERN.matcher(filename);
                if (m.matches()) {
                    String version = m.group(1).replace('_', '.');
                    String description = m.group(2).replace('_', ' ');
                    String checksum = calculateChecksum(res);
                    list.add(new MigrationScript(version, description, filename, checksum, res));
                }
            }

            list.sort(Comparator.comparing(s -> new ComparableVersion(s.version)));
            return list;
        } catch (Exception e) {
            throw new IllegalStateException("扫描数据库迁移脚本失败", e);
        }
    }

    private String calculateChecksum(Resource res) {
        try (InputStream in = res.getInputStream()) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                digest.update(buf, 0, n);
            }
            byte[] hash = digest.digest();
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("计算脚本校验和失败: " + res.getFilename(), e);
        }
    }

    public static class MigrationSummary {
        public final int appliedCount;
        public final int skippedCount;
        public final int totalDiscovered;

        public MigrationSummary(int appliedCount, int skippedCount, int totalDiscovered) {
            this.appliedCount = appliedCount;
            this.skippedCount = skippedCount;
            this.totalDiscovered = totalDiscovered;
        }
    }

    private static class MigrationScript {
        final String version;
        final String description;
        final String filename;
        final String checksum;
        final Resource resource;

        MigrationScript(String version, String description, String filename, String checksum, Resource resource) {
            this.version = version;
            this.description = description;
            this.filename = filename;
            this.checksum = checksum;
            this.resource = resource;
        }
    }

    /**
     * 语义化版本号比较器（如 1.0 < 1.1 < 1.2 < 1.10）
     */
    static class ComparableVersion implements Comparable<ComparableVersion> {
        final int[] parts;

        ComparableVersion(String v) {
            String[] tokens = v.split("\\.");
            this.parts = new int[tokens.length];
            for (int i = 0; i < tokens.length; i++) {
                try {
                    this.parts[i] = Integer.parseInt(tokens[i]);
                } catch (NumberFormatException e) {
                    this.parts[i] = 0;
                }
            }
        }

        @Override
        public int compareTo(ComparableVersion o) {
            int len = Math.max(this.parts.length, o.parts.length);
            for (int i = 0; i < len; i++) {
                int a = i < this.parts.length ? this.parts[i] : 0;
                int b = i < o.parts.length ? o.parts[i] : 0;
                if (a != b) {
                    return Integer.compare(a, b);
                }
            }
            return 0;
        }
    }
}
