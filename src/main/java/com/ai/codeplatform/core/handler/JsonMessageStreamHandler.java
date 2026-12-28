package com.ai.codeplatform.core.handler;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.ai.codeplatform.ai.AiCodeGeneratorServiceFactory;
import com.ai.codeplatform.ai.model.message.*;
import com.ai.codeplatform.ai.tools.BaseTool;
import com.ai.codeplatform.ai.tools.ToolManager;
import com.ai.codeplatform.model.entity.ChatHistory;
import com.ai.codeplatform.model.entity.ChatHistoryOriginal;
import com.ai.codeplatform.model.entity.User;
import com.ai.codeplatform.model.enums.ChatHistoryMessageTypeEnum;
import com.ai.codeplatform.utils.ChatHistoryDisplayCodec;
import com.ai.codeplatform.utils.ChatHistoryDisplayCodec.DisplayBlock;
import com.ai.codeplatform.service.ChatHistoryOriginalService;
import com.ai.codeplatform.service.ChatHistoryService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * JSON 消息流处理器
 * 处理 VUE_PROJECT 类型的复杂流式响应，包含工具调用信息
 */
@Slf4j
@Component
public class JsonMessageStreamHandler {

    /**
     * 中断标记：写进历史与记忆，让下一轮模型知道自己上一次没写完。
     */
    /**
     * 生成过程中的落库间隔（毫秒）。
     */
    private static final long CHECKPOINT_INTERVAL_MS = 1500;

    /** 单条工具详情（写入/修改文件全文等）落库与展示的最大字符数 */
    private static final int MAX_TOOL_DETAIL_CHARS = 4000;

    /**
     * 检查点内容的临时尾巴：让人一眼看出这条回复还没写完。
     * 正常结束时会被最终内容整行覆盖，中断时会被中断标记替换。
     */
    private static final String STREAMING_SUFFIX = "\n\n> ⏳ 生成中…";

    private static final String INTERRUPT_MARKER = "\n\n> ⏹ 本次生成已中断。";

    /**
     * 模型侧失败时追加在已生成内容末尾的标记。
     *
     * 与 INTERRUPT_MARKER 区分开：中断是用户主动停止，失败是模型不可用，
     * 两者落库文案相同会让用户误以为是自己点了停止。
     */
    private static final String ERROR_MARKER = "\n\n> ⚠ 本次生成失败：";

    @Resource
    private ToolManager toolManager;

    @Resource
    private AiCodeGeneratorServiceFactory aiCodeGeneratorServiceFactory;

