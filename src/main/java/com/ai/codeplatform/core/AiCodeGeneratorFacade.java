package com.ai.codeplatform.core;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.ai.codeplatform.ai.AiCodeGeneratorService;
import com.ai.codeplatform.ai.AiUsageContext;
import com.ai.codeplatform.ai.AiCodeGeneratorServiceFactory;
import com.ai.codeplatform.ai.model.HtmlCodeResult;
import com.ai.codeplatform.ai.model.ModelRef;
import com.ai.codeplatform.ai.model.MultiFileCodeResult;
import com.ai.codeplatform.ai.model.message.AiResponseMessage;
import com.ai.codeplatform.ai.model.message.StreamErrorMessage;
import com.ai.codeplatform.ai.model.message.ToolExecutedMessage;
import com.ai.codeplatform.ai.model.message.ToolRequestMessage;
import com.ai.codeplatform.ai.model.message.StreamMessageTypeEnum;
import com.ai.codeplatform.constant.AppConstant;
import com.ai.codeplatform.core.builder.VueProjectBuilder;
import com.ai.codeplatform.core.handler.ThinkingTagStripper;
import com.ai.codeplatform.rag.RagSwitchHolder;
import com.ai.codeplatform.core.parser.CodeParserExecutor;
import com.ai.codeplatform.core.saver.CodeFileSaverExecutor;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import com.ai.codeplatform.manager.CancelGenerationManager;
import com.ai.codeplatform.model.enums.CodeGenTypeEnum;
import com.ai.codeplatform.model.enums.ModelEnum;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.model.chat.response.*;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.service.TokenStream;
import dev.langchain4j.service.tool.ToolExecution;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.FluxSink;

import java.io.File;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * AI 代码生成外观类，组合生成和保存功能
 */
@Service
@Slf4j
public class AiCodeGeneratorFacade {

    /** 上游错误响应体写日志前的密钥掩码，避免中转回显 API Key / Authorization */
    private static final Pattern SECRET_IN_LOG = Pattern.compile(
            "(?i)(sk-[A-Za-z0-9_-]{6,}|Bearer\\s+[A-Za-z0-9._-]+|(?:\"?(?:api[_-]?key|authorization|secret|token)\"?\\s*[:=]\\s*\"?)[A-Za-z0-9._-]+)");

    @Resource
    private AiCodeGeneratorServiceFactory aiCodeGeneratorServiceFactory;

    @Resource
    private VueProjectBuilder vueProjectBuilder;

    @Resource
    private CancelGenerationManager cancelGenerationManager;

    /**
     * 统一入口：根据类型生成并保存代码（流式，使用 appId）
     *
     * @param userMessage     用户提示词
     * @param codeGenTypeEnum 生成类型
     * @param appId           应用 ID
     */
    public Flux<String> generateAndSaveCodeStream(UserMessage userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId, String modelName) {
        return generateAndSaveCodeStream(userMessage, codeGenTypeEnum, appId, ModelRef.platform(modelName));
    }

