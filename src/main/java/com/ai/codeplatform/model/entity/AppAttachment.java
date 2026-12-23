package com.ai.codeplatform.model.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import com.mybatisflex.core.keygen.KeyGenerators;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 用户上传附件 实体类。
 * 独立登记每一次附件上传，并记录它挂在哪条用户提示词上。
 * 同一条提示词在两张历史表里各有一行，故两个关联 id 都记：
 * <ul>
 *   <li>{@code chatHistoryId} —— chat_history 行（前端展示用）</li>
 *   <li>{@code chatHistoryOriginalId} —— chat_history_original 行（记忆回放用）</li>
 * </ul>
 * 表结构见 sql/2026-12-23_add_app_attachment.sql。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("app_attachment")
public class AppAttachment implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** id（雪花） */
    @Id(keyType = KeyType.Generator, value = KeyGenerators.snowFlakeId)
    private Long id;

    /** 应用 id */
    @Column("appId")
    private Long appId;

    /** 上传用户 id */
    @Column("userId")
    private Long userId;

    /** 关联的 chat_history 行 id（前端展示） */
    @Column("chatHistoryId")
    private Long chatHistoryId;

    /** 关联的 chat_history_original 行 id（记忆回放） */
    @Column("chatHistoryOriginalId")
    private Long chatHistoryOriginalId;

    /** 原始文件名 */
    @Column("fileName")
    private String fileName;

    /** 类型：image / md / markdown / txt 等 */
    @Column("fileType")
    private String fileType;

    /** MIME 类型 */
    @Column("mimeType")
    private String mimeType;

    /** 文件大小（字节） */
    @Column("fileSize")
    private Long fileSize;

    /** 图片的 COS 访问地址（文本附件为 null） */
    @Column("url")
    private String url;

    /** 文本附件内容（图片为 null） */
    @Column("content")
    private String content;

    /** 状态：unused / used */
    @Column("status")
    private String status;

    /** 是否删除 */
    @Column(value = "isDelete", isLogicDelete = true)
    private Integer isDelete;

    /** 创建时间 */
    @Column("createTime")
    private LocalDateTime createTime;

    /** 更新时间 */
    @Column("updateTime")
    private LocalDateTime updateTime;
}