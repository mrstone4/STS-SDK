package com.example.stssdk.server;

import com.example.stssdk.core.CommandExecutor;
import com.example.stssdk.core.MainThreadDispatcher;
import com.example.stssdk.core.Serializer;
import com.example.stssdk.core.StateReader;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.ui.panels.EnergyPanel;
import fi.iki.elonen.NanoHTTPD;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * STS-SDK 本地 HTTP API 服务器（基于 NanoHTTPD，仅绑定 127.0.0.1）。
 * 特性：
 * - 所有游戏读写均经由 MainThreadDispatcher 同步到游戏主线程；
 * - 全接口返回 UTF-8 JSON 并带本地 CORS 头，方便外部 Web 看板直接读取；
 * - /ping 与 /api/state 在主菜单与局内均可正常访问。
 */
public class SDKServer extends NanoHTTPD {
    private static final Logger logger = LogManager.getLogger(SDKServer.class);
    private static final String MIME_JSON_UTF8 = "application/json; charset=utf-8";
    private static final long READ_TIMEOUT_MS = 5000L;

    private final CommandExecutor executor = new CommandExecutor();

    public SDKServer(int port) throws IOException {
        super("127.0.0.1", port);
    }

    @Override
    public Response serve(IHTTPSession session) {
        try {
            String uri = session.getUri();
            Method method = session.getMethod();

            // 支持浏览器看板跨域预检请求
            if (Method.OPTIONS.equals(method)) {
                return jsonResponse(Response.Status.OK, new JsonObject());
            }

            // POST 路由：命令执行 / 阻塞步进 / Overlay 推送
            if (Method.POST.equals(method)) {
                JsonObject req;
                try {
                    req = parseJsonBody(session);
                } catch (JsonSyntaxException | IllegalStateException e) {
                    return jsonResponse(Response.Status.BAD_REQUEST, errorJson("INVALID_JSON", "Invalid JSON body: " + e.getMessage()));
                }

                if ("/api/overlay".equals(uri)) {
                    return jsonResponse(Response.Status.OK, executor.handleOverlay(req));
                }
                if ("/api/step".equals(uri)) {
                    if (!req.has("wait_ready")) {
                        req.addProperty("wait_ready", true);
                    }
                    return jsonResponse(Response.Status.OK, executor.execute(req));
                }
                if ("/".equals(uri) || "/api/command".equals(uri) || "/api/action".equals(uri)) {
                    return jsonResponse(Response.Status.OK, executor.execute(req));
                }
                return jsonResponse(Response.Status.NOT_FOUND, errorJson("NOT_FOUND", "Unknown POST endpoint: " + uri));
            }

            // GET 路由
            if (Method.GET.equals(method)) {
                // /ping 放在 player 校验之前，确保主菜单未开局也能探测服务存活
                if ("/ping".equals(uri)) {
                    JsonObject ping = MainThreadDispatcher.callSync(() -> {
                        JsonObject ok = new JsonObject();
                        ok.addProperty("status", "ok");
                        ok.addProperty("in_game", StateReader.isInGame());
                        ok.addProperty("ready_for_command", StateReader.isReadyForCommand());
                        ok.addProperty("screen_type", StateReader.getScreenType());
                        return ok;
                    }, READ_TIMEOUT_MS);
                    return jsonResponse(Response.Status.OK, ping);
                }

                // /api/ready 轻量轮询就绪状态
                if ("/api/ready".equals(uri)) {
                    JsonObject ready = MainThreadDispatcher.callSync(() -> {
                        JsonObject obj = new JsonObject();
                        obj.addProperty("in_game", StateReader.isInGame());
                        obj.addProperty("ready_for_command", StateReader.isReadyForCommand());
                        obj.addProperty("screen_type", StateReader.getScreenType());
                        obj.addProperty("frame", MainThreadDispatcher.getFrameCount());
                        return obj;
                    }, READ_TIMEOUT_MS);
                    return jsonResponse(Response.Status.OK, ready);
                }

                // /api/state 在主菜单与局内都返回统一完整状态快照
                if ("/api/state".equals(uri)) {
                    JsonObject state = MainThreadDispatcher.callSync(StateReader::buildFullState, READ_TIMEOUT_MS);
                    return jsonResponse(Response.Status.OK, state);
                }

                // 以下子资源端点需要在局内
                JsonObject res = MainThreadDispatcher.callSync(() -> handleInGameGet(uri), READ_TIMEOUT_MS);
                if (res == null) {
                    return jsonResponse(Response.Status.NOT_FOUND, errorJson("NOT_FOUND", "Unknown GET endpoint: " + uri));
                }
                return jsonResponse(Response.Status.OK, res);
            }

            return jsonResponse(Response.Status.METHOD_NOT_ALLOWED, errorJson("METHOD_NOT_ALLOWED", "Unsupported method: " + method));
        } catch (Exception e) {
            logger.error("[STSSDK] HTTP handler error", e);
            return jsonResponse(Response.Status.INTERNAL_ERROR,
                    errorJson("INTERNAL_ERROR", e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
        }
    }

    private JsonObject handleInGameGet(String uri) {
        AbstractPlayer p = AbstractDungeon.player;
        if (p == null) {
            return errorJson("NO_PLAYER", "player is null (not in a run)");
        }
        boolean inCombat = AbstractDungeon.getCurrRoom() != null
                && AbstractDungeon.getCurrRoom().phase == AbstractRoom.RoomPhase.COMBAT;

        switch (uri) {
            case "/api/player": {
                JsonObject playerInfo = new JsonObject();
                playerInfo.addProperty("hp", p.currentHealth);
                playerInfo.addProperty("maxHp", p.maxHealth);
                playerInfo.addProperty("max_hp", p.maxHealth);
                playerInfo.addProperty("energy", EnergyPanel.totalCount);
                playerInfo.addProperty("max_energy", p.energy != null ? p.energy.energyMaster : 0);
                playerInfo.addProperty("gold", p.gold);
                playerInfo.addProperty("currentBlock", p.currentBlock);
                playerInfo.addProperty("block", p.currentBlock);
                playerInfo.addProperty("ascensionLevel", AbstractDungeon.ascensionLevel);
                playerInfo.addProperty("character", p.chosenClass != null ? p.chosenClass.name() : "UNKNOWN");
                playerInfo.add("powers", Serializer.powersToJson(p.powers));
                return playerInfo;
            }
            case "/api/hand": {
                JsonObject result = new JsonObject();
                JsonArray handCards = Serializer.cardsToJson(p.hand.group, inCombat);
                result.add("cards", handCards);
                result.addProperty("count", p.hand.size());
                return result;
            }
            case "/api/drawpile": {
                JsonObject result = new JsonObject();
                result.add("cards", Serializer.cardsToJson(p.drawPile.group, false));
                result.addProperty("count", p.drawPile.size());
                return result;
            }
            case "/api/discardpile": {
                JsonObject result = new JsonObject();
                result.add("cards", Serializer.cardsToJson(p.discardPile.group, false));
                result.addProperty("count", p.discardPile.size());
                return result;
            }
            case "/api/exhaustpile": {
                JsonObject result = new JsonObject();
                result.add("cards", Serializer.cardsToJson(p.exhaustPile.group, false));
                result.addProperty("count", p.exhaustPile.size());
                return result;
            }
            case "/api/deck": {
                JsonObject result = new JsonObject();
                JsonArray handCards = Serializer.cardsToJson(p.hand.group, inCombat);
                JsonArray drawPileCards = Serializer.cardsToJson(p.drawPile.group, false);
                JsonArray discardPileCards = Serializer.cardsToJson(p.discardPile.group, false);
                JsonArray exhaustPileCards = Serializer.cardsToJson(p.exhaustPile.group, false);
                JsonArray masterDeckCards = Serializer.cardsToJson(p.masterDeck.group, false);

                JsonArray allCombatCards = new JsonArray();
                handCards.forEach(allCombatCards::add);
                drawPileCards.forEach(allCombatCards::add);
                discardPileCards.forEach(allCombatCards::add);
                exhaustPileCards.forEach(allCombatCards::add);

                result.add("masterDeck", masterDeckCards);
                result.add("allCards", allCombatCards);
                result.add("hand", handCards);
                result.add("drawPile", drawPileCards);
                result.add("discardPile", discardPileCards);
                result.add("exhaustPile", exhaustPileCards);
                result.addProperty("totalCount", allCombatCards.size());
                result.addProperty("masterDeckCount", masterDeckCards.size());
                return result;
            }
            case "/api/relics": {
                JsonObject result = new JsonObject();
                JsonArray relics = Serializer.relicsToJson(p.relics);
                result.add("relics", relics);
                result.addProperty("count", relics.size());
                return result;
            }
            case "/api/potions": {
                JsonObject result = new JsonObject();
                JsonArray potions = Serializer.potionsToJson(p.potions);
                result.add("potions", potions);
                result.addProperty("count", potions.size());
                return result;
            }
            case "/api/monsters": {
                JsonObject result = new JsonObject();
                JsonArray monsters = AbstractDungeon.getCurrRoom() != null
                        ? Serializer.monstersToJson(AbstractDungeon.getCurrRoom().monsters)
                        : new JsonArray();
                result.add("monsters", monsters);
                result.addProperty("count", monsters.size());
                return result;
            }
            case "/api/map":
                return Serializer.mapToJson();
            default:
                return null;
        }
    }

    private JsonObject parseJsonBody(IHTTPSession session) throws IOException, ResponseException {
        Map<String, String> body = new HashMap<>();
        session.parseBody(body);
        String postData = body.get("postData");
        if (postData == null || postData.trim().isEmpty()) {
            return new JsonObject();
        }
        JsonElement el = JsonParser.parseString(postData);
        if (!el.isJsonObject()) {
            throw new JsonSyntaxException("Root JSON element must be an object");
        }
        return el.getAsJsonObject();
    }

    private Response jsonResponse(Response.Status status, JsonObject body) {
        Response response = newFixedLengthResponse(status, MIME_JSON_UTF8, body.toString());
        response.addHeader("Access-Control-Allow-Origin", "*");
        response.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        response.addHeader("Access-Control-Allow-Headers", "Content-Type");
        return response;
    }

    private static JsonObject errorJson(String code, String message) {
        JsonObject err = new JsonObject();
        err.addProperty("ok", false);
        err.addProperty("status", "error");
        err.addProperty("error_code", code);
        err.addProperty("error", message);
        return err;
    }
}
