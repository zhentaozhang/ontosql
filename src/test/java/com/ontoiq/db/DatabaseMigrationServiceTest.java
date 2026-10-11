package com.ontoiq.db;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DisplayName("数据库自动化迁移服务单元测试")
class DatabaseMigrationServiceTest {

    @Test
    @DisplayName("语义化版本号排序逻辑准确（1.0 < 1.1 < 1.2 < 1.10）")
    void testComparableVersionOrdering() {
        List<String> versions = new ArrayList<>(List.of("1.10", "1.2", "1.0", "1.1", "2.0"));
        versions.sort((a, b) -> new DatabaseMigrationService.ComparableVersion(a)
                .compareTo(new DatabaseMigrationService.ComparableVersion(b)));

        assertEquals(List.of("1.0", "1.1", "1.2", "1.10", "2.0"), versions);
    }


    private void setupMockHistory(JdbcTemplate mockJdbc) {
        java.util.Map<String, String> applied = new java.util.concurrent.ConcurrentHashMap<>();
        doAnswer(inv -> {
            Object[] args = inv.getArguments();
            if (args.length >= 6) {
                String v = String.valueOf(args[2]);
                String cs = String.valueOf(args[5]);
                applied.put(v, cs);
            }
            return 1;
        }).when(mockJdbc).update(contains("INSERT INTO schema_version_history"), any(), any(), any(), any(), any());

        when(mockJdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class), any()))
                .thenAnswer(inv -> {
                    Object arg2 = inv.getArgument(2);
                    String v;
                    if (arg2 instanceof Object[] arr && arr.length > 0) {
                        v = String.valueOf(arr[0]);
                    } else {
                        v = String.valueOf(arg2);
                    }
                    String cs = applied.get(v);
                    return cs == null ? List.of() : List.of(cs);
                });
    }

    @Test
    @DisplayName("既有数据库且无迁移历史时，自动执行 Baseline 接管，防止清空数据")
    void whenExistingDatabaseWithoutHistory_baselineTakesOver() throws Exception {
        DataSource mockDs = mock(DataSource.class);
        JdbcTemplate mockJdbc = mock(JdbcTemplate.class);
        java.sql.Connection mockConn = mock(java.sql.Connection.class);
        java.sql.DatabaseMetaData mockMeta = mock(java.sql.DatabaseMetaData.class);
        java.sql.ResultSet mockRs = mock(java.sql.ResultSet.class);

        when(mockDs.getConnection()).thenReturn(mockConn);
        when(mockConn.getMetaData()).thenReturn(mockMeta);
        when(mockConn.getCatalog()).thenReturn("ontoiq");
        when(mockMeta.getTables(any(), any(), any(), any())).thenReturn(mockRs);
        when(mockRs.next()).thenReturn(true, false); // 模拟存在一张既有表
        when(mockRs.getString("TABLE_NAME")).thenReturn("ont_class");

        when(mockJdbc.queryForObject(contains("COUNT(*)"), eq(Integer.class))).thenReturn(0);
        setupMockHistory(mockJdbc);

        DatabaseMigrationService service = new DatabaseMigrationService(mockDs, mockJdbc);
        service.setBaselineOnExisting(true);
        service.setBaselineVersion("1.3");

        // 执行 migrate
        DatabaseMigrationService.MigrationSummary summary = service.migrate();

        // 验证执行了基线标记写入（type = 'BASELINE'）
        verify(mockJdbc, atLeastOnce()).update(argThat((String sql) -> sql.contains("BASELINE")), any(), any(), any(), any(), any());
        // 验证所有既有脚本均被跳过，没有执行物理 SQL
        assertEquals(summary.totalDiscovered, summary.skippedCount, "所有 1.3 及之前的脚本都应被基线跳过");
        assertEquals(0, summary.appliedCount, "既有库被接管时不应执行任何初始脚本");
    }

    @Test
    @DisplayName("即使既有库仅存在单个非本体业务表（如 fact_diagnosis），仍能触发 Baseline 接管保护")
    void legacyDatabaseWithSingleArbitraryTable_triggersBaseline() throws Exception {
        DataSource mockDs = mock(DataSource.class);
        JdbcTemplate mockJdbc = mock(JdbcTemplate.class);
        java.sql.Connection mockConn = mock(java.sql.Connection.class);
        java.sql.DatabaseMetaData mockMeta = mock(java.sql.DatabaseMetaData.class);
        java.sql.ResultSet mockRs = mock(java.sql.ResultSet.class);

        when(mockDs.getConnection()).thenReturn(mockConn);
        when(mockConn.getMetaData()).thenReturn(mockMeta);
        when(mockMeta.getTables(any(), any(), any(), any())).thenReturn(mockRs);
        when(mockRs.next()).thenReturn(true, false);
        when(mockRs.getString("TABLE_NAME")).thenReturn("fact_diagnosis");

        when(mockJdbc.queryForObject(contains("COUNT(*)"), eq(Integer.class))).thenReturn(0);
        setupMockHistory(mockJdbc);

        DatabaseMigrationService service = new DatabaseMigrationService(mockDs, mockJdbc);
        service.setBaselineOnExisting(true);
        service.setBaselineVersion("1.3");

        DatabaseMigrationService.MigrationSummary summary = service.migrate();
        assertEquals(summary.totalDiscovered, summary.skippedCount);
        assertEquals(0, summary.appliedCount);
    }

    @Test
    @DisplayName("配置独立迁移数据源时，优先使用独立迁移数据源执行操作")
    void customMigrationDataSource_isUsedWhenConfigured() throws Exception {
        DataSource appDs = mock(DataSource.class);
        JdbcTemplate appJdbc = mock(JdbcTemplate.class);

        DataSource migDs = mock(DataSource.class);
        java.sql.Connection migConn = mock(java.sql.Connection.class);
        java.sql.DatabaseMetaData migMeta = mock(java.sql.DatabaseMetaData.class);
        java.sql.ResultSet migRs = mock(java.sql.ResultSet.class);

        when(migDs.getConnection()).thenReturn(migConn);
        when(migConn.getMetaData()).thenReturn(migMeta);
        when(migMeta.getTables(any(), any(), any(), any())).thenReturn(migRs);
        when(migRs.next()).thenReturn(false); // 空库

        DatabaseMigrationService service = new DatabaseMigrationService(appDs, appJdbc);
        service.setMigrationDataSource(migDs);

        assertSame(migDs, service.getEffectiveDataSource());
        assertNotNull(service.getEffectiveJdbcTemplate());
        // 验证没有调用 appDs.getConnection()
        verify(appDs, never()).getConnection();
    }
}

