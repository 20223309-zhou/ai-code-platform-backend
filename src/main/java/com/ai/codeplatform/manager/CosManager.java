package com.ai.codeplatform.manager;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.ai.codeplatform.config.CosClientConfig;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.model.COSObjectSummary;
import com.qcloud.cos.model.DeleteObjectsRequest;
import com.qcloud.cos.model.ListObjectsRequest;
import com.qcloud.cos.model.ObjectListing;
import com.qcloud.cos.model.PutObjectRequest;
import com.qcloud.cos.model.PutObjectResult;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * COS对象存储管理器
 *
 */
@Component
@Slf4j
public class CosManager {

    @Resource
    private CosClientConfig cosClientConfig;

    @Resource
    private COSClient cosClient;

    /**
     * 上传对象
     *
     * @param key  唯一键
     * @param file 文件
     * @return 上传结果
     */
    public PutObjectResult putObject(String key, File file) {
        PutObjectRequest putObjectRequest = new PutObjectRequest(cosClientConfig.getBucket(), key, file);
        return cosClient.putObject(putObjectRequest);
    }

    /**
     * 上传文件到 COS 并返回访问 URL
     *
     * @param key  COS对象键（完整路径）
     * @param file 要上传的文件
     * @return 文件的访问URL，失败返回null
     */
    public String uploadFile(String key, File file) {
        // 上传文件
        PutObjectResult result = putObject(key, file);
        if (result != null) {
            // 构建访问URL
            String url = String.format("%s%s", cosClientConfig.getHost(), key);
            log.info("文件上传COS成功: {} -> {}", file.getName(), url);
            return url;
        } else {
            log.error("文件上传COS失败，返回结果为空");
            return null;
        }
    }

    /**
     * 列出某前缀下的所有对象（含键与最后修改时间）。
     *
     * 用于定时清理：COS 的 list 单次最多 1000 条，由 marker 驱动分页，
     * 必须循环到 isTruncated 为 false 才不会漏删。返回整个对象摘要而不是仅键，
     * 是因为清理需要按 lastModified 判断年龄，避免误删刚上传、仍在被引用的对象。
     *
     * @param prefix 对象键前缀，例如 {@code "plan_photo/"}
     * @return 全部对象摘要；查询失败时抛出，交由调用方决定是否保留现场
     */
    public List<COSObjectSummary> listObjects(String prefix) {
        List<COSObjectSummary> objects = new ArrayList<>();
        String marker = null;
        while (true) {
            ListObjectsRequest request = new ListObjectsRequest()
                    .withBucketName(cosClientConfig.getBucket())
                    .withPrefix(prefix)
                    .withMaxKeys(1000);
            if (StrUtil.isNotBlank(marker)) {
                request.setMarker(marker);
            }
            ObjectListing listing = cosClient.listObjects(request);
            objects.addAll(listing.getObjectSummaries());
            if (!listing.isTruncated()) {
                break;
            }
            marker = listing.getNextMarker();
            if (StrUtil.isBlank(marker)) {
                // 理论上 truncated 时必有 next marker；没有则说明服务端行为异常，停止避免死循环
                break;
            }
        }
        return objects;
    }

    /**
     * 批量删除对象键。
     *
     * COS 单次批量删除上限 1000 条，调用方需自行分片。任何一条失败都会让整批抛错，
     * 因此这里不吞异常，由调用方决定是否在下一轮重试。
     *
     * @param keys 待删除的对象键
     */
    public void deleteObjects(List<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        DeleteObjectsRequest request = new DeleteObjectsRequest(cosClientConfig.getBucket())
                .withKeys(keys.toArray(new String[0]));
        cosClient.deleteObjects(request);
    }

    /**
     * 把 COS 对象复制到新键（不改动源对象）。
     *
     * 用于把方案阶段的临时图片转存为长期留存：plan_photo/ 下的对象会按年龄被定时清理，
     * 而生成阶段的附件留痕需要长期可用，因此引用前先复制一份到 chat_photo/。
     *
     * @param sourceKey      源对象键
     * @param destinationKey 目标对象键
     * @return 目标对象的访问 URL
     */
    public String copyObject(String sourceKey, String destinationKey) {
        cosClient.copyObject(
                cosClientConfig.getBucket(), sourceKey,
                cosClientConfig.getBucket(), destinationKey);
        return cosClientConfig.getHost() + "/" + destinationKey;
    }

    /**
     * 删除 COS 对象
     * 异常在这里就收敛掉（记录日志 + 返回 false），不向上抛：
     * COS 的删除是幂等的，对象不存在也算成功，没必要让清理动作把业务主流程带崩。
     *
     * @param key COS 对象键
     * @return 是否删除成功
     */
    public boolean deleteObject(String key) {
        if (StrUtil.isBlank(key)) {
            return false;
        }
        try {
            cosClient.deleteObject(cosClientConfig.getBucket(), key);
            log.info("COS 对象删除成功: {}", key);
            return true;
        } catch (Exception e) {
            log.error("COS 对象删除失败: {}", key, e);
            return false;
        }
    }

