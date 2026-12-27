package com.ai.codeplatform.ai.model;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import com.ai.codeplatform.model.entity.UserModelConfig;
import com.ai.codeplatform.service.UserModelConfigService;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * 用户自定义模型实例解析器：把 {@link ModelRef} + 库中配置变成 LangChain4j 的
 * {@link StreamingChatModel} / {@link ChatModel}。
 *
 * 缓存策略：每个模型实例内部自带 HTTP 客户端（项目经验：单实例 OkHttp 同 host 并发有限），
 * 不能每次请求都新建，否则线程/连接会持续增长。这里按
 * {@code configId@updateTime:modelName} 缓存，配置改动后版本变化自然换新实例，
 * 旧实例按访问时间过期回收；规模用 maximumSize 兜底。
 */
@Slf4j
@Component
public class ModelInstanceResolver {

    private static final long DEFAULT_TIMEOUT_SECONDS = 180L;

    @Resource
    private UserModelConfigService userModelConfigService;

    private final Cache<String, StreamingChatModel> streamingCache = Caffeine.newBuilder()
            .maximumSize(300)
            .expireAfterAccess(Duration.ofMinutes(30))
            .build();

    private final Cache<String, ChatModel> chatCache = Caffeine.newBuilder()
            .maximumSize(300)
            .expireAfterAccess(Duration.ofMinutes(30))
            .build();

    /**
     * 解析流式模型实例。
     */
    public StreamingChatModel resolveStreaming(ModelRef ref) {
        if (ref == null || !ref.isCustom()) {
            throw new IllegalArgumentException("只有自定义模型才走该解析器");
        }
        String key = cacheKey(ref);
        StreamingChatModel cached = streamingCache.getIfPresent(key);
        if (cached != null) {
            return cached;
        }
        UserModelConfig config = loadConfig(ref);
        String apiKey = userModelConfigService.decryptApiKey(config);
        StreamingChatModel created = buildStreaming(config, apiKey);
        streamingCache.put(key, created);
        return created;
    }

    /**
     * 解析非流式模型实例。
     */
    public ChatModel resolveChat(ModelRef ref) {
        if (ref == null || !ref.isCustom()) {
            throw new IllegalArgumentException("只有自定义模型才走该解析器");
        }
        String key = cacheKey(ref);
        ChatModel cached = chatCache.getIfPresent(key);
        if (cached != null) {
            return cached;
        }
        UserModelConfig config = loadConfig(ref);
        String apiKey = userModelConfigService.decryptApiKey(config);
        ChatModel created = buildChat(apiKey, config);
        chatCache.put(key, created);
        return created;
    }

    /**
     * 配置被删除时清理该配置的缓存实例（实例缓存键以 configId 开头）。
     */
    public void evictConfig(Long configId) {
        if (configId == null) {
            return;
        }
        String prefix = configId + "@";
        evictByPrefix(streamingCache, prefix);
        evictByPrefix(chatCache, prefix);
    }

    private void evictByPrefix(Cache<String, ?> cache, String prefix) {
        Iterator<String> it = cache.asMap().keySet().iterator();
        while (it.hasNext()) {
            if (it.next().startsWith(prefix)) {
                it.remove();
            }
        }
    }

