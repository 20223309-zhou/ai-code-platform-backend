package com.ai.codeplatform.controller;

import com.ai.codeplatform.constant.AppConstant;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.servlet.HandlerMapping;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

@RestController
@RequestMapping("/static")
public class StaticResourceController {

    // 应用生成根目录（用于浏览）
    private static final String PREVIEW_ROOT_DIR = AppConstant.CODE_OUTPUT_ROOT_DIR;


    /**
     * 提供静态资源访问，支持目录重定向
     * 访问格式：http://localhost:8082/api/static/{deployKey}[/{fileName}]
     */
    @GetMapping("/{deployKey}/**")
    public ResponseEntity<Resource> serveStaticResource(
            @PathVariable String deployKey,
            HttpServletRequest request) {
        try {
            // 获取资源路径
            String resourcePath = (String) request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);
            resourcePath = resourcePath.substring(("/static/" + deployKey).length());
            // 如果是目录访问（不带斜杠），重定向到带斜杠的URL
            if (resourcePath.isEmpty()) {
                HttpHeaders headers = new HttpHeaders();
                headers.add("Location", request.getRequestURI() + "/");
                return new ResponseEntity<>(headers, HttpStatus.MOVED_PERMANENTLY);
            }
            // 默认返回 index.html
            if (resourcePath.equals("/")) {
                resourcePath = "/index.html";
            }
            // 构建文件路径
            String filePath = PREVIEW_ROOT_DIR + "/" + deployKey + resourcePath;
            File file = new File(filePath);
            // 检查文件是否存在
            if (!file.exists()) {
                return ResponseEntity.notFound().build();
            }
            // 返回文件资源（带缓存头 + ETag/Last-Modified 协商缓存）
            Resource resource = new FileSystemResource(file);
            long lastModified = file.lastModified();
            String etag = "\"" + file.length() + "-" + lastModified + "\"";
            CacheControl cacheControl = resolveCacheControl(resourcePath);
            ServletWebRequest webRequest = new ServletWebRequest(request);
            if (webRequest.checkNotModified(etag, lastModified)) {
                return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                        .cacheControl(cacheControl)
                        .build();
            }
            return ResponseEntity.ok()
                    .contentType(resolveMediaType(resource))
                    .cacheControl(cacheControl)
                    .eTag(etag)
                    .lastModified(lastModified)
                    .body(resource);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    /**
     * 预览资源缓存策略：
     * - Vite 构建产物 /assets/ 带内容哈希，可长期强缓存（immutable），刷新预览时不再重新下载；
     * - index.html 每次协商缓存（no-cache + ETag/Last-Modified），重新构建后能立刻拿到新入口；
     * - 其余图片 / 字体等短缓存 1 小时。
     */
    private CacheControl resolveCacheControl(String resourcePath) {
        if (resourcePath.startsWith("/assets/") || resourcePath.startsWith("/dist/assets/")) {
            return CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable();
        }
        if (resourcePath.endsWith(".html")) {
            return CacheControl.noCache();
        }
        return CacheControl.maxAge(Duration.ofHours(1)).cachePublic();
    }

    /**
     * 按扩展名推导 Content-Type：Spring 内置 mime.types 覆盖 svg / ico / webp / woff2 / json 等，
     * 避免旧白名单漏掉的类型一律退化为 application/octet-stream，导致浏览器把
     * logo.svg 这类资源当成下载文件（典型现象：生成页刷新后下载 logo.svg）。
     * 文本类补 UTF-8，图片/字体等二进制保持原样。
     */
    private MediaType resolveMediaType(Resource resource) {
        MediaType mediaType = MediaTypeFactory.getMediaType(resource)
                .orElse(MediaType.APPLICATION_OCTET_STREAM);
        return needsCharset(mediaType)
                ? new MediaType(mediaType, StandardCharsets.UTF_8)
                : mediaType;
    }

    private boolean needsCharset(MediaType mediaType) {
        String type = mediaType.getType();
        String subtype = mediaType.getSubtype();
        if ("image".equals(type) || "audio".equals(type) || "video".equals(type) || "font".equals(type)) {
            return false;
        }
        return "text".equals(type)
                || "json".equals(subtype) || subtype.endsWith("+json")
                || "xml".equals(subtype) || subtype.endsWith("+xml")
                || "javascript".equals(subtype);
    }
}