    /**
     * 按访问 URL 删除 COS 对象
     * @param url 上传时返回的访问 URL
     * @return 是否删除成功
     */
    public boolean deleteObjectByUrl(String url) {
        String key = toObjectKey(url);
        if (StrUtil.isBlank(key)) {
            return false;
        }
        return deleteObject(key);
    }

    /**
     * URL → COS 对象键。
     *
     * 上传时 key 是 {@code "chat_photo/1/x.png"}（无前导斜杠），而访问 URL 是
     * {@code host + "/" + key}，直接用 {@code url.substring(host.length())} 会得到
     * 带前导斜杠的 "/chat_photo/1/x.png" —— 与真实对象键不是同一个，删除会静默失败。
     * 这里统一去掉前导斜杠。
     *
     * @return 对象键；非本站 COS 地址返回 null
     */
    public String toObjectKey(String url) {
        String host = cosClientConfig.getHost();
        if (StrUtil.isBlank(url) || StrUtil.isBlank(host) || !url.startsWith(host)) {
            log.warn("跳过非本站 COS 地址: {}", url);
            return null;
        }
        return StrUtil.removePrefix(url.substring(host.length()), "/");
    }

    /**
     * 校验 URL 是否为本应用 COS 下指定前缀的对象。
     *
     * 用于「复用方案阶段上传的图片」这类由客户端回传 URL 的场景：必须确认该 URL 确实
     * 落在本站 COS 且属于该前缀（例如 {@code plan_photo/{userId}/}），否则用户可以传入
     * 任意外链（SSRF 风险）或他人图片路径。
     *
     * @param url       待校验的 URL
     * @param keyPrefix 期望的对象键前缀（不含 host 与前导斜杠，例如 {@code "plan_photo/123/"}）
     * @return 合法返回 true
     */
    public boolean isUrlUnderPrefix(String url, String keyPrefix) {
        if (StrUtil.isBlank(keyPrefix)) {
            return false;
        }
        String key = toObjectKey(url);
        return key != null && key.startsWith(StrUtil.removePrefix(keyPrefix, "/"));
    }

    /**
     * 上传用户图片
     */
    public String putUserImage(Long userId, MultipartFile multipartFile,String path) {
        if (multipartFile == null) {
            return null;
        }
        // 1. 校验文件大小
        long fileSize = multipartFile.getSize();
        final long ONE_M = 1024 * 1024 * 5L;
        if (fileSize > ONE_M) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件大小不能超过 5M");
        }
        // 2. 校验文件后缀
        String fileSuffix = FileUtil.getSuffix(multipartFile.getOriginalFilename());
        // 允许上传的文件后缀
        final List<String> ALLOW_FORMAT_LIST = Arrays.asList("jpeg", "jpg", "png", "webp");
        if (!ALLOW_FORMAT_LIST.contains(fileSuffix)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件类型错误");
        }
        // 3.获取源文件后缀
        String originFilename = multipartFile.getOriginalFilename();
        String suffix;
        if (!originFilename.contains(".jpg") && !originFilename.contains(".png")
                && !originFilename.contains(".jpeg") && !originFilename.contains(".webp")) {
            suffix = "png";
        } else {
            suffix = FileUtil.getSuffix(originFilename);
            if (suffix.contains("jpeg") || suffix.contains("webp")) {
                suffix = suffix.substring(0, 4);
            } else if (suffix.contains("jpg") || suffix.contains("png")) {
                suffix = suffix.substring(0, 3);
            }
        }
        // 4.拼接上传路径
        String randomString = RandomUtil.randomString(16);
        String fileName = String.format("%s_%s.%s", userId.toString(), randomString, suffix);
        String uploadPath = String.format("%s/%s", path, fileName);
        // 5.创建临时文件
        File file = null;
        PutObjectRequest putObjectRequest;
        try {
            file = File.createTempFile(uploadPath, null);
            multipartFile.transferTo(file);
            putObjectRequest = new PutObjectRequest(cosClientConfig.getBucket(), uploadPath,
                    file);
            cosClient.putObject(putObjectRequest);
        } catch (IOException e) {
            log.info("图片上传失败", e);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "图片上传失败");
        } finally {
            // 6.清理临时文件
            deleteTempFile(file);
        }
        return cosClientConfig.getHost() + "/" + uploadPath;
    }
    /**
     * 删除临时文件
     */
    public void deleteTempFile(File file) {
        if (file == null) {
            return;
        }
        boolean deleteResult = file.delete();
        if (!deleteResult) {
            log.error("file delete error, filepath = {}", file.getAbsolutePath());
        }
    }
}
