package com.ai.codeplatform.core.handler;

import cn.hutool.core.util.StrUtil;

/**
 * 流式 {@code <thinking>} 标签清洗器。
 *
 * 为什么需要
 *
 * 部分模型 / 中转网关（如 DeepSeek-V4.1-Flash 经 bblabu）在流式输出时，会把
 * {@code <thinking>...</thinking>} 作为文本混进 content 或 reasoning_content 通道，
 * 例如正文里出现 {@code <thinking> </thinking>\n<thinking>Now the types and utils.</thinking>}，
 * 思考通道只收到一个空格。前端会把未知 HTML 标签隐藏、只显示标签内的英文句子，
 * 看起来就像「深度思考内容漏到了正文」。
 *
 * 处理策略
 *
 * - 标签本身一律剥除，不推送给前端；
 * - 标签内的文本统一归入 thinking 通道（无论它原本来自哪个通道）；
 * - 标签外的文本按原通道归类；
 * - 用 pending 缓冲处理跨流式分片的标签前缀（如 {@code <thi} + {@code nking>}）；
 * - 纯空白片段直接丢弃，避免生成空的「深度思考」折叠块。
 */
public class ThinkingTagStripper {

    private static final String OPEN = "<thinking>";
    private static final String CLOSE = "</thinking>";

    /** 未确认的标签前缀缓冲 */
    private String pending = "";

    /** 当前是否位于 {@code <thinking>} 标签内部 */
    private boolean insideThinkingTag = false;

    /**
     * 喂入一个流式文本分片。
     *
     * @param chunk                 本分片文本
     * @param fromThinkingChannel   该分片是否来自模型的 reasoning_content 通道
     * @return 清洗后的正文片段与思考片段
     */
    public Result feed(String chunk, boolean fromThinkingChannel) {
        Result result = new Result();
        if (StrUtil.isEmpty(chunk)) {
            return result;
        }
        String buf = pending + chunk;
        pending = "";
        int cursor = 0;
        while (cursor < buf.length()) {
            int openIdx = buf.indexOf(OPEN, cursor);
            int closeIdx = buf.indexOf(CLOSE, cursor);
            int tagIdx;
            String tag;
            if (openIdx >= 0 && (closeIdx < 0 || openIdx <= closeIdx)) {
                tagIdx = openIdx;
                tag = OPEN;
            } else if (closeIdx >= 0) {
                tagIdx = closeIdx;
                tag = CLOSE;
            } else {
                tagIdx = -1;
                tag = null;
            }
            if (tagIdx < 0) {
                int keep = tagPrefixSuffixLength(buf.substring(cursor));
                append(result, buf.substring(cursor, buf.length() - keep), fromThinkingChannel);
                pending = buf.substring(buf.length() - keep);
                break;
            }
            append(result, buf.substring(cursor, tagIdx), fromThinkingChannel);
            insideThinkingTag = OPEN.equals(tag);
            cursor = tagIdx + tag.length();
        }
        return result;
    }

    /** 流结束时冲刷残余缓冲；未闭合的不完整标签前缀直接丢弃 */
    public Result flush(boolean fromThinkingChannel) {
        Result result = new Result();
        if (StrUtil.isNotEmpty(pending)) {
            append(result, pending, fromThinkingChannel);
            pending = "";
        }
        return result;
    }

    private void append(Result result, String text, boolean fromThinkingChannel) {
        if (StrUtil.isBlank(text)) {
            return;
        }
        if (insideThinkingTag || fromThinkingChannel) {
            result.thinking.append(text);
        } else {
            result.content.append(text);
        }
    }

    /** 计算末尾与两个标签前缀匹配的最长后缀长度（用于跨 chunk 拼接） */
    private int tagPrefixSuffixLength(String text) {
        int max = Math.min(text.length(), Math.max(OPEN.length(), CLOSE.length()) - 1);
        for (int len = max; len > 0; len--) {
            String suffix = text.substring(text.length() - len);
            if (OPEN.startsWith(suffix) || CLOSE.startsWith(suffix)) {
                return len;
            }
        }
        return 0;
    }

    public static class Result {
        private final StringBuilder content = new StringBuilder();
        private final StringBuilder thinking = new StringBuilder();

        public String content() {
            return content.toString();
        }

        public String thinking() {
            return thinking.toString();
        }

        public boolean hasContent() {
            return content.length() > 0;
        }

        public boolean hasThinking() {
            return thinking.length() > 0;
        }
    }
}
