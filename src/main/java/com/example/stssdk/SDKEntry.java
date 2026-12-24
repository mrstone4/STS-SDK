package com.example.stssdk;

import basemod.BaseMod;
import basemod.interfaces.PostInitializeSubscriber;
import basemod.interfaces.PostUpdateSubscriber;
import basemod.interfaces.RenderSubscriber;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.evacipated.cardcrawl.modthespire.lib.SpireInitializer;
import com.example.stssdk.core.MainThreadDispatcher;
import com.example.stssdk.core.OverlayRenderer;
import com.example.stssdk.server.SDKServer;
import fi.iki.elonen.NanoHTTPD;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;

/**
 * STS-SDK 入口类：
 * 1. 游戏初始化后以守护线程模式启动本地 HTTP API 服务器；
 * 2. 通过 PostUpdateSubscriber 在游戏主线程安全消费外部请求；
 * 3. 通过 RenderSubscriber 渲染可选的 AI 决策悬浮 HUD。
 */
@SpireInitializer
public class SDKEntry implements PostInitializeSubscriber, PostUpdateSubscriber, RenderSubscriber {
    private static final Logger logger = LogManager.getLogger(SDKEntry.class);
    public static final int DEFAULT_PORT = 9191;

    private static SDKServer server;

    public static void initialize() {
        new SDKEntry();
    }

    public SDKEntry() {
        BaseMod.subscribe(this);
    }

    @Override
    public void receivePostInitialize() {
        int port = DEFAULT_PORT;
        String envPort = System.getProperty("stssdk.port", System.getenv("STSSDK_PORT"));
        if (envPort != null && !envPort.trim().isEmpty()) {
            try {
                port = Integer.parseInt(envPort.trim());
            } catch (NumberFormatException ignored) {
                logger.warn("[STSSDK] Invalid port config '{}', falling back to {}", envPort, DEFAULT_PORT);
            }
        }

        final int listenPort = port;
        Thread starter = new Thread(() -> {
            try {
                server = new SDKServer(listenPort);
                // daemon = true，确保关闭游戏时 HTTP 监听线程不会阻塞 JVM 退出
                server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true);
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    if (server != null) {
                        server.stop();
                    }
                }, "STSSDK-Shutdown-Hook"));
                logger.info("[STSSDK] Server started on http://127.0.0.1:{}", listenPort);
                System.out.println("[STSSDK] Server started on port " + listenPort);
            } catch (IOException e) {
                logger.error("[STSSDK] Failed to start server on port {}", listenPort, e);
                e.printStackTrace();
            }
        }, "STSSDK-Server-Starter");
        starter.setDaemon(true);
        starter.start();
    }

    @Override
    public void receivePostUpdate() {
        MainThreadDispatcher.drainOnMainThread();
    }

    @Override
    public void receiveRender(SpriteBatch sb) {
        OverlayRenderer.render(sb);
    }
}
