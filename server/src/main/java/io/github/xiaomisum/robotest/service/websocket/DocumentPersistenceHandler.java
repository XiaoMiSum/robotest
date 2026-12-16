package io.github.xiaomisum.robotest.service.websocket;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.request.tcase.DocumentAddNodeReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.tcase.DocumentDeleteNodeReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.tcase.DocumentMoveNodeReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.tcase.DocumentUpdateAttrsReqDTO;
import io.github.xiaomisum.robotest.model.entity.requirement.Requirement;
import io.github.xiaomisum.robotest.model.entity.tcase.TestCaseDocument;
import io.github.xiaomisum.robotest.model.entity.tcase.TestCaseNode;
import io.github.xiaomisum.robotest.repository.requirement.RequirementMapper;
import io.github.xiaomisum.robotest.repository.tcase.TestCaseDocumentMapper;
import io.github.xiaomisum.robotest.repository.tcase.TestCaseNodeMapper;
import io.github.xiaomisum.robotest.service.ai.vector.VectorIndexWriter;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.JsonNode;
import xyz.migoo.framework.common.util.JsonUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
@SuppressWarnings("all")
public class DocumentPersistenceHandler {

    private static final Logger log = LoggerFactory.getLogger(DocumentPersistenceHandler.class);

    /**
     * WS 会话属性中用户 ID 的 key，由框架 {@code WebSocketAuthInterceptor} 握手时写入。
     * persist 为 @Async，SecurityContext 不会随线程池传递，故从会话属性取当前用户。
     */
    private static final String ATTR_USER_ID = "USER_ID";

    private static final String ERROR_CODE_PERMISSION_DENIED = "PERMISSION_DENIED";
    private static final String ERROR_CODE_REQUIREMENT_NOT_FOUND =
            String.valueOf(ErrorCodeConstants.REQUIREMENT_NOT_FOUND.code());

    @Resource
    private TestCaseNodeMapper testCaseNodeMapper;
    @Resource
    private TestCaseDocumentMapper testCaseDocumentMapper;
    @Resource
    private RequirementMapper requirementMapper;
    @Resource
    private ProjectAccessGuard projectAccessGuard;
    /** 向量索引（WP-4.5）：WS 内容类变更提交后重嵌（详设 4.4） */
    @Resource
    private VectorIndexWriter vectorIndexWriter;

    @Async
    @Transactional(rollbackFor = Exception.class)
    public void persist(UUID docId, String message, WebSocketSession session) {
        // 内容类变更待重嵌标记（详设 4.4）：重嵌在事务提交后独立执行，失败只记日志，
        // 不回滚已落库的节点帧（否则用例与需求关联会随向量底座故障一起丢失）；
        // 权限拒绝与解析失败走原有 catch 分支，标记未置位自然跳过
        boolean contentChanged = false;
        UUID operatorId = null;
        try {
            JsonNode root = JsonUtils.toJSON(message);
            String type = root.path("type").asString();
            JsonNode payload = root.path("payload");

            // 后端兜底（US-AI-013 3.5.3）：仅具有编辑权限的用户可编辑。
            // WS 是长连接，权限可能在连接期间被撤销，故每次写操作前都重查一次（委托统一守卫）。
            String userId = session != null ? (String) session.getAttributes().get(ATTR_USER_ID) : null;
            if (!projectAccessGuard.isDocumentMember(docId, userId)) {
                log.warn("[persist][用户({}) 非文档({}) 成员，拒绝持久化]", userId, docId);
                sendPermissionDenied(session);
                return;
            }
            operatorId = userId == null ? null : UUID.fromString(userId);

            switch (type) {
                case Constants.WebSocket.MSG_UPDATE_LAYOUT -> {
                    Map<String, Object> layout = JsonUtils.convert(payload, Map.class);
                    persistLayout(docId, layout);
                }
                case Constants.WebSocket.MSG_ADD_NODE -> {
                    handleAddNode(docId, JsonUtils.toObject(payload.get("data"), DocumentAddNodeReqDTO.class), session);
                    contentChanged = true;
                }
                case Constants.WebSocket.MSG_UPDATE_ATTRS -> {
                    JsonNode dataNode = payload.get("data");
                    boolean requirementIdPresent = dataNode != null && dataNode.has("requirementId");
                    handleUpdateAttrs(docId, JsonUtils.toObject(dataNode, DocumentUpdateAttrsReqDTO.class),
                            requirementIdPresent, session);
                    contentChanged = true;
                }
                case Constants.WebSocket.MSG_DELETE_NODE -> {
                    handleDeleteNode(JsonUtils.toObject(payload.get("data"), DocumentDeleteNodeReqDTO.class));
                    contentChanged = true;
                }
                case Constants.WebSocket.MSG_MOVE_NODE ->
                        handleMoveNode(JsonUtils.toObject(payload.get("data"), DocumentMoveNodeReqDTO.class));
                default -> log.debug("Unknown type: {}", type);
            }
        } catch (Exception e) {
            log.error("Persist error for doc {}: {}", docId, e.getMessage(), e);
            sendError(session, "PERSIST_FAILED", "持久化失败: " + e.getMessage());
        }
        if (contentChanged && operatorId != null) {
            // 增/改/删标题进索引正文（4.4）；移动与布局不动内容不重嵌
            vectorIndexWriter.upsertTestCase(docId, operatorId);
        }
    }

