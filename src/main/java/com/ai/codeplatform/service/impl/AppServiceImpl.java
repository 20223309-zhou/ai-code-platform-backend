package com.ai.codeplatform.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.io.IORuntimeException;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.ai.codeplatform.ai.AiCodeGenTypeRoutingService;
import com.ai.codeplatform.ai.AiCodeGenTypeRoutingServiceFactory;
import com.ai.codeplatform.ai.model.ModelRef;
import com.ai.codeplatform.ai.model.message.StreamErrorMessage;
import com.ai.codeplatform.constant.AppConstant;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.ai.codeplatform.core.AiCodeGeneratorFacade;
import com.ai.codeplatform.manager.CancelGenerationManager;
import com.ai.codeplatform.core.builder.VueProjectBuilder;
import com.ai.codeplatform.core.handler.StreamHandlerExecutor;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import com.ai.codeplatform.manager.CosManager;
import com.ai.codeplatform.mapper.UserMapper;
import com.ai.codeplatform.model.dto.app.AppAddRequest;
import com.ai.codeplatform.model.dto.app.AppQueryRequest;
import com.ai.codeplatform.model.entity.AppAttachment;
import com.ai.codeplatform.model.entity.ChatHistory;
import com.ai.codeplatform.model.entity.ChatHistoryOriginal;
import com.ai.codeplatform.model.entity.User;
import com.ai.codeplatform.model.enums.ChatHistoryMessageTypeEnum;
import com.ai.codeplatform.model.enums.CodeGenTypeEnum;
import com.ai.codeplatform.model.vo.AppVO;
import com.ai.codeplatform.model.vo.UserVO;
import com.ai.codeplatform.rag.QdrantDocumentLoader;
import com.ai.codeplatform.service.*;
import com.ai.codeplatform.utils.SpringContextUtil;
import com.ai.codeplatform.utils.TextAttachmentUtils;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.ai.codeplatform.model.entity.App;
import com.ai.codeplatform.mapper.AppMapper;
import dev.langchain4j.data.message.*;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Flux;

import java.io.File;
import java.io.IOException;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static com.ai.codeplatform.constant.AppConstant.CODE_OUTPUT_ROOT_DIR;
import static com.ai.codeplatform.constant.RagConstant.RAG_LOAD_DIRECTORY_PATH;

/**
 * 应用 服务层实现。
 *
 * @author Administrator
 */
@Slf4j
@Service
public class AppServiceImpl extends ServiceImpl<AppMapper, App> implements AppService {

    /** 兜底应用名截取的字符数（按 codePoint 计，中文 / emoji 都算一个字符） */
    private static final int FALLBACK_APP_NAME_LENGTH = 10;

    /** 提示词里提不出有效名称时的默认应用名 */
    private static final String DEFAULT_APP_NAME = "未命名应用";

    @Resource
    private UserService userService;

    @Resource
    private UserMapper userMapper;

    @Resource
    private CosManager cosManager;

    @Resource
    private AiCodeGeneratorFacade aiCodeGeneratorFacade;

    @Resource
    private ChatHistoryService chatHistoryService;

    @Resource
    private StreamHandlerExecutor streamHandlerExecutor;

    @Resource
    private CancelGenerationManager cancelGenerationManager;

    @Resource
    private VueProjectBuilder vueProjectBuilder;

    @Resource
    private ScreenshotService screenshotService;

    @Resource
    private AiCodeGenTypeRoutingServiceFactory aiCodeGenTypeRoutingServiceFactory;

    @Resource
    private ChatHistoryOriginalService chatHistoryOriginalService;

    @Resource
    private AppAttachmentService appAttachmentService;

    @Resource
    private QdrantDocumentLoader qdrantDocumentLoader;

    @Value("${code.deploy-path:http://localhost}")
    private String deployHost;

