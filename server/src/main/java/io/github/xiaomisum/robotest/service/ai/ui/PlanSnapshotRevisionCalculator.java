package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.model.entity.plan.TestPlanModuleSnapshot;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.common.util.JsonUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 计划快照版本计算（详设 3.7）：只对用例结构与真实相关的模块锚点做规范化 JSON 摘要。
 * <p>执行结果列（last_result / last_executor_id / last_executed_at）与环境选择不参与计算；
 * 固定键序 + 固定排序使 SHA-256 与数据库返回顺序无关。</p>
 */
@Component
public class PlanSnapshotRevisionCalculator {

    private static final Comparator<TestPlanNodeSnapshot> NODE_ORDER = Comparator
            .comparing(TestPlanNodeSnapshot::getSortOrder, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(TestPlanNodeSnapshot::getId, Comparator.nullsLast(Comparator.naturalOrder()));
    private static final Comparator<TestPlanModuleSnapshot> MODULE_ORDER = Comparator
            .comparing(TestPlanModuleSnapshot::getSortOrder, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(TestPlanModuleSnapshot::getId, Comparator.nullsLast(Comparator.naturalOrder()));

    /**
     * 模块锚点仅取被用例快照 document_snapshot_id 引用或其祖先；无关模块变更不得使版本失效。
     */
    public String calculate(List<TestPlanNodeSnapshot> nodes, List<TestPlanModuleSnapshot> allModules) {
        List<TestPlanNodeSnapshot> orderedNodes = new ArrayList<>(
                nodes == null ? List.<TestPlanNodeSnapshot>of() : nodes);
        orderedNodes.sort(NODE_ORDER);

        List<TestPlanModuleSnapshot> relatedModules = relatedModules(orderedNodes, allModules);

        List<Object> canonical = new ArrayList<>(orderedNodes.size() + relatedModules.size());
        for (TestPlanNodeSnapshot node : orderedNodes) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", str(node.getId()));
            item.put("type", node.getType());
            item.put("title", node.getTitle());
            item.put("parentId", str(node.getParentId()));
            item.put("sortOrder", node.getSortOrder());
            item.put("documentSnapshotId", str(node.getDocumentSnapshotId()));
            item.put("priority", node.getPriority());
            item.put("isAssociated", node.getIsAssociated());
            canonical.add(item);
        }
        for (TestPlanModuleSnapshot module : relatedModules) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", str(module.getId()));
            item.put("planId", str(module.getPlanId()));
            item.put("originalModuleId", str(module.getOriginalModuleId()));
            item.put("parentId", str(module.getParentId()));
            item.put("name", module.getName());
            item.put("type", module.getType());
            item.put("sortOrder", module.getSortOrder());
            canonical.add(item);
        }
        return "s-" + sha256Hex(JsonUtils.toJsonString(canonical));
    }

    /** 用例文档快照及其全部祖先模块；无关模块不进入版本，也不进入冻结结构。 */
    public List<TestPlanModuleSnapshot> relatedModules(List<TestPlanNodeSnapshot> nodes,
                                                       List<TestPlanModuleSnapshot> allModules) {
        Map<UUID, TestPlanModuleSnapshot> modulesById = new LinkedHashMap<>();
        for (TestPlanModuleSnapshot module : allModules == null
                ? List.<TestPlanModuleSnapshot>of() : allModules) {
            if (module != null && module.getId() != null) {
                modulesById.putIfAbsent(module.getId(), module);
            }
        }
        Set<UUID> relatedIds = new HashSet<>();
        for (TestPlanNodeSnapshot node : nodes == null ? List.<TestPlanNodeSnapshot>of() : nodes) {
            UUID cursor = node.getDocumentSnapshotId();
            Set<UUID> visited = new HashSet<>();
            while (cursor != null && modulesById.containsKey(cursor) && visited.add(cursor)) {
                relatedIds.add(cursor);
                cursor = modulesById.get(cursor).getParentId();
            }
        }
        return modulesById.values().stream()
                .filter(module -> relatedIds.contains(module.getId()))
                .sorted(MODULE_ORDER)
                .toList();
    }

    private static String str(UUID value) {
        return value == null ? null : value.toString();
    }

    private static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                builder.append(Character.forDigit((b >> 4) & 0xF, 16));
                builder.append(Character.forDigit(b & 0xF, 16));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
