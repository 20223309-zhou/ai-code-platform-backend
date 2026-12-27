package com.ai.codeplatform.model.dto.modelconfig;

import lombok.Data;

import java.io.Serializable;

/**
 * 仅含模型配置 id 的请求（设为默认 / 删除等）。
 */
@Data
public class ModelConfigIdRequest implements Serializable {

    private Long id;
}
