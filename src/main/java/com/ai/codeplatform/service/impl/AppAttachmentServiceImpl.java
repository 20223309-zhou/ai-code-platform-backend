package com.ai.codeplatform.service.impl;

import cn.hutool.core.collection.CollUtil;
import com.ai.codeplatform.mapper.AppAttachmentMapper;
import com.ai.codeplatform.model.entity.AppAttachment;
import com.ai.codeplatform.service.AppAttachmentService;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;

/**
 * 用户上传附件 服务层实现。
 */
@Slf4j
@Service
public class AppAttachmentServiceImpl extends ServiceImpl<AppAttachmentMapper, AppAttachment>
        implements AppAttachmentService {

    @Override
    public int countByUserIdAndUrl(Long userId, String url) {
        if (userId == null || url == null || url.isEmpty()) {
            return 0;
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq(AppAttachment::getUserId, userId)
                .eq(AppAttachment::getUrl, url);
        return Math.toIntExact(this.count(queryWrapper));
    }

    @Override
    public List<AppAttachment> listByChatHistoryId(Long chatHistoryId) {
        if (chatHistoryId == null || chatHistoryId <= 0) {
            return List.of();
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq(AppAttachment::getChatHistoryId, chatHistoryId)
                .orderBy(AppAttachment::getCreateTime, true)
                .orderBy(AppAttachment::getId, true);
        List<AppAttachment> list = this.list(queryWrapper);
        return CollUtil.isEmpty(list) ? List.of() : list;
    }

    @Override
    public List<AppAttachment> listByChatHistoryIds(Collection<Long> chatHistoryIds) {
        if (CollUtil.isEmpty(chatHistoryIds)) {
            return List.of();
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .in(AppAttachment::getChatHistoryId, chatHistoryIds)
                .orderBy(AppAttachment::getCreateTime, true)
                .orderBy(AppAttachment::getId, true);
        List<AppAttachment> list = this.list(queryWrapper);
        return CollUtil.isEmpty(list) ? List.of() : list;
    }

    @Override
    public List<AppAttachment> listByChatHistoryOriginalId(Long chatHistoryOriginalId) {
        if (chatHistoryOriginalId == null || chatHistoryOriginalId <= 0) {
            return List.of();
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq(AppAttachment::getChatHistoryOriginalId, chatHistoryOriginalId)
                .orderBy(AppAttachment::getCreateTime, true)
                .orderBy(AppAttachment::getId, true);
        List<AppAttachment> list = this.list(queryWrapper);
        return CollUtil.isEmpty(list) ? List.of() : list;
    }

    @Override
    public List<AppAttachment> listByChatHistoryOriginalIds(Collection<Long> chatHistoryOriginalIds) {
        if (CollUtil.isEmpty(chatHistoryOriginalIds)) {
            return List.of();
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .in(AppAttachment::getChatHistoryOriginalId, chatHistoryOriginalIds)
                .orderBy(AppAttachment::getCreateTime, true)
                .orderBy(AppAttachment::getId, true);
        List<AppAttachment> list = this.list(queryWrapper);
        return CollUtil.isEmpty(list) ? List.of() : list;
    }

    @Override
    public List<AppAttachment> listByAppId(Long appId) {
        if (appId == null || appId <= 0) {
            return List.of();
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq(AppAttachment::getAppId, appId)
                .orderBy(AppAttachment::getCreateTime, true)
                .orderBy(AppAttachment::getId, true);
        List<AppAttachment> list = this.list(queryWrapper);
        return CollUtil.isEmpty(list) ? List.of() : list;
    }

    @Override
    public List<AppAttachment> listByUserId(Long userId) {
        if (userId == null || userId <= 0) {
            return List.of();
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq(AppAttachment::getUserId, userId)
                .orderBy(AppAttachment::getCreateTime, true)
                .orderBy(AppAttachment::getId, true);
        List<AppAttachment> list = this.list(queryWrapper);
        return CollUtil.isEmpty(list) ? List.of() : list;
    }

    @Override
    public boolean deleteByUserId(Long userId) {
        if (userId == null || userId <= 0) {
            return false;
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq(AppAttachment::getUserId, userId);
        return this.remove(queryWrapper);
    }

    @Override
    public boolean deleteByAppId(Long appId) {
        if (appId == null || appId <= 0) {
            return false;
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq(AppAttachment::getAppId, appId);
        return this.remove(queryWrapper);
    }
}