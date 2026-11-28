package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanModuleSnapshot;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 快照版本只覆盖用例结构与实际相关的模块祖先（详设 3.7）。 */
class PlanSnapshotRevisionCalculatorTest {

    private final PlanSnapshotRevisionCalculator calculator = new PlanSnapshotRevisionCalculator();

    @Test
    void resultColumns_and_environmentChoice_doNotChangeRevision() {
        UUID planId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        TestPlanNodeSnapshot node = node(planId, documentId, "CASE-1", 1);
        TestPlanModuleSnapshot document = module(planId, documentId, null, "document", 1);

        String first = calculator.calculate(List.of(node), List.of(document));
        node.setLastResult("pass");
        node.setLastExecutedAt(java.time.LocalDateTime.now());
        String second = calculator.calculate(List.of(node), List.of(document));

        assertEquals(first, second);
        assertTrue(first.startsWith("s-"));
    }

    @Test
    void inputOrderDoesNotChangeRevision() {
        UUID planId = UUID.randomUUID();
        UUID docA = UUID.randomUUID();
        UUID docB = UUID.randomUUID();
        List<TestPlanNodeSnapshot> nodes = List.of(
                node(planId, docA, "B", 2), node(planId, docB, "A", 1));
        List<TestPlanModuleSnapshot> modules = List.of(
                module(planId, docA, null, "document", 2),
                module(planId, docB, null, "document", 1));

        assertEquals(
                calculator.calculate(nodes, modules),
                calculator.calculate(new ArrayList<>(nodes.reversed()), new ArrayList<>(modules.reversed())));
    }

    @Test
    void unrelatedModuleDoesNotChangeRevision() {
        UUID planId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        TestPlanNodeSnapshot node = node(planId, documentId, "CASE", 1);
        List<TestPlanModuleSnapshot> modules = List.of(module(planId, documentId, null, "document", 1));

        String before = calculator.calculate(List.of(node), modules);
        List<TestPlanModuleSnapshot> withUnrelated = new ArrayList<>(modules);
        withUnrelated.add(module(planId, UUID.randomUUID(), null, "document", 9));

        assertEquals(before, calculator.calculate(List.of(node), withUnrelated));
    }

    @Test
    void realAncestorChainChangesRevision_and_isFrozen() {
        UUID planId = UUID.randomUUID();
        UUID rootId = UUID.randomUUID();
        UUID directoryId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        TestPlanNodeSnapshot node = node(planId, documentId, "CASE", 1);
        List<TestPlanModuleSnapshot> chain = List.of(
                module(planId, rootId, null, "directory", 1),
                module(planId, directoryId, rootId, "directory", 2),
                module(planId, documentId, directoryId, "document", 3));

        String before = calculator.calculate(List.of(node), chain);
        List<TestPlanModuleSnapshot> changed = chain.stream().map(module -> {
            if (module.getId().equals(directoryId)) {
                module.setName("renamed");
            }
            return module;
        }).toList();

        assertFalse(before.equals(calculator.calculate(List.of(node), changed)));
        assertEquals(3, calculator.relatedModules(List.of(node), chain).size());
    }

    private static TestPlanNodeSnapshot node(UUID planId, UUID documentId, String title, int sortOrder) {
        TestPlanNodeSnapshot node = new TestPlanNodeSnapshot();
        node.setId(UUID.randomUUID());
        node.setPlanId(planId);
        node.setDocumentSnapshotId(documentId);
        node.setType(Constants.NodeType.CASE);
        node.setTitle(title);
        node.setSortOrder(sortOrder);
        node.setIsAssociated(true);
        return node;
    }

    private static TestPlanModuleSnapshot module(UUID planId, UUID id, UUID parentId,
                                                  String type, int sortOrder) {
        TestPlanModuleSnapshot module = new TestPlanModuleSnapshot();
        module.setId(id);
        module.setPlanId(planId);
        module.setParentId(parentId);
        module.setOriginalModuleId(UUID.randomUUID());
        module.setType(type);
        module.setName(type + "-" + sortOrder);
        module.setSortOrder(sortOrder);
        return module;
    }
}
