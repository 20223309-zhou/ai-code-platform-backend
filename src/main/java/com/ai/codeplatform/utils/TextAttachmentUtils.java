package com.ai.codeplatform.utils;

import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 文本附件工具：判断文本类型、严格解码。
 *
 * 抽出来是因为「生成阶段」和「方案阶段」都要处理用户上传的 txt/md，逻辑必须一致，
 * 不能复制两份。
 */
public final class TextAttachmentUtils {

    /** UTF-8 严格解码失败后回退用的字符集（GBK 覆盖绝大多数 Windows 中文记事本） */
    private static final Charset GBK = Charset.forName("GBK");

    private TextAttachmentUtils() {
    }

    /**
     * 是否为文本类型附件（按扩展名，只认 .md / .markdown / .txt）。
     */
    public static boolean isTextFile(MultipartFile file) {
        if (file == null) {
            return false;
        }
        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null) {
            return false;
        }
        String lowerName = originalFilename.toLowerCase();
        return lowerName.endsWith(".md")
                || lowerName.endsWith(".markdown")
                || lowerName.endsWith(".txt");
    }

    /**
     * 解码文本附件字节内容。
     *
     * 优先严格按 UTF-8 解码；一旦遇到非法/截断字节（如 GBK 编码的中文 txt），回退用 GBK。
     * 不能用 {@code new String(bytes, UTF_8)} 后捕获异常做兜底：该构造器对非法字节只会
     * 替换成 {@code U+FFFD} 而不抛异常，导致 GBK 文件被解成满屏乱码且永不回退。
     * 这里用 {@link CharsetDecoder} + {@code REPORT} 才能感知解码失败。
     *
     * @param bytes 文件字节
     * @return 解码后的文本；UTF-8 和 GBK 都无法解码时抛 {@link BusinessException}
     */
    public static String decodeText(byte[] bytes) {
        try {
            return strictDecode(bytes, StandardCharsets.UTF_8);
        } catch (CharacterCodingException utf8Error) {
            try {
                return strictDecode(bytes, GBK);
            } catch (CharacterCodingException gbkError) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "无法识别的文本文件编码，请使用 UTF-8 或 GBK 编码");
            }
        }
    }

    /**
     * 读取并解码文本附件。
     */
    public static String readText(MultipartFile file) {
        try {
            return decodeText(file.getBytes());
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "文本文件读取异常");
        }
    }

    private static String strictDecode(byte[] bytes, Charset charset) throws CharacterCodingException {
        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        return decoder.decode(ByteBuffer.wrap(bytes)).toString();
    }
}
