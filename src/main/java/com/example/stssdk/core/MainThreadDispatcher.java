package com.example.stssdk.core;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 游戏主线程任务调度器。
 * HTTP 工作线程的所有读写请求都必须通过此类投递到 LibGDX 主线程（receivePostUpdate）中执行，
 * 彻底消除跨线程读写游戏对象的竞态与 ConcurrentModificationException。
 */
public final class MainThreadDispatcher {
    private static final Logger logger = LogManager.getLogger(MainThreadDispatcher.class);

    private static final ConcurrentLinkedQueue<Runnable> TASK_QUEUE = new ConcurrentLinkedQueue<>();
    private static final AtomicLong FRAME_COUNTER = new AtomicLong(0);
    private static volatile Thread mainThread = null;

    private MainThreadDispatcher() {
    }

    /**
     * 在 BaseMod PostUpdateSubscriber.receivePostUpdate() 中每帧调用。
     */
    public static void drainOnMainThread() {
        if (mainThread == null) {
            mainThread = Thread.currentThread();
        }
        FRAME_COUNTER.incrementAndGet();

        Runnable task;
        int processed = 0;
        // 限制单帧最大处理数量，防止极端情况下阻塞游戏渲染帧
        while (processed < 64 && (task = TASK_QUEUE.poll()) != null) {
            try {
                task.run();
            } catch (Throwable t) {
                logger.error("[STSSDK] Uncaught error in main-thread task", t);
            }
            processed++;
        }
    }

    public static long getFrameCount() {
        return FRAME_COUNTER.get();
    }

    public static boolean isMainThread() {
        return mainThread != null && Thread.currentThread() == mainThread;
    }

    /**
     * 在游戏主线程同步执行一个有返回值的任务，并等待结果。
     */
    public static <T> T callSync(Callable<T> callable, long timeoutMs) throws Exception {
        if (isMainThread()) {
            return callable.call();
        }

        CompletableFuture<T> future = new CompletableFuture<>();
        TASK_QUEUE.offer(() -> {
            try {
                future.complete(callable.call());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });

        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new TimeoutException("Main thread execution timed out after " + timeoutMs + "ms (game may be paused or frozen)");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw new RuntimeException(cause);
        }
    }
}
