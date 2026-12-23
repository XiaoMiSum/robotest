package io.github.xiaomisum.robotest.db;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 双路径迁移守卫：版本化脚本的正向语句必须逐条出现在全量基线中，
 * 防止新库 schema.sql 与存量库 upgrade 脚本演进出两套目标结构。
 * <p>后续迁移显式 DROP 的旧对象（如废弃的实例表与运行中唯一索引）不再属于最终基线，
 * 按新迁移的 DROP 清单从正向语句中剔除后比对。
 */
class AiUiMigrationConsistencyTest {

    private static final String SCHEMA = "db/schema.sql";
    private static final String MIGRATION = "db/migration/V20261127000000__ai_ui_testing.sql";
    private static final String NEW_MIGRATION = "db/migration/V20261222000000__ai_runner_job.sql";
    private static final List<String> NEW_TABLES = List.of(
            "ft_environment", "ft_preset_actions", "ui_action_log");
    private static final Pattern CREATE_TABLE = Pattern.compile(
            "CREATE TABLE (\\w+)\\s*\\((.*?)\\n\\);", Pattern.DOTALL);
    private static final Pattern DROP_OBJECT = Pattern.compile(
            "DROP (?:INDEX|TABLE) IF EXISTS (\\w+);");

    @Test
    void forwardMigrationStatementsArePresentInFullBaseline() throws IOException {
        String schema = load(SCHEMA);
        List<String> baselineStatements = statements(schema);
        Set<String> dropped = droppedObjects(load(NEW_MIGRATION));
        for (String statement : statements(forwardSql(load(MIGRATION)))) {
            if (referencesDropped(statement, dropped)) {
                continue;
            }
            assertTrue(baselineStatements.contains(statement), "schema.sql 缺少迁移正向语句：" + statement);
        }
        assertTrue(schema.contains("'最新执行结果：pass/fail/block/untested/skipped'"));
        assertTrue(schema.contains("'执行结果：pass/fail/block/untested/skipped'"));
    }

    @Test
    void rollbackNotesRestoreStructureWithoutTouchingLegacyEnvironmentText() throws IOException {
        String migration = load(MIGRATION);
        int rollbackAt = migration.indexOf("-- 回滚说明");
        assertTrue(rollbackAt > 0, "迁移脚本缺少回滚说明");
        String rollback = migration.substring(rollbackAt);
        for (String table : NEW_TABLES) {
            assertTrue(rollback.contains("DROP TABLE " + table + ";"), "回滚说明缺少 DROP TABLE " + table);
        }
        assertTrue(rollback.contains("DROP INDEX uk_ai_task_ui_running_plan;"));
        assertTrue(rollback.contains("ALTER TABLE ai_task DROP COLUMN abort_meta;"));
        assertTrue(rollback.contains("DROP INDEX idx_ft_plan_environment_id;"));
        assertTrue(rollback.contains("ALTER TABLE ft_plan DROP COLUMN environment_id;"));
        assertTrue(rollback.contains("ALTER TABLE ft_plan_execution_record DROP COLUMN source;"));
        assertTrue(rollback.contains("ft_plan.environment 历史列不删不改"), "回滚必须保留历史环境文本列");
        assertFalse(rollback.contains("DROP COLUMN environment;"));
    }

    @Test
    void newTablesMeetCommonFieldAndNoForeignKeyRules() throws IOException {
        String schema = load(SCHEMA);
        Matcher matcher = CREATE_TABLE.matcher(schema);
        int matched = 0;
        while (matcher.find()) {
            if (!NEW_TABLES.contains(matcher.group(1))) {
                continue;
            }
            matched++;
            String body = matcher.group(2);
            for (String column : List.of("id", "created_at", "updated_at", "is_deleted")) {
                assertTrue(body.contains(column + " "), matcher.group(1) + " 缺少公共字段 " + column);
            }
            assertFalse(body.toUpperCase().contains("FOREIGN KEY"), matcher.group(1) + " 禁止物理外键");
        }
        assertTrue(matched == NEW_TABLES.size(), "新表数量与详细设计不一致：" + matched);
    }

    private String forwardSql(String migration) {
        int rollbackAt = migration.indexOf("-- 回滚说明");
        assertTrue(rollbackAt > 0, "迁移脚本缺少回滚说明");
        return migration.substring(0, rollbackAt);
    }

    /** 新迁移显式 DROP 的旧对象名单（索引 + 表）：不再属于最终基线。 */
    private Set<String> droppedObjects(String migration) {
        Set<String> names = new LinkedHashSet<>();
        Matcher matcher = DROP_OBJECT.matcher(forwardSql(migration));
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return names;
    }

    private boolean referencesDropped(String statement, Set<String> dropped) {
        for (String name : dropped) {
            if (Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(statement).find()) {
                return true;
            }
        }
        return false;
    }

    /** 按分号切分并压缩空白，避免 SQL 换行差异造成误报 */
    private List<String> statements(String sql) {
        return java.util.Arrays.stream(sql.split(";"))
                .map(statement -> statement.lines()
                        .filter(line -> !line.stripLeading().startsWith("--"))
                        .reduce("", (a, b) -> a + " " + b.strip()))
                .map(String::trim)
                .filter(statement -> !statement.isEmpty())
                .toList();
    }

    private String load(String resource) throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "classpath 未找到 " + resource);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
