package com.ai.codeplatform.ai.model;

import cn.hutool.core.util.StrUtil;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import com.ai.codeplatform.model.entity.UserModelConfig;

import java.sql.Timestamp;
import java.time.LocalDateTime;

/**
 * 一次生成请求所选用的模型引用：平台内置模型或用户自定义模型配置。
 *
 * 为什么不再只传 modelName 字符串：
 * - 用户自定义模型名可能与平台模型同名，只靠 modelName 无法区分来源；
 * - 自定义模型需要 configId 定位密钥与 baseUrl，配置变更时还要用版本号隔离缓存。
 */
public record ModelRef(String source, Long configId, String modelName, Long configVersion) {

    public static final String SOURCE_PLATFORM = "platform";
    public static final String SOURCE_CUSTOM = "custom";

    /** 平台内置模型 */
    public static ModelRef platform(String modelName) {
        return new ModelRef(SOURCE_PLATFORM, null, modelName, null);
    }

    /** 用户自定义模型配置 */
    public static ModelRef custom(UserModelConfig config) {
        return new ModelRef(SOURCE_CUSTOM, config.getId(), config.getModelName(), versionOf(config.getUpdateTime()));
    }

    /** 仅用于从字符串解析出 custom 引用时占位，随后由调用方补齐配置信息 */
    public static ModelRef customPlaceholder(Long configId) {
        return new ModelRef(SOURCE_CUSTOM, configId, null, null);
    }

    public static ModelRef custom(UserModelConfig config, String overrideModelName) {
        String name = StrUtil.isNotBlank(overrideModelName) ? overrideModelName.trim() : config.getModelName();
        return new ModelRef(SOURCE_CUSTOM, config.getId(), name, versionOf(config.getUpdateTime()));
    }

    public boolean isCustom() {
        return SOURCE_CUSTOM.equals(source);
    }

    /**
     * 解析对外的 modelRef 字符串：
     * - {@code platform:deepseek-v4.1-flash}
     * - {@code custom:1234567890123456789}
     * - 不带前缀时按平台模型名处理（兼容旧调用方）
     */
    public static ModelRef parse(String ref) {
        if (StrUtil.isBlank(ref)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "模型引用不能为空");
        }
        String value = ref.trim();
        if (value.startsWith(SOURCE_CUSTOM + ":")) {
            String idStr = value.substring((SOURCE_CUSTOM + ":").length()).trim();
            long configId;
            try {
                configId = Long.parseLong(idStr);
            } catch (NumberFormatException e) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "自定义模型配置 id 无效");
            }
            if (configId <= 0) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "自定义模型配置 id 无效");
            }
            return customPlaceholder(configId);
        }
        if (value.startsWith(SOURCE_PLATFORM + ":")) {
            String modelName = value.substring((SOURCE_PLATFORM + ":").length()).trim();
            if (modelName.isEmpty()) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "平台模型名称不能为空");
            }
            return platform(modelName);
        }
        if (value.contains(":")) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "模型引用格式无效，应为 platform:<model> 或 custom:<id>");
        }
        return platform(value);
    }

    /**
     * 用于 AiService 缓存键（appId 之外的部分）：配置变更（updateTime 变化）会自然换键。
     */
    public String cachePart() {
        if (isCustom()) {
            return "custom-" + configId + "@" + (configVersion == null ? 0L : configVersion);
        }
        return "platform-" + modelName;
    }

    /**
     * 写入用量 / 操作日志的模型标识（sys_operation_log.modelName 为 varchar(64)）。
     */
    public String displayName() {
        if (isCustom()) {
            String name = "custom:" + (modelName == null ? "?" : modelName);
            return StrUtil.maxLength(name, 64);
        }
        return modelName;
    }

    private static Long versionOf(LocalDateTime updateTime) {
        return updateTime == null ? 0L : Timestamp.valueOf(updateTime).getTime();
    }
}
