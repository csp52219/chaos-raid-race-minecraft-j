package io.seragl.chaosraidrace.event;

import io.seragl.chaosraidrace.game.GameManager;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;

/**
 * リスポーン・接続・切断に関するイベントを登録するクラス。
 */
public final class PlayerEvents {

    private final GameManager game;

    public PlayerEvents(GameManager game) {
        this.game = game;
    }

    /**
     * イベントを登録する。
     */
    public void register() {
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> game.queueRespawn(newPlayer));

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer player = handler.player;
            game.getBossBarManager().addPlayer(player);
            if (game.getDisconnectManager().hasSavedState(player.getUUID())) {
                game.getDisconnectManager().onReconnect(player);
            }
            if (game.getTimer().isRunning()) {
                game.getEnvironmentManager().applyNightVision(server);
            }
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            ServerPlayer player = handler.player;
            game.getBossBarManager().removePlayer(player);
            if (game.getTimer().isRunning()) {
                game.getDisconnectManager().onDisconnect(player);
            }
        });
    }
}
