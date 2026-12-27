package com.ai.codeplatform.controller;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.ai.codeplatform.ai.AiCodeGeneratorServiceFactory;
import com.ai.codeplatform.ai.AppPlanService;
import com.ai.codeplatform.ai.model.ModelRef;
import com.ai.codeplatform.ai.model.plan.AppPlan;
import com.ai.codeplatform.ai.model.plan.PlanListResult;
import com.ai.codeplatform.annotation.AuthCheck;
import com.ai.codeplatform.annotation.LogRecord;
import com.ai.codeplatform.common.BaseResponse;
import com.ai.codeplatform.common.BatchDeleteRequest;
import com.ai.codeplatform.common.DeleteRequest;
import com.ai.codeplatform.common.ResultUtils;
import com.ai.codeplatform.constant.AppConstant;
import com.ai.codeplatform.constant.UserConstant;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import com.ai.codeplatform.manager.AppResourceCleaner;
import com.ai.codeplatform.manager.CancelGenerationManager;
import com.ai.codeplatform.manager.CosManager;
import com.ai.codeplatform.model.dto.app.*;
import com.ai.codeplatform.model.entity.User;
import com.ai.codeplatform.model.entity.UserModelConfig;
import com.ai.codeplatform.model.enums.ModelEnum;
import com.ai.codeplatform.model.vo.AppPlanResultVO;
import com.ai.codeplatform.model.vo.AppVO;
import com.ai.codeplatform.model.vo.BatchDeleteResultVO;
import com.ai.codeplatform.model.vo.PlanImageVO;
import com.ai.codeplatform.rag.RagSwitchHolder;
import com.ai.codeplatform.ratelimiter.annotation.RateLimit;
import com.ai.codeplatform.ratelimiter.enums.RateLimitType;
import com.ai.codeplatform.service.*;
import com.ai.codeplatform.utils.TextAttachmentUtils;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.TextContent;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import com.ai.codeplatform.model.entity.App;
import com.ai.codeplatform.model.entity.AppAttachment;
import com.ai.codeplatform.model.entity.ChatHistory;
import com.ai.codeplatform.model.entity.ChatHistoryOriginal;
import com.ai.codeplatform.model.enums.ChatHistoryMessageTypeEnum;
import com.ai.codeplatform.service.ChatHistoryService;
import com.ai.codeplatform.service.ChatHistoryOriginalService;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 应用 控制层。
 *
 * @author Administrator
 */
@Slf4j
@RestController
@RequestMapping("/app")
public class AppController {
    private static final ThreadLocal<Boolean> threadLocal = new ThreadLocal<>();

    /**
     * 换方案时最多带几个"已看过"的方案给模型，太多会挤占 prompt 且容易让它混乱
     */
    private static final int MAX_EXCLUDE_TITLES = 8;

    /**
     * 单条「需避开的方向」最大长度。
     *
     * 前端会把标题连同布局/设计意图一起传进来（形如「卡片流式（布局：单列滚动；意图：移动优先）」），
     * 只给标题时模型不知道要避开的是哪种结构，只能靠猜；但整段不设上限又会挤占 prompt。
     */
    private static final int MAX_EXCLUDE_ENTRY_CHARS = 160;

    /** 方案阶段拼接「参考文档」的最大字符数：方案只需知道产品/模块轮廓，全文会撑爆上下文 */
    private static final int MAX_PLAN_DOC_CHARS = 6000;
    /**
     * 整句只有寒暄或乱敲，没有任何页面需求。
     * 只在整个输入完全匹配时生效，「你好，帮我做个官网」这类带需求的表述仍然走模型。
     */
    private static final Pattern SMALL_TALK_PATTERN = Pattern.compile(
            "^(你好|您好|hi|hello|hey|嗨|哈喽|在吗|在不在|测试|test|ok|好的|谢谢|thanks|早上好|晚上好|晚安)[\\s,，.。!！?？~～、]*$",
            Pattern.CASE_INSENSITIVE);

    @Resource
    private AppService appService;

    @Resource
    private UserService userService;

    @Resource
    private UserModelConfigService userModelConfigService;

    @Resource
    private ProjectDownloadService projectDownloadService;

    @Resource
    private CancelGenerationManager cancelGenerationManager;

    @Resource
    private CosManager cosManager;

    @Resource
    private AppPlanService appPlanService;

    @Resource
    private ChatHistoryOriginalService chatHistoryOriginalService;

    @Resource
    private ChatHistoryService chatHistoryService;

    @Resource
    private ChatMemoryStore chatMemoryStore;

    @Resource
    private AiCodeGeneratorServiceFactory aiCodeGeneratorServiceFactory;

    @Resource
    private AppResourceCleaner appResourceCleaner;

