package com.ai.codeplatform.common;

import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 批量删除请求。
 * 用户 / 应用批量删除不能直接用 removeByIds：需要逐条走级联清理、邮箱墓碑、
 * 本地目录与 COS 资源清理及缓存失效，因此由 Controller 逐条复用单条删除逻辑。
 */
@Data
public class BatchDeleteRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 待删除的 id 列表 */
    private List<Long> ids;

    /**
     * 校验、去重并保持原顺序，避免同一条记录被重复删除。
     */
    public List<Long> validIds(int maxSize) {
        if (ids == null || ids.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "id 列表不能为空");
        }
        List<Long> result = new ArrayList<>(new LinkedHashSet<>(ids));
        if (result.size() > maxSize) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "单次最多删除 " + maxSize + " 条");
        }
        for (Long id : result) {
            if (id == null || id <= 0) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "id 不合法");
            }
        }
        return result;
    }
}
