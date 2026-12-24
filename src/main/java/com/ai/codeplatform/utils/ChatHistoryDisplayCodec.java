package com.ai.codeplatform.utils;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * chat_history（展示表）AI 消息的分段编解码。
 *
 * <p>历史表 {@code message} 是 longtext，因此不用加列：有思考过程时写成带固定前缀的
 * JSON 信封，同时保留纯展示正文 {@code text}（供快照轮询、检查点比对、目录等既有逻辑使用）；
 * 没有思考过程时仍写纯文本，完全兼容存量数据。</p>
 *
 * <p>思考内容只进展示表，绝不写 {@code chat_history_original} —— 后者是模型记忆回放的
 * 真相源，混入思考会污染上下文并吃掉 token 预算。</p>
 */
public final class ChatHistoryDisplayCodec {

    public static final String BLOCK_TYPE_THINKING = "thinking";
    public static final String BLOCK_TYPE_CONTENT = "content";

    private static final String PREFIX = "@@ICODE_BLOCKS@@";

    private ChatHistoryDisplayCodec() {
    }

    /**
     * 编码展示消息：没有 thinking 块时原样返回纯文本，避免无谓的结构化开销。
     *
     * @param blocks      按流到达顺序排列的展示块
     * @param displayText 完整展示正文（可含检查点后缀或失败标记）
     */
    public static String encode(List<DisplayBlock> blocks, String displayText) {
        String plainText = displayText == null ? "" : displayText;
        if (blocks == null || blocks.isEmpty()) {
            return plainText;
        }
        boolean hasThinking = false;
        JSONArray array = new JSONArray();
        for (DisplayBlock block : blocks) {
            if (block == null || block.text() == null || block.text().isEmpty()) {
                continue;
            }
            JSONObject item = new JSONObject();
            item.set("type", block.type());
            item.set("text", block.text());
            array.add(item);
            if (BLOCK_TYPE_THINKING.equals(block.type())) {
                hasThinking = true;
            }
        }
        if (!hasThinking) {
            return plainText;
        }
        JSONObject envelope = new JSONObject();
        envelope.set("v", 1);
        envelope.set("text", plainText);
        envelope.set("blocks", array);
        return PREFIX + envelope.toString();
    }

    /**
     * 解码展示消息：纯文本或非法信封一律退回原文，blocks 为 null。
     */
    public static Decoded decode(String raw) {
        Decoded fallback = new Decoded(raw == null ? "" : raw, null);
        if (raw == null || !raw.startsWith(PREFIX)) {
            return fallback;
        }
        try {
            JSONObject envelope = JSONUtil.parseObj(raw.substring(PREFIX.length()));
            JSONArray array = envelope.getJSONArray("blocks");
            if (array == null || array.isEmpty()) {
                return fallback;
            }
            List<DisplayBlock> blocks = new ArrayList<>(array.size());
            for (int i = 0; i < array.size(); i++) {
                JSONObject item = array.getJSONObject(i);
                String type = item.getStr("type");
                String text = item.getStr("text");
                if (text == null || text.isEmpty()) {
                    continue;
                }
                blocks.add(new DisplayBlock(
                        BLOCK_TYPE_THINKING.equals(type) ? BLOCK_TYPE_THINKING : BLOCK_TYPE_CONTENT, text));
            }
            String text = envelope.getStr("text");
            if (text == null) {
                StringBuilder sb = new StringBuilder();
                for (DisplayBlock block : blocks) {
                    if (BLOCK_TYPE_CONTENT.equals(block.type())) {
                        sb.append(block.text());
                    }
                }
                text = sb.toString();
            }
            return new Decoded(text, blocks);
        } catch (Exception e) {
            return fallback;
        }
    }

    public record DisplayBlock(String type, String text) {
    }

    public record Decoded(String text, List<DisplayBlock> blocks) {
    }
}
