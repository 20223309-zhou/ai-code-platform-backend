package com.ai.codeplatform.ai;

import com.ai.codeplatform.ai.model.plan.PlanListResult;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;

import java.util.List;

/**
 * 方案预选服务。
 *
 * 刻意独立于 {@link AiCodeGeneratorService}：
 *
 * - 不挂任何工具 —— 否则模型拿到 prompt 就会去写文件，方案阶段不应该产生任何副作用
 * - 不挂 ChatMemory —— 方案与后续的代码会话无关，写进记忆只会污染上下文
 * - 不挂 RAG —— 方案是设计决策，不需要知识库检索
 *
 * 因此它是一次纯文本 + 结构化输出的轻量调用，用便宜的 routing 模型即可。
 *
 * 支持多模态：用户可能上传参考图/参考文档，方案阶段也要能"看到"，
 * 故 {@link #generatePlans(List)} 接受 Content 列表（文本 + 图片）。
 */
public interface AppPlanService {

    /**
     * 根据用户的初始描述生成若干设计方案（纯文本）。
     *
     * @param userPrompt 用户的自然语言描述
     * @return 方案列表（含是否建议跳过选择的标记）
     */
    @SystemMessage(fromResource = "prompt/codegen-plan-system-prompt.txt")
    PlanListResult generatePlans(@UserMessage String userPrompt);

    /**
     * 根据用户描述 + 参考附件生成若干设计方案（多模态）。
     *
     * 参数用 Content 列表：langchain4j 会把 Content 列表拼成一条多模态 UserMessage，
     * 与系统提示词一起送入模型。图片以 ImageContent 传入，需模型支持视觉输入。
     *
     * @param contents 用户文本（第一条为 prompt）与图片等内容
     * @return 方案列表
     */
    @SystemMessage(fromResource = "prompt/codegen-plan-system-prompt.txt")
    PlanListResult generatePlans(@UserMessage List<Content> contents);
}
