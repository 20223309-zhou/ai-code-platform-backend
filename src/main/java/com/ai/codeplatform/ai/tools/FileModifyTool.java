package com.ai.codeplatform.ai.tools;

import cn.hutool.json.JSONObject;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

/**
 * 文件修改工具
 * 支持 AI 通过工具调用的方式修改文件内容
 */
@Slf4j
@Component
public class FileModifyTool extends BaseTool {

    @Tool("修改项目目录下的文件内容，用新内容替换指定的旧内容")
    public String modifyFile(
            @P("文件的相对路径，如 \"src/App.vue\"，不要以 / 或 ./ 开头")
            String relativeFilePath,
            @P("要替换的旧内容")
            String oldContent,
            @P("替换后的新内容")
            String newContent,
            @ToolMemoryId Long appId
    ) {
        try {
            relativeFilePath = BaseTool.normalizePath(relativeFilePath);
            // 文件的相对路径
            Path path = Paths.get(relativeFilePath);
            // 项目目录的绝对路径
            Path projectRoot = BaseTool.resolveProjectRootDir(appId);
            if (projectRoot == null) {
                return "错误: 找不到应用 " + appId + " 的项目目录";
            }
            path = projectRoot.resolve(relativeFilePath);
            if (!Files.exists(path) || !Files.isRegularFile(path)) {
                return "错误：文件不存在或不是文件 - " + relativeFilePath;
            }
            String originalContent = Files.readString(path);
            if (!originalContent.contains(oldContent)) {
                return "警告：文件中未找到要替换的内容，文件未修改 - " + relativeFilePath;
            }
            String modifiedContent = originalContent.replace(oldContent, newContent);
            if (originalContent.equals(modifiedContent)) {
                return "信息：替换后文件内容未发生变化 - " + relativeFilePath;
            }
            Files.writeString(path, modifiedContent, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            log.info("成功修改文件: {}", path.toAbsolutePath());
            return "文件修改成功: " + relativeFilePath;
        } catch (IOException e) {
            String errorMessage = "修改文件失败: " + relativeFilePath + ", 错误: " + e.getMessage();
            log.error(errorMessage, e);
            return errorMessage;
        }
    }

    @Override
    public String getToolName() {
        return "modifyFile";
    }

    @Override
    public String getDisplayName() {
        return "修改文件";
    }

    @Override
    public String generateToolExecutedResult(JSONObject arguments) {
        String relativeFilePath = arguments.getStr("relativeFilePath");
        String oldContent = arguments.getStr("oldContent");
        String newContent = arguments.getStr("newContent");
        // 显示对比内容
        return String.format("""
                🔧[工具调用] %s %s
                
                替换前：
                ```
                %s
                ```
                
                替换后：
                ```
                %s
                ```
                """, getDisplayName(), relativeFilePath, oldContent, newContent);

    }

    @Override
    public String generateToolSummary(JSONObject arguments) {
        String path = arguments == null ? null : arguments.getStr("relativeFilePath");
        return path == null || path.isBlank() ? getDisplayName() : getDisplayName() + " " + path;
    }

    @Override
    public String generateToolDetail(JSONObject arguments) {
        if (arguments == null) return null;
        String oldContent = arguments.getStr("oldContent");
        String newContent = arguments.getStr("newContent");
        return String.format("""
                替换前：
                ```
                %s
                ```
                
                替换后：
                ```
                %s
                ```
                """, oldContent == null ? "" : oldContent, newContent == null ? "" : newContent);
    }
}