    /**
     * 处理 TokenStream
     * 解析 JSON 消息并重组为完整的响应格式
     *
     * @param originFlux         原始流
     * @param chatHistoryService 聊天历史服务
     * @param appId              应用ID
     * @param loginUser          登录用户
     * @return 处理后的流
     */
    public Flux<String> handle(Flux<String> originFlux,
                               ChatHistoryService chatHistoryService,
                               ChatHistoryOriginalService chatHistoryOriginalService,
                               long appId, User loginUser) {
        // 收集数据用于前端展示
        StringBuilder chatHistoryStringBuilder = new StringBuilder();
        // 收集用于恢复对话记忆的数据
        StringBuilder aiResponseStringBuilder = new StringBuilder();
        // 每个 Flux 流可能包含多条工具调用和 AI_RESPONSE 响应信息，统一收集之后批量入库
        List<ChatHistoryOriginal> originalChatHistoryList = new ArrayList<>();
        // 按工具调用 id 去重：onPartialToolCall 每个 token 回调一次，同一调用只发一次「执行中」帧
        Set<String> seenToolCallIds = new HashSet<>();
        // 服务端主动取消时 Facade 会先发一个中断哨兵，这里置位后按「中断」落库
        AtomicBoolean interrupted = new AtomicBoolean(false);
        // 模型侧失败时 Facade 会发一个错误帧（随后正常 complete），这里记下原因按「失败」落库。
        // 用 AtomicReference 是因为错误帧和后续的 doOnComplete 不在同一个 lambda 里。
        AtomicReference<String> errorReason = new AtomicReference<>();
        // 检查点写入的那一行 chat_history 的 id：有它之后所有写入都走 update，保证一轮生成只有一条 AI 消息
        AtomicReference<Long> displayRowId = new AtomicReference<>();
        AtomicLong lastCheckpointAt = new AtomicLong(0);
        // 按流到达顺序记录展示分段（thinking / content），随检查点与收尾一起落库；
        // 只进展示表 chat_history，不进 chat_history_original，避免污染模型记忆
        List<DisplayBlock> displayBlocks = new ArrayList<>();
        return originFlux
                .map(chunk -> {
                    // 解析每个 JSON 消息块
                    return handleJsonMessageChunk(chunk, chatHistoryStringBuilder, aiResponseStringBuilder,
                            originalChatHistoryList, seenToolCallIds, interrupted, errorReason, displayBlocks);
                })
                .filter(StrUtil::isNotEmpty) // 过滤空字串
                // 生成中按间隔把已生成文本落库，中断/刷新后能立刻看到断点内容
                .doOnNext(chunk -> checkpointIfDue(chatHistoryService, appId, loginUser,
                        chatHistoryStringBuilder, displayBlocks, displayRowId, lastCheckpointAt))
                .doOnComplete(() -> {
                    // 正常写完是 false；服务端主动取消（收到过哨兵）走这里时是 true
                    boolean wasInterrupted = interrupted.get();
                    String failureReason = errorReason.get();
                    // 模型失败时按「失败」落库：内容保留、末尾追加失败原因，不能当成正常写完
                    String partial = persistCollected(chatHistoryService, chatHistoryOriginalService,
                            appId, loginUser, originalChatHistoryList,
                            chatHistoryStringBuilder, aiResponseStringBuilder, displayBlocks,
                            wasInterrupted, failureReason, displayRowId);
                    if (wasInterrupted) {
                        aiCodeGeneratorServiceFactory.appendAssistantTextToMemory(appId, partial);
                    }
                })
                .doOnCancel(() -> {
                    // 用户点「停止生成」时前端先断开 SSE，订阅收到的是 cancel 而不是 complete。
                    // 不在这里落库，已经生成的内容会随请求一起丢掉：重新进入会话只剩一条用户消息。
                    String partial = persistCollected(chatHistoryService, chatHistoryOriginalService,
                            appId, loginUser, originalChatHistoryList,
                            chatHistoryStringBuilder, aiResponseStringBuilder, displayBlocks,
                            true, null, displayRowId);
                    // langchain4j 只在响应完整结束时才把 AiMessage 写进 ChatMemory，
                    // 取消时补一条，否则同一会话里继续对话模型会完全不知道自己写到哪
                    aiCodeGeneratorServiceFactory.appendAssistantTextToMemory(appId, partial);
                })
                .doOnError(error -> {
                    // 兜底路径：走到这里说明连接是真的异常了（不是模型侧失败，
                    // 模型失败已由 ERROR 帧 + doOnComplete 处理）。此时流已终止，
                    // 只能就地落库，尽量保住已生成内容。
                    String errorMessage = "AI回复失败: " + error.getMessage();
                    try {
                        // 已经写过检查点就更新那一行，避免同一轮生成留下两条 AI 消息
                        String partial = chatHistoryStringBuilder.toString();
                        if (displayRowId.get() != null) {
                            String content = StrUtil.isBlank(partial) ? errorMessage : partial + "\n\n> " + errorMessage;
                            saveOrUpdateDisplay(chatHistoryService, appId, loginUser, content, displayRowId);
                        } else {
                            chatHistoryService.addChatMessage(appId, errorMessage,
                                    ChatHistoryMessageTypeEnum.AI.getValue(), loginUser.getId());
                        }
                    } catch (Exception e) {
                        log.error("记录失败信息时出错，appId: {}", appId, e);
                    }
                    // 失败文案只进展示表 chat_history，不进原始历史，避免污染下一轮模型记忆
                });
    }

