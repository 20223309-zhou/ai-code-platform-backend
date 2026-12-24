package com.ai.codeplatform.model.vo;

import com.ai.codeplatform.ai.model.plan.AppPlan;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 方案预选接口的响应体。
 *
 * 在模型结构化返回 {@link com.ai.codeplatform.ai.model.plan.PlanListResult} 的基础上，
 * 额外带上「方案阶段已上传的参考图」，供生成阶段复用 URL（只传一次，不重复上传）。
 * 其余字段与 PlanListResult 同名，前端原有读取方式不变。
 */
@Data
public class AppPlanResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private List<AppPlan> plans;

    /** 需求是否已足够明确、无需用户做设计决策 */
    private Boolean recommendSkip;

    /** 用户描述是否与构建前端页面无关 */
    private Boolean irrelevant;

    /** irrelevant 为 true 时给用户的一句引导语 */
    private String hint;

    /** 方案阶段已上传的参考图（生成阶段复用其 URL）；无图时为 null */
    private List<PlanImageVO> images;
}
