package com.moyz.adi.common.util;

import com.moyz.adi.common.helper.SSEEmitterHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * @author Wolf
 * @description SseEmitterUtil
 * @date 2025/10/30 11:50
 */
public class SseEmitterUtil {

    private static final Logger log = LoggerFactory.getLogger(SseEmitterUtil.class);

    /** 保存所有客户端连接（key可为用户ID或UUID） */
    private static final Map<String, SseEmitter> CLIENTS = new ConcurrentHashMap<>();

    /** 心跳间隔（毫秒） */
    private static final long HEARTBEAT_INTERVAL = 25_000L;

    /** 心跳调度线程池 */
    private static final ScheduledExecutorService HEARTBEAT_EXECUTOR =
            Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "sse-heartbeat"));

    static {
        // 定时发送心跳包
        HEARTBEAT_EXECUTOR.scheduleAtFixedRate(() -> {
            for (Map.Entry<String, SseEmitter> entry : CLIENTS.entrySet()) {
                String clientId = entry.getKey();
                SseEmitter emitter = entry.getValue();
                try {
                    emitter.send(SseEmitter.event()
                            .name("ping")
                            .data("keep-alive-" + System.currentTimeMillis()));
//                            .name("message")
//                            .data("-_wrap_-"));
                } catch (IOException | IllegalStateException e) {
                    log.warn("[SSE] 客户端 {} 已断开，移除连接", clientId);
                    remove(clientId);
                }
            }
        }, HEARTBEAT_INTERVAL, HEARTBEAT_INTERVAL, TimeUnit.MILLISECONDS);
    }

    /**
     * 创建新的 SSE 连接
     * @param clientId 客户端唯一ID（可用用户ID）
     */
    public static SseEmitter connect(String clientId) {
        // 0L 表示永不超时 默认30秒
        SseEmitter emitter = new SseEmitter(0L);

        // 注册回调
        emitter.onCompletion(() -> {
            log.info("[SSE] 客户端 {} 完成连接", clientId);
            remove(clientId);
        });
        emitter.onTimeout(() -> {
            log.warn("[SSE] 客户端 {} 超时", clientId);
            remove(clientId);
        });
        emitter.onError(e -> {
            log.error("[SSE] 客户端 {} 出错: {}", clientId, e.getMessage());
            remove(clientId);
        });

        CLIENTS.put(clientId, emitter);
        log.info("[SSE] 客户端 {} 已连接，总数={}", clientId, CLIENTS.size());
        return emitter;
    }

    /** 发送消息 */
    public static void sendMessage(String clientId, Object data) {
        SseEmitter emitter = CLIENTS.get(clientId);
        if (emitter != null) {
            try {
                emitter.send(SseEmitter.event()
                        .name("message")
                        .data(data));
            } catch (IOException | IllegalStateException e) {
                log.warn("[SSE] 发送失败，移除客户端 {}: {}", clientId, e.getMessage());
                remove(clientId);
            }
        } else {
            log.warn("[SSE] 客户端 {} 不存在", clientId);
        }
    }

    /** 广播消息给所有客户端 */
    public static void broadcast(Object data) {
        for (String clientId : CLIENTS.keySet()) {
            sendMessage(clientId, data);
        }
    }

    /** 移除连接 */
    public static void remove(String clientId) {
        CLIENTS.remove(clientId);
    }

    /** 获取当前连接数 */
    public static int getClientCount() {
        return CLIENTS.size();
    }
}