    /**
     * 下载应用代码
     *
     * @param appId    应用ID
     * @param request  请求
     * @param response 响应
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @GetMapping("/download/{appId}")
    public void downloadAppCode(@PathVariable Long appId,
                                HttpServletRequest request,
                                HttpServletResponse response) {
        // 1. 基础校验
        if (appId == null || appId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用ID无效");
        }
        // 2. 查询应用信息
        App app = appService.getById(appId);
        if (app == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        }
        // 3. 权限校验：只有应用创建者可以下载代码
        User loginUser = userService.getLoginUser(request);
        if (!app.getUserId().equals(loginUser.getId())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "无权限下载该应用代码");
        }
        // 4. 构建应用代码目录路径（生成目录，非部署目录）
        String codeGenType = app.getCodeGenType();
        String sourceDirName = codeGenType + "_" + appId;
        String sourceDirPath = AppConstant.CODE_OUTPUT_ROOT_DIR + File.separator + sourceDirName;
        // 5. 检查代码目录是否存在
        File sourceDir = new File(sourceDirPath);
        if (!sourceDir.exists() || !sourceDir.isDirectory()) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "应用代码不存在，请先生成代码");
        }
        // 6. 生成下载文件名（不建议添加中文内容）
        String downloadFileName = String.valueOf(appId);
        // 7. 调用通用下载服务
        projectDownloadService.downloadProjectAsZip(sourceDirPath, downloadFileName, response);
    }

    /**
     * 创建应用
     *
     * @param appAddRequest 创建应用请求
     * @param request       请求
     * @return 应用 id
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @LogRecord(description = "创建APP应用")
    @RateLimit(limitType = RateLimitType.USER, rate = 5, rateInterval = 60, message = "AI对话请求过于频繁，请稍后再试")
    @PostMapping("/add")
    public BaseResponse<Long> addApp(@RequestBody AppAddRequest appAddRequest, HttpServletRequest request) {
        if (appAddRequest == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        // 参数校验
        String initPrompt = appAddRequest.getInitPrompt();
        if (StrUtil.isBlank(initPrompt)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "初始化 prompt 不能为空");
        }
        App app = appService.createApp(appAddRequest, request, initPrompt);
        return ResultUtils.success(app.getId());
    }

    /**
     * 生成设计方案（创建应用前的方案预选）。
     * 前端拿到方案后让用户选择或自定义，选择结果拼进 prompt，再走 /add + /chat/gen/code。
     * 用户关掉页面再回来也不会卡在半截的 SSE 连接上。
     *
     * @return 方案列表
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @RateLimit(limitType = RateLimitType.USER, rate = 20, rateInterval = 60, message = "方案生成过于频繁，请稍后再试")
    @PostMapping(value = "/chat/plan", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BaseResponse<AppPlanResultVO> generateAppPlan(@RequestParam String initPrompt,
                                                         @RequestParam(required = false) Long appId,
                                                         @RequestParam(required = false) List<String> excludeTitles,
                                                         @RequestPart(value = "files", required = false) MultipartFile[] files,
                                                         HttpServletRequest request) {
        if (StrUtil.isBlank(initPrompt)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用描述不能为空");
        }
        User loginUser = userService.getLoginUser(request);
        // 换方案场景：前端不会再上传一次参考图/文档，按 appId 把首次创建时那批附件取回来。
        // 必须是本人的应用，否则会借道读取他人上传的文档内容。
        List<AppAttachment> inheritedAttachments = loadInheritedAttachments(appId, loginUser);
        boolean hasFiles = files != null && files.length > 0;
        boolean hasInherited = !inheritedAttachments.isEmpty();
        // 纯问候/测试输入不必打扰模型：直接按「与页面无关」返回，前端会弹确认而不是方案选择
        // 注意：带附件（含换方案继承的附件）时不短路，用户可能上传了参考图/文档，交给模型判断
        if (!hasFiles && !hasInherited) {
            AppPlanResultVO smallTalk = buildSmallTalkResult(initPrompt);
            if (smallTalk != null) {
                return ResultUtils.success(smallTalk);
            }
        }
        PlanListResult result;
        List<PlanImageVO> planImages;
        try {
            // 附件处理：图片先落 COS 拿 URL（供多模态 + 生成阶段复用），文本解码后截断进提示词
            List<Content> contents = new ArrayList<>();
            contents.add(new TextContent(buildPlanPrompt(initPrompt, excludeTitles, files, inheritedAttachments)));
            planImages = new ArrayList<>();
            if (hasFiles) {
                for (MultipartFile file : files) {
                    if (isPlanImage(file)) {
                        // 图片 → 上传 COS，得到 URL，放进多模态消息给模型看
                        String url = cosManager.putUserImage(loginUser.getId(), file, "plan_photo/" + loginUser.getId());
                        contents.add(new ImageContent(url));
                        planImages.add(new PlanImageVO(url, file.getOriginalFilename()));
                    }
                }
            }
            // 继承的图片直接引用已有 COS 地址：它们已经是长期对象（chat_photo/），不需要再传一次
            for (AppAttachment attachment : inheritedAttachments) {
                if ("image".equals(attachment.getFileType()) && StrUtil.isNotBlank(attachment.getUrl())) {
                    contents.add(new ImageContent(attachment.getUrl()));
                }
            }
            result = appPlanService.generatePlans(contents);
        } catch (Exception e) {
            // 方案预选是增强能力，失败不能让用户卡住：返回空方案，前端会直接进入生成流程
            log.warn("方案生成失败，降级为直接生成。prompt: {}, 原因: {}",
                    StrUtil.maxLength(initPrompt, 100), e.toString());
            return ResultUtils.success(new AppPlanResultVO());
        }
        if (result == null || result.getPlans() == null || result.getPlans().isEmpty()) {
            return ResultUtils.success(new AppPlanResultVO());
        }
        // 需求已明确、或压根不是前端需求时，只保留一个方案，避免出现"伪选择"
        boolean skipChoice = Boolean.TRUE.equals(result.getRecommendSkip())
                || Boolean.TRUE.equals(result.getIrrelevant());
        if (skipChoice && result.getPlans().size() > 1) {
            result.setPlans(result.getPlans().subList(0, 1));
        }
        // 组装响应：方案 + 方案阶段已上传的参考图（供生成阶段复用 URL）
        AppPlanResultVO vo = new AppPlanResultVO();
        vo.setPlans(result.getPlans());
        vo.setRecommendSkip(result.getRecommendSkip());
        vo.setIrrelevant(result.getIrrelevant());
        vo.setHint(result.getHint());
        vo.setImages(planImages.isEmpty() ? null : planImages);
        return ResultUtils.success(vo);
    }

    /** 方案阶段的图片判定：contentType 为 image 即视为图片 */
    private boolean isPlanImage(MultipartFile file) {
        String ct = file.getContentType();
        return ct != null && ct.startsWith("image/");
    }

