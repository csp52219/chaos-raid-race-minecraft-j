package io.seragl.chaosraidrace.mission;

import io.seragl.chaosraidrace.ChaosRaidRace;
import io.seragl.chaosraidrace.chaos.ChaosRule;
import io.seragl.chaosraidrace.score.ScoreManager;
import io.seragl.chaosraidrace.team.GameTeam;
import io.seragl.chaosraidrace.team.TeamManager;
import io.seragl.chaosraidrace.ui.AnnouncementManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;

import java.util.*;

/**
 * カオスルール連動ミッション（ルール・コレクター）を管理するクラス。
 */
public final class MissionManager {

    /**
     * ミッション定義。
     */
    public record Mission(String ruleId, String description, int rewardTotal, int rewardWallet) {}

    private static final List<Mission> MISSIONS = List.of(
            new Mission("stop_and_die", "チーム全員が一度も爆発を受けずに生存", 200, 0),
            new Mission("view_lock", "この5分間にMobを10体討伐", 0, 300),
            new Mission("pacifist", "チーム全員がデスなし", 300, 0),
            new Mission("arrow_rain", "屋内で敵を5体倒す", 0, 200),
            new Mission("low_gravity", "空中でMobを3体倒す", 150, 0),
            new Mission("chain_break", "石を合計200個採掘", 0, 150),
            new Mission("glowing", "発光状態のMobを15体倒す", 250, 0),
            new Mission("alchemy", "レアドロップを3個獲得", 0, 500),
            new Mission("happy_mob", "中堅以上のMobを5体討伐", 400, 0),
            new Mission("normal", "5分間で一番多くのMobを倒したチームが勝利", 100, 0)
    );

    private final TeamManager teamManager;
    private final ScoreManager scoreManager;
    private final AnnouncementManager announcements;

    // 現在のアクティブミッション
    private final List<Mission> activeMissions = new ArrayList<>();
    // チーム別の進捗追跡
    private final Map<String, Map<String, Integer>> teamProgress = new HashMap<>();
    // 達成済みミッション
    private final Set<String> completedMissions = new HashSet<>();
    // 失敗が確定したミッション
    private final Set<String> failedMissions = new HashSet<>();

    public MissionManager(TeamManager teamManager, ScoreManager scoreManager, AnnouncementManager announcements) {
        this.teamManager = teamManager;
        this.scoreManager = scoreManager;
        this.announcements = announcements;
    }

    /**
     * ルールが変更された時にミッションを設定する。
     */
    public void onRuleChange(List<ChaosRule> newRules, MinecraftServer server) {
        reset();

        for (ChaosRule rule : newRules) {
            MISSIONS.stream()
                    .filter(m -> m.ruleId.equals(rule.getId()))
                    .findFirst()
                    .ifPresent(mission -> {
                        activeMissions.add(mission);
                        announcements.broadcast(server,
                                "§b[ミッション] " + mission.description);
                    });
        }

        // チーム別の進捗を初期化
        for (GameTeam team : teamManager.getAllTeams()) {
            teamProgress.put(team.getId(), new HashMap<>());
        }
    }

    /**
     * プレイヤーのチームの進捗を加算する。該当ミッションが出ていなければ何もしない。
     */
    public void addProgress(ServerPlayer player, String ruleId, int amount) {
        teamManager.getPlayerTeam(player.getUUID()).ifPresent(team -> {
            Map<String, Integer> progress = teamProgress.get(team.getId());
            if (progress != null) progress.merge(ruleId, amount, Integer::sum);
        });
    }

    /**
     * 「一度も〜しない」系ミッションを失敗にする。
     */
    public void markFailed(ServerPlayer player, String ruleId) {
        teamManager.getPlayerTeam(player.getUUID())
                .ifPresent(team -> failedMissions.add(team.getId() + ":" + ruleId));
    }

    /**
     * Mob討伐をミッションの進捗に反映する。
     *
     * @param uncommonOrBetter 中堅以上のMobかどうか
     */
    public void onMobKill(ServerPlayer killer, LivingEntity mob, boolean uncommonOrBetter) {
        addProgress(killer, "view_lock", 1);
        addProgress(killer, "normal", 1);
        if (!killer.level().canSeeSky(killer.blockPosition().above())) addProgress(killer, "arrow_rain", 1);
        if (!killer.onGround()) addProgress(killer, "low_gravity", 1);
        if (mob.hasEffect(MobEffects.GLOWING)) addProgress(killer, "glowing", 1);
        if (uncommonOrBetter) addProgress(killer, "happy_mob", 1);
    }

    /**
     * ルール終了時に判定するミッション（全員生存・最多討伐）を精算する。
     */
    public void onRuleEnd(MinecraftServer server) {
        for (Mission mission : activeMissions) {
            switch (mission.ruleId) {
                case "stop_and_die", "pacifist" -> {
                    for (GameTeam team : teamManager.getAllTeams()) {
                        boolean online = team.getMembers().stream()
                                .anyMatch(id -> server.getPlayerList().getPlayer(id) != null);
                        if (online && !failedMissions.contains(team.getId() + ":" + mission.ruleId)) {
                            complete(server, team, mission);
                        }
                    }
                }
                case "normal" -> {
                    int best = teamProgress.values().stream()
                            .mapToInt(p -> p.getOrDefault("normal", 0)).max().orElse(0);
                    if (best == 0) continue;
                    for (GameTeam team : teamManager.getAllTeams()) {
                        if (progressOf(team, "normal") == best) complete(server, team, mission);
                    }
                }
                default -> { }
            }
        }
        reset();
    }

    /**
     * ミッションを消去する。
     */
    public void reset() {
        activeMissions.clear();
        teamProgress.clear();
        completedMissions.clear();
        failedMissions.clear();
    }

    /**
     * 回数系ミッションの達成チェック（毎ティック）。
     */
    public void checkCompletion(MinecraftServer server) {
        for (Mission mission : activeMissions) {
            for (GameTeam team : teamManager.getAllTeams()) {
                if (progressOf(team, mission.ruleId) >= getMissionTarget(mission.ruleId)) {
                    complete(server, team, mission);
                }
            }
        }
    }

    private int progressOf(GameTeam team, String ruleId) {
        return teamProgress.getOrDefault(team.getId(), Map.of()).getOrDefault(ruleId, 0);
    }

    private void complete(MinecraftServer server, GameTeam team, Mission mission) {
        if (!completedMissions.add(team.getId() + ":" + mission.ruleId)) return;
        team.addMissionFragment();
        scoreManager.addScoreRaw(team, mission.rewardTotal, mission.rewardWallet);
        announcements.broadcast(server,
                "§a[ミッション達成！] " + team.getDisplayName() + ": " + mission.description + " クリア！(欠片+1)");
        ChaosRaidRace.LOGGER.info("ミッション達成: {} - {}", team.getDisplayName(), mission.description);
    }

    /**
     * 回数系ミッションの目標値を返す。終了時に判定するものは到達しない値にする。
     */
    private int getMissionTarget(String ruleId) {
        return switch (ruleId) {
            case "view_lock" -> 10;
            case "arrow_rain", "happy_mob" -> 5;
            case "low_gravity", "alchemy" -> 3;
            case "chain_break" -> 200;
            case "glowing" -> 15;
            default -> Integer.MAX_VALUE;
        };
    }
}
