package com.ai.codeplatform.service;

import com.mybatisflex.core.service.IService;
import com.ai.codeplatform.model.entity.AppAttachment;
import com.ai.codeplatform.model.entity.ChatHistoryOriginal;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;

import java.util.List;

/**
 * 原始对话历史 服务层。
 * 为 vue 工程模式恢复对话记忆(包含工具调用信息)
 *
 * @author agx
 */
public interface ChatHistoryOriginalService extends IService<ChatHistoryOriginal> {


    /**
     * 添加对话历史
     *
     * @param appId
     * @param message
     * @param messageType
     * @param userId
     * @return
     */
    boolean addOriginalChatMessage(Long appId, String message, String messageType, Long userId);

    /**
     * 批量添加对话历史
     *
     * @param chatHistoryOriginalList
     * @return
     */
    boolean addOriginalChatMessageBatch(List<ChatHistoryOriginal> chatHistoryOriginalList);

    /**
     * 根据 appId 关联删除对话历史记录
     *
     * @param appId
     * @return
     */
    boolean deleteByAppId(Long appId);

    /**
     * 读取某个应用首条用户消息的附件。
     *
     * 用于「换方案」：方案阶段是 stateless 的，但换方案时用户不会再上传一次参考图/文档，
     * 需要按 appId 把首次创建时那批附件取回来，让模型重新"看到"同样的参考。
     * 只取首条 user 消息：那是应用的原始需求所在的轮次，后续对话里追加的附件不属于初始需求。
     *
     * @param appId 应用 ID
     * @return 附件列表（按创建顺序）；无首条 user 消息或无附件时返回空列表
     */
    List<AppAttachment> listFirstUserMessageAttachments(Long appId);

    /**
     * 将 APP 的对话历史加载到缓存中（推荐）。
     * 走 {@link com.ai.codeplatform.config.ChatHistoryReplayProperties} 的 token 预算策略，
     * 保证回放窗口里一定有 user / ai 的语义主线。
     *
     * @param appId
     * @param chatMemory
     * @return 实际加载的记录数
     */
    int loadOriginalChatHistoryToMemory(Long appId, MessageWindowChatMemory chatMemory);

    /**
     * 将 APP 的对话历史加载到缓存中。
     *
     * @param appId
     * @param chatMemory
     * @param maxCount 扫描窗口上限（记录条数），会与配置的 scanLimit 取较小值
     * @return 实际加载的记录数
     */
    int loadOriginalChatHistoryToMemory(Long appId, MessageWindowChatMemory chatMemory, int maxCount);
}


