package com.ai.codeplatform.ai.memory;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;

import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 按 appId 串行化对话记忆读写的 {@link ChatMemory} 包装。
 *
 * 为什么必须串行化
 *
 * LangChain4j 的 {@code MessageWindowChatMemory} 自身无内存态，{@code add()} 的实现是
 * 「{@code store.getMessages} 读全量 → 追加一条 → {@code store.updateMessages} 全量写回」。
 * 模型一次返回多个并行 tool_calls 时，工具调用请求与工具执行结果会连续触发多次 add()；
 * 一旦这些调用并发（或前一次写 Redis 超时后继续下一次写），多个线程会读到同一份旧快照，
 * 各自追加后全量覆盖，导致 {@code AiMessage(tool_calls)} 与 {@code ToolExecutionResultMessage}
 * 写回脱节，留下孤立的 role=tool 消息 —— 上游校验直接 400：
 * {@code The tool output does not match a previous tool call. Resend the tool-call context.}
 *
 * 实现要点
 *
 * - 用固定 256 把分段锁按 memoryId 取模，避免为每个 appId 永久持有一个锁对象；
 * - 锁覆盖 add / set / messages / clear 全部入口，使「读-改-写」与「清空+回放」整体原子；
 * - 同一 appId 在 {@code AiCodeGeneratorServiceFactory.memoryCache} 中只有一个实例，
 *   因此分段锁足以保证同一会话的读写互斥。
 */
public class SynchronizedChatMemory implements ChatMemory {

    private static final int LOCK_STRIPES = 256;
    private static final ReentrantLock[] STRIPED_LOCKS = new ReentrantLock[LOCK_STRIPES];

    static {
        for (int i = 0; i < LOCK_STRIPES; i++) {
            STRIPED_LOCKS[i] = new ReentrantLock();
        }
    }

    private final MessageWindowChatMemory delegate;
    private final ReentrantLock lock;

    public SynchronizedChatMemory(MessageWindowChatMemory delegate) {
        this.delegate = delegate;
        Object id = delegate.id();
        int stripe = Math.floorMod(id == null ? 0 : id.hashCode(), LOCK_STRIPES);
        this.lock = STRIPED_LOCKS[stripe];
    }

    @Override
    public Object id() {
        return delegate.id();
    }

    @Override
    public void add(ChatMessage message) {
        lock.lock();
        try {
            delegate.add(message);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void add(Iterable<ChatMessage> messages) {
        lock.lock();
        try {
            delegate.add(messages);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void set(Iterable<ChatMessage> messages) {
        lock.lock();
        try {
            delegate.set(messages);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public List<ChatMessage> messages() {
        lock.lock();
        try {
            return delegate.messages();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void clear() {
        lock.lock();
        try {
            delegate.clear();
        } finally {
            lock.unlock();
        }
    }
}
