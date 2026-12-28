package com.ai.codeplatform.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.ai.codeplatform.ai.model.message.ToolExecutedMessage;
import com.ai.codeplatform.ai.model.message.ToolRequestMessage;
import com.ai.codeplatform.config.ChatHistoryReplayProperties;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import com.ai.codeplatform.model.entity.AppAttachment;
import com.ai.codeplatform.model.enums.ChatHistoryMessageTypeEnum;
import com.ai.codeplatform.service.AppAttachmentService;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.ai.codeplatform.model.entity.ChatHistoryOriginal;
import com.ai.codeplatform.mapper.ChatHistoryOriginalMapper;
import com.ai.codeplatform.service.ChatHistoryOriginalService;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.model.TokenCountEstimator;
import dev.langchain4j.model.openai.OpenAiTokenCountEstimator;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 原始对话历史 服务层实现。
 * 为 vue 工程模式恢复对话记忆(包含工具调用信息)
 *
 */
@Service
@Slf4j
public class ChatHistoryOriginalServiceImpl extends ServiceImpl<ChatHistoryOriginalMapper, ChatHistoryOriginal> implements ChatHistoryOriginalService {

    /** 每条消息的结构开销（role、分隔符等），OpenAI 官方计数口径 */
    private static final int TOKEN_OVERHEAD_PER_MESSAGE = 7;

    /** 字符启发式的安全系数：吸收分词器与模型编码的差异 */
    private static final double CHAR_ESTIMATE_SAFETY = 1.25;

    /** 语义条目类型 */
    private static final int ITEM_USER = 0;
    private static final int ITEM_AI = 1;
    private static final int ITEM_TOOL_PAIR = 2;

    @Resource
    private ChatHistoryReplayProperties chatHistoryReplayProperties;

    @Resource
    private AppAttachmentService appAttachmentService;

    /**
     * token 估算器。底层是 jtokkit 的 o200k 真 BPE 分词（经 langchain4j-open-ai 传递引入）。
     * 用 GPT-4o 的编码近似 DeepSeek 的分词，配合安全系数做预算足够；
     * 构造失败时为 null，退化为字符启发式。
     */
    private TokenCountEstimator tokenCountEstimator;

    @PostConstruct
    public void initTokenCountEstimator() {
        try {
            tokenCountEstimator = new OpenAiTokenCountEstimator("gpt-4o");
        } catch (Throwable t) {
            log.warn("初始化 TokenCountEstimator 失败，历史回放将退化为字符估算: {}", t.getMessage());
            tokenCountEstimator = null;
        }
    }