    private void sendError(WebSocketSession session, String code, String message) {
        if (session == null || !session.isOpen()) {
            return;
        }
        try {
            String errorJson = JsonUtils.toJsonString(
                    Map.of("type", Constants.WebSocket.MSG_TYPE_ERROR, "code", code, "message", message));
            synchronized (session) {
                session.sendMessage(new TextMessage(errorJson));
            }
        } catch (IOException e) {
            log.warn("Failed to send error to client: {}", e.getMessage());
        }
    }

    /**
     * 向发送者回写权限拒绝帧。转发前校验失败（SEC-004）与持久化拒绝共用同一错误帧，
     * 保证客户端对"被拒绝"的感知一致（错误码局部字符串、统一信封迁移见 78 号 DOC-005）。
     */
    public void sendPermissionDenied(WebSocketSession session) {
        sendError(session, ERROR_CODE_PERMISSION_DENIED, "非文档成员，拒绝操作");
    }

    private void persistLayout(UUID docId, Map<String, Object> layout) {
        testCaseDocumentMapper.updateLayout(docId, layout);
    }

    private void handleAddNode(UUID docId, DocumentAddNodeReqDTO data, WebSocketSession session) {
        if (!StringUtils.hasText(data.getId())) {
            return;
        }

        UUID nodeId = UUID.fromString(data.getId());
        if (testCaseNodeMapper.selectById(nodeId) != null) {
            return;
        }

        TestCaseNode node = new TestCaseNode();
        node.setId(nodeId);
        node.setDocumentId(docId);
        node.setParentId(StringUtils.hasText(data.getParentId()) ? UUID.fromString(data.getParentId()) : null);
        node.setType(StringUtils.hasText(data.getType()) ? data.getType() : Constants.NodeType.NORMAL);
        node.setTitle(data.getTitle() != null ? data.getTitle() : "");
        node.setPriority(data.getPriority());
        node.setSortOrder(data.getSortOrder() != null ? data.getSortOrder() : 0);
        node.setAiGenerated(Boolean.TRUE.equals(data.getAiGenerated()));
        node.setRequirementId(resolveRequirementId(docId, data.getRequirementId(), session));
        node.setVersion(1);
        testCaseNodeMapper.insert(node);
    }

