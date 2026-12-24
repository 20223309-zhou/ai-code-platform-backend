package com.ai.codeplatform.task;

import com.ai.codeplatform.manager.CosManager;
import com.qcloud.cos.model.COSObjectSummary;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 方案阶段临时图片清理任务。
 *
 * 方案预选（/app/chat/plan）为了给模型看图，会先把图片上传到 COS 的 plan_photo/ 前缀。
 * 用户选定方案并创建应用后，生成阶段会把这批对象复制到 chat_photo/{userId}/ 再引用，
 * 所以清理 plan_photo/ 不会影响已建应用里的附件图。
 *
 * 按对象年龄过滤，而不是全量清空：只删最后修改时间早于保留时长的对象。
 * 这样用户即使在方案页停留很久（选了方案、写了很多补充要求）也不会因为临时图被删
 * 而在创建应用时丢参考图。默认保留 2 小时，可通过 app.cos.plan-photo-retention-hours 调整。
 *
 * 并发与幂等：任务由 Spring 单线程调度器串行触发，不存在自我并发；删除是幂等的，
 * 单批失败只记 WARN，下一轮会重新扫到并再删。
 */
@Slf4j
@Component
public class PlanPhotoCleanupTask {

    /**
     * 方案阶段临时图片在 COS 上的对象键前缀。
     * 与 AppController#generateAppPlan 里上传时的 path 保持一致，改一处必须改两处。
     */
    private static final String PLAN_PHOTO_PREFIX = "plan_photo/";

    /**
     * COS 批量删除单次上限 1000，超出需分片，否则请求会被拒绝。
     */
    private static final int DELETE_BATCH_SIZE = 1000;

    /**
     * 临时图保留时长（小时）。清理只删早于该时长的对象：
     * 方案页停留时间不可能超过 2 小时，留足余量后仍能每天回收绝大多数临时图。
     */
    @Value("${app.cos.plan-photo-retention-hours:2}")
    private long retentionHours;

    private final CosManager cosManager;

    public PlanPhotoCleanupTask(CosManager cosManager) {
        this.cosManager = cosManager;
    }

    /**
     * 每 20 分钟清理一次。用 fixedDelay 而非 fixedRate：上一轮没跑完时不应叠加执行，
     * 清理量的波动也不该让后续任务排队。
     */
    @Scheduled(fixedDelay = 20 * 60 * 1000L, initialDelay = 5 * 60 * 1000L)
    public void cleanupPlanPhotos() {
        List<COSObjectSummary> objects;
        try {
            objects = cosManager.listObjects(PLAN_PHOTO_PREFIX);
        } catch (Exception e) {
            log.error("扫描方案临时图片失败，本轮跳过", e);
            return;
        }
        if (objects.isEmpty()) {
            return;
        }

        // 年龄阈值：早于 now - retentionHours 的对象才删
        long expireBefore = System.currentTimeMillis() - retentionHours * 60 * 60 * 1000L;
        List<String> expiredKeys = new ArrayList<>();
        for (COSObjectSummary object : objects) {
            Date lastModified = object.getLastModified();
            if (lastModified != null && lastModified.getTime() < expireBefore) {
                expiredKeys.add(object.getKey());
            }
        }
        if (expiredKeys.isEmpty()) {
            log.debug("方案临时图片共 {} 个，均未超过保留时长 {} 小时，本轮不删除",
                    objects.size(), retentionHours);
            return;
        }

        int deleted = 0;
        for (int start = 0; start < expiredKeys.size(); start += DELETE_BATCH_SIZE) {
            List<String> batch = new ArrayList<>(
                    expiredKeys.subList(start, Math.min(start + DELETE_BATCH_SIZE, expiredKeys.size())));
            try {
                cosManager.deleteObjects(batch);
                deleted += batch.size();
            } catch (Exception e) {
                // 批次失败不中断其余批次：已删掉的不会回滚，未删的下一轮会再扫到
                log.warn("批量删除方案临时图片失败，本批 {} 个，原因: {}", batch.size(), e.toString());
            }
        }
        log.info("方案临时图片清理完成：共 {} 个，超龄 {} 个，成功删除 {} 个（保留 {} 小时）",
                objects.size(), expiredKeys.size(), deleted, retentionHours);
    }
}