    /**
     * 按固定间隔把"已生成的展示文本"写进 chat_history。
     * 只在内容发生变化且有内容时才写；写失败只记日志，绝不影响生成。
     */
    private void checkpointIfDue(ChatHistoryService chatHistoryService, long appId, User loginUser,
                                 StringBuilder displayText, List<DisplayBlock> displayBlocks,
                                 AtomicReference<Long> displayRowId, AtomicLong lastCheckpointAt) {
        long now = System.currentTimeMillis();
        if (now - lastCheckpointAt.get() < CHECKPOINT_INTERVAL_MS) {
            return;
        }
        String content = displayText.toString();
        if (StrUtil.isBlank(content)) {
            return;
        }
        lastCheckpointAt.set(now);
        try {
            // 检查点后缀只进 text 供前端识别「生成中…」，不污染 blocks
            String saved = ChatHistoryDisplayCodec.encode(displayBlocks, content + STREAMING_SUFFIX);
            saveOrUpdateDisplay(chatHistoryService, appId, loginUser, saved, displayRowId);
        } catch (Exception e) {
            log.warn("生成中段落库失败（不影响生成），appId: {}, 原因: {}", appId, e.toString());
        }
    }

    /**
     * 追加展示分段：连续同类文本合并为一段，避免 SSE 每个 token 都生成一个块。
     */
    private void appendDisplayBlock(List<DisplayBlock> blocks, String type, String text) {
        if (StrUtil.isEmpty(text)) {
            return;
        }
        if (!blocks.isEmpty()) {
            DisplayBlock last = blocks.get(blocks.size() - 1);
            if (type.equals(last.type())) {
                blocks.set(blocks.size() - 1, new DisplayBlock(type, last.text() + text));
                return;
            }
        }
        blocks.add(new DisplayBlock(type, text));
    }

    /**
     * 追加结构化工具块（不与相邻块合并：同一工具多次调用应各自成行）。
     */
    private void appendToolBlock(List<DisplayBlock> blocks, String summary, String toolName,
                                 String status, String detail) {
        blocks.add(new DisplayBlock(ChatHistoryDisplayCodec.BLOCK_TYPE_TOOL, summary, toolName, status, detail));
    }

    /**
     * 工具详情（如 writeFile 的完整文件内容、modifyFile 的替换前后全文）会随展示信封落库，
     * 并在每次拉历史时整包返回给前端。一整轮生成写十几个文件就是几百 KB 一条消息，
     * 历史接口会被撑到秒级。这里把详情截断到上限，只保留可读的开头部分。
     */
    private String truncateToolDetail(String detail) {
        if (detail == null || detail.length() <= MAX_TOOL_DETAIL_CHARS) {
            return detail;
        }
        return detail.substring(0, MAX_TOOL_DETAIL_CHARS) + "\n\n…（内容过长，已截断）";
    }

    /**
     * 构造推送给前端的 tool 帧（SSE 内层 JSON）。
     */
    private String buildToolFrame(String callId, String toolName, String status, String text, String detail) {
        JSONObject frame = new JSONObject();
        frame.set("type", "tool");
        frame.set("id", callId);
        frame.set("toolName", toolName);
        frame.set("status", status);
        frame.set("text", text);
        if (StrUtil.isNotBlank(detail)) {
            frame.set("detail", detail);
        }
        return frame.toString();
    }

    /**
     * 工具执行中提示：此时 arguments 还在流式分片里，拿不到路径等参数，只能用显示名。
     */
    private String resolvePendingToolText(String toolName) {
        if (toolName == null) {
            return "正在调用工具…";
        }
        BaseTool tool = toolManager.getTool(toolName);
        if (tool != null) {
            return "正在" + tool.getDisplayName() + "…";
        }
        if ("activate_skill".equals(toolName)) {
            return "正在激活 Skill…";
        }
        if ("read_skill_resource".equals(toolName)) {
            return "正在读取 Skill 资源…";
        }
        log.warn("未找到对应的工具: {}", toolName);
        return "正在调用工具…";
    }

    private JSONObject parseArguments(String arguments) {
        if (StrUtil.isBlank(arguments)) {
            return new JSONObject();
        }
        try {
            return JSONUtil.parseObj(arguments);
        } catch (Exception e) {
            log.warn("解析工具参数失败: {}", e.toString());
            return new JSONObject();
        }
    }

    private String safeArg(JSONObject arguments, String key) {
        if (arguments == null) {
            return "";
        }
        return StrUtil.blankToDefault(arguments.getStr(key), "");
    }