    /**
     * 添加AI对话消息
     * @param appId       应用 ID
     * @param message     消息内容
     * @param messageType 消息类型
     * @param userId      用户 ID
     * @return 是否添加成功
     */
    @Override
    public boolean addOriginalChatMessage(Long appId, String message, String messageType, Long userId) {
        // 参数校验
        if (appId == null || appId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用 ID不能为空");
        }
        if (StrUtil.isBlank(message)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "消息内容不能为空");
        }
        if (StrUtil.isBlank(messageType)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "消息类型不能为空");
        }
        if (userId == null || userId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "用户 ID不能为空");
        }
        // 验证消息类型是否有效
        ChatHistoryMessageTypeEnum messageTypeEnum = ChatHistoryMessageTypeEnum.getEnumByValue(messageType);
        if (messageTypeEnum == null) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "不支持的消息类型: " + messageType);
        }
        // 对话消息入库
        ChatHistoryOriginal chatHistoryOriginal = ChatHistoryOriginal.builder()
                .appId(appId)
                .message(message)
                .messageType(messageType)
                .userId(userId)
                .build();
        return this.save(chatHistoryOriginal);
    }

    /**
     * 批量添加AI对话消息
     * @param chatHistoryOriginalList 批量对话消息
     * @return 是否添加成功
     */
    @Override
    public boolean addOriginalChatMessageBatch(List<ChatHistoryOriginal> chatHistoryOriginalList) {
        // 参数校验
        if (chatHistoryOriginalList == null || chatHistoryOriginalList.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "消息列表不能为空");
        }

        // 验证消息类型是否有效，无效类型的对话记录不进行入库
        List<ChatHistoryOriginal> validMessages = chatHistoryOriginalList.stream()
                .filter(chatHistory -> {
                    ChatHistoryMessageTypeEnum messageTypeEnum = ChatHistoryMessageTypeEnum.getEnumByValue(chatHistory.getMessageType());
                    if (messageTypeEnum == null) {
                        log.error("不支持的消息类型: {}", chatHistory.getMessageType());
                        return false; // 过滤掉无效消息
                    }
                    return true; // 保留有效消息
                })
                .collect(Collectors.toList());

        // 如果没有有效消息，直接返回
        if (validMessages.isEmpty()) {
            return false;
        }

        // 批量入库
        return this.saveBatch(validMessages);
    }


    @Override
    public boolean deleteByAppId(Long appId) {
        if (appId == null || appId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用ID不能为空");
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq("appId", appId);
        return this.remove(queryWrapper);
    }

    @Override
    public List<AppAttachment> listFirstUserMessageAttachments(Long appId) {
        if (appId == null || appId <= 0) {
            return Collections.emptyList();
        }
        // 首条 user 消息 = id 最小的那条。用 id 而非时间戳排序：雪花 id 严格递增，
        // 时间戳在批量插入时可能相同，排序不稳定。
        QueryWrapper firstUserWrapper = QueryWrapper.create()
                .eq(ChatHistoryOriginal::getAppId, appId)
                .eq(ChatHistoryOriginal::getMessageType, ChatHistoryMessageTypeEnum.USER.getValue())
                .orderBy(ChatHistoryOriginal::getId, true)
                .limit(0, 1);
        List<ChatHistoryOriginal> firstUserList = this.list(firstUserWrapper);
        if (CollUtil.isEmpty(firstUserList)) {
            return Collections.emptyList();
        }
        return appAttachmentService.listByChatHistoryOriginalId(firstUserList.get(0).getId());
    }

    /**
     * 加载原始对话历史到内存（推荐入口）。
     * 走配置的 token 预算策略，保证回放窗口内一定包含 user / ai 语义主线。
     *
     * @param appId      应用 ID
     * @param chatMemory 对话记忆
     * @return 加载成功的数量
     */
    @Override
    public int loadOriginalChatHistoryToMemory(Long appId, ChatMemory chatMemory) {
        return loadOriginalChatHistoryToMemory(appId, chatMemory, chatHistoryReplayProperties.getScanLimit());
    }

    /**
     * 加载原始对话历史到内存
     *
     * @param appId       应用 ID
     * @param chatMemory  对话记忆
     * @param scanLimit   扫描窗口上限（记录条数），与配置值取较小者
     * @return 加载成功的数量
     */
    @Override
    public int loadOriginalChatHistoryToMemory(Long appId, ChatMemory chatMemory, int scanLimit) {
        try {
            // 1. 按预算查询历史记录（返回 id 正序，且已保证工具调用成对、以 user 开头）
            List<ChatHistoryOriginal> originalHistoryList = queryHistoryByBudget(appId, scanLimit);
            if (CollUtil.isEmpty(originalHistoryList)) {
                return 0;
            }

            // 2. 先清理当前 app 的历史缓存，防止重复加载
            //    注意：clear() 内部会走 chatMemoryStore.deleteAll(appId)，把 Redis 里该应用的记忆清空
            chatMemory.clear();

            // 3. 转换消息并一次性灌入记忆（内部只写一次 Redis，不是逐条写）
            int loadedCount = loadMessagesToMemory(originalHistoryList, chatMemory);

            log.info("成功为 appId: {} 加载 {} 条历史对话（估算 {} tokens）",
                    appId, loadedCount, tokensOf(originalHistoryList));
            return loadedCount;
        } catch (Exception e) {
            log.error("加载历史对话失败，appId: {}，error: {}", appId, e.getMessage(), e);
            // 加载失败不影响系统运行，只是没有历史上下文
            return 0;
        }
    }

    /**
     * 按 token 预算回放历史记录（方案 C：语义主线优先 + 工具细节按预算回填）。
     * 为什么不用"取最新 N 条"：实测一轮对话产生 106 条记录，其中 104 条是工具
     * request/result（占 98%），只有 1 条 user + 1 条 ai。取最新 20 条的结果就是
     * 10 组孤立的工具碎片，用户最初的需求永远读不回来 —— AI 表现为"隔一会儿就失忆"。
     * 本方法的优先级：
     *
     *   - P0：首轮 user（原始需求）无条件保留 —— 整场会话的语义锚点
     *   - P1：最近 {@code keepUserAiRounds} 轮的 user / ai —— 极便宜但承载全部语义
     *   - P2：最近 {@code keepToolRounds} 轮的完整工具记录对 —— 在剩余预算内从新往老回填
     * 工具调用报文合法性由分块配对保证（见下方实现），不再依赖旧实现的"边缘检查 +1"：
     *
     *   - 孤立的 TOOL_EXECUTION_REQUEST（无结果）会被丢弃 —— 否则形成悬空 tool_calls，模型报 400
     *   - 孤立的 TOOL_EXECUTION_RESULT（请求在窗口外）会被丢弃 —— 否则 role 'tool' 无前置 tool_calls
     *   - 模型一次发出的并行 tool_calls（reqA,reqB,reqC,resA,resB,resC）整批取舍，
     *       不会出现只留 reqC 的情况
     *
     * @param appId     应用ID
     * @param scanLimit 扫描窗口上限（记录条数）
     * @return 历史记录列表，id 正序（老的在前）
     */
    private List<ChatHistoryOriginal> queryHistoryByBudget(Long appId, int scanLimit) {
        int limit = Math.min(Math.max(scanLimit, 1), chatHistoryReplayProperties.getScanLimit());

        // 1. 扫描窗口：按 id 倒序取回，再反转成正序。
        //    （用 id 而非时间戳排序：雪花 ID 严格递增，时间戳可能因相近值导致顺序不稳定）
        QueryWrapper scanWrapper = QueryWrapper.create()
                .eq(ChatHistoryOriginal::getAppId, appId)
                .orderBy(ChatHistoryOriginal::getId, false)
                .limit(0, limit + 1);
        List<ChatHistoryOriginal> scanned = this.list(scanWrapper);
        if (CollUtil.isEmpty(scanned) || scanned.size() <= 1) {
            return Collections.emptyList();
        }

        List<ChatHistoryOriginal> asc = new ArrayList<>(scanned);
        Collections.reverse(asc);   // 现在是 id ASC

        // 1.1 过滤历史遗留的「本次生成失败」AI 记录。
        //     这些是失败提示文案，不是模型真实回复；回放给下一轮会污染上下文，
        //     使「继续」时模型反复看到自己失败的记录（生产上曾因此形成 400 死循环）。
        asc.removeIf(record -> typeOf(record) == ChatHistoryMessageTypeEnum.AI
                && isFailureMarker(record.getMessage()));
        if (asc.isEmpty()) {
            return Collections.emptyList();
        }

        // 2. 最新一条若是本轮 user 消息，跳过 —— 它由本次请求本身携带，避免重复。
        //    若不是 user（例如上轮异常中断遗留的工具记录），保留，交给下面的配对逻辑处理。
        ChatHistoryOriginal newest = asc.remove(asc.size() - 1);
        if (typeOf(newest) != ChatHistoryMessageTypeEnum.USER) {
            asc.add(newest);
        }
        if (asc.isEmpty()) {
            return Collections.emptyList();
        }

        // 2.1 附件正文的 token 开销。
        //     message JSON 里只剩附件引用（文件名/类型），正文在 app_attachment.content。
        //     若只按 message 估算预算，会把带大附件的 user 消息严重低估，回放时反而撑爆上下文。
        //     这里批量取一次，按 chatHistoryOriginalId 归组，算进 user 条目。
        Map<Long, Integer> attachmentTokens = buildAttachmentTokenMap(asc);

        // 3. 线性分块：连续的同类型记录归为一个块。
        //    并行 tool_calls 会写成 reqA,reqB,reqC,resA,resB,resC，因此块 = 一批。
        List<Block> blocks = new ArrayList<>();
        for (ChatHistoryOriginal record : asc) {
            ChatHistoryMessageTypeEnum type = typeOf(record);
            if (type == null) {
                log.error("未知消息类型，跳过该记录: {}", record.getMessageType());
                continue;
            }
            if (blocks.isEmpty() || blocks.get(blocks.size() - 1).type != type) {
                blocks.add(new Block(type));
            }
            blocks.get(blocks.size() - 1).records.add(record);
        }

        // 4. 归并为语义条目。孤儿 request / result 直接丢弃，从根上杜绝报文非法
        List<Item> items = new ArrayList<>();
        int i = 0;
        while (i < blocks.size()) {
            Block block = blocks.get(i);
            if (block.type == ChatHistoryMessageTypeEnum.USER) {
                items.add(new Item(ITEM_USER, block.records));
                i++;
                continue;
            }
            if (block.type == ChatHistoryMessageTypeEnum.AI) {
                items.add(new Item(ITEM_AI, block.records));
                i++;
                continue;
            }
            if (block.type == ChatHistoryMessageTypeEnum.TOOL_EXECUTION_REQUEST) {
                Block next = (i + 1 < blocks.size()) ? blocks.get(i + 1) : null;
                boolean paired = next != null
                        && next.type == ChatHistoryMessageTypeEnum.TOOL_EXECUTION_RESULT
                        && next.records.size() == block.records.size();
                if (paired) {
                    // 完整的一批（支持并行 tool_calls），request + result 整体作为一个最小取舍单位
                    List<ChatHistoryOriginal> pair = new ArrayList<>(block.records);
                    pair.addAll(next.records);
                    items.add(new Item(ITEM_TOOL_PAIR, pair));
                    i += 2;
                } else {
                    // 孤立请求（没有对应结果，例如上一轮执行中断）：保留会形成悬空 tool_calls
                    log.debug("丢弃 {} 条无配对的工具请求记录", block.records.size());
                    i++;
                }
                continue;
            }
            // 孤立结果（其 request 落在窗口之外或被裁掉）：保留会导致 role 'tool' 无前置 tool_calls
            log.debug("丢弃 {} 条无配对的工具结果记录", block.records.size());
            i++;
        }
        if (items.isEmpty()) {
            return Collections.emptyList();
        }

        // 5. 轮次编号：以 user 消息为锚点
        int turn = -1;
        for (Item item : items) {
            if (item.kind == ITEM_USER) {
                turn++;
            }
            item.turnIndex = Math.max(turn, 0);
        }
        int totalTurns = turn + 1;

        int keepUserAiFromTurn = Math.max(0, totalTurns - chatHistoryReplayProperties.getKeepUserAiRounds());
        int keepToolFromTurn = Math.max(0, totalTurns - chatHistoryReplayProperties.getKeepToolRounds());

        // 6. 按优先级分类
        List<Item> keptUserAi = new ArrayList<>();
        List<Item> toolCandidates = new ArrayList<>();
        for (Item item : items) {
            if (item.kind == ITEM_USER || item.kind == ITEM_AI) {
                boolean firstUser = item.kind == ITEM_USER && item.turnIndex == 0;
                if (firstUser || item.turnIndex >= keepUserAiFromTurn) {
                    keptUserAi.add(item);
                }
            } else if (item.turnIndex >= keepToolFromTurn) {
                toolCandidates.add(item);
            }
        }
        for (Item item : keptUserAi) {
            item.tokens = tokensOf(item.records) + attachmentTokensOf(item, attachmentTokens);
        }

        // 7. user/ai 自身就超预算的极端情况：从最老往新裁，首轮 user 保底
        int budget = chatHistoryReplayProperties.getReplayMaxTokens();
        int userAiTokens = keptUserAi.stream().mapToInt(it -> it.tokens).sum();
        int used = userAiTokens;
        if (userAiTokens > budget) {
            List<Item> trimmed = new ArrayList<>();
            int acc = 0;
            for (int k = keptUserAi.size() - 1; k >= 0; k--) {
                Item item = keptUserAi.get(k);
                boolean firstUser = item.kind == ITEM_USER && item.turnIndex == 0;
                if (!firstUser && acc + item.tokens > budget) {
                    break;
                }
                acc += item.tokens;
                trimmed.add(item);
            }
            Collections.reverse(trimmed);
            keptUserAi = trimmed;
            used = acc;
        }

        // 8. 剩余预算从新往老回填完整的工具记录对，一旦超预算立即停止
        List<Item> keptTools = new ArrayList<>();
        for (int k = toolCandidates.size() - 1; k >= 0; k--) {
            Item item = toolCandidates.get(k);
            // 工具条目只会出现在 user 之后，附件 token 已算进所属 user，条目本身不含附件
            int cost = tokensOf(item.records);
            if (used + cost > budget) {
                log.debug("历史回放达到 token 预算 {}，停止回填更早的工具记录", budget);
                break;
            }
            used += cost;
            keptTools.add(item);
        }
        Collections.reverse(keptTools);

        // 9. 合并并按 id 正序输出
        List<Item> selected = new ArrayList<>(keptUserAi);
        selected.addAll(keptTools);
        List<ChatHistoryOriginal> result = new ArrayList<>();
        for (Item item : selected) {
            result.addAll(item.records);
        }
        result.sort(Comparator.comparing(ChatHistoryOriginal::getId));

        // 10. 兜底：序列必须以 user 开头。
        //     首轮 user 已无条件保留，正常不会触发；仅当它落在扫描窗口之外时才截断。
        int start = 0;
        while (start < result.size() && typeOf(result.get(start)) != ChatHistoryMessageTypeEnum.USER) {
            start++;
        }
        if (start >= result.size()) {
            return Collections.emptyList();
        }
        if (start > 0) {
            log.debug("历史回放窗口头部存在 {} 条非 user 记录，已截断", start);
            result = new ArrayList<>(result.subList(start, result.size()));
        }
        // 11. 兜底：结尾不能停在未闭合的工具回合上（否则下一轮发出孤立 role 'tool' 消息，
        //     上游直接 400: The tool output does not match a previous tool call）。
        //     工具记录总是连续出现在 AI 之后、下一条 USER/AI 之前；末尾连续的工具段
        //     若没有后续 AI 收尾，说明是上一轮执行中断遗留，整段丢弃最安全。
        while (!result.isEmpty() && isToolMessage(typeOf(result.get(result.size() - 1)))) {
            result.remove(result.size() - 1);
        }

        log.debug("历史回放：扫描 {} 条 → 选中 {} 条（user/ai {} 项，工具 {} 项，约 {} tokens）",
                scanned.size(), result.size(), keptUserAi.size(), keptTools.size(), used);
        return result;
    }

    /**
     * 估算一批记录的 token 数（含每条消息的结构开销）
     */
    private int tokensOf(List<ChatHistoryOriginal> records) {
        int total = 0;
        for (ChatHistoryOriginal record : records) {
            total += estimateTokens(record.getMessage());
        }
        return total;
    }

    /**
     * 批量估算回放窗口内 user 消息的附件正文 token 开销。
     * message JSON 只存附件引用，正文在 app_attachment.content。若预算估算不把正文算进去，
     * 带大附件的 user 消息会被严重低估，回放时反而撑爆上下文。这里一次批量查表后按
     * chatHistoryOriginalId 归组，避免 N+1。
     *
     * @param records 回放窗口内的记录（已过滤、id 正序）
     * @return chatHistoryOriginalId -> 附件正文估算 token
     */
    private Map<Long, Integer> buildAttachmentTokenMap(List<ChatHistoryOriginal> records) {
        List<Long> userIds = new ArrayList<>();
        for (ChatHistoryOriginal record : records) {
            if (typeOf(record) == ChatHistoryMessageTypeEnum.USER && record.getId() != null) {
                userIds.add(record.getId());
            }
        }
        if (userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, Integer> tokenMap = new HashMap<>();
        try {
            for (AppAttachment attachment : appAttachmentService.listByChatHistoryOriginalIds(userIds)) {
                // 图片按 URL 计（不计图像本身的视觉 token，保守估计即可），文本按正文计
                String billable = "image".equals(attachment.getFileType())
                        ? attachment.getUrl()
                        : attachment.getContent();
                if (StrUtil.isBlank(billable)) {
                    continue;
                }
                tokenMap.merge(attachment.getChatHistoryOriginalId(), estimateTokens(billable), Integer::sum);
            }
        } catch (Exception e) {
            // 估算失败退化为不计附件开销，不影响回放主流程
            log.warn("回放附件 token 估算失败，按不含附件预算处理: {}", e.getMessage());
        }
        return tokenMap;
    }

    /**
     * 取一个语义条目里 user 记录对应的附件 token 开销（AI 条目与工具条目返回 0）。
     */
    private int attachmentTokensOf(Item item, Map<Long, Integer> attachmentTokens) {
        if (item.kind != ITEM_USER || attachmentTokens.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (ChatHistoryOriginal record : item.records) {
            Integer tokens = attachmentTokens.get(record.getId());
            if (tokens != null) {
                total += tokens;
            }
        }
        return total;
    }

    /**
     * 估算单条记录的 token 数。优先使用 jtokkit 真实 BPE 分词，失败则退化为字符启发式。
     */
    private int estimateTokens(String text) {
        if (StrUtil.isBlank(text)) {
            return TOKEN_OVERHEAD_PER_MESSAGE;
        }
        if (tokenCountEstimator != null) {
            try {
                return tokenCountEstimator.estimateTokenCountInText(text) + TOKEN_OVERHEAD_PER_MESSAGE;
            } catch (Exception e) {
                log.debug("分词器估算失败，退化为字符估算: {}", e.getMessage());
            }
        }
        return charHeuristic(text);
    }

    /**
     * 字符启发式估算：中文 1 字符 ≈ 0.6 token，其他 ≈ 0.3 token（DeepSeek 官方口径），
     * 再乘安全系数吸收不同模型编码差异。
     */
    private int charHeuristic(String text) {
        int chinese = 0;
        int other = 0;
        for (int idx = 0; idx < text.length(); idx++) {
            char c = text.charAt(idx);
            if (c >= 0x4E00 && c <= 0x9FFF) {
                chinese++;
            } else {
                other++;
            }
        }
        return (int) Math.ceil((chinese * 0.6 + other * 0.3 + TOKEN_OVERHEAD_PER_MESSAGE) * CHAR_ESTIMATE_SAFETY);
    }

    private ChatHistoryMessageTypeEnum typeOf(ChatHistoryOriginal record) {
        return record == null ? null : ChatHistoryMessageTypeEnum.getEnumByValue(record.getMessageType());
    }

    /** 判断是否为落库的失败提示文案（只应进展示表，不应回放给模型） */
    private boolean isFailureMarker(String message) {
        return StrUtil.isNotBlank(message)
                && (message.contains("本次生成失败：") || message.contains("AI回复失败:"));
    }

    private boolean isToolMessage(ChatHistoryMessageTypeEnum type) {
        return type == ChatHistoryMessageTypeEnum.TOOL_EXECUTION_REQUEST
                || type == ChatHistoryMessageTypeEnum.TOOL_EXECUTION_RESULT;
    }

    /**
     * 将历史记录加载到内存中
     *
     * @param originalHistoryList 历史记录列表
     * @param chatMemory          聊天记忆
     * @return 加载的记录数
     */
    private int loadMessagesToMemory(List<ChatHistoryOriginal> originalHistoryList, ChatMemory chatMemory) {
        if (CollUtil.isEmpty(originalHistoryList)) {
            return 0;
        }
        // 先把整段历史攒成列表，最后用 set() 一次灌入。
        //
        // 为什么不能逐条 add：MessageWindowChatMemory 是无状态的，add() 的实现是
        // 「store.getMessages 读全量 → 追加 → store.updateMessages 全量写回」。
        // 36 条历史逐条 add = 36 次 GET + 36 次 SETEX，且 payload 逐次递增（最后一次约 300KB），
        // 实测总流量在 10MB 级 —— 这是冷启动最容易撞 Redis 读超时的原因。
        // set() 只调一次 updateMessages（0 次 GET、1 次写），窗口裁剪仍由记忆内部完成。
        List<ChatMessage> buffer = new ArrayList<>(originalHistoryList.size());
        int loadedCount = 0;
        // 遍历原始历史记录，根据类型将消息转换后放入缓冲区。
        // 工具记录按「回合」成组处理：数据库中的并行 tool_calls 是 R1,S1,R2,S2 逐条交错的，
        // 而 LangChain4j 运行时写入记忆的是「一条含全部 tool_calls 的 AiMessage + 逐条结果」。
        // 这里按运行时格式重建，避免回放后与上游按回合校验 tool_call_id 时产生差异。
        int idx = 0;
        while (idx < originalHistoryList.size()) {
            ChatHistoryOriginal history = originalHistoryList.get(idx);
            ChatHistoryMessageTypeEnum type = typeOf(history);
            if (type == null) {
                log.error("未知消息类型: {}", history.getMessageType());
                idx++;
                continue;
            }
            if (isToolMessage(type)) {
                List<ToolExecutionRequest> requests = new ArrayList<>();
                List<ToolExecutionResultMessage> results = new ArrayList<>();
                String text = "";
                int start = idx;
                while (idx < originalHistoryList.size()
                        && isToolMessage(typeOf(originalHistoryList.get(idx)))) {
                    ChatHistoryOriginal record = originalHistoryList.get(idx);
                    if (typeOf(record) == ChatHistoryMessageTypeEnum.TOOL_EXECUTION_REQUEST) {
                        ToolRequestMessage toolRequestMessage = JSONUtil.toBean(record.getMessage(), ToolRequestMessage.class);
                        requests.add(ToolExecutionRequest.builder()
                                .id(toolRequestMessage.getId())
                                .name(toolRequestMessage.getName())
                                .arguments(toolRequestMessage.getArguments())
                                .build());
                        if (StrUtil.isEmpty(text) && StrUtil.isNotEmpty(toolRequestMessage.getText())) {
                            text = toolRequestMessage.getText();
                        }
                    } else {
                        ToolExecutedMessage toolExecutedMessage = JSONUtil.toBean(record.getMessage(), ToolExecutedMessage.class);
                        results.add(ToolExecutionResultMessage.from(
                                toolExecutedMessage.getId(),
                                toolExecutedMessage.getName(),
                                toolExecutedMessage.getResult()));
                    }
                    idx++;
                }
                if (!requests.isEmpty()) {
                    // 有些工具调用请求带有文本，有些没有
                    buffer.add(StrUtil.isEmpty(text)
                            ? AiMessage.from(requests)
                            : AiMessage.from(text, requests));
                }
                buffer.addAll(results);
                loadedCount += idx - start;
                continue;
            }
            switch (type) {
                case USER -> {
                    // 用户消息可能是多模态的（文本 + 图片），需要还原成 Content 列表，
                    // 否则图片会退化成一串 JSON 文本，模型看不到图。
                    // 优先按附件表还原（chatHistoryOriginalId 关联）：历史附件全文已从
                    // message JSON 中剥离，只剩引用，所以不能只靠 JSON 就地读。
                    List<Content> contents = deserializeUserMessage(history);
                    if (contents.isEmpty()) {
                        buffer.add(UserMessage.from(history.getMessage()));
                    } else {
                        buffer.add(UserMessage.from(contents));
                    }
                    loadedCount++;
                }
                case AI -> {
                    buffer.add(AiMessage.from(history.getMessage()));
                    loadedCount++;
                }
                default -> log.error("未知消息类型: {}", history.getMessageType());
            }
            idx++;
        }
        if (!buffer.isEmpty()) {
            chatMemory.set(buffer);
        }
        return loadedCount;
    }

    /**
     * 还原一条 user 消息为 Content 列表。
     * 新数据（附件留痕后）：message JSON 只保留用户原话 + 附件引用（文件名/类型），
     * 附件全文（文本）在 {@code app_attachment.content}，按 {@code chatHistoryOriginalId}
     * 反查还原。这样 chat_history 行不再被附件正文撑大，也避免回放时同一份内容重复计费。
     * 旧数据（附件留痕前）：message JSON 里直接内联了附件全文，附件表无记录，
     * 退回 {@link #deserializeContents(String)} 按旧格式解析。
     *
     * @param history 一条 user 类型的原始历史记录
     * @return 还原后的 Content 列表；无法还原时返回空列表（调用方退回纯文本）
     */
    private List<Content> deserializeUserMessage(ChatHistoryOriginal history) {
        if (history == null) {
            return Collections.emptyList();
        }
        String message = history.getMessage();
        if (StrUtil.isBlank(message) || !JSONUtil.isJsonArray(message)) {
            return Collections.emptyList();
        }
        List<AppAttachment> attachments = history.getId() == null
                ? Collections.emptyList()
                : appAttachmentService.listByChatHistoryOriginalId(history.getId());
        if (attachments.isEmpty()) {
            // 旧数据：附件全文仍内联在 JSON 里
            return deserializeContents(message);
        }
        List<Content> contents = new ArrayList<>();
        // 1. 用户原话：JSON 中第一条（也是唯一一条）type=text 且带 text 的内容
        for (Object item : JSONUtil.parseArray(message)) {
            if (!(item instanceof JSONObject contentMap)) {
                continue;
            }
            if ("text".equals(contentMap.getStr("type"))) {
                String text = contentMap.getStr("text");
                if (StrUtil.isNotBlank(text)) {
                    contents.add(new TextContent(text));
                }
            }
        }
        // 2. 附件：按附件表还原，图片走 URL，文本用入库的内容
        for (AppAttachment attachment : attachments) {
            if ("image".equals(attachment.getFileType())) {
                if (StrUtil.isNotBlank(attachment.getUrl())) {
                    contents.add(new ImageContent(attachment.getUrl()));
                }
            } else if (StrUtil.isNotBlank(attachment.getContent())) {
                contents.add(new TextContent(attachment.getContent()));
            }
        }
        return contents;
    }

    /**
     * 将入库时序列化的多模态消息 JSON 还原为 Content 列表（旧格式兼容）。
     * 序列化格式见 AppServiceImpl#chatToGenCode：
     * 文本 {"type":"text","text":"..."}、图片 {"type":"image","mimeType":"...","url":"..."}、
     * 文档 {"type":"md","text":"..."}
     *
     * @param message 数据库中的消息内容
     * @return 还原后的内容列表，非多模态 JSON 时返回空列表（调用方会退回纯文本处理）
     */
    private List<Content> deserializeContents(String message) {
        if (StrUtil.isBlank(message) || !JSONUtil.isJsonArray(message)) {
            return Collections.emptyList();
        }
        List<Content> contents = new ArrayList<>();
        for (Object item : JSONUtil.parseArray(message)) {
            if (!(item instanceof JSONObject contentMap)) {
                continue;
            }
            String type = contentMap.getStr("type");
            if ("image".equals(type)) {
                String url = contentMap.getStr("url");
                if (StrUtil.isNotBlank(url)) {
                    contents.add(new ImageContent(url));
                }
            } else {
                String text = contentMap.getStr("text");
                if (StrUtil.isNotBlank(text)) {
                    contents.add(new TextContent(text));
                }
            }
        }
        return contents;
    }

    /**
     * 连续的同类型记录块。模型一次发出并行 tool_calls 时会写成
     * reqA,reqB,reqC,resA,resB,resC，因此「块 = 一批」，是配对的最小单位。
     */
    private static class Block {
        final ChatHistoryMessageTypeEnum type;
        final List<ChatHistoryOriginal> records = new ArrayList<>();

        Block(ChatHistoryMessageTypeEnum type) {
            this.type = type;
        }
    }

    /**
     * 语义条目：一条 user / ai，或一整批配对的 request + result。
     * 取舍时以条目为最小单位，保证工具调用报文始终合法。
     */
    private static class Item {
        final int kind;
        final List<ChatHistoryOriginal> records;
        int tokens;
        int turnIndex;

        Item(int kind, List<ChatHistoryOriginal> records) {
            this.kind = kind;
            this.records = records;
        }
    }

}

