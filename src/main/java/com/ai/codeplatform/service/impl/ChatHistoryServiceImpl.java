package com.ai.codeplatform.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.ai.codeplatform.constant.UserConstant;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import com.ai.codeplatform.model.dto.chathistory.ChatHistoryQueryRequest;
import com.ai.codeplatform.model.entity.App;
import com.ai.codeplatform.model.entity.AppAttachment;
import com.ai.codeplatform.model.entity.User;
import com.ai.codeplatform.model.enums.ChatHistoryMessageTypeEnum;
import com.ai.codeplatform.model.vo.AttachmentVO;
import com.ai.codeplatform.model.vo.ChatHistoryBlockVO;
import com.ai.codeplatform.model.vo.ChatHistoryVO;
import com.ai.codeplatform.utils.ChatHistoryDisplayCodec;
import com.ai.codeplatform.service.AppAttachmentService;
import com.ai.codeplatform.service.AppService;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.ai.codeplatform.model.entity.ChatHistory;
import com.ai.codeplatform.mapper.ChatHistoryMapper;
import com.ai.codeplatform.service.ChatHistoryService;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 对话历史 服务层实现。
 *
 * @author Administrator
 */
@Slf4j
@Service
public class ChatHistoryServiceImpl extends ServiceImpl<ChatHistoryMapper, ChatHistory>  implements ChatHistoryService{
    @Resource
    @Lazy
    private AppService appService;

    @Resource
    private AppAttachmentService appAttachmentService;

