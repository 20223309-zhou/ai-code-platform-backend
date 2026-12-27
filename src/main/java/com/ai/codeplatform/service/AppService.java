package com.ai.codeplatform.service;

import com.ai.codeplatform.model.dto.app.AppAddRequest;
import com.ai.codeplatform.model.dto.app.AppQueryRequest;
import com.ai.codeplatform.model.entity.User;
import com.ai.codeplatform.model.vo.AppVO;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.service.IService;
import com.ai.codeplatform.model.entity.App;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Flux;

import java.nio.channels.MulticastChannel;
import java.util.List;

/**
 * 应用 服务层。
 *
 * @author Administrator
 */
public interface AppService extends IService<App> {
    /**
     * 创建应用
     * @param appAddRequest 创建应用请求
     * @param request 请求
     * @param initPrompt 初始提示
     * @return 应用id
     */
    App createApp(AppAddRequest appAddRequest, HttpServletRequest request, String initPrompt);

    /**
     * 获取应用视图对象
     * @param app 应用
     * @return 应用视图对象
     */
    AppVO getAppVO(App app);

    /**
     * 获取查询条件
     * @param appQueryRequest 查询条件
     * @return 查询条件
     */
    QueryWrapper getQueryWrapper(AppQueryRequest appQueryRequest);

    /**
     * 获取应用视图对象列表
     * @param appList 应用列表
     * @return 应用视图对象列表
     */
    List<AppVO> getAppVOList(List<App> appList);

    /**
     * 聊天生成代码
     * @param appId 应用id
     * @param message 消息
     * @param loginUser 登录用户
     * @return 代码
     */
    Flux<String> chatToGenCode(Long appId, String message, String modelName,User loginUser, MultipartFile[]  files);

    /**
     * 聊天生成代码（支持复用方案阶段已上传的图片 URL）。
     *
     * 「只传一次」：方案阶段的图片已经上传过 COS，走 {@link #chatToGenCode(Long, String, String, User, MultipartFile[])}
     * 时前端无需重传文件，只需把方案阶段返回的图片 URL 传进来，后端直接复用、不重复上传。
     *
     * @param appId       应用id
     * @param message     消息
     * @param modelName   模型名
     * @param loginUser   登录用户
     * @param files       本阶段新上传的文件（可为空）
     * @param imageUrls   方案阶段已上传、需复用的图片 URL（可为空）
     * @return 代码流
     */
    Flux<String> chatToGenCode(Long appId, String message, String modelName, User loginUser,
                               MultipartFile[] files, List<String> imageUrls);

    /**
     * 聊天生成代码（按模型引用，支持平台模型与用户自定义模型配置）。
     *
     * @param appId     应用id
     * @param message   消息
     * @param modelRef  模型引用（平台模型 / 自定义配置）
     * @param loginUser 登录用户
     * @param files     本阶段新上传的文件（可为空）
     * @param imageUrls 方案阶段已上传、需复用的图片 URL（可为空）
     * @return 代码流
     */
    Flux<String> chatToGenCode(Long appId, String message, com.ai.codeplatform.ai.model.ModelRef modelRef,
                               User loginUser, MultipartFile[] files, List<String> imageUrls);

    /**
     * 部署应用
     * @param appId 应用id
     * @param loginUser 登录用户
     * @return 部署结果
     */
    String deployApp(Long appId, User loginUser);

    /**
     * 异步生成应用截图
     * @param appId 应用id
     * @param appUrl 应用url
     */
    void generateAppScreenshotAsync(Long appId, String appUrl);

    /**
     * 创建应用模板
     * @param templateId 模板id
     * @return 应用id
     */
    Long forkTemplate(Long templateId, User loginUser);
}
