package io.seragl.chaosraidrace.pvp;

import io.seragl.chaosraidrace.config.CompetitiveConfig;
import io.seragl.chaosraidrace.config.GameConfig;
import io.seragl.chaosraidrace.game.GameTimer;
import io.seragl.chaosraidrace.highlight.HighlightLog;
import io.seragl.chaosraidrace.score.ScoreManager;
import io.seragl.chaosraidrace.team.GameTeam;
import io.seragl.chaosraidrace.team.TeamManager;
import io.seragl.chaosraidrace.ui.AnnouncementManager;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

import java.util.*;

/**
 * プレイヤーキルの報酬・賞金首・復讐を管理するクラス。
 */
public final class PvpManager {

    private final GameTimer timer;
    private final TeamManager teamManager;
    private final ScoreManager scoreManager;
    private final AnnouncementManager announcements;
    private final HighlightLog highlights;
    private final DogTagManager dogTags;

    /** 死なずに続けているキル数 */
    private final Map<UUID, Integer> streaks = new HashMap<>();
    /** 最後に自分を倒した相手 */
    private final Map<UUID, UUID> nemesis = new HashMap<>();
    /** 「倒した側:倒された側」ごとの最終報酬時刻（tick） */
    private final Map<String, Integer> lastRewardTick = new HashMap<>();

    public PvpManager(GameTimer timer, TeamManager teamManager, ScoreManager scoreManager,
                      AnnouncementManager announcements, HighlightLog highlights, DogTagManager dogTags) {
        this.timer = timer;
        this.teamManager = teamManager;
        this.scoreManager = scoreManager;
        this.announcements = announcements;
        this.highlights = highlights;
        this.dogTags = dogTags;
    }

    /**
     * プレイヤーの死亡を処理する。
     *
     * @param killer     倒したプレイヤー（いない場合はnull）
     * @param finalPhase 最終フェーズ中かどうか
     */
    public void onDeath(MinecraftServer server, ServerPlayer victim, ServerPlayer killer, boolean finalPhase) {
        highlights.count(victim, HighlightLog.Stat.DEATH);
        int victimStreak = streaks.getOrDefault(victim.getUUID(), 0);
        streaks.remove(victim.getUUID());
        if (killer == null || killer == victim) return;

        Optional<GameTeam> killerTeam = teamManager.getPlayerTeam(killer.getUUID());
        Optional<GameTeam> victimTeam = teamManager.getPlayerTeam(victim.getUUID());
        if (killerTeam.isEmpty() || victimTeam.isEmpty() || killerTeam.get() == victimTeam.get()) return;

        if (!finalPhase) {
            KeepsakeMarker.mark(victim, killer.getName().getString(), timer.formatTime());
        }

        // 同じ相手を続けて倒しても報酬は出さない（リスポーン狩りと談合の防止）
        String pair = killer.getUUID() + ":" + victim.getUUID();
        int now = timer.getElapsedTicks();
        Integer last = lastRewardTick.get(pair);
        if (last != null && now - last < CompetitiveConfig.sameVictimCooldownSeconds * 20) {
            killer.sendSystemMessage(Component.literal("§7同じ相手への連続キルのため報酬なし"));
            return;
        }
        lastRewardTick.put(pair, now);
        highlights.count(killer, HighlightLog.Stat.PLAYER_KILL);

        GameTeam team = killerTeam.get();
        int total = 0;
        int wallet = 0;
        if (finalPhase) {
            total += GameConfig.PVP_KILL_SCORE_TOTAL;
            wallet += GameConfig.PVP_KILL_SCORE_WALLET;
        } else {
            dogTags.drop(victim);
            // 最終フェーズではスコアを伏せているため、首位が分かるこのボーナスは出さない
            if (teamManager.getSoleLeader().filter(l -> l == victimTeam.get()).isPresent()) {
                total += CompetitiveConfig.leaderKillBonus;
            }
        }
        total += claimBounty(server, killer, victim, victimStreak);
        total += claimRevenge(server, killer, victim);
        nemesis.put(victim.getUUID(), killer.getUUID());

        scoreManager.addScoreRaw(team, total, wallet);
        killer.sendSystemMessage(Component.literal(finalPhase
                ? "§a[PvPキル] 累計+" + total + "pt / 消費+" + wallet + "pt"
                : "§a[PvPキル] タグを自拠点へ持ち帰れ！" + (total > 0 ? " 累計+" + total + "pt" : "")));
        raiseStreak(server, killer);
    }

    private int claimBounty(MinecraftServer server, ServerPlayer killer, ServerPlayer victim, int victimStreak) {
        int bounty = bountyOf(victimStreak);
        if (bounty == 0) return 0;
        String text = killer.getName().getString() + "が賞金首" + victim.getName().getString()
                + "（" + victimStreak + "連続キル）を討ち取った";
        announcements.broadcast(server, "§6§l【賞金首 討伐】§f" + text + "！ 累計+" + bounty + "pt");
        highlights.record(75, text);
        return bounty;
    }

    private int claimRevenge(MinecraftServer server, ServerPlayer killer, ServerPlayer victim) {
        if (!victim.getUUID().equals(nemesis.get(killer.getUUID()))) return 0;
        nemesis.remove(killer.getUUID());
        String text = killer.getName().getString() + "が" + victim.getName().getString() + "に復讐を果たした";
        announcements.broadcast(server, "§c§l【復讐】§f" + text + "！ 累計+" + CompetitiveConfig.revengeBonus + "pt");
        highlights.record(60, text);
        highlights.count(killer, HighlightLog.Stat.REVENGE);
        return CompetitiveConfig.revengeBonus;
    }

    private void raiseStreak(MinecraftServer server, ServerPlayer killer) {
        int streak = streaks.merge(killer.getUUID(), 1, Integer::sum);
        if (streak < CompetitiveConfig.bountyStreak) return;
        String name = killer.getName().getString();
        announcements.broadcast(server, "§6§l【賞金首】§f" + name + " が" + streak + "連続キル！ 首に "
                + bountyOf(streak) + "pt の賞金！");
        announcements.playSound(server, SoundEvents.BELL_BLOCK, 1.0f, 0.7f);
        highlights.record(40 + Math.min(streak, 10), name + "が" + streak + "連続キルで賞金首に");
        markWanted(killer);
    }

    /**
     * 賞金首を発光させ続ける（毎秒呼ぶ）。
     */
    public void tick(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (streaks.getOrDefault(player.getUUID(), 0) >= CompetitiveConfig.bountyStreak) markWanted(player);
        }
    }

    private static void markWanted(ServerPlayer player) {
        player.addEffect(new MobEffectInstance(MobEffects.GLOWING, 60, 0, false, false));
    }

    /**
     * 連続キル数に応じた賞金を返す。
     */
    public static int bountyOf(int streak) {
        if (streak < CompetitiveConfig.bountyStreak) return 0;
        return Math.min(CompetitiveConfig.bountyMax, streak * CompetitiveConfig.bountyPerKill);
    }

    /**
     * 記録を消去する。
     */
    public void reset() {
        streaks.clear();
        nemesis.clear();
        lastRewardTick.clear();
    }
}
