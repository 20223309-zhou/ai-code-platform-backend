package com.ai.codeplatform.service;

import com.ai.codeplatform.model.entity.AppAttachment;
import com.mybatisflex.core.service.IService;

import java.util.List;

/**
 * 用户上传附件 服务层。
 */
public interface AppAttachmentService extends IService<AppAttachment> {

    /**
     * 统计某个用户的一组图片 URL 是否归属于该用户（用于删除应用时判断能否清理 COS 对象）。
     * 同一个 URL 可能被多条附件记录引用（同一张图被多次上传），所以按 URL 查时可能返回多条。
     *
     * @param userId 用户 id
     * @param url    图片 URL
     * @return 命中条数
     */
    int countByUserIdAndUrl(Long userId, String url);

    /**
     * 按 chat_history 行 id 查附件（前端展示某条用户提示词挂了哪些附件）。
     *
     * @param chatHistoryId chat_history 行 id
     * @return 附件列表，按创建时间正序
     */
    List<AppAttachment> listByChatHistoryId(Long chatHistoryId);

    /**
     * 批量按 chat_history 行 id 查附件（历史消息列表一次取回全部附件，避免逐条查询 N+1）。
     *
     * @param chatHistoryIds chat_history 行 id 集合
     * @return 附件列表（扁平），无匹配时返回空列表
     */
    List<AppAttachment> listByChatHistoryIds(java.util.Collection<Long> chatHistoryIds);

    /**
     * 按 chat_history_original 行 id 查附件（记忆回放还原用）。
     *
     * @param chatHistoryOriginalId chat_history_original 行 id
     * @return 附件列表，按创建时间正序
     */
    List<AppAttachment> listByChatHistoryOriginalId(Long chatHistoryOriginalId);

    /**
     * 批量按 chat_history_original 行 id 查附件（回放时按 token 预算估算附件正文用，
     * 避免为每条 user 记录单独查一次）。
     *
     * @param chatHistoryOriginalIds chat_history_original 行 id 集合
     * @return 附件列表（扁平），无匹配时返回空列表
     */
    List<AppAttachment> listByChatHistoryOriginalIds(java.util.Collection<Long> chatHistoryOriginalIds);

    /**
     * 按应用 id 查全部附件（删除应用时清理用）。
     *
     * @param appId 应用 id
     * @return 附件列表
     */
    List<AppAttachment> listByAppId(Long appId);

    /**
     * 按用户 id 查全部附件（删除用户时级联清理用）。
     *
     * @param userId 用户 id
     * @return 附件列表
     */
    List<AppAttachment> listByUserId(Long userId);

    /**
     * 按用户 id 逻辑删除全部附件（删除用户时级联）。
     *
     * @param userId 用户 id
     * @return 是否成功
     */
    boolean deleteByUserId(Long userId);

    /**
     * 按应用 id 逻辑删除全部附件（删除应用时级联）。
     *
     * @param appId 应用 id
     * @return 是否成功
     */
    boolean deleteByAppId(Long appId);
}