    /**
     * 写入展示用 AI 消息：没有检查点就插入并把 id 记下来，之后一律更新同一行。
     */
    private void saveOrUpdateDisplay(ChatHistoryService chatHistoryService, long appId, User loginUser,
                                     String content, AtomicReference<Long> displayRowId) {
        Long rowId = displayRowId.get();
        if (rowId == null) {
            ChatHistory row = ChatHistory.builder()
                    .appId(appId)
                    .userId(loginUser.getId())
                    .message(content)
                    .messageType(ChatHistoryMessageTypeEnum.AI.getValue())
                    .build();
            if (chatHistoryService.save(row)) {
                displayRowId.set(row.getId());
            }
        } else {
            // 只带 id 和 message：updateById 默认忽略 null 字段，不会动 createTime 等
            chatHistoryService.updateById(ChatHistory.builder().id(rowId).message(content).build());
        }
    }

    /**
     * 把流过程中收集到的内容落库。正常结束、中断、失败共用同一套逻辑，
     * 区别只在末尾追加哪个标记。
     *
     * @param chatHistoryService         面向用户的会话历史
     * @param chatHistoryOriginalService 用于回放记忆的原始历史
     * @param appId          应用 ID
     * @param loginUser      登录用户
     * @param toolRecords    已发生的工具调用记录
     * @param displayText    给前端展示的完整文本
     * @param aiText         用于回放记忆的 AI 正文
     * @param interrupted    是否用户中断
     * @param failureReason  模型侧失败原因；非 null 表示本次生成失败
     * @return 实际写入的 AI 文本（含标记）；没有任何内容时返回 null
     */
    private String persistCollected(ChatHistoryService chatHistoryService,
                                    ChatHistoryOriginalService chatHistoryOriginalService,
                                    long appId, User loginUser,
                                    List<ChatHistoryOriginal> toolRecords,
                                    StringBuilder displayText, StringBuilder aiText,
                                    List<DisplayBlock> displayBlocks,
                                    boolean interrupted, String failureReason,
                                    AtomicReference<Long> displayRowId) {
        try {
            String aiContent = aiText.toString();
            String displayContent = displayText.toString();
            // 失败优先于中断：两者同时出现时（失败后用户又点停止）以失败为准，
            // 否则用户会看到「本次生成已中断」，误以为是自己的操作导致内容不全
            String marker = failureReason != null
                    ? ERROR_MARKER + failureReason
                    : (interrupted ? INTERRUPT_MARKER : "");
            // 展示表保留失败/中断标记，让用户能看出本轮为什么没写完
            if (!marker.isEmpty() && StrUtil.isNotBlank(displayContent)) {
                displayContent = displayContent + marker;
                appendDisplayBlock(displayBlocks, ChatHistoryDisplayCodec.BLOCK_TYPE_CONTENT, marker);
            }
            // 原始历史（用于下一轮模型回放）只写干净的 AI 正文与中断收尾：
            // 1) 失败文案不能作为 assistant 消息回放，否则「继续」时模型会反复看到自己失败的记录；
            // 2) 中断时即使 AI 正文为空，也要落一条中断标记，把可能悬空的工具回合闭合。
            String originalAiContent = aiContent;
            if (interrupted && failureReason == null) {
                originalAiContent = StrUtil.isBlank(aiContent)
                        ? INTERRUPT_MARKER.trim()
                        : aiContent + INTERRUPT_MARKER;
            }
            // 工具调用信息入库
            if (!toolRecords.isEmpty()) {
                toolRecords.forEach(chatHistory -> {
                    chatHistory.setAppId(appId);
                    chatHistory.setUserId(loginUser.getId());
                });
                chatHistoryOriginalService.addOriginalChatMessageBatch(toolRecords);
            }
            // 模型在首包就失败时一个字都没产出，此时展示表至少要落一条失败记录，
            // 否则用户刷新页面后这一轮完全消失，无法判断"点了发送但没反应"
            if (failureReason != null && StrUtil.isBlank(displayContent)) {
                displayContent = "> ⚠ 本次生成失败：" + failureReason;
            }
            // Ai response 入库（仅写干净的正文与中断收尾）
            if (StrUtil.isNotBlank(originalAiContent)) {
                chatHistoryOriginalService.addOriginalChatMessage(appId, originalAiContent,
                        ChatHistoryMessageTypeEnum.AI.getValue(), loginUser.getId());
            }
            // 展示用消息：如果生成过程中已经写过检查点，就更新同一行，避免重复。
            // 有思考过程时编码成分段信封，否则仍写纯文本（兼容存量数据）
            if (StrUtil.isNotBlank(displayContent)) {
                String displayToSave = ChatHistoryDisplayCodec.encode(displayBlocks, displayContent);
                saveOrUpdateDisplay(chatHistoryService, appId, loginUser, displayToSave, displayRowId);
            }
            if (failureReason != null) {
                log.info("模型调用失败，已落库已生成内容，appId: {}, 长度: {}, 原因: {}",
                        appId, displayContent.length(), failureReason);
            } else if (interrupted) {
                log.info("生成被中断，已落库已生成内容，appId: {}, 长度: {}", appId, displayContent.length());
            }
            return StrUtil.isBlank(originalAiContent) ? null : originalAiContent;
        } catch (Exception e) {
            // 落库失败不能影响取消流程本身（此时连接已经断了，抛出去也没人接）
            log.error("保存对话历史失败，appId: {}, 中断: {}, 原因: {}", appId, interrupted, e.toString());
            return null;
        }
    }

