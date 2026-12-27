package com.ai.codeplatform.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import com.ai.codeplatform.model.dto.modelconfig.ModelProbeRequest;
import com.ai.codeplatform.model.entity.UserModelConfig;
import com.ai.codeplatform.model.vo.ModelConnectivityVO;
import com.ai.codeplatform.model.vo.RemoteModelListVO;
import com.ai.codeplatform.service.ModelProbeService;
import com.ai.codeplatform.service.UserModelConfigService;
import com.ai.codeplatform.utils.OutboundUrlGuard;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 用户自定义模型探测服务实现。
 *
 * 安全约束（用户填写的 Base URL 属于不可信输入）：
 * - 仅允许 https（本地开发可通过 app.model-config.allow-http 放行 http）；
 * - 主机解析结果必须全部是公网地址，拒绝回环 / 私网 / 链路本地 / 云元数据地址；
 * - 不跟随重定向（Redirect.NEVER），302 到内网无法绕过；
 * - 单次请求 10~15 秒超时、响应体上限 2MB；
 * - 上游返回内容一律不回显（可能含内部地址 / Key 片段），只返回归类后的脱敏文案。
 */
@Slf4j
@Service
public class ModelProbeServiceImpl implements ModelProbeService {

    private static final int MAX_LIST_BODY_BYTES = 2 * 1024 * 1024;
    private static final int MAX_CHAT_BODY_BYTES = 512 * 1024;
    private static final int MAX_MODELS_RETURNED = 300;

    /** 明显不是对话模型的名称关键字，过滤掉避免前端下拉出现一堆 embedding / tts */
    private static final List<String> NON_CHAT_KEYWORDS = List.of(
            "embed", "tts", "whisper", "audio", "speech", "transcribe", "moderation",
            "rerank", "dall-e", "dalle", "sora", "imagen", "flux", "diffusion",
            "text-to-image", "image-gen", "realtime"
    );

    @Resource
    private UserModelConfigService userModelConfigService;

    @Value("${app.model-config.allow-http:false}")
    private boolean allowHttp;

    @Value("${app.model-config.probe-timeout-seconds:10}")
    private int probeTimeoutSeconds;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    // ------------------------------------------------------------------ 模型列表