    /**
     * 添加对话消息
     *
     * @param appId 应用 ID
     * @param message 消息内容
     * @param messageType 消息类型
     * @param userId 用户 ID
     * @return 是否添加成功
     */
    @Override
    public boolean addChatMessage(Long appId, String message, String messageType, Long userId) {
        if (appId == null || appId <= 0){
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用 ID 不能为空");
        }
        if (StrUtil.isBlank(message)){
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "消息内容不能为空");
        }
        if (StrUtil.isBlank(messageType)){
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "消息类型不能为空");
        }
        if (userId == null || userId <= 0){
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "用户ID不能为空");
        }
        // 验证消息类型是否有效
        ChatHistoryMessageTypeEnum messageTypeEnum = ChatHistoryMessageTypeEnum.getEnumByValue(messageType);
        if (messageTypeEnum == null){
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "不支持的消息类型: " + messageType);
        }
        ChatHistory chatHistory = ChatHistory.builder()
                .appId(appId)
                .message(message)
                .messageType(messageType)
                .userId(userId)
                .build();
        return this.save(chatHistory);
    }

    /**
     * 根据应用 ID 删除对话消息
     *
     * @param appId 应用 ID
     * @return 是否删除成功
     */
    @Override
    public boolean deleteByAppId(Long appId) {
        if (appId == null || appId <= 0){
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用ID不能为空");
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq("appId", appId);
        return this.remove(queryWrapper);
    }

    /**
     * 获取查询包装类
     *
     * @param chatHistoryQueryRequest
     * @return
     */
    @Override
    public QueryWrapper getQueryWrapper(ChatHistoryQueryRequest chatHistoryQueryRequest) {
        QueryWrapper queryWrapper = QueryWrapper.create();
        if (chatHistoryQueryRequest == null) {
            return queryWrapper;
        }
        Long id = chatHistoryQueryRequest.getId();
        String message = chatHistoryQueryRequest.getMessage();
        String messageType = chatHistoryQueryRequest.getMessageType();
        Long appId = chatHistoryQueryRequest.getAppId();
        Long userId = chatHistoryQueryRequest.getUserId();
        LocalDateTime lastCreateTime = chatHistoryQueryRequest.getLastCreateTime();
        String sortField = chatHistoryQueryRequest.getSortField();
        String sortOrder = chatHistoryQueryRequest.getSortOrder();
        // 拼接查询条件
        queryWrapper.eq("id", id)
                .like("message", message)
                .eq("messageType", messageType)
                .eq("appId", appId)
                .eq("userId", userId);
        // 游标查询逻辑 - 只使用 createTime 作为游标
        if (lastCreateTime != null) {
            queryWrapper.lt("createTime", lastCreateTime);
        }
        // 排序
        if (StrUtil.isNotBlank(sortField)) {
            queryWrapper.orderBy(sortField, "ascend".equals(sortOrder));
        } else {
            // 默认按创建时间降序；createTime 是秒级 datetime，批量插入可能并列，
            // 补雪花 id 作第二排序键保证顺序稳定（否则同一秒内的 user/ai 行可能取错）
            queryWrapper.orderBy("createTime", false).orderBy("id", false);
        }
        return queryWrapper;
    }

    /**
     * 分页查询某个应用的对话历史（游标查询）
     *
     * @param appId          应用ID
     * @param pageSize       页面大小
     * @param lastCreateTime 最后一条记录的创建时间
     * @param loginUser      登录用户
     * @return 对话历史分页
     */
    @Override
    public Page<ChatHistory> listAppChatHistoryByPage(Long appId, int pageSize,
                                                      LocalDateTime lastCreateTime,
                                                      User loginUser) {
        if (appId == null || appId <= 0){
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用ID不能为空");
        }
        if (pageSize <= 0 || pageSize > 50){
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "页面大小必须在1-50之间");
        }
        if (loginUser == null){
            throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
        }
        // 验证权限：只有应用创建者和管理员可以查看
        App app = appService.getById(appId);
        if (app == null){
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        }
        boolean isAdmin = UserConstant.ADMIN_ROLE.equals(loginUser.getUserRole());
        boolean isCreator = app.getUserId().equals(loginUser.getId());
        if (!isAdmin && !isCreator){
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "无权查看该应用的对话历史");
        }
        // 构建查询条件
        ChatHistoryQueryRequest queryRequest = new ChatHistoryQueryRequest();
        queryRequest.setAppId(appId);
        queryRequest.setLastCreateTime(lastCreateTime);
        QueryWrapper queryWrapper = this.getQueryWrapper(queryRequest);
        // 游标分页不需要 COUNT(*)：旧实现 page(Page.of(1, pageSize)) 每次都会跑一遍
        // COUNT(*)（chat_history 是 longtext 表，行多时很慢），而 totalRow 只被前端用来判断
        // 「是否还有更早的历史」。这里多取 1 条判断 hasMore，完全省掉 count 查询。
        queryWrapper.limit(pageSize + 1);
        List<ChatHistory> rows = this.list(queryWrapper);
        boolean hasMore = rows.size() > pageSize;
        List<ChatHistory> records = hasMore
                ? new ArrayList<>(rows.subList(0, pageSize))
                : rows;
        Page<ChatHistory> page = new Page<>();
        page.setPageNumber(1);
        page.setPageSize(pageSize);
        page.setRecords(records);
        // 保持前端既有约定：totalRow > records.length 表示还有下一页
        page.setTotalRow(hasMore ? (long) pageSize + 1 : records.size());
        page.setTotalPage(hasMore ? 2 : 1);
        return page;
    }

    /**
     * 分页查询某个应用的对话历史（游标查询），返回脱离附件全文的 VO。
     * 复用 {@link #listAppChatHistoryByPage} 的查询 + 鉴权，再把实体转 VO。
     */
    @Override
    public Page<ChatHistoryVO> listAppChatHistoryVOByPage(Long appId, int pageSize,
                                                          LocalDateTime lastCreateTime,
                                                          User loginUser) {
        Page<ChatHistory> entityPage = this.listAppChatHistoryByPage(appId, pageSize, lastCreateTime, loginUser);
        Page<ChatHistoryVO> voPage = new Page<>();
        voPage.setPageNumber(entityPage.getPageNumber());
        voPage.setPageSize(entityPage.getPageSize());
        voPage.setTotalPage(entityPage.getTotalPage());
        voPage.setTotalRow(entityPage.getTotalRow());
        voPage.setRecords(this.toVOList(entityPage.getRecords()));
        return voPage;
    }

    /**
     * 对话历史实体 → 对前端友好的 VO。
     * 关键点：user 消息的 {@code message} 是 JSON 数组（用户原话 + 附件内容），
     * 这里把附件正文剥掉，只留用户原话；附件元数据从 app_attachment 表按 chatHistoryId 取。
     * 若某条 user 消息解析不出文本附件（如历史数据格式异常），退回展示原 message 文本。
     */
    @Override
    public List<ChatHistoryVO> toVOList(List<ChatHistory> histories) {
        if (CollUtil.isEmpty(histories)) {
            return List.of();
        }
        List<ChatHistoryVO> voList = new ArrayList<>(histories.size());
        // 一次取回本页所有 user 消息的附件，避免逐条查 app_attachment（N+1）
        List<Long> userHistoryIds = histories.stream()
                .filter(h -> ChatHistoryMessageTypeEnum.USER.getValue().equals(h.getMessageType()) && h.getId() != null)
                .map(ChatHistory::getId)
                .toList();
        Map<Long, List<AppAttachment>> attachmentsByHistoryId = new HashMap<>();
        if (!userHistoryIds.isEmpty()) {
            for (AppAttachment attachment : appAttachmentService.listByChatHistoryIds(userHistoryIds)) {
                if (attachment.getChatHistoryId() != null) {
                    attachmentsByHistoryId
                            .computeIfAbsent(attachment.getChatHistoryId(), k -> new ArrayList<>())
                            .add(attachment);
                }
            }
        }
        for (ChatHistory history : histories) {
            ChatHistoryVO vo = new ChatHistoryVO();
            vo.setId(history.getId());
            vo.setAppId(history.getAppId());
            vo.setUserId(history.getUserId());
            vo.setMessageType(history.getMessageType());
            vo.setCreateTime(history.getCreateTime());
            vo.setUpdateTime(history.getUpdateTime());

            if (ChatHistoryMessageTypeEnum.USER.getValue().equals(history.getMessageType())) {
                // 解析 JSON 数组：附件正文留在库里，这里只取用户原话；
                // 同时把附件记录映射成 AttachmentVO（content 置 null，不吐全文）
                String raw = history.getMessage();
                UserMessageParts parts = parseUserMessageParts(raw);
                vo.setText(parts.userText);
                List<AppAttachment> attachments = attachmentsByHistoryId.getOrDefault(history.getId(), List.of());
                List<AttachmentVO> attachmentVOs = new ArrayList<>(attachments.size());
                for (AppAttachment a : attachments) {
                    AttachmentVO av = new AttachmentVO();
                    av.setId(a.getId());
                    av.setFileName(a.getFileName());
                    av.setFileType(a.getFileType());
                    av.setMimeType(a.getMimeType());
                    av.setFileSize(a.getFileSize());
                    av.setUrl(a.getUrl());
                    attachmentVOs.add(av);
                }
                vo.setAttachments(attachmentVOs);
            } else {
                // AI 回复：新格式是带前缀的分段信封，解出纯展示正文与有序 blocks；
                // 旧数据或没有思考过程的回复仍是纯文本，blocks 保持 null
                ChatHistoryDisplayCodec.Decoded decoded = ChatHistoryDisplayCodec.decode(history.getMessage());
                vo.setText(decoded.text());
                if (decoded.blocks() != null) {
                    vo.setBlocks(decoded.blocks().stream()
                            .map(block -> new ChatHistoryBlockVO(block.type(), block.text(),
                                    block.toolName(), block.status(), truncateToolDetail(block.detail())))
                            .toList());
                }
                vo.setAttachments(List.of());
            }
            voList.add(vo);
        }
        return voList;
    }

    /** 单条工具详情返回给前端时的最大字符数（与落库截断保持一致） */
    private static final int MAX_TOOL_DETAIL_CHARS = 4000;

    /**
     * 兼容历史已落库的超大工具详情：返回前同样截断，避免一条 AI 消息几百 KB 把历史接口拖慢。
     */
    private String truncateToolDetail(String detail) {
        if (detail == null || detail.length() <= MAX_TOOL_DETAIL_CHARS) {
            return detail;
        }
        return detail.substring(0, MAX_TOOL_DETAIL_CHARS) + "\n\n…（内容过长，已截断）";
    }

    /**
     * 从 user 消息的 JSON 数组里拆出「用户原话」。
     * 格式：{@code [{"type":"text","text":"<用户原话>"}, {"type":"image",...}, {"type":"md","text":...}]}
     */
    private UserMessageParts parseUserMessageParts(String raw) {
        String fallback = raw == null ? "" : raw;
        if (StrUtil.isBlank(raw) || !JSONUtil.isJsonArray(raw)) {
            return new UserMessageParts(fallback);
        }
        JSONArray array = JSONUtil.parseArray(raw);
        StringBuilder userText = new StringBuilder();
        for (int i = 0; i < array.size(); i++) {
            Object item = array.get(i);
            if (!(item instanceof JSONObject obj)) {
                continue;
            }
            // 第一条 type=text 且无附加标识的内容视为用户原话；
            // 后续所有条目（text 附件 / image）都视为附件，不拼入原话
            String type = obj.getStr("type");
            if ("text".equals(type) && userText.length() == 0) {
                String t = obj.getStr("text");
                if (StrUtil.isNotBlank(t)) {
                    userText.append(t);
                }
            }
        }
        // 极端情况：没有任何 text 条目时退回原文
        if (userText.length() == 0) {
            return new UserMessageParts(fallback);
        }
        return new UserMessageParts(userText.toString());
    }

    /**
     * 用户消息拆解结果（用户原话）。
     */
    private static final class UserMessageParts {
        final String userText;

        UserMessageParts(String userText) {
            this.userText = userText;
        }
    }

    /**
     * 加载某个应用的对话历史到内存中
     * @param appId        应用ID
     * @param chatMemory   对话记忆
     * @param maxCount     最大加载数量
     * @return 加载的记录数量
     */
    @Override
    public int loadChatHistoryToMemory(Long appId, MessageWindowChatMemory chatMemory, int maxCount) {
        try {
            // 直接构造查询条件，起始点为 1 而不是 0，用于排除最新的用户消息
            QueryWrapper queryWrapper = QueryWrapper.create()
                    .eq(ChatHistory::getAppId, appId)
                    .orderBy(ChatHistory::getCreateTime, false)
                    .limit(1, maxCount);
            List<ChatHistory> historyList = this.list(queryWrapper);
            if (CollUtil.isEmpty(historyList)) {
                return 0;
            }
            // 反转列表，确保按时间正序（让旧会话在前，最新消息的在后）
            historyList = historyList.reversed();
            // 按时间顺序添加到记忆中
            int loadedCount = 0;
            // 先清理历史缓存，防止重复加载
            chatMemory.clear();
            for (ChatHistory history : historyList) {
                if (ChatHistoryMessageTypeEnum.USER.getValue().equals(history.getMessageType())) {
                    // 将用户消息添加到记忆中
                    chatMemory.add(UserMessage.from(history.getMessage()));
                    loadedCount++;
                } else if (ChatHistoryMessageTypeEnum.AI.getValue().equals(history.getMessageType())) {
                    // 将AI消息添加到记忆中
                    chatMemory.add(AiMessage.from(history.getMessage()));
                    loadedCount++;
                }
            }
            log.info("成功为 appId: {} 加载了 {} 条历史对话", appId, loadedCount);
            return loadedCount;
        } catch (Exception e) {
            log.error("加载历史对话失败，appId: {}, error: {}", appId, e.getMessage(), e);
            // 加载失败不影响系统运行，只是没有历史上下文
            return 0;
        }
    }



}