    /**
     * 解析并收集 TokenStream 数据
     */
    private String handleJsonMessageChunk(String chunk,
                                          StringBuilder chatHistoryStringBuilder,
                                          StringBuilder aiResponseStringBuilder,
                                          List<ChatHistoryOriginal> originalChatHistoryList,
                                          Set<String> seenToolCallIds,
                                          AtomicBoolean interrupted,
                                          AtomicReference<String> errorReason,
                                          List<DisplayBlock> displayBlocks) {
        // 解析 JSON
        StreamMessage streamMessage = JSONUtil.toBean(chunk, StreamMessage.class);
        StreamMessageTypeEnum typeEnum = StreamMessageTypeEnum.getEnumByValue(streamMessage.getType());
        switch (typeEnum) {
            case AI_RESPONSE -> {
                AiResponseMessage aiMessage = JSONUtil.toBean(chunk, AiResponseMessage.class);
                String data = aiMessage.getData();
                // 直接拼接响应（展示正文 + 展示分段 + 记忆回放正文）
                chatHistoryStringBuilder.append(data);
                appendDisplayBlock(displayBlocks, ChatHistoryDisplayCodec.BLOCK_TYPE_CONTENT, data);
                aiResponseStringBuilder.append(data);
                return data;
            }
            case TOOL_REQUEST -> {
                ToolRequestMessage toolRequestMessage = JSONUtil.toBean(chunk, ToolRequestMessage.class);
                String toolName = toolRequestMessage.getName();
                String callId = toolRequestMessage.getId();
                // 同一调用 id 的流式分片只推一次「执行中」；不写入展示正文与 blocks
                if (callId != null && !seenToolCallIds.add(callId)) {
                    return "";
                }
                return buildToolFrame(callId, toolName, BaseTool.STATUS_PENDING,
                        resolvePendingToolText(toolName), null);
            }
            case TOOL_EXECUTED -> {
                // 处理工具调用信息（写入记忆回放用的工具调用记录）
                processToolExecutionMessage(aiResponseStringBuilder, chunk, originalChatHistoryList);
                ToolExecutedMessage toolExecutedMessage = JSONUtil.toBean(chunk, ToolExecutedMessage.class);
                String toolName = toolExecutedMessage.getName();
                String callId = toolExecutedMessage.getId();
                String resultText = toolExecutedMessage.getResult();
                JSONObject arguments = parseArguments(toolExecutedMessage.getArguments());
                BaseTool tool = toolManager.getTool(toolName);
                String summary;
                String detail = null;
                String status = BaseTool.STATUS_SUCCESS;
                if (tool != null) {
                    summary = tool.generateToolSummary(arguments);
                    detail = tool.generateToolDetail(arguments);
                    status = tool.generateToolStatus(resultText);
                } else if ("activate_skill".equals(toolName)) {
                    summary = "使用 Skill：" + safeArg(arguments, "skill_name");
                } else if ("read_skill_resource".equals(toolName)) {
                    String path = safeArg(arguments, "relative_path");
                    summary = path.isBlank()
                            ? "调用 Skill：" + safeArg(arguments, "skill_name")
                            : "阅读 Skill 文档：" + safeArg(arguments, "skill_name") + "/" + path;
                } else {
                    log.warn("未找到对应的工具: {}, 使用默认格式化", toolName);
                    summary = "工具执行结果：" + toolName;
                    detail = arguments == null ? null : "参数：" + arguments;
                }
                // 展示正文（纯文本、无 emoji）用于 text 字段、检查点比对与旧逻辑兜底
                chatHistoryStringBuilder.append("\n\n").append(summary).append("\n\n");
                detail = truncateToolDetail(detail);
                appendToolBlock(displayBlocks, summary, toolName, status, detail);
                return buildToolFrame(callId, toolName, status, summary, detail);
            }
            case INTERRUPTED -> {
                // 中断哨兵：只置位，不返回任何内容（filter 会丢掉空串，前端看不到这一帧）
                interrupted.set(true);
                return "";
            }
            case ERROR -> {
                // 错误帧：记下原因供 doOnComplete 落库；同时把原始帧透传给前端，
                // 让前端能区分「模型不可用」和「网络断开」并给出对应文案。
                StreamErrorMessage errorMessage = JSONUtil.toBean(chunk, StreamErrorMessage.class);
                errorReason.set(StrUtil.isBlank(errorMessage.getData()) ? "未知错误" : errorMessage.getData());
                return chunk;
            }
            case THINKING -> {
                // 推理过程：记录到展示分段（不进记忆回放），并透传原始 JSON 供前端实时渲染
                String thinkingText = JSONUtil.parseObj(chunk).getStr("data");
                appendDisplayBlock(displayBlocks, ChatHistoryDisplayCodec.BLOCK_TYPE_THINKING, thinkingText);
                return chunk;
            }
            default -> {
                log.error("不支持的消息类型: {}", typeEnum);
                return "";
            }
        }
    }


