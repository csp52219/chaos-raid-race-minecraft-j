package io.seragl.chaosraidrace.chaos.rules;

import io.seragl.chaosraidrace.chaos.ChaosRule;
import io.seragl.chaosraidrace.config.CompetitiveConfig;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/**
 * 「空が気になるお年頃」ルール。
 * 視点を強制的に上向きまたは下向きに固定する。
 */
public final class ViewLockRule implements ChaosRule {

    private final Map<UUID, Float> lockedPitch = new HashMap<>();
    private final Random random = new Random();
    private int tickCounter = 0;

    @Override
    public String getId() { return "view_lock"; }

    @Override
    public String getName() { return "空が気になるお年頃"; }

    @Override
    public String getTitleText() { return "§e§l視点固定"; }

    @Override
    public String getSubtitleText() { return "§f視点固定の波が繰り返し襲う！慣れない方向で戦え！"; }

    @Override
    public void activate(MinecraftServer server) {
        tickCounter = 0;
        lockedPitch.clear();
    }

    @Override
    public void tick(MinecraftServer server) {
        int wave = CompetitiveConfig.viewLockWaveSeconds * 20;
        int cycle = wave + CompetitiveConfig.viewLockRestSeconds * 20;
        int phase = tickCounter++ % Math.max(1, cycle);

        if (phase == 0) {
            startWave(server);
        } else if (phase == wave) {
            lockedPitch.clear();
            notify(server, "§a視点固定 解除！ 次の波まで " + CompetitiveConfig.viewLockRestSeconds + "秒");
        } else if (phase == cycle - 100) {
            notify(server, "§e5秒後に再び視点が固定される！");
        }

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Float pitch = lockedPitch.get(player.getUUID());
            if (pitch == null || player.isSpectator() || player.isCreative()) continue;
            if (Math.abs(player.getXRot() - pitch) > 5.0f) {
                player.setXRot(pitch);
                // 向きだけを送る。座標を含むパケットを使うとプレイヤーが飛ばされる
                player.connection.send(new ClientboundPlayerRotationPacket(0.0f, true, pitch, false));
            }
        }
    }

    @Override
    public void deactivate(MinecraftServer server) {
        lockedPitch.clear();
    }

    /**
     * 固定の波を始める。上向き(-80)か下向き(+80)をプレイヤーごとに決める。
     */
    private void startWave(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isSpectator() || player.isCreative()) continue;
            lockedPitch.put(player.getUUID(), random.nextBoolean() ? -80.0f : 80.0f);
        }
        notify(server, "§c視点固定！ " + CompetitiveConfig.viewLockWaveSeconds + "秒耐えろ！");
    }

    private static void notify(MinecraftServer server, String message) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.sendOverlayMessage(Component.literal(message));
        }
    }
}