    @Override
    public RemoteModelListVO fetchRemoteModels(Long userId, ModelProbeRequest request) {
        ProbeTarget target = resolveTarget(userId, request, false);
        URI uri = URI.create(target.baseUrl() + "/models");
        try {
            HttpRequest httpRequest = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(probeTimeoutSeconds))
                    .header("Authorization", "Bearer " + target.apiKey())
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<InputStream> response = httpClient.send(httpRequest,
                    HttpResponse.BodyHandlers.ofInputStream());
            int status = response.statusCode();
            byte[] body = OutboundUrlGuard.readAtMost(response.body(), MAX_LIST_BODY_BYTES);
            if (status == 401 || status == 403) {
                log.info("拉取模型列表鉴权失败，userId: {}, status: {}", userId, status);
                return new RemoteModelListVO(List.of(), true,
                        "鉴权失败（HTTP " + status + "），请检查 API Key");
            }
            if (status == 404 || status == 405) {
                return new RemoteModelListVO(List.of(), true,
                        "上游未提供模型列表接口（HTTP " + status + "），请手动填写模型名");
            }
            if (status == 429) {
                return new RemoteModelListVO(List.of(), true,
                        "上游限流（HTTP 429），请稍后再试或手动填写模型名");
            }
            if (status != 200) {
                log.info("拉取模型列表失败，userId: {}, status: {}", userId, status);
                return new RemoteModelListVO(List.of(), true,
                        "上游返回 HTTP " + status + "，请手动填写模型名");
            }
            List<String> models = parseModelIds(new String(body, StandardCharsets.UTF_8));
            if (models.isEmpty()) {
                return new RemoteModelListVO(List.of(), true,
                        "上游未返回可识别的模型列表，请手动填写模型名");
            }
            return new RemoteModelListVO(models, false, "共拉取到 " + models.size() + " 个模型");
        } catch (HttpTimeoutException e) {
            return new RemoteModelListVO(List.of(), true, "请求上游超时，请检查 Base URL 或稍后再试");
        } catch (ConnectException e) {
            return new RemoteModelListVO(List.of(), true, "无法连接到上游服务，请检查 Base URL");
        } catch (IOException e) {
            log.warn("拉取模型列表网络失败，userId: {}, 原因: {}", userId, e.toString());
            return new RemoteModelListVO(List.of(), true, "请求上游失败，请检查 Base URL 与网络");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new RemoteModelListVO(List.of(), true, "请求被中断");
        }
    }

    /**
     * 解析 {@code {data:[{id:"..."}]}}（或兼容 {@code {models:[{id|name}]}} / 字符串数组）。
     * 先去重、过滤非对话模型；过滤后为空时退回原始列表，避免把全部模型都过滤掉。
     */
    List<String> parseModelIds(String rawBody) {
        Set<String> all = new LinkedHashSet<>();
        try {
            JSONObject root = JSONUtil.parseObj(rawBody);
            if (root == null) {
                return List.of();
            }
            JSONArray array = root.getJSONArray("data");
            if (array == null) {
                array = root.getJSONArray("models");
            }
            if (array != null) {
                for (Object item : array) {
                    if (item instanceof CharSequence s) {
                        addIfNotBlank(all, s.toString());
                    } else if (item instanceof JSONObject obj) {
                        String id = obj.getStr("id");
                        if (StrUtil.isBlank(id)) {
                            id = obj.getStr("name");
                        }
                        addIfNotBlank(all, id);
                    }
                }
            }
        } catch (Exception e) {
            return List.of();
        }
        if (all.isEmpty()) {
            return List.of();
        }
        List<String> allList = new ArrayList<>(all);
        List<String> filtered = allList.stream()
                .filter(name -> !isNonChatModel(name))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .limit(MAX_MODELS_RETURNED)
                .toList();
        if (filtered.isEmpty()) {
            return allList.stream().sorted(String.CASE_INSENSITIVE_ORDER).limit(MAX_MODELS_RETURNED).toList();
        }
        return filtered;
    }

    private void addIfNotBlank(Set<String> target, String value) {
        if (StrUtil.isNotBlank(value) && value.trim().length() <= 128) {
            target.add(value.trim());
        }
    }

    private boolean isNonChatModel(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (String keyword : NON_CHAT_KEYWORDS) {
            if (lower.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ 连通性测试

    @Override
    public ModelConnectivityVO testConnectivity(Long userId, ModelProbeRequest request) {
        ProbeTarget target = resolveTarget(userId, request, true);
        ModelConnectivityVO result = doChatPing(target);
        Map<String, Object> capabilities = null;
        if (Boolean.TRUE.equals(request.getProbeCapabilities()) && Boolean.TRUE.equals(result.getOk())) {
            capabilities = probeStreamingCapabilities(target);
            result.setCapabilities(capabilities);
        }
        if (request.getConfigId() != null && targetsSavedConfig(userId, request, target)) {
            userModelConfigService.recordProbeResult(request.getConfigId(),
                    Boolean.TRUE.equals(result.getOk()),
                    result.getLatencyMs() == null ? null : Math.toIntExact(result.getLatencyMs()),
                    result.getOk() ? null : result.getMessage(),
                    capabilities);
        }
        return result;
    }

    /**
     * 只有测试目标与库中已保存配置完全一致时才回写探测结果：
     * 弹窗里改了 baseUrl / 模型名 / Key 但还没保存时，测的是「草稿」，
     * 不能把结果记到旧配置头上（否则状态与能力标签会张冠李戴）。
     */
    private boolean targetsSavedConfig(Long userId, ModelProbeRequest request, ProbeTarget target) {
        UserModelConfig saved = userModelConfigService.getOwned(userId, request.getConfigId());
        if (!target.baseUrl().equals(saved.getBaseUrl())
                || !target.modelName().equals(saved.getModelName())) {
            return false;
        }
        if (StrUtil.isNotBlank(request.getApiKey())
                && !request.getApiKey().trim().equals(userModelConfigService.decryptApiKey(saved))) {
            return false;
        }
        return true;
    }

    private ModelConnectivityVO doChatPing(ProbeTarget target) {
        ModelConnectivityVO vo = new ModelConnectivityVO();
        long start = System.nanoTime();
        try {
            JSONObject requestBody = new JSONObject();
            requestBody.set("model", target.modelName());
            requestBody.set("messages", List.of(Map.of("role", "user", "content", "ping")));
            requestBody.set("max_tokens", 4);
            requestBody.set("temperature", 0);
            requestBody.set("stream", false);

            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(target.baseUrl() + "/chat/completions"))
                    .timeout(Duration.ofSeconds(probeTimeoutSeconds + 5L))
                    .header("Authorization", "Bearer " + target.apiKey())
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody.toString(), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<InputStream> response = httpClient.send(httpRequest,
                    HttpResponse.BodyHandlers.ofInputStream());
            int status = response.statusCode();
            byte[] body = OutboundUrlGuard.readAtMost(response.body(), MAX_CHAT_BODY_BYTES);
            vo.setHttpStatus(status);
            vo.setLatencyMs(elapsedMillis(start));
            if (status != 200) {
                applyHttpError(vo, status);
                return vo;
            }
            boolean hasChoices = false;
            try {
                JSONObject root = JSONUtil.parseObj(new String(body, StandardCharsets.UTF_8));
                JSONArray choices = root.getJSONArray("choices");
                hasChoices = choices != null && !choices.isEmpty();
            } catch (Exception ignored) {
                // 非标准响应体，按失败处理
            }
            if (hasChoices) {
                vo.setOk(true);
                vo.setMessage("连接成功");
            } else {
                vo.setOk(false);
                vo.setErrorCode("INVALID_RESPONSE");
                vo.setMessage("上游返回 200 但响应格式不符合对话接口（缺少 choices）");
            }
            return vo;
        } catch (HttpTimeoutException e) {
            vo.setOk(false);
            vo.setLatencyMs(elapsedMillis(start));
            vo.setErrorCode("TIMEOUT");
            vo.setMessage("请求上游超时（" + probeTimeoutSeconds + "s），请检查 Base URL 或稍后再试");
            return vo;
        } catch (ConnectException e) {
            vo.setOk(false);
            vo.setLatencyMs(elapsedMillis(start));
            vo.setErrorCode("NETWORK_ERROR");
            vo.setMessage("无法连接到上游服务，请检查 Base URL");
            return vo;
        } catch (IOException e) {
            log.warn("模型连通性测试网络失败，userId 未知目标，原因: {}", e.toString());
            vo.setOk(false);
            vo.setLatencyMs(elapsedMillis(start));
            vo.setErrorCode("NETWORK_ERROR");
            vo.setMessage("请求上游失败，请检查 Base URL 与网络");
            return vo;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            vo.setOk(false);
            vo.setLatencyMs(elapsedMillis(start));
            vo.setErrorCode("INTERRUPTED");
            vo.setMessage("请求被中断");
            return vo;
        }
    }

    private void applyHttpError(ModelConnectivityVO vo, int status) {
        vo.setOk(false);
        if (status == 401 || status == 403) {
            vo.setErrorCode("AUTH_FAILED");
            vo.setMessage("鉴权失败（HTTP " + status + "），请检查 API Key");
        } else if (status == 404) {
            vo.setErrorCode("NOT_FOUND");
            vo.setMessage("接口或模型不存在（HTTP 404），请检查 Base URL 与模型名");
        } else if (status == 402) {
            vo.setErrorCode("QUOTA_EXCEEDED");
            vo.setMessage("上游提示余额不足（HTTP 402）");
        } else if (status == 429) {
            vo.setErrorCode("RATE_LIMITED");
            vo.setMessage("上游限流（HTTP 429），请稍后再试");
        } else if (status == 400) {
            vo.setErrorCode("BAD_REQUEST");
            vo.setMessage("上游拒绝了请求（HTTP 400），请检查模型名与参数");
        } else if (status >= 500) {
            vo.setErrorCode("UPSTREAM_ERROR");
            vo.setMessage("上游服务异常（HTTP " + status + "），请稍后再试");
        } else {
            vo.setErrorCode("UPSTREAM_ERROR");
            vo.setMessage("上游返回 HTTP " + status);
        }
    }

    /**
     * 深度探测：发一次极短的流式 + tools 请求，观察返回中是否出现
     * 正文增量、tool_calls、思考字段（reasoning_content / reasoning / thinking）与 usage。
     * 只做能力观察，任何失败都降级成 capabilities 里的 probeError，不影响连通性结论。
     */
    private Map<String, Object> probeStreamingCapabilities(ProbeTarget target) {
        Map<String, Object> cap = new LinkedHashMap<>();
        cap.put("streaming", false);
        cap.put("toolCalling", false);
        cap.put("thinking", false);
        cap.put("thinkingField", null);
        cap.put("usage", false);
        try {
            JSONObject body = new JSONObject();
            body.set("model", target.modelName());
            body.set("stream", true);
            body.set("max_tokens", 64);
            body.set("messages", List.of(Map.of("role", "user", "content", "请调用 ping_tool 工具完成探测。")));
            body.set("tools", List.of(Map.of(
                    "type", "function",
                    "function", Map.of(
                            "name", "ping_tool",
                            "description", "连通性探测工具",
                            "parameters", Map.of("type", "object", "properties", Map.of())
                    )
            )));
            body.set("tool_choice", "auto");
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(target.baseUrl() + "/chat/completions"))
                    .timeout(Duration.ofSeconds(probeTimeoutSeconds + 5L))
                    .header("Authorization", "Bearer " + target.apiKey())
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<InputStream> response = httpClient.send(httpRequest,
                    HttpResponse.BodyHandlers.ofInputStream());
            int status = response.statusCode();
            if (status != 200) {
                cap.put("probeError", "深度探测请求被拒绝（HTTP " + status + "）");
                try (InputStream in = response.body()) {
                    OutboundUrlGuard.readAtMost(in, 64 * 1024);
                } catch (Exception ignored) {
                    // 丢弃响应体
                }
                return cap;
            }
            long deadline = System.nanoTime() + Duration.ofSeconds(probeTimeoutSeconds + 3L).toNanos();
            int lines = 0;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null && lines < 600 && System.nanoTime() < deadline) {
                    lines++;
                    String trimmed = line.trim();
                    if (!trimmed.startsWith("data:")) {
                        continue;
                    }
                    String payload = trimmed.substring(5).trim();
                    if (payload.isEmpty() || "[DONE]".equals(payload)) {
                        if ("[DONE]".equals(payload)) {
                            break;
                        }
                        continue;
                    }
                    JSONObject chunk;
                    try {
                        chunk = JSONUtil.parseObj(payload);
                    } catch (Exception e) {
                        continue;
                    }
                    cap.put("streaming", true);
                    if (chunk.getJSONObject("usage") != null) {
                        cap.put("usage", true);
                    }
                    JSONArray choices = chunk.getJSONArray("choices");
                    if (choices == null || choices.isEmpty()) {
                        continue;
                    }
                    JSONObject choice = choices.getJSONObject(0);
                    if (choice == null) {
                        continue;
                    }
                    JSONObject delta = choice.getJSONObject("delta");
                    if (delta == null) {
                        delta = choice.getJSONObject("message");
                    }
                    if (delta == null) {
                        continue;
                    }
                    if (StrUtil.isNotBlank(delta.getStr("content"))) {
                        cap.put("streaming", true);
                    }
                    if (delta.get("tool_calls") != null) {
                        cap.put("toolCalling", true);
                    }
                    for (String field : List.of("reasoning_content", "reasoning", "thinking")) {
                        if (StrUtil.isNotBlank(delta.getStr(field))) {
                            cap.put("thinking", true);
                            cap.put("thinkingField", field);
                            break;
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.info("深度能力探测失败（不影响连通性结论）：{}", e.toString());
            cap.put("probeError", "深度探测未完成（" + e.getClass().getSimpleName() + "）");
        }
        return cap;
    }

    // ------------------------------------------------------------------ 目标解析

    private ProbeTarget resolveTarget(Long userId, ModelProbeRequest request, boolean needModelName) {
        if (request == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请求参数不能为空");
        }
        String provider = StrUtil.blankToDefault(request.getProvider(), "openai-compatible").trim().toLowerCase(Locale.ROOT);
        if (!"openai-compatible".equals(provider)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "暂只支持 openai-compatible 协议");
        }
        UserModelConfig config = null;
        if (request.getConfigId() != null) {
            config = userModelConfigService.getOwned(userId, request.getConfigId());
        }
        String rawBaseUrl = StrUtil.isNotBlank(request.getBaseUrl())
                ? request.getBaseUrl()
                : (config == null ? null : config.getBaseUrl());
        String apiKey = StrUtil.isNotBlank(request.getApiKey())
                ? request.getApiKey().trim()
                : (config == null ? null : userModelConfigService.decryptApiKey(config));
        String modelName = StrUtil.isNotBlank(request.getModelName())
                ? request.getModelName().trim()
                : (config == null ? null : config.getModelName());

        if (StrUtil.isBlank(rawBaseUrl)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请填写 Base URL");
        }
        if (StrUtil.isBlank(apiKey)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请填写 API Key");
        }
        if (needModelName && StrUtil.isBlank(modelName)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请填写模型名");
        }
        String baseUrl = userModelConfigService.normalizeAndValidateBaseUrl(rawBaseUrl);
        return new ProbeTarget(baseUrl, apiKey, modelName);
    }

    private long elapsedMillis(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private record ProbeTarget(String baseUrl, String apiKey, String modelName) {
    }
}
