package com.ai.codeplatform.task;

import com.ai.codeplatform.manager.CosManager;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 方案阶段临时图片清理任务。
 *
 * 方案预选（/app/chat/plan）为了给模型看图，会先把图片上传到 COS 的 plan_photo/ 前缀。
 * 用户选定方案并创建应用后，生成阶段会把这批对象复制到 chat_photo/{userId}/ 再引用，
 * 所以这里可以放心把 plan_photo/ 整个清空：清理只影响「还没被创建的应用接管」的临时对象，
 * 已接管的那份副本不受影响。
 *
 * 清理周期 20 分钟，远大于「方案生成到创建应用」的正常操作窗口；即使用户在这段窗口里
 * 停留过久导致临时图被删，生成阶段的复制会失败并跳过该图（只丢一张参考图，不会阻塞生成）。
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
        List<String> keys;
        try {
            keys = cosManager.listObjectKeys(PLAN_PHOTO_PREFIX);
        } catch (Exception e) {
            log.error("扫描方案临时图片失败，本轮跳过", e);
            return;
        }
        if (keys.isEmpty()) {
            return;
        }
        int deleted = 0;
        for (int start = 0; start < keys.size(); start += DELETE_BATCH_SIZE) {
            List<String> batch = new ArrayList<>(
                    keys.subList(start, Math.min(start + DELETE_BATCH_SIZE, keys.size())));
            try {
                cosManager.deleteObjects(batch);
                deleted += batch.size();
            } catch (Exception e) {
                // 批次失败不中断其余批次：已删掉的不会回滚，未删的下一轮会再扫到
                log.warn("批量删除方案临时图片失败，本批 {} 个，原因: {}", batch.size(), e.toString());
            }
        }
        log.info("方案临时图片清理完成：发现 {} 个，成功删除 {} 个", keys.size(), deleted);
    }
}