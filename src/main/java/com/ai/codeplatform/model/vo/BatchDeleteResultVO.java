package com.ai.codeplatform.model.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 批量删除结果。
 * 结构化返回而不是拼接字符串：前端可按字段展示「成功 X 条、失败 Y 条」并列出失败原因，
 * 避免展示文案与接口契约耦合。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BatchDeleteResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 去重后的待删除总数 */
    private Integer total;

    /** 成功删除数 */
    private Integer success;

    /** 删除失败数 */
    private Integer fail;

    /** 每条失败的原因（形如 "123: 应用不存在"），全部成功时为空列表 */
    private List<String> failedReasons;
}
