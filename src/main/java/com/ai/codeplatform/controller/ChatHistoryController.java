package com.ai.codeplatform.controller;

import com.ai.codeplatform.annotation.AuthCheck;
import com.ai.codeplatform.common.BaseResponse;
import com.ai.codeplatform.common.ResultUtils;
import com.ai.codeplatform.constant.UserConstant;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import com.ai.codeplatform.model.dto.chathistory.ChatHistoryQueryRequest;
import com.ai.codeplatform.model.entity.App;
import com.ai.codeplatform.model.entity.AppAttachment;
import com.ai.codeplatform.model.entity.User;
import com.ai.codeplatform.model.enums.ChatHistoryMessageTypeEnum;
import com.ai.codeplatform.model.vo.AttachmentDetailVO;
import com.ai.codeplatform.model.vo.ChatHistoryVO;
import com.ai.codeplatform.utils.ChatHistoryDisplayCodec;
import com.ai.codeplatform.service.AppAttachmentService;
import com.ai.codeplatform.service.AppService;
import com.ai.codeplatform.service.UserService;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.beans.factory.annotation.Autowired;
import com.ai.codeplatform.model.entity.ChatHistory;
import com.ai.codeplatform.service.ChatHistoryService;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 对话历史 控制层。
 *
 * @author Administrator
 */
@RestController
@RequestMapping("/chatHistory")
public class ChatHistoryController {

    @Resource
    private ChatHistoryService chatHistoryService;

    @Resource
    private UserService userService;

    @Resource
    private AppAttachmentService appAttachmentService;

    @Resource
    private AppService appService;
    /**
     * 分页查询某个应用的对话历史（游标查询）
     *
     * @param appId          应用ID
     * @param pageSize       页面大小
     * @param lastCreateTime 最后一条记录的创建时间
     * @param request        请求
     * @return 对话历史分页
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @GetMapping("/app/{appId}")
    public BaseResponse<Page<ChatHistoryVO>> listAppChatHistory(@PathVariable Long appId,
                                                                @RequestParam(defaultValue = "10") int pageSize,
                                                                @RequestParam(required = false) LocalDateTime lastCreateTime,
                                                                HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        // 返回 VO：把 user 消息里的附件正文剥掉，附件以元数据单独列出，避免前端刷屏
        Page<ChatHistoryVO> result = chatHistoryService.listAppChatHistoryVOByPage(appId, pageSize, lastCreateTime, loginUser);
        return ResultUtils.success(result);
    }

    /**
     * 查询单个附件的详情（含文本全文）。
     *
     * 列表接口（{@link #listAppChatHistory}）刻意不吐附件正文，避免一次拉历史就把所有附件全文
     * 带出来；用户点开某个附件时才走这里取这一条。图片不返回 content（走 {@code url} 加载），
     * 文本附件返回 {@code content}。
     *
     * 鉴权与列表一致：应用创建者或管理员可看。
     *
     * @param id      附件 id
     * @param request 请求
     * @return 附件详情
     */
    @AuthCheck(mustRole = UserConstant.DEFAULT_ROLE)
    @GetMapping("/attachment/{id}/content")
    public BaseResponse<AttachmentDetailVO> getAttachmentContent(@PathVariable Long id,
                                                                 HttpServletRequest request) {
        if (id == null || id <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "附件 ID 不能为空");
        }
        User loginUser = userService.getLoginUser(request);
        AppAttachment attachment = appAttachmentService.getById(id);
        if (attachment == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "附件不存在");
        }
        // 校验权限：附件所属应用的创建者或管理员可以查看
        App app = appService.getById(attachment.getAppId());
        if (app == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        }
        boolean isAdmin = UserConstant.ADMIN_ROLE.equals(loginUser.getUserRole());
        boolean isCreator = app.getUserId().equals(loginUser.getId());
        if (!isAdmin && !isCreator) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "无权查看该附件");
        }

        AttachmentDetailVO vo = new AttachmentDetailVO();
        vo.setId(attachment.getId());
        vo.setAppId(attachment.getAppId());
        vo.setFileName(attachment.getFileName());
        vo.setFileType(attachment.getFileType());
        vo.setMimeType(attachment.getMimeType());
        vo.setFileSize(attachment.getFileSize());
        vo.setUrl(attachment.getUrl());
        // 图片只给 URL；文本返回全文
        if (!"image".equals(attachment.getFileType())) {
            vo.setContent(attachment.getContent());
        }
        return ResultUtils.success(vo);
    }

    /**
     * 管理员分页查询所有对话历史
     *
     * @param chatHistoryQueryRequest 查询请求
     * @return 对话历史分页
     */
    @PostMapping("/admin/list/page/vo")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Page<ChatHistory>> listAllChatHistoryByPageForAdmin(@RequestBody ChatHistoryQueryRequest chatHistoryQueryRequest) {
        if (chatHistoryQueryRequest == null){
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        long pageNum = chatHistoryQueryRequest.getPageNum();
        long pageSize = chatHistoryQueryRequest.getPageSize();
        // 查询数据
        QueryWrapper queryWrapper = chatHistoryService.getQueryWrapper(chatHistoryQueryRequest);
        Page<ChatHistory> result = chatHistoryService.page(Page.of(pageNum, pageSize), queryWrapper);
        // 管理员列表直接展示 message：把 AI 行的分段信封还原成纯正文，避免露出内部编码
        if (result.getRecords() != null) {
            for (ChatHistory history : result.getRecords()) {
                if (ChatHistoryMessageTypeEnum.AI.getValue().equals(history.getMessageType())) {
                    history.setMessage(ChatHistoryDisplayCodec.decode(history.getMessage()).text());
                }
            }
        }
        return ResultUtils.success(result);
    }



}
