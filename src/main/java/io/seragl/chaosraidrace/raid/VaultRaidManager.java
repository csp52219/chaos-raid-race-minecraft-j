package io.seragl.chaosraidrace.raid;

import io.seragl.chaosraidrace.config.CompetitiveConfig;
import io.seragl.chaosraidrace.config.GameConfig;
import io.seragl.chaosraidrace.game.GameTimer;
import io.seragl.chaosraidrace.highlight.HighlightLog;
import io.seragl.chaosraidrace.score.ScoreManager;
import io.seragl.chaosraidrace.team.GameTeam;
import io.seragl.chaosraidrace.team.TeamManager;
import io.seragl.chaosraidrace.ui.AnnouncementManager;
import io.seragl.chaosraidrace.util.PlayerUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;

import java.util.*;

/**
 * 決まった時間帯だけ解禁される、敵拠点の金庫襲撃を管理するクラス。
 * 敵拠点の中央を一定時間占拠すると、金庫の一部を奪える。
 */
public final class VaultRaidManager {

    private final GameTimer timer;
    private final TeamManager teamManager;
    private final ScoreManager scoreManager;
    private final AnnouncementManager announcements;
    private final HighlightLog highlights;

    /** 「襲撃側:防衛側」ごとの占拠秒数 */
    private final Map<String, Integer> progress = new HashMap<>();
    /** この時間帯に既に奪われたチーム */
    private final Set<String> raided = new HashSet<>();

    public VaultRaidManager(GameTimer timer, TeamManager teamManager, ScoreManager scoreManager,
                            AnnouncementManager announcements, HighlightLog highlights) {
        this.timer = timer;
        this.teamManager = teamManager;
        this.scoreManager = scoreManager;
        this.announcements = announcements;
        this.highlights = highlights;
    }

    /**
     * 毎秒の処理。
     */
    public void tick(MinecraftServer server) {
        if (!CompetitiveConfig.vaultRaidEnabled) return;
        int seconds = timer.getElapsedSeconds();
        int duration = CompetitiveConfig.vaultRaidDurationMinutes * 60;
        for (int minute : CompetitiveConfig.vaultRaidMinutes) {
            int start = minute * 60;
            if (seconds == start - 60) {
                announcements.broadcast(server, "§4§l【襲撃警報】§f1分後、金庫襲撃が解禁される！ 攻めるか、守るか？");
            } else if (seconds == start) {
                reset();
                announcements.showTitle(server, "§4§l【金庫襲撃 解禁】", "§f敵拠点の中央を"
                        + CompetitiveConfig.vaultRaidHoldSeconds + "秒占拠して金庫を奪え！");
                announcements.playSound(server, SoundEvents.RAID_HORN.value(), 1.0f, 1.0f);
            } else if (seconds == start + duration) {
                reset();
                announcements.broadcast(server, "§7【金庫襲撃】解禁時間が終了した");
            }
        }
        if (isOpen()) {
            for (GameTeam defender : teamManager.getAllTeams()) tickBase(server, defender);
        }
    }

    /**
     * 襲撃が解禁中かどうか。
     */
    public boolean isOpen() {
        int seconds = timer.getElapsedSeconds();
        int duration = CompetitiveConfig.vaultRaidDurationMinutes * 60;
        return CompetitiveConfig.vaultRaidEnabled && Arrays.stream(CompetitiveConfig.vaultRaidMinutes)
                .anyMatch(m -> seconds >= m * 60 && seconds < m * 60 + duration);
    }

    private void tickBase(MinecraftServer server, GameTeam defender) {
        BlockPos center = GameConfig.TEAM_BASE_CENTERS.get(defender.getId());
        if (center == null || raided.contains(defender.getId()) || defender.getMembers().isEmpty()) return;

        boolean defended = false;
        Map<GameTeam, List<ServerPlayer>> raiders = new LinkedHashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!PlayerUtil.isCompetitor(player) || player.isDeadOrDying()
                    || player.level() != server.overworld() || !isInCore(player, center)) continue;
            Optional<GameTeam> team = teamManager.getPlayerTeam(player.getUUID());
            if (team.isEmpty()) continue;
            if (team.get() == defender) defended = true;
            else raiders.computeIfAbsent(team.get(), t -> new ArrayList<>()).add(player);
        }

        for (GameTeam team : teamManager.getAllTeams()) {
            String key = team.getId() + ":" + defender.getId();
            List<ServerPlayer> members = raiders.get(team);
            if (members == null) {
                progress.remove(key);
                continue;
            }
            // 防衛側か第三のチームが中にいる間は進まない
            if (defended || raiders.size() > 1) {
                members.forEach(p -> p.sendOverlayMessage(Component.literal("§e占拠が妨害されている！")));
                continue;
            }
            int held = progress.merge(key, 1, Integer::sum);
            if (held == 1) alert(server, defender, team);
            members.forEach(p -> p.sendOverlayMessage(Component.literal("§c金庫を奪取中… "
                    + held + " / " + CompetitiveConfig.vaultRaidHoldSeconds + "秒")));
            if (held >= CompetitiveConfig.vaultRaidHoldSeconds) {
                succeed(server, team, defender, members);
                return;
            }
        }
    }

    private static boolean isInCore(ServerPlayer player, BlockPos center) {
        double dx = player.getX() - (center.getX() + 0.5);
        double dz = player.getZ() - (center.getZ() + 0.5);
        int r = CompetitiveConfig.vaultRaidRadius;
        return dx * dx + dz * dz <= r * r && Math.abs(player.getY() - center.getY()) <= 8;
    }

    private void alert(MinecraftServer server, GameTeam defender, GameTeam raider) {
        for (UUID id : defender.getMembers()) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null) {
                player.sendSystemMessage(Component.literal("§4§l【警報】" + raider.getColor()
                        + raider.getDisplayName() + "§c が我々の金庫を襲っている！ 拠点へ戻れ！"));
            }
        }
    }

    private void succeed(MinecraftServer server, GameTeam raider, GameTeam defender, List<ServerPlayer> members) {
        raided.add(defender.getId());
        int stolen = defender.loseFromVault(CompetitiveConfig.vaultRaidStealRate);
        scoreManager.addScoreRaw(raider, CompetitiveConfig.vaultRaidTotal, stolen);
        String names = String.join("・", members.stream().map(p -> p.getName().getString()).toList());
        announcements.showTitle(server, "§4§l【金庫 陥落】", raider.getColor() + raider.getDisplayName()
                + "§f が " + defender.getColor() + defender.getDisplayName() + "§f から " + stolen + "pt を強奪！");
        announcements.broadcast(server, "§4【金庫襲撃】§f" + names + " が " + defender.getDisplayName()
                + " の金庫を破った！ 消費+" + stolen + "pt / 累計+" + CompetitiveConfig.vaultRaidTotal + "pt");
        highlights.record(90, names + "（" + raider.getDisplayName() + "）が" + defender.getDisplayName()
                + "の金庫から" + stolen + "ptを強奪");
    }

    /**
     * 占拠状況を消去する。
     */
    public void reset() {
        progress.clear();
        raided.clear();
    }
}
