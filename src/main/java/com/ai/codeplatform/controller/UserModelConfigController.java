package com.ai.codeplatform.controller;

import com.ai.codeplatform.ai.model.ModelInstanceResolver;
import com.ai.codeplatform.annotation.AuthCheck;
import com.ai.codeplatform.common.BaseResponse;
import com.ai.codeplatform.common.ResultUtils;
import com.ai.codeplatform.constant.UserConstant;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import com.ai.codeplatform.model.dto.modelconfig.ModelConfigAddRequest;
import com.ai.codeplatform.model.dto.modelconfig.ModelConfigIdRequest;
import com.ai.codeplatform.model.dto.modelconfig.ModelConfigUpdateRequest;
import com.ai.codeplatform.model.dto.modelconfig.ModelProbeRequest;
import com.ai.codeplatform.model.entity.User;
import com.ai.codeplatform.model.entity.UserModelConfig;
import com.ai.codeplatform.model.vo.ModelConfigVO;
import com.ai.codeplatform.model.vo.ModelConnectivityVO;
import com.ai.codeplatform.model.vo.RemoteModelListVO;
import com.ai.codeplatform.ratelimiter.annotation.RateLimit;
import com.ai.codeplatform.ratelimiter.enums.RateLimitType;
import com.ai.codeplatform.service.ModelProbeService;
import com.ai.codeplatform.service.UserModelConfigService;
import com.ai.codeplatform.service.UserService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 用户自定义模型配置接口。
 *
 * - 全部接口要求登录，只能操作自己的配置；
 * - API Key 只写不读：列表与详情只返回脱敏串；
 * - 拉取模型列表 / 连通性测试由后端代理发起，并做 SSRF 校验与频率限制。
 */
@RestController
@RequestMapping("/user/model")
@Slf4j
public class UserModelConfigController {

    @Resource
    private UserModelConfigService userModelConfigService;

    @Resource
    private ModelProbeService modelProbeService;

    @Resource
    private ModelInstanceResolver modelInstanceResolver;

    @Resource
    private UserService userService;

    /**
     * 当前用户的模型配置列表（Key 脱敏）。
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @GetMapping("/config/list")
    public BaseResponse<List<ModelConfigVO>> listConfigs(HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        List<ModelConfigVO> list = userModelConfigService.listByUserId(loginUser.getId())
                .stream()
                .map(userModelConfigService::toVO)
                .toList();
        return ResultUtils.success(list);
    }

    /**
     * 新增模型配置。
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @PostMapping("/config/add")
    public BaseResponse<ModelConfigVO> addConfig(@RequestBody ModelConfigAddRequest body,
                                                 HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(userModelConfigService.createConfig(loginUser.getId(), body));
    }

    /**
     * 更新模型配置；apiKey 留空表示不修改原 Key。
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @PostMapping("/config/update")
    public BaseResponse<ModelConfigVO> updateConfig(@RequestBody ModelConfigUpdateRequest body,
                                                    HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(userModelConfigService.updateConfig(loginUser.getId(), body));
    }

    /**
     * 删除模型配置（逻辑删除），同时清理该配置的模型实例缓存。
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @PostMapping("/config/delete")
    public BaseResponse<Boolean> deleteConfig(@RequestBody ModelConfigIdRequest body,
                                              HttpServletRequest request) {
        if (body == null || body.getId() == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "配置 id 不能为空");
        }
        User loginUser = userService.getLoginUser(request);
        userModelConfigService.deleteConfig(loginUser.getId(), body.getId());
        modelInstanceResolver.evictConfig(body.getId());
        return ResultUtils.success(true);
    }

    /**
     * 设为默认模型配置。
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @PostMapping("/config/setDefault")
    public BaseResponse<ModelConfigVO> setDefault(@RequestBody ModelConfigIdRequest body,
                                                  HttpServletRequest request) {
        if (body == null || body.getId() == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "配置 id 不能为空");
        }
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(userModelConfigService.setDefault(loginUser.getId(), body.getId()));
    }

    /**
     * 拉取上游可用模型列表（后端代理，含 SSRF 校验，每用户限流）。
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @RateLimit(key = "model_remote_list", limitType = RateLimitType.USER, rate = 6, rateInterval = 60,
            message = "模型列表拉取过于频繁，请稍后再试")
    @PostMapping("/remote/list")
    public BaseResponse<RemoteModelListVO> fetchRemoteModels(@RequestBody ModelProbeRequest body,
                                                             HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(modelProbeService.fetchRemoteModels(loginUser.getId(), body));
    }

    /**
     * 测试模型连通性（可选深度能力探测；配置了 configId 时回写测试结果）。
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @RateLimit(key = "model_test", limitType = RateLimitType.USER, rate = 10, rateInterval = 60,
            message = "模型连通性测试过于频繁，请稍后再试")
    @PostMapping("/test")
    public BaseResponse<ModelConnectivityVO> testConnectivity(@RequestBody ModelProbeRequest body,
                                                              HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(modelProbeService.testConnectivity(loginUser.getId(), body));
    }
}
