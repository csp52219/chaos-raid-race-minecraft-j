package io.seragl.chaosraidrace.ui;

import io.seragl.chaosraidrace.team.GameTeam;
import io.seragl.chaosraidrace.team.TeamManager;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.PlayerTeam;

/**
 * チーム編成をバニラのチーム機能へ反映するクラス。
 * 名前の色分けと、味方への攻撃の無効化に使う。
 */
public final class VanillaTeamSync {

    private static final String PREFIX = "crr_";

    private final TeamManager teamManager;

    public VanillaTeamSync(TeamManager teamManager) {
        this.teamManager = teamManager;
    }

    /**
     * 現在の編成を反映する。
     */
    public void sync(MinecraftServer server) {
        ServerScoreboard scoreboard = server.getScoreboard();
        for (GameTeam team : teamManager.getAllTeams()) {
            PlayerTeam vanilla = scoreboard.getPlayerTeam(PREFIX + team.getId());
            if (vanilla == null) {
                vanilla = scoreboard.addPlayerTeam(PREFIX + team.getId());
                vanilla.setDisplayName(Component.literal(team.getDisplayName()));
                vanilla.setColor(team.getColor());
                vanilla.setAllowFriendlyFire(false);
                vanilla.setSeeFriendlyInvisibles(true);
            }
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                String name = player.getScoreboardName();
                boolean member = team.isMember(player.getUUID());
                boolean registered = scoreboard.getPlayersTeam(name) == vanilla;
                if (member && !registered) scoreboard.addPlayerToTeam(name, vanilla);
                else if (!member && registered) scoreboard.removePlayerFromTeam(name, vanilla);
            }
        }
    }

    /**
     * 作成したバニラチームを削除する。
     */
    public void remove(MinecraftServer server) {
        ServerScoreboard scoreboard = server.getScoreboard();
        for (GameTeam team : teamManager.getAllTeams()) {
            PlayerTeam vanilla = scoreboard.getPlayerTeam(PREFIX + team.getId());
            if (vanilla != null) scoreboard.removePlayerTeam(vanilla);
        }
    }
}