    private UserModelConfig loadConfig(ModelRef ref) {
        UserModelConfig config = userModelConfigService.getActiveForResolve(ref.configId());
        if (!"openai-compatible".equalsIgnoreCase(config.getProvider())) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "不支持的模型协议：" + config.getProvider());
        }
        return config;
    }

    private String cacheKey(ModelRef ref) {
        return ref.configId() + "@" + (ref.configVersion() == null ? 0L : ref.configVersion())
                + ":" + ref.modelName();
    }

    private OpenAiStreamingChatModel buildStreaming(UserModelConfig config, String apiKey) {
        JSONObject options = parseOptions(config);
        long timeoutSeconds = readInt(options, "timeoutSeconds", (int) DEFAULT_TIMEOUT_SECONDS);
        OpenAiStreamingChatModel.OpenAiStreamingChatModelBuilder builder = OpenAiStreamingChatModel.builder()
                .apiKey(apiKey)
                .baseUrl(config.getBaseUrl())
                .modelName(config.getModelName())
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .returnThinking(readBool(options, "returnThinking", true));
        applyCommonOptions(options, builder);
        applyThinking(builder, options);
        Boolean accumulate = readBoolOrNull(options, "accumulateToolCallId");
        if (accumulate != null) {
            builder.accumulateToolCallId(accumulate);
        }
        // 注意：自定义链路绝不打开 logRequests / logResponses，避免请求头里的 Key 或思考内容进日志
        return builder.build();
    }

    private OpenAiChatModel.OpenAiChatModelBuilder buildChatInternal(UserModelConfig config, String apiKey) {
        JSONObject options = parseOptions(config);
        long timeoutSeconds = readInt(options, "timeoutSeconds", (int) DEFAULT_TIMEOUT_SECONDS);
        OpenAiChatModel.OpenAiChatModelBuilder builder = OpenAiChatModel.builder()
                .apiKey(apiKey)
                .baseUrl(config.getBaseUrl())
                .modelName(config.getModelName())
                .maxRetries(0)
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .returnThinking(readBool(options, "returnThinking", true));
        applyCommonOptions(options, builder);
        applyThinkingForChat(builder, options);
        return builder;
    }

    private ChatModel buildChat(String apiKey, UserModelConfig config) {
        return buildChatInternal(config, apiKey).build();
    }

    private void applyCommonOptions(JSONObject options,
                                    OpenAiStreamingChatModel.OpenAiStreamingChatModelBuilder builder) {
        Double temperature = readDoubleOrNull(options, "temperature");
        if (temperature != null) {
            builder.temperature(temperature);
        }
        Double topP = readDoubleOrNull(options, "topP");
        if (topP != null) {
            builder.topP(topP);
        }
        Integer maxTokens = readIntOrNull(options, "maxTokens");
        if (maxTokens != null) {
            builder.maxTokens(maxTokens);
        }
        String reasoningEffort = readStr(options, "reasoningEffort");
        if (StrUtil.isNotBlank(reasoningEffort)) {
            builder.reasoningEffort(reasoningEffort);
        }
        Boolean parallelToolCalls = readBoolOrNull(options, "parallelToolCalls");
        if (parallelToolCalls != null) {
            builder.parallelToolCalls(parallelToolCalls);
        }
        Boolean strictTools = readBoolOrNull(options, "strictTools");
        if (strictTools != null) {
            builder.strictTools(strictTools);
        }
        Map<String, String> headers = readStringMap(options, "customHeaders");
        if (!headers.isEmpty()) {
            builder.customHeaders(headers);
        }
        Map<String, String> query = readStringMap(options, "customQueryParams");
        if (!query.isEmpty()) {
            builder.customQueryParams(query);
        }
    }

    private void applyCommonOptions(JSONObject options, OpenAiChatModel.OpenAiChatModelBuilder builder) {
        Double temperature = readDoubleOrNull(options, "temperature");
        if (temperature != null) {
            builder.temperature(temperature);
        }
        Double topP = readDoubleOrNull(options, "topP");
        if (topP != null) {
            builder.topP(topP);
        }
        Integer maxTokens = readIntOrNull(options, "maxTokens");
        if (maxTokens != null) {
            builder.maxTokens(maxTokens);
        }
        String reasoningEffort = readStr(options, "reasoningEffort");
        if (StrUtil.isNotBlank(reasoningEffort)) {
            builder.reasoningEffort(reasoningEffort);
        }
        Boolean parallelToolCalls = readBoolOrNull(options, "parallelToolCalls");
        if (parallelToolCalls != null) {
            builder.parallelToolCalls(parallelToolCalls);
        }
        Boolean strictTools = readBoolOrNull(options, "strictTools");
        if (strictTools != null) {
            builder.strictTools(strictTools);
        }
        Map<String, String> headers = readStringMap(options, "customHeaders");
        if (!headers.isEmpty()) {
            builder.customHeaders(headers);
        }
        Map<String, String> query = readStringMap(options, "customQueryParams");
        if (!query.isEmpty()) {
            builder.customQueryParams(query);
        }
    }

    private void applyThinking(OpenAiStreamingChatModel.OpenAiStreamingChatModelBuilder builder,
                               JSONObject options) {
        Boolean sendThinking = readBoolOrNull(options, "sendThinking");
        String fieldName = readStr(options, "thinkingFieldName");
        if (StrUtil.isNotBlank(fieldName)) {
            builder.sendThinking(Boolean.TRUE.equals(sendThinking), fieldName);
        } else if (sendThinking != null) {
            builder.sendThinking(sendThinking);
        }
    }

    private void applyThinkingForChat(OpenAiChatModel.OpenAiChatModelBuilder builder, JSONObject options) {
        Boolean sendThinking = readBoolOrNull(options, "sendThinking");
        String fieldName = readStr(options, "thinkingFieldName");
        if (StrUtil.isNotBlank(fieldName)) {
            builder.sendThinking(Boolean.TRUE.equals(sendThinking), fieldName);
        } else if (sendThinking != null) {
            builder.sendThinking(sendThinking);
        }
    }

    private JSONObject parseOptions(UserModelConfig config) {
        if (StrUtil.isBlank(config.getOptionsJson())) {
            return new JSONObject();
        }
        try {
            JSONObject obj = JSONUtil.parseObj(config.getOptionsJson());
            return obj == null ? new JSONObject() : obj;
        } catch (Exception e) {
            log.warn("模型配置 optionsJson 解析失败，忽略全部参数，configId: {}", config.getId());
            return new JSONObject();
        }
    }

    private Double readDoubleOrNull(JSONObject options, String key) {
        Object value = options.get(key);
        if (value == null) {
            return null;
        }
        try {
            return value instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(value));
        } catch (Exception e) {
            return null;
        }
    }

    private Integer readInt(JSONObject options, String key, int defaultValue) {
        Integer value = readIntOrNull(options, key);
        return value == null ? defaultValue : value;
    }

    private Integer readIntOrNull(JSONObject options, String key) {
        Object value = options.get(key);
        if (value == null) {
            return null;
        }
        try {
            return value instanceof Number n ? n.intValue() : Integer.parseInt(String.valueOf(value));
        } catch (Exception e) {
            return null;
        }
    }

    private Boolean readBool(JSONObject options, String key, boolean defaultValue) {
        Boolean value = readBoolOrNull(options, key);
        return value == null ? defaultValue : value;
    }

    private Boolean readBoolOrNull(JSONObject options, String key) {
        Object value = options.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.intValue() != 0;
        }
        String s = String.valueOf(value);
        if ("true".equalsIgnoreCase(s) || "false".equalsIgnoreCase(s)) {
            return Boolean.parseBoolean(s);
        }
        return null;
    }

    private String readStr(JSONObject options, String key) {
        Object value = options.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private Map<String, String> readStringMap(JSONObject options, String key) {
        Map<String, String> result = new HashMap<>();
        Object value = options.get(key);
        if (!(value instanceof Map<?, ?> map)) {
            return result;
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            result.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
        }
        return result;
    }
}
