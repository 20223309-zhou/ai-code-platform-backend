package com.ai.codeplatform.utils;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 用户模型 API Key 加解密（AES-256-GCM）。
 *
 * 主密钥来源优先级：
 * 1. 配置 {@code app.model-config.secret-key} 或环境变量 {@code MODEL_CONFIG_SECRET}（生产必须显式设置）；
 * 2. 都未配置时，首次启动生成随机密钥并写入本地文件（默认 {@code tmp/.model_config_secret}，
 *    仅适合单机本地开发；多实例部署必须使用环境变量 / KMS，否则各实例密钥不一致会解不开密文）。
 *
 * 密文格式：{@code v1:base64(iv[12] || ciphertext || tag[16])}。
 * 明文 API Key 永远不落库、不进日志、不回传前端。
 */
@Slf4j
@Component
public class ModelSecretCipher {

    private static final String PREFIX = "v1:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    /** 配置 / 环境变量注入的主密钥（原始文本，内部 SHA-256 派生 256 位密钥） */
    @Value("${app.model-config.secret-key:${MODEL_CONFIG_SECRET:}}")
    private String configuredSecret;

    /** 本地开发兜底密钥文件路径（仅在未配置主密钥时使用） */
    @Value("${app.model-config.secret-file:tmp/.model_config_secret}")
    private String secretFile;

    private final SecureRandom secureRandom = new SecureRandom();
    private SecretKeySpec keySpec;

    @PostConstruct
    public void init() {
        String secret = configuredSecret;
        if (secret == null || secret.isBlank()) {
            secret = loadOrCreateLocalSecret();
            log.warn("未配置 app.model-config.secret-key / MODEL_CONFIG_SECRET，使用本地文件 {} 中的密钥；"
                    + "生产环境请改为环境变量或 KMS，否则多实例无法互解密文", secretFile);
        } else {
            log.info("用户模型配置加密密钥来源：配置 / 环境变量");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(secret.getBytes(StandardCharsets.UTF_8));
            this.keySpec = new SecretKeySpec(digest, "AES");
        } catch (Exception e) {
            throw new IllegalStateException("初始化模型配置加密密钥失败", e);
        }
    }

    /**
     * 加密 API Key，返回带版本前缀的 Base64 密文。
     */
    public String encrypt(String plainText) {
        if (plainText == null || plainText.isBlank()) {
            throw new IllegalArgumentException("API Key 不能为空");
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, new GCMParameterSpec(TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plainText.trim().getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(cipherText, 0, out, iv.length, cipherText.length);
            return PREFIX + Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("加密 API Key 失败", e);
        }
    }

    /**
     * 解密 API Key 密文。
     */
    public String decrypt(String encrypted) {
        if (encrypted == null || !encrypted.startsWith(PREFIX)) {
            throw new IllegalStateException("API Key 密文格式无效");
        }
        try {
            byte[] all = Base64.getDecoder().decode(encrypted.substring(PREFIX.length()));
            if (all.length <= IV_LENGTH + TAG_BITS / 8) {
                throw new IllegalArgumentException("密文长度不足");
            }
            byte[] iv = new byte[IV_LENGTH];
            byte[] cipherText = new byte[all.length - IV_LENGTH];
            System.arraycopy(all, 0, iv, 0, IV_LENGTH);
            System.arraycopy(all, IV_LENGTH, cipherText, 0, cipherText.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (Exception e) {
            // 不把底层异常信息抛给调用方（可能含密钥材料片段）
            throw new IllegalStateException("API Key 解密失败，可能是服务端加密密钥已变更");
        }
    }

    /**
     * 生成脱敏展示串：保留前 3 位与后 4 位，中间打码；短 Key 全部打码。
     */
    public String mask(String plainKey) {
        if (plainKey == null || plainKey.isBlank()) {
            return "";
        }
        String key = plainKey.trim();
        if (key.length() <= 8) {
            return "****";
        }
        return key.substring(0, 3) + "****" + key.substring(key.length() - 4);
    }

    private String loadOrCreateLocalSecret() {
        try {
            Path path = Path.of(secretFile).toAbsolutePath();
            if (Files.exists(path)) {
                String existing = Files.readString(path, StandardCharsets.UTF_8).trim();
                if (!existing.isEmpty()) {
                    return existing;
                }
            }
            File parent = path.getParent() == null ? null : path.getParent().toFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            byte[] raw = new byte[32];
            secureRandom.nextBytes(raw);
            String generated = Base64.getEncoder().encodeToString(raw);
            Files.writeString(path, generated, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            try {
                Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException | java.io.IOException ignored) {
                // Windows 等不支持 POSIX 权限的文件系统，忽略
            }
            return generated;
        } catch (Exception e) {
            throw new IllegalStateException("初始化本地加密密钥失败", e);
        }
    }
}