    /**
     * 统一入口（按模型引用）：平台模型或用户自定义模型配置。
     *
     * @param modelRef 模型引用（平台模型 / 自定义配置）
     */
    public Flux<String> generateAndSaveCodeStream(UserMessage userMessage, CodeGenTypeEnum codeGenTypeEnum,
                                                  Long appId, ModelRef modelRef) {
        if (codeGenTypeEnum == null) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "生成类型为空");
        }
        ModelRef effectiveRef = modelRef == null
                ? ModelRef.platform(ModelEnum.DEEP_SEEK.getModelName()) : modelRef;
        // 落库 / 用量 / 操作日志只记录模型标识（varchar(64)），自定义模型带 custom: 前缀便于区分来源
        String modelName = effectiveRef.displayName();
        // 告诉 RAG「当前是哪种技术栈」，检索时按 project_type 过滤。
        // 不这么做的话，知识库里其它框架的代码会被当作"风格参考"注入，
        // 最典型的后果是 React 项目检索到 Vue 代码后把 v-if / @click 写进 JSX。
        // 取值与向量库 metadata 一致：html / multi / vue / react
        // （CodeGenTypeEnum 的 value 是 html / multi_file / vue_project / react_project，
        //  统一取第一段，与 SplitExecutor 里解析目录名的规则保持一致）
        RagSwitchHolder.setProjectType(codeGenTypeEnum.getValue().split("_")[0]);
        // 根据 appId + 模型引用获取对应的 AI 服务实例（自定义模型的缓存键含 configId 与版本）
        AiCodeGeneratorService aiCodeGeneratorService = aiCodeGeneratorServiceFactory
                .getAiCodeGeneratorService(appId, codeGenTypeEnum, effectiveRef);
        // 把图片注入记忆：langchain4j 对 @UserMessage UserMessage 参数会序列化为 toString() 导致图片丢失，
        // 因此图片改由记忆(ChatMemory)传入，文本仍通过 @UserMessage String 参数传入
        aiCodeGeneratorServiceFactory.addUserImagesToMemory(appId, userMessage);
        String userText = toText(userMessage);
        return switch (codeGenTypeEnum) {
            case HTML -> {
                // 预创建目录，确保修改场景下工具能定位到项目目录
                String htmlPath = AppConstant.CODE_OUTPUT_ROOT_DIR + "/html_" + appId;
                FileUtil.mkdir(htmlPath);
                TokenStream codeStream = aiCodeGeneratorService.generateHtmlCodeStream(appId, userText);
                yield processTokenStream(codeStream, CodeGenTypeEnum.HTML, appId, modelName);
            }
            case MULTI_FILE -> {
                // 先创建项目目录，确保工具调用时目录已存在
                String projectPath = AppConstant.CODE_OUTPUT_ROOT_DIR + "/multi_file_" + appId;
                FileUtil.mkdir(projectPath);
                TokenStream codeStream = aiCodeGeneratorService.generateMultiFileCodeStream(appId, userText);
                yield processTokenStream(codeStream, CodeGenTypeEnum.MULTI_FILE, appId, modelName);
            }
            case VUE_PROJECT -> {
                // 先创建项目目录，确保工具调用时目录已存在
                String projectPath = AppConstant.CODE_OUTPUT_ROOT_DIR + "/vue_project_" + appId;
                FileUtil.mkdir(projectPath);
                TokenStream codeStream = aiCodeGeneratorService.generateVueProjectCodeStream(appId, userText);
                yield processTokenStream(codeStream, appId, modelName);
            }
            case REACT_PROJECT -> {
                // 与 Vue 工程模式同构：独立目录前缀、独立提示词，其余（工具集、构建、流处理）完全复用
                String projectPath = AppConstant.CODE_OUTPUT_ROOT_DIR + "/react_project_" + appId;
                FileUtil.mkdir(projectPath);
                TokenStream codeStream = aiCodeGeneratorService.generateReactProjectCodeStream(appId, userText);
                yield processTokenStream(codeStream, appId, modelName);
            }
            default -> {
                String errorMessage = "不支持的生成类型：" + codeGenTypeEnum.getValue();
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, errorMessage);
            }
        };
    }

    /**
     * 累加用量。任一为空时取另一个，避免 NPE。
     */
    private void accumulateUsage(AtomicReference<TokenUsage> acc, TokenUsage usage) {
        if (usage == null) {
            return;
        }
        acc.updateAndGet(prev -> prev == null ? usage : prev.add(usage));
    }

    /**
     * 中断收尾：先发一个中断哨兵，再正常 complete。
     * 为什么不直接 {@code sink.complete()}：对下游来说那和「模型正常写完」完全一样，
     * 只会触发 doOnComplete，落库时无法区分，既不会打中断标记，也不会补对话记忆。
     * 哨兵是让「服务端主动取消」可被识别的唯一信号，handler 收到后置位并丢掉这一帧
     * （不展示、不入库）。
     */
    private void completeAsInterrupted(FluxSink<String> sink, Long appId,
                                       AtomicReference<TokenUsage> usageAcc, String modelName,
                                       AtomicInteger intermediateCalls) {
        // 中断时模型不会返回「最后一轮」的 usage，但前面各轮已经真实计费，
        // 把已累计的部分记下来，比在日志里留空更有价值（标记为 partial）
        if (usageAcc != null && usageAcc.get() != null) {
            AiUsageContext.setPartial(appId, modelName, usageAcc.get(), intermediateCalls.get() + 1);
        }
        sink.next(JSONUtil.toJsonStr(Map.of("type", StreamMessageTypeEnum.INTERRUPTED.getValue())));
        sink.complete();
    }

    /**
     * 模型侧异常收尾：先发一个错误帧，再正常 complete。
     *
     * 为什么不用 {@code sink.error}：那会异常终止连接，最后一帧往往来不及 flush，
     * 前端只能看到浏览器层的 "network error"，无法区分「模型挂了」和「网断了」，
     * 也会把「已生成内容 + 失败原因」的落库交给 doOnError 一条路径去处理。
     * 走正常帧 + complete 后，handler 收到 ERROR 帧即可落库，前端也能拿到确切原因。
     *
     * 原因要脱敏：上游异常 message 可能带 URL、key 片段、内网地址，只保留可读的部分。
     */
    private void completeAsError(FluxSink<String> sink, Long appId, Throwable error) {
        cancelGenerationManager.remove(appId);
        String reason = describeModelError(error);
        log.error("模型调用失败，appId: {}, 原因: {}", appId, reason, error);
        logModelErrorDetail(appId, error);
        sink.next(JSONUtil.toJsonStr(new StreamErrorMessage("MODEL_ERROR", reason)));
        sink.complete();
    }

    /**
     * 单独打印一条可读的失败详情：HTTP 状态码 + 上游响应体（脱敏、截断）。
     * 通用文案 {@link #describeModelError(Throwable)} 故意不拼上游原文，排查时必须看这条日志。
     */
    private void logModelErrorDetail(Long appId, Throwable error) {
        try {
            Integer status = extractHttpStatus(error);
            Throwable root = error;
            int depth = 0;
            while (root != null && root.getCause() != null && root.getCause() != root && depth++ < 8) {
                root = root.getCause();
            }
            String body = error.getMessage();
            if (StrUtil.isBlank(body) && root != null) {
                body = root.getMessage();
            }
            log.warn("模型调用失败详情，appId: {}, httpStatus: {}, 异常: {}, 上游返回: {}",
                    appId, status, error.getClass().getSimpleName(), sanitizeForLog(body));
        } catch (Exception e) {
            // 诊断日志本身不能影响失败处理
        }
    }

    /**
     * 从异常链里提取 HTTP 状态码。LangChain4j 把 4xx 映射成细分异常后，
     * 原始 HttpException（带 statusCode 与响应体）仍保留在 cause 链里。
     */
    private static Integer extractHttpStatus(Throwable error) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth++ < 8) {
            if (current instanceof HttpException httpException) {
                return httpException.statusCode();
            }
            current = current.getCause();
        }
        return null;
    }

    private static String sanitizeForLog(String text) {
        if (StrUtil.isBlank(text)) {
            return "";
        }
        return StrUtil.maxLength(SECRET_IN_LOG.matcher(text).replaceAll("[REDACTED]"), 2000);
    }

    /**
     * 把上游异常翻译成一句可以给用户看的原因。
     *
     * 只做粗粒度归类，不拼接原始 message 全文：上游 message 常含请求 URL、鉴权头片段、
     * 内网地址，直接把全文透给前端既难看也有泄露风险。
     */
    public static String describeModelError(Throwable error) {
        if (error == null) {
            return "模型服务暂时不可用，请稍后重试";
        }
        String raw = error.getMessage() == null ? "" : error.getMessage().toLowerCase();
        if (raw.contains("rate limit") || raw.contains("429") || raw.contains("too many requests")) {
            return "模型服务限流，请稍后重试";
        }
        if (raw.contains("timeout") || raw.contains("timed out") || raw.contains("read timed")) {
            return "模型响应超时，请稍后重试";
        }
        if (raw.contains("401") || raw.contains("403") || raw.contains("unauthorized")) {
            return "模型服务鉴权失败，请联系管理员";
        }
        if (raw.contains("insufficient") || raw.contains("quota") || raw.contains("balance")) {
            return "模型额度不足，请联系管理员";
        }
        if (raw.contains("context length") || raw.contains("maximum context")
                || raw.contains("context_length_exceeded") || raw.contains("too many tokens")) {
            return "对话上下文超出模型长度限制，请精简历史或换个方案后重试";
        }
        if (raw.contains("model not found") || raw.contains("model_not_found")
                || raw.contains("does not exist") || raw.contains("invalid model")
                || raw.contains("unknown model")) {
            return "模型不存在或不可用，请检查模型配置";
        }
        Integer status = extractHttpStatus(error);
        if (status != null && status == 400) {
            return "模型请求被拒绝（HTTP 400），请检查模型名称、参数或上下文长度";
        }
        String simple = error.getClass().getSimpleName();
        return "模型服务暂时不可用（" + simple + "），请稍后重试";
    }

    /**
     * 将 TokenStream 转换为 Flux，并传递工具调用信息
     * @param tokenStream TokenStream 对象
     * @return 流式字符串响应
     */
    private Flux<String> processTokenStream(TokenStream tokenStream, Long appId, String modelName) {
        // 清洗上游混入 content / reasoning_content 的 <thinking> 标签碎片
        ThinkingTagStripper thinkingTagStripper = new ThinkingTagStripper();
        // 标记本轮生成中 AI 是否已自行调用构建工具（buildVueProject）
        AtomicBoolean buildToolInvoked = new AtomicBoolean(false);
        // 工具循环里每轮都是一次独立计费调用，只取最后一轮会严重低估，这里逐轮累加
        AtomicReference<TokenUsage> usageAcc = new AtomicReference<>();
        AtomicInteger intermediateCalls = new AtomicInteger(0);
        return Flux.create(sink -> {
            tokenStream
                    .onPartialResponseWithContext((PartialResponse partialResponse, PartialResponseContext context) -> {
                        // 检查是否已取消生成，若取消则终止流
                        if (cancelGenerationManager.isCancelled(appId)) {
                            context.streamingHandle().cancel();
                            log.info("生成阶段，用户取消生成，取消任务：{}", appId);
                            cancelGenerationManager.remove(appId);
                            completeAsInterrupted(sink, appId, usageAcc, modelName, intermediateCalls);
                            return;
                        }
                        // 剥离上游混入正文的 <thinking> 标签，标签内文本归入思考帧
                        ThinkingTagStripper.Result cleaned = thinkingTagStripper.feed(partialResponse.text(), false);
                        if (cleaned.hasThinking()) {
                            sink.next(JSONUtil.toJsonStr(Map.of(
                                    "type", StreamMessageTypeEnum.THINKING.getValue(),
                                    "data", cleaned.thinking())));
                        }
                        if (cleaned.hasContent()) {
                            sink.next(JSONUtil.toJsonStr(new AiResponseMessage(cleaned.content())));
                        }
                    })
                    .onPartialThinkingWithContext((PartialThinking partialThinking,PartialThinkingContext context) -> {
                        if (cancelGenerationManager.isCancelled(appId)) {
                            context.streamingHandle().cancel();
                            log.info("思考阶段，用户取消生成，取消任务：{}", appId);
                            cancelGenerationManager.remove(appId);
                            completeAsInterrupted(sink, appId, usageAcc, modelName, intermediateCalls);
                            return;
                        }
                        ThinkingTagStripper.Result cleaned = thinkingTagStripper.feed(partialThinking.text(), true);
                        if (cleaned.hasThinking()) {
                            sink.next(JSONUtil.toJsonStr(Map.of(
                                    "type", StreamMessageTypeEnum.THINKING.getValue(),
                                    "data", cleaned.thinking())));
                        }
                        if (cleaned.hasContent()) {
                            sink.next(JSONUtil.toJsonStr(new AiResponseMessage(cleaned.content())));
                        }
                    })
                    .onPartialToolCallWithContext((PartialToolCall partialToolCall, PartialToolCallContext context) -> {
                        if (cancelGenerationManager.isCancelled(appId)) {
                            context.streamingHandle().cancel();
                            cancelGenerationManager.remove(appId);
                            completeAsInterrupted(sink, appId, usageAcc, modelName, intermediateCalls);
                            return;
                        }
                        // 标记 AI 是否自行发起了构建
                        if ("buildVueProject".equals(partialToolCall.name())) {
                            buildToolInvoked.set(true);
                        }
                        ToolExecutionRequest toolExecutionRequest = ToolExecutionRequest.builder()
                                .id(partialToolCall.id())
                                .name(partialToolCall.name())
                                .arguments(partialToolCall.partialArguments())
                                .build();
                        ToolRequestMessage toolRequestMessage = new ToolRequestMessage(toolExecutionRequest);
                        sink.next(JSONUtil.toJsonStr(toolRequestMessage));
                    })
                    // 处理工具执行完成后的结果
                    .onToolExecuted((ToolExecution toolExecution) -> {
                        if (cancelGenerationManager.isCancelled(appId)) {
                            completeAsInterrupted(sink, appId, usageAcc, modelName, intermediateCalls);
                            return;
                        }
                        ToolExecutedMessage toolExecutedMessage = new ToolExecutedMessage(toolExecution);
                        sink.next(JSONUtil.toJsonStr(toolExecutedMessage));
                    })
                    // 每一轮带 tool_calls 的响应都会回调这里，usage 必须累计，不能只记最后一轮
                    .onIntermediateResponse(response -> {
                        intermediateCalls.incrementAndGet();
                        accumulateUsage(usageAcc, response.tokenUsage());
                    })
                    .onCompleteResponse((ChatResponse response) -> {
                        // 最终一轮 + 前面各轮 = 本轮对话真实用量；日志切面在同一个调用栈里 poll 它
                        accumulateUsage(usageAcc, response.tokenUsage());
                        AiUsageContext.set(appId, modelName, usageAcc.get(), intermediateCalls.get() + 1);
                        if (intermediateCalls.get() > 0) {
                            log.info("多轮工具调用完成，appId: {}, 中间轮次: {}, 总token: {}",
                                    appId, intermediateCalls.get(),
                                    usageAcc.get() == null ? null : usageAcc.get().totalTokenCount());
                        }
                        ThinkingTagStripper.Result tail = thinkingTagStripper.flush(true);
                        if (tail.hasThinking()) {
                            sink.next(JSONUtil.toJsonStr(Map.of(
                                    "type", StreamMessageTypeEnum.THINKING.getValue(),
                                    "data", tail.thinking())));
                        }
                        if (tail.hasContent()) {
                            sink.next(JSONUtil.toJsonStr(new AiResponseMessage(tail.content())));
                        }
                        if (cancelGenerationManager.isCancelled(appId)) {
                            cancelGenerationManager.remove(appId);
                            sink.complete();
                            return;
                        }
                        cancelGenerationManager.remove(appId);
                        sink.complete();
                        // 构建已改由 AI 通过 buildVueProject 工具自主触发（构建失败会把错误日志
                        // 返回给 AI 分析修复）。兜底：本轮 AI 未调用构建工具时，异步构建一次，
                        // 保证部署/预览不受影响
                        if (!buildToolInvoked.get()) {
                            String projectPath = AppConstant.CODE_OUTPUT_ROOT_DIR + "/vue_project_" + appId;
                            log.info("本轮生成未调用构建工具，执行兜底异步构建, appId: {}", appId);
                            vueProjectBuilder.buildProjectAsync(projectPath);
                        }
                    })
                    .onError(error -> completeAsError(sink, appId, error))
                    .start();

        });
    }

    /**
     * 通用流式代码处理方法（HTML/MULTI 使用 tokenStream）
     * @param tokenStream 代码流
     * @param codeGenType 代码生成类型
     * @param appId       应用 ID
     * @return 流式响应
     */
    private Flux<String> processTokenStream(TokenStream tokenStream, CodeGenTypeEnum codeGenType, Long appId, String modelName) {
        StringBuilder codeBuilder = new StringBuilder();
        AtomicBoolean writeToolInvoked = new AtomicBoolean(false);
        // 工具循环里每轮都是一次独立计费调用，只取最后一轮会严重低估，这里逐轮累加
        AtomicReference<TokenUsage> usageAcc = new AtomicReference<>();
        AtomicInteger intermediateCalls = new AtomicInteger(0);
        return Flux.create(sink -> {
            tokenStream
                    // 处理AI响应的信息
                    .onPartialResponseWithContext((PartialResponse partialResponse, PartialResponseContext context) -> {
                        // 检查用户是否已取消生成，若取消则终止流
                        if (cancelGenerationManager.isCancelled(appId)) {
                            context.streamingHandle().cancel();
                            log.info("生成阶段，用户取消生成，取消任务：{}", appId);
                            cancelGenerationManager.remove(appId);
                            completeAsInterrupted(sink, appId, usageAcc, modelName, intermediateCalls);
                            return;
                        }
                        codeBuilder.append(partialResponse.text());
                        // 封装AI响应消息并发送到流中
                        AiResponseMessage aiResponseMessage = new AiResponseMessage(partialResponse.text());
                        // 转为json字符串继续交给下游处理
                        sink.next(JSONUtil.toJsonStr(aiResponseMessage));
                    })
                    // 处理AI的思考信息
                    .onPartialThinkingWithContext((PartialThinking partialThinking,PartialThinkingContext context) -> {
                        // 检查用户是否已取消生成，若取消则终止流
                        if (cancelGenerationManager.isCancelled(appId)) {
                            context.streamingHandle().cancel();
                            log.info("思考阶段，用户取消生成，取消任务：{}", appId);
                            cancelGenerationManager.remove(appId);
                            completeAsInterrupted(sink, appId, usageAcc, modelName, intermediateCalls);
                            return;
                        }
                        // 剥离上游可能混入的 <thinking> 标签与空白片段
                        String thinkingText = partialThinking.text()
                                .replace("<thinking>", "")
                                .replace("</thinking>", "");
                        if (StrUtil.isBlank(thinkingText)) {
                            return;
                        }
                        Map<String, String> thinkingMsg = Map.of(
                                "type", StreamMessageTypeEnum.THINKING.getValue(),
                                "data", thinkingText
                        );
                        sink.next(JSONUtil.toJsonStr(thinkingMsg));
                    })
                    // 处理工具调用信息，标记写文件工具被调用
                    .onPartialToolCallWithContext((PartialToolCall partialToolCall, PartialToolCallContext context) -> {
                        if (cancelGenerationManager.isCancelled(appId)) {
                            context.streamingHandle().cancel();
                            cancelGenerationManager.remove(appId);
                            completeAsInterrupted(sink, appId, usageAcc, modelName, intermediateCalls);
                            return;
                        }
                        // 只有写文件的工具才标记跳过保存，只读工具（WebFetch/FileRead）不阻塞
                        String toolName = partialToolCall.name();
                        if ("modifyFile".equals(toolName) || "writeFile".equals(toolName) || "deleteFile".equals(toolName)) {
                            writeToolInvoked.set(true);
                        }
                        ToolExecutionRequest toolExecutionRequest = ToolExecutionRequest.builder()
                                .id(partialToolCall.id())
                                .name(partialToolCall.name())
                                .arguments(partialToolCall.partialArguments())
                                .build();
                        ToolRequestMessage toolRequestMessage = new ToolRequestMessage(toolExecutionRequest);
                        sink.next(JSONUtil.toJsonStr(toolRequestMessage));
                    })
                    // 处理工具执行完成后的结果
                    .onToolExecuted((ToolExecution toolExecution) -> {
                        if (cancelGenerationManager.isCancelled(appId)) {
                            completeAsInterrupted(sink, appId, usageAcc, modelName, intermediateCalls);
                            return;
                        }
                        ToolExecutedMessage toolExecutedMessage = new ToolExecutedMessage(toolExecution);
                        sink.next(JSONUtil.toJsonStr(toolExecutedMessage));
                    })
                    // 每一轮带 tool_calls 的响应都会回调这里，usage 必须累计，不能只记最后一轮
                    .onIntermediateResponse(response -> {
                        intermediateCalls.incrementAndGet();
                        accumulateUsage(usageAcc, response.tokenUsage());
                    })
                    .onCompleteResponse((ChatResponse response) -> {
                        // 最终一轮 + 前面各轮 = 本轮对话真实用量；日志切面在同一个调用栈里 poll 它
                        accumulateUsage(usageAcc, response.tokenUsage());
                        AiUsageContext.set(appId, modelName, usageAcc.get(), intermediateCalls.get() + 1);
                        if (intermediateCalls.get() > 0) {
                            log.info("多轮工具调用完成，appId: {}, 中间轮次: {}, 总token: {}",
                                    appId, intermediateCalls.get(),
                                    usageAcc.get() == null ? null : usageAcc.get().totalTokenCount());
                        }
                        if (cancelGenerationManager.isCancelled(appId)) {
                            cancelGenerationManager.remove(appId);
                            sink.complete();
                            return;
                        }
                        cancelGenerationManager.remove(appId);
                        sink.complete();
                        // 写文件工具已被调用时（修改场景），文件已被工具直接写盘，不需要解析保存
                        // 只读工具（WebFetchTool/FileReadTool）不阻塞正常保存
                        if (writeToolInvoked.get()) {
                            return;
                        }
                        try {
                            String completeCode = codeBuilder.toString();
                            if (StrUtil.isNotBlank(completeCode)){
                                Object parsedResult = CodeParserExecutor.executeParser(completeCode, codeGenType);
                                File savedDir = CodeFileSaverExecutor.executeSaver(parsedResult, codeGenType, appId);
                                log.info("保存成功，路径为：" + savedDir.getAbsolutePath());
                            }
                        } catch (Exception e) {
                            log.error("保存失败: {}", e.getMessage());
                        }
                    })
                    .onError(error -> completeAsError(sink, appId, error))
                    .start();
        });
    }

    /**
     * 从多模态 UserMessage 中提取纯文本内容（忽略图片等二进制内容），
     * 用于作为 {@code @UserMessage String} 参数传给 AI 服务。
     * 注意：不能使用 {@code UserMessage.singleText()}，该方法在含图片的多模态消息上会抛出异常。
     * 图片由 {@link AiCodeGeneratorServiceFactory#addUserImagesToMemory} 单独注入 ChatMemory。
     *
     * @param userMessage 包含文本和图片的用户消息
     * @return 拼接后的纯文本
     */
    private String toText(UserMessage userMessage) {
        return userMessage.contents().stream()
                .filter(content -> content instanceof TextContent)
                .map(content -> ((TextContent) content).text())
                .collect(Collectors.joining("\n"));
    }

}