    /**
     * 解析处理工具调用相关信息
     * @param aiResponseStringBuilder
     * @param chunk
     * @param originalChatHistoryList
     */
    private void processToolExecutionMessage(StringBuilder aiResponseStringBuilder, String chunk, List<ChatHistoryOriginal> originalChatHistoryList) {
        // 解析 chunk
        ToolExecutedMessage toolExecutedMessage = JSONUtil.toBean(chunk, ToolExecutedMessage.class);
        // 构造工具调用请求对象(工具调用结果的数据就是从调用请求里拿的，所以直接在这里处理调用请求信息)
        String aiResponseStr = aiResponseStringBuilder.toString();
        ToolRequestMessage toolRequestMessage = new ToolRequestMessage();
        toolRequestMessage.setId(toolExecutedMessage.getId());
        toolRequestMessage.setName(toolExecutedMessage.getName());
        toolRequestMessage.setArguments(toolExecutedMessage.getArguments());
        toolRequestMessage.setText(aiResponseStr);
        // 转换成 JSON
        String toolRequestJsonStr = JSONUtil.toJsonStr(toolRequestMessage);
        // 构造 ChatHistory 存入列表
        ChatHistoryOriginal toolRequestHistory = ChatHistoryOriginal.builder()
                .message(toolRequestJsonStr)
                .messageType(ChatHistoryMessageTypeEnum.TOOL_EXECUTION_REQUEST.getValue())
                .build();
        originalChatHistoryList.add(toolRequestHistory);
        ChatHistoryOriginal toolResultHistory = ChatHistoryOriginal.builder()
                .message(chunk)
                .messageType(ChatHistoryMessageTypeEnum.TOOL_EXECUTION_RESULT.getValue())
                .build();
        originalChatHistoryList.add(toolResultHistory);
        // AI 响应内容暂时结束，置空 aiResponseStringBuilder
        aiResponseStringBuilder.setLength(0);
    }
}