    private void handleUpdateAttrs(UUID docId, DocumentUpdateAttrsReqDTO data,
                                   boolean requirementIdPresent, WebSocketSession session) {
        if (!StringUtils.hasText(data.getId())) {
            return;
        }

        UUID nodeId = UUID.fromString(data.getId());
        TestCaseNode node = testCaseNodeMapper.selectById(nodeId);
        if (node == null) {
            return;
        }

        int currentVersion = node.getVersion() != null ? node.getVersion() : 0;
        UUID requirementId = null;
        boolean updateRequirement = false;
        if (requirementIdPresent) {
            // 显式 null 清空；保留“帧中未出现”与“显式清空”的区别，避免属性变更误清关联
            updateRequirement = true;
            if (StringUtils.hasText(data.getRequirementId())) {
                UUID resolved = resolveRequirementId(docId, data.getRequirementId(), session);
                // 非法需求只提示不改写，避免一次错误输入清掉既有有效关联
                if (resolved != null) {
                    requirementId = resolved;
                } else {
                    updateRequirement = false;
                }
            }
        }

        int rows = testCaseNodeMapper.updateAttrsWithVersion(nodeId, currentVersion,
                data.getTitle(), data.getType(), data.getPriority(), data.getSortOrder(), data.getAiGenerated(),
                data.getTags(), updateRequirement, requirementId);
        if (rows == 0) {
            log.warn("Optimistic lock conflict for node {}, expected version {}", data.getId(), currentVersion);
        }
    }

    /** 解析并校验需求归属；非法时经错误帧提示并返回 null，不写关联但保留节点本次其他变更 */
    private UUID resolveRequirementId(UUID docId, String rawRequirementId, WebSocketSession session) {
        if (!StringUtils.hasText(rawRequirementId)) {
            return null;
        }
        UUID requirementId;
        try {
            requirementId = UUID.fromString(rawRequirementId);
        } catch (IllegalArgumentException ex) {
            sendRequirementError(session);
            return null;
        }
        TestCaseDocument document = testCaseDocumentMapper.selectById(docId);
        Requirement requirement = requirementMapper.selectById(requirementId);
        if (document == null || requirement == null
                || !Objects.equals(document.getProjectId(), requirement.getProjectId())) {
            sendRequirementError(session);
            return null;
        }
        return requirementId;
    }

    private void sendRequirementError(WebSocketSession session) {
        sendError(session, ERROR_CODE_REQUIREMENT_NOT_FOUND,
                ErrorCodeConstants.REQUIREMENT_NOT_FOUND.msg());
    }

    private void handleDeleteNode(DocumentDeleteNodeReqDTO data) {
        if (!StringUtils.hasText(data.getId())) {
            return;
        }
        List<String> toDelete = new ArrayList<>();
        collectDescendants(data.getId(), toDelete);
        toDelete.add(data.getId());
        testCaseNodeMapper.deleteByNodeIds(toDelete.stream().map(UUID::fromString).collect(Collectors.toList()));
    }

    private void collectDescendants(String parentId, List<String> result) {
        List<TestCaseNode> children = testCaseNodeMapper.listByParentId(UUID.fromString(parentId));
        for (TestCaseNode child : children) {
            result.add(child.getId().toString());
            collectDescendants(child.getId().toString(), result);
        }
    }

    private void handleMoveNode(DocumentMoveNodeReqDTO data) {
        if (!StringUtils.hasText(data.getId())) {
            return;
        }

        UUID nodeId = UUID.fromString(data.getId());
        TestCaseNode node = testCaseNodeMapper.selectById(nodeId);
        if (node == null) {
            return;
        }

        int currentVersion = node.getVersion() != null ? node.getVersion() : 0;

        UUID parentId = StringUtils.hasText(data.getParentId()) ? UUID.fromString(data.getParentId()) : null;
        int rows = testCaseNodeMapper.moveNodeWithVersion(nodeId, currentVersion, parentId, data.getSortOrder());
        if (rows == 0) {
            log.warn("Optimistic lock conflict on move for node {}, expected version {}", data.getId(), currentVersion);
        }
    }
}
