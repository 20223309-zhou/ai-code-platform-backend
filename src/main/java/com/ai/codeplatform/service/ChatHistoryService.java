package com.ai.codeplatform.service;

import com.ai.codeplatform.model.dto.chathistory.ChatHistoryQueryRequest;
import com.ai.codeplatform.model.entity.User;
import com.ai.codeplatform.model.vo.ChatHistoryVO;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.service.IService;
import com.ai.codeplatform.model.entity.ChatHistory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 对话历史 服务层。
 *
 * @author Administrator
 */
public interface ChatHistoryService extends IService<ChatHistory> {

    /**
     * 添加对话消息
     *
     * @param appId 应用 ID
     * @param message 消息内容
     * @param messageType 消息类型
     * @param userId 用户 ID
     * @return 是否添加成功
     */
    boolean addChatMessage(Long appId, String message, String messageType, Long userId);

    /**
     * 根据应用 ID 删除对话消息
     *
     * @param appId 应用 ID
     * @return 是否删除成功
     */
    boolean deleteByAppId(Long appId);

    /**
     * 获取查询条件
     *
     * @param chatHistoryQueryRequest 查询参数
     * @return 查询条件
     */
    QueryWrapper getQueryWrapper(ChatHistoryQueryRequest chatHistoryQueryRequest);

    /**
     * 获取应用下的对话历史
     *
     * @param appId 应用 ID
     * @param pageSize 每页大小
     * @param lastCreateTime 最后创建时间
     * @param loginUser 登录用户
     * @return 对话历史列表
     */
    Page<ChatHistory> listAppChatHistoryByPage(Long appId, int pageSize,
                                               LocalDateTime lastCreateTime,
                                               User loginUser);

    /**
     * 分页查询某个应用的对话历史（游标查询），返回脱离附件全文的 VO。
     * user 消息只保留用户原话，附件以元数据形式单独列出；避免把整段附件正文吐给前端。
     *
     * @param appId          应用ID
     * @param pageSize       页面大小
     * @param lastCreateTime 最后一条记录的创建时间
     * @param loginUser      登录用户
     * @return VO 分页
     */
    Page<ChatHistoryVO> listAppChatHistoryVOByPage(Long appId, int pageSize,
                                                   LocalDateTime lastCreateTime,
                                                   User loginUser);

    /**
     * 把对话历史实体列表转换为对前端友好的 VO（剥离附件全文、填充附件元数据）。
     *
     * @param histories 对话历史实体列表
     * @return VO 列表
     */
    List<ChatHistoryVO> toVOList(List<ChatHistory> histories);

    /**
     * 加载应用下的对话历史到内存中
     * @param appId 应用 ID
     * @param chatMemory 对话记忆
     * @param maxCount 最大加载数量
     * @return 加载的记录数量
     */
    int loadChatHistoryToMemory(Long appId, MessageWindowChatMemory chatMemory, int maxCount);
}
