package com.ai.codeplatform.controller;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.ai.codeplatform.ai.AppPlanService;
import com.ai.codeplatform.ai.model.plan.AppPlan;
import com.ai.codeplatform.ai.model.plan.PlanListResult;
import com.ai.codeplatform.annotation.AuthCheck;
import com.ai.codeplatform.annotation.LogRecord;
import com.ai.codeplatform.common.BaseResponse;
import com.ai.codeplatform.common.DeleteRequest;
import com.ai.codeplatform.common.ResultUtils;
import com.ai.codeplatform.constant.AppConstant;
import com.ai.codeplatform.constant.UserConstant;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import com.ai.codeplatform.manager.CancelGenerationManager;
import com.ai.codeplatform.manager.CosManager;
import com.ai.codeplatform.model.dto.app.*;
import com.ai.codeplatform.model.entity.User;
import com.ai.codeplatform.model.enums.ModelEnum;
import com.ai.codeplatform.model.vo.AppPlanResultVO;
import com.ai.codeplatform.model.vo.AppVO;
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
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.File;
import java.io.IOException;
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

    /** 换方案时最多带几个"已看过"的方案标题给模型，太多会挤占 prompt 且容易让它混乱 */
    private static final int MAX_EXCLUDE_TITLES = 8;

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
    private ProjectDownloadService projectDownloadService;

    @Resource
    private CancelGenerationManager cancelGenerationManager;

    @Resource
    private CosManager cosManager;

    @Resource
    private AppPlanService appPlanService;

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
     * @param appPlanRequest 应用描述
     * @return 方案列表
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @RateLimit(limitType = RateLimitType.USER, rate = 20, rateInterval = 60, message = "方案生成过于频繁，请稍后再试")
    @PostMapping(value = "/chat/plan", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BaseResponse<AppPlanResultVO> generateAppPlan(@RequestParam String initPrompt,
                                                         @RequestParam(required = false) List<String> excludeTitles,
                                                         @RequestPart(value = "files", required = false) MultipartFile[] files,
                                                         HttpServletRequest request) {
        if (StrUtil.isBlank(initPrompt)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用描述不能为空");
        }
        // 纯问候/测试输入不必打扰模型：直接按「与页面无关」返回，前端会弹确认而不是方案选择
        // 注意：带附件时不再短路（用户可能上传了参考图/文档），交给模型看图后再判断
        boolean hasFiles = files != null && files.length > 0;
        if (!hasFiles) {
            AppPlanResultVO smallTalk = buildSmallTalkResult(initPrompt);
            if (smallTalk != null) {
                return ResultUtils.success(smallTalk);
            }
        }
        User loginUser = userService.getLoginUser(request);
        PlanListResult result;
        List<PlanImageVO> planImages;
        try {
            // 附件处理：图片先落 COS 拿 URL（供多模态 + 生成阶段复用），文本解码后截断进提示词
            List<Content> contents = new ArrayList<>();
            contents.add(new TextContent(buildPlanPrompt(initPrompt, excludeTitles, files)));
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
     * 构建方案阶段的用户提示词。
     *
     * 把「已看过的方案」和「上传的参考文档（截断）」拼进提示词。
     * 文档要截断：方案阶段只需要知道大致是什么产品、有哪些模块，不需要全文保真，
     * 全量拼入会把上下文撑爆（见 MAX_PLAN_DOC_CHARS）。
     *
     * @param initPrompt    用户原始描述
     * @param excludeTitles 已看过的方案标题（换方案时传）
     * @param files         上传的附件（只取文本附件，图片另走多模态）
     */
    private String buildPlanPrompt(String initPrompt, List<String> excludeTitles, MultipartFile[] files) {
        String prompt = initPrompt.trim();
        if (excludeTitles != null && !excludeTitles.isEmpty()) {
            String joined = excludeTitles.stream()
                    .filter(StrUtil::isNotBlank)
                    .map(String::trim)
                    .distinct()
                    .limit(MAX_EXCLUDE_TITLES)
                    .collect(Collectors.joining("、"));
            if (StrUtil.isNotBlank(joined)) {
                prompt = prompt + "\n\n【本次需避开的方向】\n" + joined
                        + "\n以上方向用户已经看过或已经采用过，请给出布局结构与交互模式明显不同的新方案。";
            }
        }
        // 拼接上传的参考文档（纯文本附件），按字符数截断
        if (files != null && files.length > 0) {
            StringBuilder docSection = new StringBuilder();
            int remaining = MAX_PLAN_DOC_CHARS;
            for (MultipartFile file : files) {
                if (remaining <= 0) {
                    break;
                }
                if (!TextAttachmentUtils.isTextFile(file)) {
                    continue;
                }
                String text = TextAttachmentUtils.readText(file);
                if (StrUtil.isBlank(text)) {
                    continue;
                }
                String name = file.getOriginalFilename() != null ? file.getOriginalFilename() : "参考文档";
                if (text.length() > remaining) {
                    text = text.substring(0, remaining) + "\n...(文档过长，已截断)";
                    remaining = 0;
                } else {
                    remaining -= text.length();
                }
                docSection.append("\n\n【用户上传的参考文档：").append(name).append("】\n").append(text);
            }
            if (docSection.length() > 0) {
                prompt = prompt + docSection;
            }
        }
        return prompt;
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
     * 只删 {@code code_output} 下的工作目录，<b>不动 code_deploy</b> —— 已部署的线上版本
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

        // 2. 清掉这个应用的所有生成目录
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
                                                       @RequestParam(required = false) Boolean useRag,
                                                       @RequestParam(required = false) List<String> imageUrls,
                                                       @RequestPart(value = "files",required = false)
                                                       MultipartFile[] files,
                                                       HttpServletRequest request) {
        // 保存Rag使用状态
        RagSwitchHolder.set(useRag != null ? useRag : false);
        // 参数校验：未指定模型时默认使用 DeepSeek（兼容未传 modelName 的调用方）
        if (StrUtil.isBlank(modelName)) {
            modelName = ModelEnum.DEEP_SEEK.getModelName();
        }
        if (ModelEnum.getEnumByModelName(modelName) == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "模型名称无效");
        }
        if (appId == null || appId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用ID无效");
        }
        if (StrUtil.isBlank(message)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "用户消息不能为空");
        }
        // 获取当前登录用户
        User loginUser = userService.getLoginUser(request);
        // 调用服务生成代码（流式）；imageUrls 为方案阶段已上传、需复用的图片
        Flux<String> contentFlux = appService.chatToGenCode(appId, message, modelName, loginUser, files, imageUrls);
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
        // 1. 删除本地应用目录
        String dirName = app.getCodeGenType() + "_" + app.getId();
        String outputDir = AppConstant.CODE_OUTPUT_ROOT_DIR + File.separator + dirName;
        boolean exist = FileUtil.exist(new File(outputDir));
        if (!exist) {
            log.info("不存在的应用输出目录：{}", outputDir);
        } else {
            boolean del = FileUtil.del(outputDir);
            if (!del) {
                log.warn("删除应用输出目录失败，应用目录：{}", outputDir);
            } else {
                log.info("删除应用输出目录成功，应用目录：{}", outputDir);
            }
        }
        // 2. 删除部署目录
        if (app.getDeployKey() == null) {
            log.info("应用未部署，不存在部署密钥,不需要删除部署目录");
        } else {
            String deployDir = AppConstant.CODE_DEPLOY_ROOT_DIR + File.separator + app.getDeployKey();
            boolean isExist = FileUtil.exist(new File(deployDir));
            if (!isExist) {
                log.info("不存在的应用部署目录：{}", deployDir);
            } else {
                boolean resultDel = FileUtil.del(deployDir);
                if (!resultDel) {
                    log.warn("删除应用部署文件失败，部署目录：{}", deployDir);
                } else {
                    log.info("删除应用部署文件成功，部署目录：{}", deployDir);
                }
            }
        }
        // 3. 删除 COS 上的应用封面截图。
        String cover = app.getCover();
        if (StrUtil.isBlank(cover)) {
            log.info("应用无封面，跳过 COS 清理，应用ID：{}", app.getId());
        } else if (cosManager.deleteObjectByUrl(cover)) {
            log.info("删除应用封面成功，应用ID：{}，封面：{}", app.getId(), cover);
        } else {
            log.warn("删除应用封面失败，应用ID：{}，封面：{}", app.getId(), cover);
        }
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