    /**
     * 创建应用
     *
     * @param appAddRequest
     * @param request
     * @param initPrompt
     * @return
     */
    @Override
    @Transactional
    public App createApp(AppAddRequest appAddRequest, HttpServletRequest request, String initPrompt) {
        // 获取当前登录用户
        User loginUser = userService.getLoginUser(request);
        // 构造入库对象
        App app = new App();
        BeanUtil.copyProperties(appAddRequest, app);
        app.setUserId(loginUser.getId());
        // 应用名先用初始提示词的前 10 个字符占位（同步、零成本），
        // 真正的名字由事务提交后的虚拟线程异步生成并回填 —— 不再阻塞创建接口等模型返回
        app.setAppName(buildFallbackAppName(initPrompt));
        // 代码生成类型：用户显式指定具体类型时直接使用（创建后不可更改）；
        // 未指定或选择“智能选择(auto)”时，由 AI 根据 initPrompt 路由（保持原有默认行为）。
        AiCodeGenTypeRoutingService routingService = aiCodeGenTypeRoutingServiceFactory.createAiCodeGenTypeRoutingService();
        String reqCodeGenType = appAddRequest.getCodeGenType();
        CodeGenTypeEnum specified = (reqCodeGenType != null) ? CodeGenTypeEnum.getEnumByValue(reqCodeGenType) : null;
        CodeGenTypeEnum selectedCodeGenType;
        if (specified != null && specified != CodeGenTypeEnum.WARNING) {
            // 用户显式选择了具体生成类型，直接使用，不再走 AI 路由
            selectedCodeGenType = specified;
        } else {
            // 智能选择 / 未指定 / 非法值：由 AI 路由，并做兜底
            // 路由同样走 qwen 模型，与取名共用配额；限流/超时时必须降级，否则创建流程直接失败
            try {
                selectedCodeGenType = routingService.routeCodeGenType(initPrompt);
            } catch (Exception e) {
                log.warn("AI 路由生成类型失败，降级为 MULTI_FILE。原因: {}", e.toString());
                selectedCodeGenType = CodeGenTypeEnum.MULTI_FILE;
            }
            if (selectedCodeGenType == CodeGenTypeEnum.WARNING || selectedCodeGenType == null) {
                selectedCodeGenType = CodeGenTypeEnum.MULTI_FILE;
            }
        }
        app.setCodeGenType(selectedCodeGenType.getValue());
        // 前置校验：让额度不足的用户在插库前就拿到明确提示（此处读到的值只用于判断与日志，不参与扣减条件）
        User quotaUser = userService.getById(loginUser.getId());
        if (quotaUser == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "用户不存在");
        }
        int quotaBefore = quotaUser.getQuota();
        if (quotaBefore <= 0) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "额度不足，请充值后再试");
        }

        // 并发请求会在该行的排他锁上排队等待，锁释放后重新判断条件，不会失败，故无需重试。
        // update user set quota = quota - 1, updateTime = ? where id = ? and quota > 0
        boolean deducted = userService.updateChain()
                .setRaw(User::getQuota, "quota - 1")
                .set(User::getUpdateTime, LocalDateTime.now())
                .where(User::getId).eq(loginUser.getId())
                .and(User::getQuota).gt(0)
                .update();
        if (!deducted) {
            // 影响行数为 0：并发下额度刚被其他请求扣完（前置校验通过、扣减时已不足）
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "额度不足，请充值后再试");
        }
        log.info("用户 {} 额度扣减成功，扣减前读到余额: {}", loginUser.getId(), quotaBefore);
        // 插入数据库
        boolean result = save(app);
        if (!result) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR);
        }
        log.info("应用创建成功，ID: {}, 类型: {}", app.getId(), selectedCodeGenType.getValue());
        // 必须等事务提交后再异步取名：@Transactional 里刚插入的行对其它连接不可见，
        // 此时异步线程 update 会命中 0 行（微服务版用 TransactionTemplate 规避，这里用 afterCommit）
        scheduleAppNameUpdate(initPrompt, app);
        return app;
    }

    /**
     * 事务提交后触发异步取名。
     * 不能直接在 createApp 里起线程：它带 @Transactional，刚插入的行对其它连接不可见，
     * 异步线程此时 update 会命中 0 行。afterCommit 保证拿到的是已提交的数据。
     */
    private void scheduleAppNameUpdate(String initPrompt, App app) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            updateAppNameAsync(initPrompt, app);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                updateAppNameAsync(initPrompt, app);
            }
        });
    }

    /**
     * 虚拟线程异步生成正式应用名并回填。
     * 取名要等模型返回（秒级），放在创建流程里会让接口跟着卡住
     * 虚拟线程在等 IO 时几乎不占平台线程，适合这种场景。
     */
    private void updateAppNameAsync(String initPrompt, App app) {
        Thread.ofVirtual().start(() -> {
            try {
                String generatedName = generateAppName(initPrompt);
                if (StrUtil.isBlank(generatedName) || generatedName.equals(app.getAppName())) {
                    return;
                }
                boolean updated = updateChain()
                        .set(App::getAppName, generatedName)
                        .where(App::getId).eq(app.getId())
                        .update();
                if (updated) {
                    log.info("应用 ID {} 异步更新应用名: {}", app.getId(), generatedName);
                } else {
                    log.warn("应用 ID {} 异步更新应用名失败", app.getId());
                }
            } catch (Exception e) {
                log.warn("应用 ID {} 异步生成应用名失败", app.getId(), e);
            }
        });
    }

    /**
     * 兜底应用名：取初始提示词的前 10 个字符，去掉控制字符与标点。
     * 按 codePoint 截取而不是 char —— 中文和 emoji 用 char 截会被劈成半个字符。
     */
    private String buildFallbackAppName(String initPrompt) {
        if (StrUtil.isBlank(initPrompt)) {
            return DEFAULT_APP_NAME;
        }
        String trimmed = initPrompt.strip();
        int codePointCount = trimmed.codePointCount(0, trimmed.length());
        String head = codePointCount > FALLBACK_APP_NAME_LENGTH
                ? trimmed.substring(0, trimmed.offsetByCodePoints(0, FALLBACK_APP_NAME_LENGTH))
                : trimmed;
        // \p{L} 任意语言字母（含中文）、\p{N} 数字、\s 空白、\p{So} 符号（emoji）；其余标点/控制符去掉
        String name = head.replaceAll("[^\\p{L}\\p{N}\\s\\p{So}]", "")
                .replaceAll("\\s+", " ")
                .strip();
        return StrUtil.isBlank(name) ? DEFAULT_APP_NAME : name;
    }

    /**
     * 使用AI生成应用名
     * @param initPrompt
     * @return
     */
    private String generateAppName(String initPrompt) {
        if (StrUtil.isBlank(initPrompt)) {
            return "新应用";
        }
        try {
            ChatModel chatModel = SpringContextUtil.getBean("routingChatModelPrototype", ChatModel.class);
            List<ChatMessage> messages = List.of(new SystemMessage("你是一个应用名称生成器，用户会给你一个应用的初始提示词，你需要根据这个提示词生成一个简短、易记、与提示词相关的应用名称。" +
                    "请确保名称不超过 10 个字符，并且去除换行和特殊字符。只输出应用名称，不要输出任何其他内容"),new UserMessage(initPrompt));
            ChatResponse chatResponse = chatModel.chat(messages);
            String appName = chatResponse.aiMessage().text();
            if (StrUtil.isNotBlank(appName)) {
                return appName;
            }
        } catch (Exception e) {
            // AI 取名只是"更好的默认值"（用户可在应用编辑页改名），不能因为一次模型限流/超时
            // 就让整个创建流程失败。失败一律降级为本地截取。
            log.warn("AI 生成应用名失败，降级为本地截取。原因: {}", e.toString());
        }
        // 本地兜底：截取前 10 个字符，去除换行和特殊字符
        String name = initPrompt.length() > 10 ? initPrompt.substring(0, 10) : initPrompt;
        return name.replaceAll("[\\r\\n]", "").replaceAll("[^\\w\\s]", "");
    }

    /**
     * 聊天生成代码
     *
     * @param appId
     * @param message
     * @param loginUser
     * @return
     */
    @Override
    public Flux<String> chatToGenCode(Long appId, String message, String modelName,User loginUser, MultipartFile[] files) {
        // 无复用图片的旧入口：直接委托给新方法
        return chatToGenCode(appId, message, ModelRef.platform(modelName), loginUser, files, null);
    }

    @Override
    public Flux<String> chatToGenCode(Long appId, String message, String modelName, User loginUser,
                                      MultipartFile[] files, List<String> imageUrls) {
        // 兼容仅传平台模型名的旧调用方
        return chatToGenCode(appId, message, ModelRef.platform(modelName), loginUser, files, imageUrls);
    }

    @Override
    public Flux<String> chatToGenCode(Long appId, String message, ModelRef modelRef, User loginUser,
                                      MultipartFile[] files, List<String> imageUrls) {
        // 1. 参数校验
        if (appId == null || appId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用 ID 不能为空");
        }
        if (StrUtil.isBlank(message)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "用户消息不能为空");
        }
        // 2. 查询应用信息
        App app = this.getById(appId);
        if (app == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        }
        // 3. 验证用户是否有权限访问该应用，仅本人可以生成代码
        if (!app.getUserId().equals(loginUser.getId())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "无权限访问该应用");
        }
        // 4. 获取应用的代码生成类型
        String codeGenTypeStr = app.getCodeGenType();
        CodeGenTypeEnum codeGenTypeEnum = CodeGenTypeEnum.getEnumByValue(codeGenTypeStr);
        if (codeGenTypeEnum == null) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "不支持的代码生成类型");
        }
        // 5.校验用户提示词的合法性（考虑上传的文件）
        if (files != null && files.length > 0) {
            boolean hasImage = false, hasText = false;
            for (MultipartFile f : files) {
                String ct = f.getContentType();
                boolean isImage = ct != null && ct.startsWith("image/");
                // 文本附件会被整段拼进用户提示词（每轮请求都发），5MB 会直接撑爆模型上下文，
                // 故单独收紧到 1MB；图片走多模态 URL，维持 5MB。
                long maxSize = isImage ? 5L * 1024 * 1024 : 1024 * 1024;
                if (f.getSize() > maxSize) {
                    throw new BusinessException(ErrorCode.OPERATION_ERROR,
                            isImage ? "图片大小不能超过 5MB" : "文本文件大小不能超过 1MB");
                }
                if (isImage) {
                    hasImage = true;
                } else if (isTextFile(f)) {
                    hasText = true;
                } else {
                    throw new BusinessException(ErrorCode.OPERATION_ERROR, "请上传正确的附件！");
                }
            }
        }

        // 6. 构建用户消息内容列表
        List<Content> contents = new ArrayList<>();
        TextContent textContent = new TextContent(message);
        contents.add(textContent);
        // 7.构建入库的用户会话历史
        List<Map<String, Object>> serializableContents = new ArrayList<>();
        Map<String, Object> textMap = new HashMap<>();
        textMap.put("type", "text");
        textMap.put("text", textContent.text());
        serializableContents.add(textMap);
        // 附件留痕用的待写入记录，等第 10 步拿到用户消息行 id 后再回填关联并落库
        List<AppAttachment> pendingAttachments = new ArrayList<>();
        // 7.1 方案阶段已上传、需复用的图片：服务端复制一份到长期目录后复用，不重复上传。
        //     为什么不能直接引用 plan_photo/ 的地址：该前缀由 PlanPhotoCleanupTask 按对象年龄
        //     （默认 2 小时）清理，而附件需要长期可读；因此先复制到 chat_photo/{userId}/ 再引用。
        if (imageUrls != null) {
            // 复用 URL 来自客户端，必须校验：只接受本站 COS 且落在该用户自己的 plan_photo 目录下，
            // 否则可被用来注入任意外链（SSRF）或引用他人图片。
            String allowedPrefix = "/plan_photo/" + loginUser.getId() + "/";
            for (String imageUrl : imageUrls) {
                if (StrUtil.isBlank(imageUrl)) {
                    continue;
                }
                if (!cosManager.isUrlUnderPrefix(imageUrl, allowedPrefix)) {
                    log.warn("忽略不合法的复用图片 URL，appId: {}, url: {}", appId, imageUrl);
                    continue;
                }
                String imageSuffix = imageUrl.substring(imageUrl.lastIndexOf(".") + 1);
                String sourceKey = cosManager.toObjectKey(imageUrl);
                String stableUrl;
                try {
                    String destKey = "chat_photo/" + loginUser.getId() + "/"
                            + UUID.randomUUID().toString().replace("-", "") + "." + imageSuffix;
                    stableUrl = cosManager.copyObject(sourceKey, destKey);
                } catch (Exception e) {
                    // 复制失败多半是源对象已被清理任务删掉：跳过这张图，不让整次生成失败
                    log.warn("复制方案图片到长期目录失败，跳过该图。appId: {}, url: {}, 原因: {}",
                            appId, imageUrl, e.toString());
                    continue;
                }
                contents.add(new ImageContent(stableUrl));
                Map<String, Object> contentMap = new HashMap<>();
                contentMap.put("type", "image");
                contentMap.put("mimeType", "image/" + imageSuffix);
                contentMap.put("url", stableUrl);
                serializableContents.add(contentMap);

                pendingAttachments.add(AppAttachment.builder()
                        .appId(appId)
                        .userId(loginUser.getId())
                        .fileName(extractFileNameFromUrl(sourceKey))
                        .fileType("image")
                        .mimeType("image/" + imageSuffix)
                        .url(stableUrl)
                        .fileSize(0L)
                        .status("used")
                        .build());
            }
        }
        if (files != null) {
            for (MultipartFile file : files) {
                String contentType = file.getContentType();
                String originalFileName = file.getOriginalFilename();
                Map<String, Object> contentMap = new HashMap<>();
                AppAttachment attachment = AppAttachment.builder()
                        .appId(appId)
                        .userId(loginUser.getId())
                        .fileName(originalFileName)
                        .mimeType(contentType)
                        .fileSize(file.getSize())
                        .status("used")
                        .build();
                if (contentType != null && contentType.startsWith("image/")) {
                    // 图片 → ImageContent
                    String imageUrl = cosManager.putUserImage(loginUser.getId(), file, "chat_photo/" + loginUser.getId());
                    String imageSuffix = imageUrl.substring(imageUrl.lastIndexOf(".") + 1);
                    ImageContent imageContent = new ImageContent(imageUrl);
                    contents.add(imageContent);
                    contentMap.put("type", "image");
                    contentMap.put("mimeType", "image/" + imageSuffix);
                    contentMap.put("url", imageUrl);
                    contentMap.put("fileName", originalFileName);

                    attachment.setFileType("image");
                    attachment.setMimeType("image/" + imageSuffix);
                    attachment.setUrl(imageUrl);
                } else if (isTextFile(file)) {
                    // 文本文件 → 读取内容 → TextContent
                    String text;
                    try {
                        text = decodeText(file.getBytes());
                    } catch (IOException e) {
                        throw new BusinessException(ErrorCode.SYSTEM_ERROR, "文本文件读取异常");
                    }
                    String wrappedText = "=== 上传的文件内容 ===\n" + text;
                    contents.add(new TextContent(wrappedText));
                    String fileType;
                    if (originalFileName != null) {
                        fileType = originalFileName.toLowerCase().substring(originalFileName.lastIndexOf(".") + 1);
                    } else {
                        fileType = "text";
                    }
                    // 注意：消息 JSON 里不再写附件全文，只留引用（文件名 + 类型）。
                    // 全文只存在 app_attachment.content —— 否则 chat_history 行会被撑大，
                    // 且回放时同一份内容会被重复计入 token 预算。回放按 chatHistoryOriginalId
                    // 从附件表取全文还原（见 ChatHistoryOriginalServiceImpl#deserializeUserMessage）。
                    contentMap.put("type", fileType);
                    contentMap.put("fileName", originalFileName);

                    attachment.setFileType(fileType);
                    attachment.setContent(wrappedText);
                }
                serializableContents.add(contentMap);
                pendingAttachments.add(attachment);
            }
        }
        // 8. 构造多模态 UserMessage
        UserMessage userMessage = UserMessage.from(contents);
        // 9. 序列化为 JSON 字符串
        String messageStr = JSONUtil.toJsonStr(serializableContents);

        // 10. 通过校验后，添加用户消息到对话历史。
        //     这里不走 addChatMessage(...) 的 boolean 封装，而是自建实体 save()，
        //     以便拿到雪花 id —— 附件要按这个 id 挂到本条提示词上。
        Long chatHistoryId = saveUserChatHistory(appId, messageStr, loginUser.getId());
        Long chatHistoryOriginalId = saveUserChatHistoryOriginal(appId, messageStr, loginUser.getId());
        // 10.1 附件留痕：把附件关联到上面两条用户消息行并落库
        for (AppAttachment attachment : pendingAttachments) {
            attachment.setChatHistoryId(chatHistoryId);
            attachment.setChatHistoryOriginalId(chatHistoryOriginalId);
        }
        saveAttachments(appId, pendingAttachments);
        // 11. 注册取消标志
        cancelGenerationManager.register(appId);
        try {
            // 12. 调用 AI 生成代码（流式）
            Flux<String> codeStream = aiCodeGeneratorFacade.generateAndSaveCodeStream(userMessage, codeGenTypeEnum, appId, modelRef);
            // 13. 收集 AI 响应内容并在完成后记录到对话历史
            return streamHandlerExecutor
                    .doExecute(codeStream, chatHistoryService, chatHistoryOriginalService, appId, loginUser, codeGenTypeEnum)
                    .doFinally(signalType -> cancelGenerationManager.remove(appId));
        } catch (Exception e) {
            // 流建立之前就失败（如加载记忆 / Redis / 上游同步异常）：此时 JsonMessageStreamHandler
            // 的 doOnComplete / doOnError 不会触发，本轮会缺 AI 行，导致前端补拉串到上一轮。
            // 这里补写本轮 AI 失败记录，并返回标准 ERROR 帧，走与流中失败一致的前端链路。
            cancelGenerationManager.remove(appId);
            String reason = AiCodeGeneratorFacade.describeModelError(e);
            log.error("代码生成流建立失败，appId: {}, 原因: {}", appId, reason, e);
            String memoryText = "本次生成失败：" + reason;
            String displayText = "> ⚠ " + memoryText;
            try {
                chatHistoryService.addChatMessage(appId, displayText,
                        ChatHistoryMessageTypeEnum.AI.getValue(), loginUser.getId());
                chatHistoryOriginalService.addOriginalChatMessage(appId, memoryText,
                        ChatHistoryMessageTypeEnum.AI.getValue(), loginUser.getId());
            } catch (Exception dbError) {
                log.error("补写本轮失败记录失败，appId: {}", appId, dbError);
            }
            return Flux.just(JSONUtil.toJsonStr(new StreamErrorMessage("MODEL_ERROR", reason)));
        }
    }

    /**
     * 从图片 URL 中取出文件名（用于附件留痕展示；取不到时返回 null）。
     */
    private String extractFileNameFromUrl(String url) {
        if (StrUtil.isBlank(url)) {
            return null;
        }
        int slash = url.lastIndexOf('/');
        return slash >= 0 && slash < url.length() - 1 ? url.substring(slash + 1) : null;
    }

    /**
     * 保存一条「用户」类型的会话历史（chat_history），并返回雪花 id。
     * 附件需要按这个 id 挂到本条提示词上，故不能走 {@code addChatMessage(...)} 那类只返回
     * boolean 的封装：MyBatis-Flex 会在 save() 成功后将生成的雪花 id 回填到实体。
     *
     * @return 新建行的 id；保存失败返回 null（附件退化为不关联，不影响生成主流程）
     */
    private Long saveUserChatHistory(Long appId, String message, Long userId) {
        ChatHistory row = ChatHistory.builder()
                .appId(appId)
                .userId(userId)
                .message(message)
                .messageType(ChatHistoryMessageTypeEnum.USER.getValue())
                .build();
        return chatHistoryService.save(row) ? row.getId() : null;
    }

    /**
     * 保存一条「用户」类型的原始会话历史（chat_history_original），并返回雪花 id。
     * 与 {@link #saveUserChatHistory} 是同一句提示词的两份落库：前者给前端展示，
     * 后者给记忆回放。附件表两个 id 都要记，否则回放端会断链。
     */
    private Long saveUserChatHistoryOriginal(Long appId, String message, Long userId) {
        ChatHistoryOriginal row = ChatHistoryOriginal.builder()
                .appId(appId)
                .userId(userId)
                .message(message)
                .messageType(ChatHistoryMessageTypeEnum.USER.getValue())
                .build();
        return chatHistoryOriginalService.save(row) ? row.getId() : null;
    }

    /**
     * 附件留痕落库。失败只记日志，不影响代码生成主流程 —— 附件是一份可追溯记录，
     * 丢了不该让用户这次生成失败。
     */
    private void saveAttachments(Long appId, List<AppAttachment> attachments) {
        if (CollUtil.isEmpty(attachments)) {
            return;
        }
        try {
            appAttachmentService.saveBatch(attachments);
        } catch (Exception e) {
            log.warn("附件留痕写入失败，不影响本次生成。appId: {}, 数量: {}, 原因: {}",
                    appId, attachments.size(), e.toString());
        }
    }

    /**
     * 解码文本附件字节内容（严格 UTF-8，失败回退 GBK）。
     *
     * 实现集中在 {@link TextAttachmentUtils}：方案阶段与生成阶段共用同一套解码逻辑，
     * 不能各写一份，否则一处修了另一处还是旧 bug
     * （旧实现用 new String(bytes, UTF_8) 兜底，对非法字节只替换不抛异常，永不回退 GBK）。
     *
     * @param bytes 文件字节
     * @return 解码后的文本；UTF-8 和 GBK 都无法解码时抛 {@link BusinessException}
     */
    private String decodeText(byte[] bytes) {
        return TextAttachmentUtils.decodeText(bytes);
    }

    /**
     * 判断文件是否为文本类型文件。
     *
     * 判定规则见 {@link TextAttachmentUtils#isTextFile(MultipartFile)}，此处委托以避免两份规则漂移。
     */
    private boolean isTextFile(MultipartFile file) {
        return TextAttachmentUtils.isTextFile(file);
    }

    /**
     * 获取应用视图对象,并封装用户脱敏信息
     *
     * @param app
     * @return
     */
    @Override
    public AppVO getAppVO(App app) {
        if (app == null) {
            return null;
        }
        AppVO appVO = new AppVO();
        BeanUtil.copyProperties(app, appVO);
        // 填充部署访问地址
        if (StrUtil.isNotBlank(app.getDeployKey())) {
            appVO.setDeployUrl(String.format("%s/%s/", deployHost, app.getDeployKey()));
        }
        // 关联查询用户信息
        Long userId = app.getUserId();
        if (userId != null) {
            User user = userService.getById(userId);
            UserVO userVO = userService.getUserVO(user);
            appVO.setUser(userVO);
        }
        return appVO;
    }

    /**
     * 获取查询条件
     *
     * @param appQueryRequest
     * @return
     */
    @Override
    public QueryWrapper getQueryWrapper(AppQueryRequest appQueryRequest) {
        if (appQueryRequest == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请求参数为空");
        }
        Long id = appQueryRequest.getId();
        String appName = appQueryRequest.getAppName();
        String cover = appQueryRequest.getCover();
        String initPrompt = appQueryRequest.getInitPrompt();
        String codeGenType = appQueryRequest.getCodeGenType();
        String deployKey = appQueryRequest.getDeployKey();
        Integer priority = appQueryRequest.getPriority();
        Long userId = appQueryRequest.getUserId();
        String searchCategory = appQueryRequest.getCategory();
        String sortField = appQueryRequest.getSortField();
        String sortOrder = appQueryRequest.getSortOrder();
        return QueryWrapper.create()
                .eq("id", id)
                .like("appName", appName)
                .like("cover", cover)
                .like("initPrompt", initPrompt)
                .eq("codeGenType", codeGenType)
                .eq("deployKey", deployKey)
                .eq("priority", priority)
                .eq("userId", userId)
                .eq("category", StrUtil.isNotBlank(searchCategory) ? searchCategory : null)
                .orderBy(sortField, "asc".equals(sortOrder));
    }

    /**
     * 获取应用视图对象列表
     *
     * @param appList
     * @return
     */
    @Override
    public List<AppVO> getAppVOList(List<App> appList) {
        if (CollUtil.isEmpty(appList)) {
            return new ArrayList<>();
        }
        // 批量获取用户信息，避免 N+1 查询问题
        Set<Long> userIds = appList.stream()
                .map(App::getUserId)
                .collect(Collectors.toSet());
        Map<Long, UserVO> userVOMap = userService.listByIds(userIds).stream()
                .collect(Collectors.toMap(User::getId, userService::getUserVO));
        return appList.stream().map(app -> {
            AppVO appVO = getAppVO(app);
            UserVO userVO = userVOMap.get(app.getUserId());
            appVO.setUser(userVO);
            return appVO;
        }).collect(Collectors.toList());
    }

    /**
     * 应用部署
     *
     * @param appId
     * @param loginUser
     * @return
     */
    @Override
    public String deployApp(Long appId, User loginUser) {
        // 1. 参数校验
        if (appId == null || appId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用 ID 不能为空");
        }
        if (loginUser == null) {
            throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR, "用户未登录");
        }
        // 2. 查询应用信息
        App app = this.getById(appId);
        if (app == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        }
        // 3. 验证用户是否有权限部署该应用，仅本人可以部署
        if (!app.getUserId().equals(loginUser.getId())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "无权限部署该应用");
        }
        // 4. 检查是否已有 deployKey
        String deployKey = app.getDeployKey();
        // 没有则生成 6 位 deployKey（大小写字母 + 数字）
        if (StrUtil.isBlank(deployKey)) {
            deployKey = RandomUtil.randomString(6);
        }
        // 5. 获取代码生成类型，构建源目录路径
        String codeGenType = app.getCodeGenType();
        String sourceDirName = codeGenType + "_" + appId;
        String sourceDirPath = CODE_OUTPUT_ROOT_DIR + File.separator + sourceDirName;
        // 6. 检查源目录是否存在
        File sourceDir = new File(sourceDirPath);
        if (!sourceDir.exists() || !sourceDir.isDirectory()) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "应用代码不存在，请先生成代码");
        }
        // 7. 工程模式（Vue / React）特殊处理：先构建，再把 dist 作为部署源
        //    漏判会导致把源码目录（含 src/、package.json）直接部署出去，用户打开是 404
        CodeGenTypeEnum codeGenTypeEnum = CodeGenTypeEnum.getEnumByValue(codeGenType);
        if (codeGenTypeEnum == CodeGenTypeEnum.VUE_PROJECT
                || codeGenTypeEnum == CodeGenTypeEnum.REACT_PROJECT) {
            // 工程模式需要构建
            boolean buildSuccess = vueProjectBuilder.buildProject(sourceDirPath);
            if (!buildSuccess) {
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "项目构建失败，请检查代码和依赖");
            }
            // 检查 dist 目录是否存在
            File distDir = new File(sourceDirPath, "dist");
            if (!distDir.exists()) {
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "项目构建完成但未生成 dist 目录");
            }
            // 将 dist 目录作为部署源
            sourceDir = distDir;
            log.info("{} 项目构建成功，将部署 dist 目录: {}", codeGenTypeEnum.getText(), distDir.getAbsolutePath());
        }
        // 8. 复制文件到部署目录和知识库目录
        String deployDirPath = AppConstant.CODE_DEPLOY_ROOT_DIR + File.separator + deployKey;
        try {
            FileUtil.copyContent(sourceDir, new File(deployDirPath), true);

            String filePath = RAG_LOAD_DIRECTORY_PATH + File.separator + codeGenType + "_" + appId;
            if (!new File(filePath).exists()) {
                Thread.startVirtualThread(() ->{
                    try {
                        // 把部署文件复制到知识库目录
                        FileUtil.copyContent(new File(sourceDirPath), new File(filePath), true);
                        // 对部署文件做向量转化和存储
                        qdrantDocumentLoader.loadDocuments(filePath);
                        log.info("向量转换成功，转换目录: {}", filePath);
                    } catch (IORuntimeException e) {
                        log.error("向量转换失败，转换目录: {}", filePath);
                    }
                });
            }
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "部署失败：" + e.getMessage());
        }
        // 9. 更新应用的 deployKey 和部署时间
        App updateApp = new App();
        updateApp.setId(appId);
        updateApp.setDeployKey(deployKey);
        updateApp.setDeployedTime(LocalDateTime.now());
        boolean updateResult = this.updateById(updateApp);
        if (!updateResult) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "更新应用部署信息失败");
        }
        // 10. 构建应用访问 URL
        String appDeployUrl = String.format("%s/%s/", deployHost, deployKey);
        // 11. 异步生成截图并更新应用封面
        generateAppScreenshotAsync(appId, appDeployUrl);
        return appDeployUrl;
    }


    /**
     * 使用app模板
     *
     * @param templateId 模板ID
     * @return 新应用ID
     */
    @Override
    public Long forkTemplate(Long templateId, User loginUser) {
        App templateApp = getById(templateId);
        QueryWrapper queryWrapper = QueryWrapper.create().eq(ChatHistoryOriginal::getAppId, templateId);
        List<ChatHistoryOriginal> chatHistoryOriginals = chatHistoryOriginalService.list(queryWrapper);
        if (chatHistoryOriginals.isEmpty()) {
            log.error("模板没有会话历史，appId：{}", templateApp);
        }
        if (templateApp == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "模板不存在");
        }
        if (templateApp.getPriority() != 99) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "该应用不是模板，无法使用");
        }
        App app = new App();
        BeanUtil.copyProperties(templateApp, app);
        app.setInitPrompt(null);
        app.setId(null);
        app.setUserId(loginUser.getId());
        app.setCover(null);
        app.setEditTime(LocalDateTime.now());
        app.setCreateTime(LocalDateTime.now());
        app.setDeployKey(null);
        app.setDeployedTime(null);
        app.setPriority(0);
        boolean isSuccess = save(app);
        if (!isSuccess) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "模板使用失败");
        }
        for (ChatHistoryOriginal h : chatHistoryOriginals) {
            h.setId(null);
            h.setAppId(app.getId());
            h.setUserId(loginUser.getId());
            h.setCreateTime(LocalDateTime.now());
            h.setUpdateTime(LocalDateTime.now());
        }
        // 批量复制会话历史
        chatHistoryOriginalService.saveBatch(chatHistoryOriginals);
        try {
            FileUtil.copyContent(new File(CODE_OUTPUT_ROOT_DIR +
                            File.separator + templateApp.getCodeGenType() + "_" + templateApp.getId()),
                    new File(CODE_OUTPUT_ROOT_DIR +
                            File.separator + app.getCodeGenType() + "_" + app.getId()), true);
        } catch (IORuntimeException e) {
            log.error("模板文件复制失败：{}", e.getMessage());
        }
        return app.getId();
    }

    /**
     * 异步生成应用截图并更新封面
     *
     * @param appId  应用ID
     * @param appUrl 应用访问URL
     */
    @Override
    public void generateAppScreenshotAsync(Long appId, String appUrl) {
        // 使用虚拟线程异步执行
        Thread.startVirtualThread(() -> {
            // 调用截图服务生成截图并上传
            String screenshotUrl = screenshotService.generateAndUploadScreenshot(appUrl);
            // 更新应用封面字段
            App updateApp = new App();
            updateApp.setId(appId);
            updateApp.setCover(screenshotUrl);
            boolean updated = this.updateById(updateApp);
            if (!updated) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "更新应用封面字段失败");
            }
        });
    }

    /**
     * 删除应用时关联删除对话历史
     *
     * @param id 应用ID
     * @return 是否成功
     */
    @Override
    public boolean removeById(Serializable id) {
        if (id == null) {
            return false;
        }
        // 转换为 Long 类型
        Long appId = Long.valueOf(id.toString());
        if (appId <= 0) {
            return false;
        }
        // 先删除关联的对话历史，并清理该应用附件（含 COS 上的聊天图片）
        try {
            List<AppAttachment> attachments = appAttachmentService.listByAppId(appId);
            // COS 清理列表必须在删附件表之前算出来：逻辑删除后 countByUserIdAndUrl 查不到
            // 已删的记录，会把"仍被别处引用"的对象误判成只剩这一处。同一用户同一 URL
            // 多条引用（同一张图重复上传）时保留对象，只有最后一条引用被删时才清 COS。
            List<String> urlsToDelete = new ArrayList<>();
            if (CollUtil.isNotEmpty(attachments)) {
                for (AppAttachment attachment : attachments) {
                    String url = attachment.getUrl();
                    if (StrUtil.isBlank(url)) {
                        continue;
                    }
                    if (appAttachmentService.countByUserIdAndUrl(attachment.getUserId(), url) <= 1) {
                        urlsToDelete.add(url);
                    }
                }
            }
            chatHistoryService.deleteByAppId(appId);
            chatHistoryOriginalService.deleteByAppId(appId);
            appAttachmentService.deleteByAppId(appId);
            // 清理 COS 上的图片附件，避免对象存储残留
            for (String url : urlsToDelete) {
                try {
                    cosManager.deleteObjectByUrl(url);
                } catch (Exception e) {
                    log.warn("清理附件 COS 对象失败，不影响应用删除。appId: {}, url: {}, 原因: {}",
                            appId, url, e.toString());
                }
            }
        } catch (Exception e) {
            // 记录日志但不阻止应用删除
            log.error("删除应用关联数据失败: {}", e.getMessage());
        }
        // 删除应用
        return super.removeById(id);
    }


}