    /**
     * 换方案时取回首次创建时那批附件。
     *
     * 为什么需要：/chat/plan 是 stateless 的，但换方案时前端手里的 File 早已丢弃，
     * 用户也不会重新上传。若不取回，提示词里「根据我上传的 md 文档和图片配色」就是悬空引用，
     * 模型既看不到文档也看不到配色，只能瞎猜。
     *
     * 只取首条 user 消息的附件：那是应用原始需求所在的轮次，后续对话追加的附件不属于初始需求。
     *
     * @param appId     传入的应用 ID；首次创建方案时为 null
     * @param loginUser 当前登录用户，用于归属校验
     * @return 首条用户消息的附件；无 appId、非本人应用、或该应用无附件时返回空列表
     */
    private List<AppAttachment> loadInheritedAttachments(Long appId, User loginUser) {
        if (appId == null || appId <= 0) {
            return List.of();
        }
        App app = appService.getById(appId);
        if (app == null) {
            // 静默忽略：换方案拿不到附件只是方案质量下降，不该让整个请求失败
            log.warn("换方案：应用不存在，跳过附件继承，appId: {}", appId);
            return List.of();
        }
        if (!app.getUserId().equals(loginUser.getId())
                && !UserConstant.ADMIN_ROLE.equals(loginUser.getUserRole())) {
            // 明确报错而不是静默忽略：这是越权访问他人附件，必须让调用方知道
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "无权访问该应用的附件");
        }
        List<AppAttachment> attachments = chatHistoryOriginalService.listFirstUserMessageAttachments(appId);
        if (attachments.isEmpty()) {
            return List.of();
        }
        log.info("换方案：继承首条消息的附件 {} 个，appId: {}", attachments.size(), appId);
        return attachments;
    }

    /**
     * 构建方案阶段的用户提示词。
     *
     * 拼三部分：已看过的方案方向、上传/继承的参考文档（截断）、以及让模型知道还有几张参考图。
     * 文档要截断：方案阶段只需要知道大致是什么产品、有哪些模块，不需要全文保真，
     * 全量拼入会把上下文撑爆（见 MAX_PLAN_DOC_CHARS）。
     *
     * @param initPrompt           用户原始描述
     * @param excludeTitles        已看过的方案标题（换方案时传）
     * @param files                本次上传的附件（只取文本附件，图片另走多模态）
     * @param inheritedAttachments 换方案时从首条消息继承的附件（文本截断拼接，图片另走多模态）
     */
    private String buildPlanPrompt(String initPrompt, List<String> excludeTitles,
                                   MultipartFile[] files, List<AppAttachment> inheritedAttachments) {
        String prompt = initPrompt.trim();
        // 1. 避开已看过的方向：同时给标题和该方案的结构描述，否则模型只知道"不要仪表盘式"，
        //    却不知道要避开的是哪种布局，容易换个名字给出同一套结构。
        if (excludeTitles != null && !excludeTitles.isEmpty()) {
            String joined = excludeTitles.stream()
                    .filter(StrUtil::isNotBlank)
                    .map(String::trim)
                    .map(entry -> StrUtil.maxLength(entry, MAX_EXCLUDE_ENTRY_CHARS))
                    .distinct()
                    .limit(MAX_EXCLUDE_TITLES)
                    .collect(Collectors.joining("\n- "));
            if (StrUtil.isNotBlank(joined)) {
                prompt = prompt + "\n\n【本次需避开的方向】\n- " + joined
                        + "\n以上方向用户已经看过或已经采用过，请给出布局结构与交互模式明显不同的新方案。"
                        + "\n判断标准：把两个方案的配色都换成同一种，仍能一眼看出结构不同，才算真正避开。";
            }
        }
        // 2. 参考文档：本次上传的 + 换方案继承的，合计不超过 MAX_PLAN_DOC_CHARS
        StringBuilder docSection = new StringBuilder();
        int[] remaining = {MAX_PLAN_DOC_CHARS};
        if (files != null && files.length > 0) {
            for (MultipartFile file : files) {
                if (remaining[0] <= 0) {
                    break;
                }
                if (!TextAttachmentUtils.isTextFile(file)) {
                    continue;
                }
                appendDocSection(docSection, remaining,
                        file.getOriginalFilename() != null ? file.getOriginalFilename() : "参考文档",
                        TextAttachmentUtils.readText(file));
            }
        }
        if (inheritedAttachments != null && !inheritedAttachments.isEmpty()) {
            for (AppAttachment attachment : inheritedAttachments) {
                if (remaining[0] <= 0) {
                    break;
                }
                // 图片不拼正文，它由调用方以 ImageContent 送进多模态消息
                if ("image".equals(attachment.getFileType())) {
                    continue;
                }
                appendDocSection(docSection, remaining,
                        StrUtil.isNotBlank(attachment.getFileName()) ? attachment.getFileName() : "参考文档",
                        attachment.getContent());
            }
        }
        if (docSection.length() > 0) {
            prompt = prompt + docSection;
        }
        // 3. 明确告诉模型本次有几张参考图：它看不到图的数量信息时，
        //    容易在方案里忽略"按图片配色"这条要求
        List<AppAttachment> images = inheritedAttachments == null ? List.of()
                : inheritedAttachments.stream()
                .filter(a -> "image".equals(a.getFileType()))
                .toList();
        if (!images.isEmpty()) {
            prompt = prompt + "\n\n【本次参考图】用户提供了 " + images.size()
                    + " 张参考图，配色与视觉风格必须与之一致。";
        }
        return prompt;
    }

    /**
     * 追加一段参考文档，按剩余额度截断。
     *
     * @param docSection 文档段落缓冲
     * @param remaining  剩余可用字符数（单元素数组，便于在方法内扣减）
     * @param name       展示用文档名
     * @param text       文档正文
     */
    private void appendDocSection(StringBuilder docSection, int[] remaining, String name, String text) {
        if (StrUtil.isBlank(text) || remaining[0] <= 0) {
            return;
        }
        if (text.length() > remaining[0]) {
            text = text.substring(0, remaining[0]) + "\n...(文档过长，已截断)";
            remaining[0] = 0;
        } else {
            remaining[0] -= text.length();
        }
        docSection.append("\n\n【用户上传的参考文档：").append(name).append("】\n").append(text);
    }

    /**
     * 纯问候 / 测试输入的兜底结果。不匹配时返回 {@code null}，交给模型判断。
     *
     * @param initPrompt 用户原始描述
     * @return 直接可返回的「与页面无关」结果，或 null
     */
    private AppPlanResultVO buildSmallTalkResult(String initPrompt) {
        String text = StrUtil.trim(initPrompt);
        if (StrUtil.isBlank(text) || !SMALL_TALK_PATTERN.matcher(text).matches()) {
            return null;
        }
        AppPlan plan = new AppPlan();
        plan.setId("A");
        plan.setTitle("按原需求处理");
        plan.setStyle("不涉及");
        plan.setLayout("不涉及前端界面");
        plan.setDesc("当前输入没有描述要做的页面");
        plan.setTags(List.of("非页面需求"));
        plan.setRecommended(true);

        AppPlanResultVO result = new AppPlanResultVO();
        result.setPlans(List.of(plan));
        // 两个标记都给上：前端据此弹「不是网页需求」的确认框，而不是方案选择框
        result.setRecommendSkip(true);
        result.setIrrelevant(true);
        result.setHint("「" + StrUtil.maxLength(text, 20) + "」看起来不是网页需求，可以补充一句想做什么页面。");
        log.info("方案预选：识别为问候/测试输入，跳过模型调用，prompt: {}", StrUtil.maxLength(text, 40));
        return result;
    }

    /**
     * 换方案：清空当前应用的生成产物，让下一轮从零开始。
     * 只删 {@code code_output} 下的工作目录，不动 code_deploy —— 已部署的线上版本
     * 删掉就是站点直接 404，而用户只是想换个方向重做，并没打算把应用下线。
     * 目录名由 {@code codeGenType + "_" + appId} 派生，不接受客户端传路径；
     * 另外再做一次 canonicalPath 校验，防止拼接结果意外越出工作区。
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @RateLimit(limitType = RateLimitType.USER, rate = 10, rateInterval = 60, message = "操作过于频繁，请稍后再试")
    @PostMapping("/chat/restart/{appId}")
    public BaseResponse<Boolean> restartGeneration(@PathVariable Long appId, HttpServletRequest request) {
        // 1. 校验应用存在且属于当前用户
        App app = appService.getById(appId);
        if (app == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        }
        User loginUser = userService.getLoginUser(request);
        if (!app.getUserId().equals(loginUser.getId())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
        }

        // 2. 重置对话上下文：先停掉可能仍在跑的旧生成，再清历史与 Redis 记忆
        //    注意：保留 chat_history_original 的首条 user 消息作为附件继承锚点，
        //    loadInheritedAttachments 依赖它按 chatHistoryOriginalId 找回首轮参考图/文档；
        //    app.initPrompt 存在 app 表，不受影响，换方案仍能基于第一条提示词生成。
        cancelGenerationManager.cancel(appId);
        chatHistoryService.remove(QueryWrapper.create().eq(ChatHistory::getAppId, appId));
        List<ChatHistoryOriginal> anchors = chatHistoryOriginalService.list(QueryWrapper.create()
                .eq(ChatHistoryOriginal::getAppId, appId)
                .eq(ChatHistoryOriginal::getMessageType, ChatHistoryMessageTypeEnum.USER.getValue())
                .orderBy(ChatHistoryOriginal::getId, true)
                .limit(0, 1));
        Long anchorId = anchors.isEmpty() ? null : anchors.get(0).getId();
        QueryWrapper originalDelete = QueryWrapper.create().eq(ChatHistoryOriginal::getAppId, appId);
        if (anchorId != null) {
            originalDelete.ne(ChatHistoryOriginal::getId, anchorId);
        }
        chatHistoryOriginalService.remove(originalDelete);
        try {
            chatMemoryStore.deleteMessages(appId);
        } catch (Exception e) {
            log.warn("换方案：清除 Redis 对话记忆失败，appId: {}, 原因: {}", appId, e.toString());
        }
        aiCodeGeneratorServiceFactory.evictAppCache(appId);
        log.info("换方案：已清空应用 {} 的对话历史与记忆，保留首条 user 锚点 {}", appId, anchorId);

        // 3. 清掉这个应用的所有生成目录
        //    不按 codeGenType 拼路径：用户可能切换过生成类型（html / multi_file / vue_project），
        //    只清当前类型会留下旧产物，新方案写文件时又撞上旧文件。
        //    目录名固定为 "{类型}_{appId}"，所以按最后一个下划线之后的部分精确匹配 appId。
        File outputRoot = new File(AppConstant.CODE_OUTPUT_ROOT_DIR);
        File[] appDirs = outputRoot.listFiles(File::isDirectory);
        String appIdSuffix = String.valueOf(appId);
        int deleted = 0;
        if (appDirs != null) {
            for (File dir : appDirs) {
                int separator = dir.getName().lastIndexOf('_');
                if (separator < 0 || !dir.getName().substring(separator + 1).equals(appIdSuffix)) {
                    continue;
                }
                // 双保险：确认目标确实落在工作区之内
                try {
                    String rootPath = outputRoot.getCanonicalPath() + File.separator;
                    if (!dir.getCanonicalPath().startsWith(rootPath)) {
                        continue;
                    }
                } catch (IOException e) {
                    log.warn("换方案：跳过目录校验失败的路径 {}", dir, e);
                    continue;
                }
                if (!FileUtil.del(dir)) {
                    throw new BusinessException(ErrorCode.SYSTEM_ERROR, "清理生成目录失败，请稍后重试");
                }
                deleted++;
            }
        }
        log.info("换方案：已清空应用 {} 的生成目录，共 {} 个", appId, deleted);
        return ResultUtils.success(true);
    }

    /**
     * 获取模型列表
     *
     * @return 模型列表
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @GetMapping("/model/list")
    public BaseResponse<Map<String,Object>> modelList(){
        Map<String, Object> modelMap = new HashMap<>();
        ModelEnum grok = ModelEnum.getEnumByProvider("grok");
        ModelEnum deepseek = ModelEnum.getEnumByProvider("deepseek");
        ModelEnum chatgpt = ModelEnum.getEnumByProvider("chatgpt");
        // 将模型信息添加到 map 中（default 为布尔值，标识默认模型）
        if (deepseek != null) {
            modelMap.put("deepseek", Map.<String, Object>of("modelName", deepseek.getModelName(), "label", deepseek.getLabel(), "default", true));
        }
        if (grok != null) {
            modelMap.put("grok", Map.<String, Object>of("modelName", grok.getModelName(), "label", grok.getLabel(), "default", false));
        }
        if (chatgpt != null) {
            modelMap.put("chatgpt", Map.<String, Object>of("modelName", chatgpt.getModelName(), "label", chatgpt.getLabel(), "default", false));
        }
        return ResultUtils.success(modelMap);
    }

    /**
     * 聊天生成代码
     *
     * @param appId   应用ID
     * @param message 用户消息
     * @param request 请求
     * @return 生成的代码
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @LogRecord(description = "开始生成代码")
    @PostMapping(value = "/chat/gen/code", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> chatToGenCode(@RequestParam Long appId,
                                                       @RequestParam String message,
                                                       @RequestParam(required = false) String modelName,
                                                       @RequestParam(required = false) String modelRef,
                                                       @RequestParam(required = false) Boolean useRag,
                                                       @RequestParam(required = false) List<String> imageUrls,
                                                       @RequestPart(value = "files",required = false)
                                                       MultipartFile[] files,
                                                       HttpServletRequest request) {
        // 保存Rag使用状态
        RagSwitchHolder.set(useRag != null ? useRag : false);
        if (appId == null || appId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用ID无效");
        }
        if (StrUtil.isBlank(message)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "用户消息不能为空");
        }
        // 获取当前登录用户（自定义模型需要校验归属）
        User loginUser = userService.getLoginUser(request);
        // 解析模型引用：modelRef 优先（platform:<model> / custom:<configId>），未传时兼容旧 modelName 参数
        ModelRef selectedModel = resolveModelRef(loginUser, modelRef, modelName);
        // 调用服务生成代码（流式）；imageUrls 为方案阶段已上传、需复用的图片
        Flux<String> contentFlux = appService.chatToGenCode(appId, message, selectedModel, loginUser, files, imageUrls);
        // 转换为 ServerSentEvent 格式
        return contentFlux
                .map(chunk -> {
                    // 将内容包装成JSON对象
                    Map<String, String> wrapper = Map.of("d", chunk);
                    String jsonData = JSONUtil.toJsonStr(wrapper);
                    return ServerSentEvent.<String>builder()
                            .data(jsonData)
                            .build();
                })
                .concatWith(Mono.just(
                        // 发送结束事件
                        ServerSentEvent.<String>builder()
                                .event("done")
                                .data("")
                                .build()
                ));
    }

    /**
     * 解析本次生成使用的模型引用。
     *
     * - modelRef: {@code platform:<modelName>} 或 {@code custom:<configId>}（推荐，来源明确）；
     * - 仅传 modelName（旧前端兼容）：按平台模型校验，缺省 DeepSeek；
     * - 自定义配置必须属于当前登录用户，否则按「配置不存在」处理。
     */
    private ModelRef resolveModelRef(User loginUser, String modelRef, String modelName) {
        if (StrUtil.isNotBlank(modelRef)) {
            ModelRef parsed = ModelRef.parse(modelRef);
            if (parsed.isCustom()) {
                UserModelConfig config = userModelConfigService.getOwned(loginUser.getId(), parsed.configId());
                return ModelRef.custom(config);
            }
            if (ModelEnum.getEnumByModelName(parsed.modelName()) == null) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "模型名称无效");
            }
            return parsed;
        }
        String effectiveModelName = StrUtil.isBlank(modelName) ? ModelEnum.DEEP_SEEK.getModelName() : modelName;
        if (ModelEnum.getEnumByModelName(effectiveModelName) == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "模型名称无效");
        }
        return ModelRef.platform(effectiveModelName);
    }

    /**
     * 取消代码生成
     * @param appId   应用ID
     * @param request 请求
     * @return 取消结果
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @PostMapping("/cancel/{appId}")
    public BaseResponse<Boolean> cancel(@PathVariable Long appId,HttpServletRequest  request) {
        // 1. 校验应用是否存在
        App app = appService.getById(appId);
        if (app == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        }
        // 2. 校验当前用户是否是应用创建者
        User loginUser = userService.getLoginUser(request);
        if (!app.getUserId().equals(loginUser.getId())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
        }
        // 3. 取消代码生成
        cancelGenerationManager.cancel(appId);
        return ResultUtils.success(true);
    }


    /**
     * 更新应用（用户只能更新自己的应用名称）
     *
     * @param appUpdateRequest 更新请求
     * @param request          请求
     * @return 更新结果
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @PostMapping("/update")
    public BaseResponse<Boolean> updateApp(@RequestBody AppUpdateRequest appUpdateRequest, HttpServletRequest request) {
        if (appUpdateRequest == null || appUpdateRequest.getId() == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        User loginUser = userService.getLoginUser(request);
        long id = appUpdateRequest.getId();
        // 判断是否存在
        App oldApp = appService.getById(id);
        if (oldApp == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR);
        }
        // 仅本人可更新
        if (!oldApp.getUserId().equals(loginUser.getId())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
        }
        App app = new App();
        app.setId(id);
        app.setAppName(appUpdateRequest.getAppName());
        // 设置编辑时间
        app.setEditTime(LocalDateTime.now());
        boolean result = appService.updateById(app);
        if (!result) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR);
        }
        return ResultUtils.success(true);
    }

    /**
     * 删除应用（用户只能删除自己的应用）
     *
     * @param deleteRequest 删除请求
     * @param request       请求
     * @return 删除结果
     */
    @LogRecord(description = "用户删除应用")
    @CacheEvict(value = "good_app_page", allEntries = true)
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @PostMapping("/delete")
    public BaseResponse<Boolean> deleteApp(@RequestBody DeleteRequest deleteRequest, HttpServletRequest request) {
        if (deleteRequest == null || deleteRequest.getId() <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        User loginUser = userService.getLoginUser(request);
        long id = deleteRequest.getId();
        // 判断是否存在
        App oldApp = appService.getById(id);
        if (oldApp == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR);
        }
        // 仅本人或管理员可删除
        if (!oldApp.getUserId().equals(loginUser.getId()) && !UserConstant.ADMIN_ROLE.equals(loginUser.getUserRole())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
        }
        boolean result = appService.removeById(id);
        if (!result) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "删除应用失败");
        }
        // 异步清理应用占用的资源（本地目录、部署目录、COS 封面）
        Thread.ofVirtual().start(() -> cleanupAppResources(oldApp));
        return ResultUtils.success(result);
    }

    /**
     * 根据 id 获取应用详情
     *
     * @param id 应用 id
     * @return 应用详情
     */
    @GetMapping("/get/vo")
    public BaseResponse<AppVO> getAppVOById(long id) {
        if (id <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        // 查询数据库
        App app = appService.getById(id);
        if (app == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR);
        }
        // 获取封装类（包含用户信息）
        return ResultUtils.success(appService.getAppVO(app));
    }

    /**
     * 分页获取当前用户创建的应用列表
     *
     * @param appQueryRequest 查询请求
     * @param request         请求
     * @return 应用列表
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @PostMapping("/my/list/page/vo")
    public BaseResponse<Page<AppVO>> listMyAppVOByPage(@RequestBody AppQueryRequest appQueryRequest, HttpServletRequest request) {
        if (appQueryRequest == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        User loginUser = userService.getLoginUser(request);
        // 限制每页最多 20 个
        long pageSize = appQueryRequest.getPageSize();
        if (pageSize > 20) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        long pageNum = appQueryRequest.getPageNum();
        // 只查询当前用户的应用
        appQueryRequest.setUserId(loginUser.getId());
        QueryWrapper queryWrapper = appService.getQueryWrapper(appQueryRequest);
        Page<App> appPage = appService.page(Page.of(pageNum, pageSize), queryWrapper);
        // 数据封装
        Page<AppVO> appVOPage = new Page<>(pageNum, pageSize, appPage.getTotalRow());
        List<AppVO> appVOList = appService.getAppVOList(appPage.getRecords());
        appVOPage.setRecords(appVOList);
        return ResultUtils.success(appVOPage);
    }

    /**
     * 分页获取精选应用列表
     *
     * @param appQueryRequest 查询请求
     * @return 精选应用列表
     */
    @Cacheable(
            value = "good_app_page",
            key = "T(com.ai.codeplatform.utils.CacheKeyUtils).generateKey(#appQueryRequest)",
            condition = "#appQueryRequest.pageNum <= 10"
    )
    @PostMapping("/good/list/page/vo")
    public BaseResponse<Page<AppVO>> listGoodAppVOByPage(@RequestBody AppQueryRequest appQueryRequest) {
        if (appQueryRequest == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        // 限制每页最多 20 个
        long pageSize = appQueryRequest.getPageSize();
        if (pageSize > 20) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "每页最多查询 20 个应用");
        }
        long pageNum = appQueryRequest.getPageNum();
        // 只查询精选的应用
        appQueryRequest.setPriority(AppConstant.GOOD_APP_PRIORITY);
        QueryWrapper queryWrapper = appService.getQueryWrapper(appQueryRequest);
        // 分页查询
        Page<App> appPage = appService.page(Page.of(pageNum, pageSize), queryWrapper);
        // 数据封装
        Page<AppVO> appVOPage = new Page<>(pageNum, pageSize, appPage.getTotalRow());
        List<AppVO> appVOList = appService.getAppVOList(appPage.getRecords());
        appVOPage.setRecords(appVOList);
        return ResultUtils.success(appVOPage);
    }

    /**
     * 管理员删除应用
     *
     * @param deleteRequest 删除请求
     * @return 删除结果
     */
    @CacheEvict(value = "good_app_page", allEntries = true)
    @LogRecord(description = "管理员删除应用")
    @PostMapping("/admin/delete")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Boolean> deleteAppByAdmin(@RequestBody DeleteRequest deleteRequest) {
        if (deleteRequest == null || deleteRequest.getId() <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        long id = deleteRequest.getId();
        // 判断是否存在
        App oldApp = appService.getById(id);
        if (oldApp == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR);
        }
        boolean result = appService.removeById(id);
        if (!result) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "应用删除失败");
        }
        // 异步清理应用占用的资源（本地目录、部署目录、COS 封面）
        Thread.ofVirtual().start(() -> cleanupAppResources(oldApp));
        return ResultUtils.success(result);
    }

    /**
     * 管理员批量删除应用
     * 逐条复用单条管理员删除逻辑：先查快照再逻辑删除，最后异步清理本地目录、部署目录与 COS 封面。
     * 若存在不存在的应用则整单拒绝，避免静默跳过。
     *
     * @return 批量删除结果（总数 / 成功数 / 失败数 / 失败原因）
     */
    @CacheEvict(value = "good_app_page", allEntries = true)
    @LogRecord(description = "管理员批量删除应用")
    @PostMapping("/admin/delete/batch")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<BatchDeleteResultVO> batchDeleteAppsByAdmin(@RequestBody BatchDeleteRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请求参数不能为空");
        }
        List<Long> ids = request.validIds(100);
        List<App> apps = appService.listByIds(ids);
        if (apps.size() != ids.size()) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "部分应用不存在，已取消批量删除");
        }
        int success = 0;
        List<String> errors = new ArrayList<>();
        for (App app : apps) {
            try {
                if (appService.removeById(app.getId())) {
                    success++;
                    // 清理依赖删除前的快照（codeGenType / deployKey），与单条删除保持一致
                    Thread.ofVirtual().start(() -> cleanupAppResources(app));
                } else {
                    errors.add(app.getId() + ": 删除失败");
                }
            } catch (Exception e) {
                log.error("批量删除应用失败，appId: {}", app.getId(), e);
                errors.add(app.getId() + ": " + StrUtil.maxLength(e.getMessage(), 160));
            }
        }
        if (success == 0 && !errors.isEmpty()) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "批量删除失败：" + errors.get(0));
        }
        if (!errors.isEmpty()) {
            log.warn("批量删除应用部分失败，成功 {} 条，失败 {} 条：{}", success, errors.size(), errors);
        }
        return ResultUtils.success(new BatchDeleteResultVO(ids.size(), success, errors.size(), errors));
    }

    /**
     * 管理员更新应用
     *
     * @param appAdminUpdateRequest 更新请求
     * @return 更新结果
     */
    @CacheEvict(value = "good_app_page", allEntries = true)
    @PostMapping("/admin/update")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Boolean> updateAppByAdmin(@RequestBody AppAdminUpdateRequest appAdminUpdateRequest) {
        if (appAdminUpdateRequest == null || appAdminUpdateRequest.getId() == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        long id = appAdminUpdateRequest.getId();
        // 判断是否存在
        App oldApp = appService.getById(id);
        if (oldApp == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR);
        }
        App app = new App();
        BeanUtil.copyProperties(appAdminUpdateRequest, app);
        // 设置编辑时间
        app.setEditTime(LocalDateTime.now());
        boolean result = appService.updateById(app);
        if (!result) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR);
        }
        return ResultUtils.success(true);
    }

    /**
     * 管理员分页获取应用列表
     *
     * @param appQueryRequest 查询请求
     * @return 应用列表
     */
    @PostMapping("/admin/list/page/vo")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Page<AppVO>> listAppVOByPageByAdmin(@RequestBody AppQueryRequest appQueryRequest) {
        if (appQueryRequest == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        long pageNum = appQueryRequest.getPageNum();
        long pageSize = appQueryRequest.getPageSize();
        QueryWrapper queryWrapper = appService.getQueryWrapper(appQueryRequest);
        Page<App> appPage = appService.page(Page.of(pageNum, pageSize), queryWrapper);
        // 数据封装
        Page<AppVO> appVOPage = new Page<>(pageNum, pageSize, appPage.getTotalRow());
        List<AppVO> appVOList = appService.getAppVOList(appPage.getRecords());
        appVOPage.setRecords(appVOList);
        return ResultUtils.success(appVOPage);
    }

    /**
     * 管理员根据 id 获取应用详情
     *
     * @param id 应用 id
     * @return 应用详情
     */
    @GetMapping("/admin/get/vo")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<AppVO> getAppVOByIdByAdmin(long id) {
        if (id <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        // 查询数据库
        App app = appService.getById(id);
        if (app == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR);
        }
        // 获取封装类
        return ResultUtils.success(appService.getAppVO(app));
    }

    /**
     * 使用app模板（精选应用）
     * @param templateId 模板ID
     * @return 创建结果
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @PostMapping("/template/fork")
    public BaseResponse<Long> forkTemplate(@RequestParam Long templateId, HttpServletRequest request) {
        if (templateId == null || templateId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        User loginUser = userService.getLoginUser(request);
        Long appId = appService.forkTemplate(templateId, loginUser);
        return ResultUtils.success(appId);
    }

    /**
     * 应用部署
     *
     * @param appDeployRequest 部署请求
     * @param request          请求
     * @return 部署 URL
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @PostMapping("/deploy")
    public BaseResponse<String> deployApp(@RequestBody AppDeployRequest appDeployRequest, HttpServletRequest request) {
        if (appDeployRequest == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        Long appId = appDeployRequest.getAppId();
        if (appId == null || appId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用 ID 不能为空");
        }
        // 获取当前登录用户
        User loginUser = userService.getLoginUser(request);
        // 调用服务部署应用
        String deployUrl = appService.deployApp(appId, loginUser);
        return ResultUtils.success(deployUrl);
    }

    /**
     * 清理应用占用的外部资源：本地输出目录、部署目录、COS 上的封面截图。
     *
     * @param app 删除前的应用快照（删完库之后 codeGenType / deployKey 就拿不到了）
     */
    private void cleanupAppResources(App app) {
        appResourceCleaner.cleanup(app);
    }

    /**
     * 获取个人用户应用的统计信息
     * @param request 请求
     * @return 统计信息
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @GetMapping("/my/statistics")
    public BaseResponse<Map<String, Object>> getMyStatistics(HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);

        // 查询用户的应用总数
        long totalApps = appService.queryChain()
                .eq(App::getUserId, loginUser.getId())
                .count();

        // 查询已部署的应用数
        long deployedApps = appService.queryChain()
                .eq(App::getUserId, loginUser.getId())
                .isNotNull(App::getDeployKey)
                .count();

        return ResultUtils.success(Map.of(
                "totalApps", totalApps,
                "deployedApps", deployedApps,
                "remainingQuota", loginUser.getQuota()
        ));
    }

}

