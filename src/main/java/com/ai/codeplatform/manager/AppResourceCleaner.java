package com.ai.codeplatform.manager;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import com.ai.codeplatform.constant.AppConstant;
import com.ai.codeplatform.model.entity.App;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.File;

/**
 * 应用资源清理器：删除本地生成目录、部署目录、COS 封面。
 *
 * 抽成独立组件是因为删应用和删用户两条链路都要做同样的事：
 * 之前这段逻辑写在 AppController 的私有方法里，删用户时无法复用，只能复制一份。
 *
 * 只清理文件系统与对象存储，不动数据库：调用方负责先删库，再调这里。
 * 所有失败只记日志，不向上抛——资源残留属于"可接受的脏数据"，不该把业务删除带崩。
 */
@Slf4j
@Component
public class AppResourceCleaner {

    @Resource
    private CosManager cosManager;

    /**
     * 清理一个应用占用的全部外部资源：
     * 本地生成目录、部署目录、COS 上的封面截图。
     */
    public void cleanup(App app) {
        if (app == null || app.getId() == null) {
            return;
        }
        cleanupOutputDir(app);
        cleanupDeployDir(app);
        cleanupCover(app);
    }

    private void cleanupOutputDir(App app) {
        String dirName = app.getCodeGenType() + "_" + app.getId();
        String outputDir = AppConstant.CODE_OUTPUT_ROOT_DIR + File.separator + dirName;
        if (!FileUtil.exist(new File(outputDir))) {
            log.info("不存在的应用输出目录：{}", outputDir);
            return;
        }
        if (!FileUtil.del(outputDir)) {
            log.warn("删除应用输出目录失败，应用目录：{}", outputDir);
            return;
        }
        log.info("删除应用输出目录成功，应用目录：{}", outputDir);
    }

    private void cleanupDeployDir(App app) {
        if (app.getDeployKey() == null) {
            log.info("应用未部署，不存在部署密钥，不需要删除部署目录");
            return;
        }
        String deployDir = AppConstant.CODE_DEPLOY_ROOT_DIR + File.separator + app.getDeployKey();
        if (!FileUtil.exist(new File(deployDir))) {
            log.info("不存在的应用部署目录：{}", deployDir);
            return;
        }
        if (!FileUtil.del(deployDir)) {
            log.warn("删除应用部署文件失败，部署目录：{}", deployDir);
            return;
        }
        log.info("删除应用部署文件成功，部署目录：{}", deployDir);
    }

    private void cleanupCover(App app) {
        String cover = app.getCover();
        if (StrUtil.isBlank(cover)) {
            log.info("应用无封面，跳过 COS 清理，应用ID：{}", app.getId());
            return;
        }
        if (cosManager.deleteObjectByUrl(cover)) {
            log.info("删除应用封面成功，应用ID：{}，封面：{}", app.getId(), cover);
        } else {
            log.warn("删除应用封面失败，应用ID：{}，封面：{}", app.getId(), cover);
        }
    }

    /**
     * 清理用户头像对象。
     *
     * 头像是用户个人的 COS 对象，不随应用删除而消失，删用户时必须单独处理。
     */
    public void cleanupUserAvatar(String avatarUrl) {
        if (StrUtil.isBlank(avatarUrl)) {
            return;
        }
        if (cosManager.deleteObjectByUrl(avatarUrl)) {
            log.info("删除用户头像成功：{}", avatarUrl);
        } else {
            log.warn("删除用户头像失败：{}", avatarUrl);
        }
    }
}