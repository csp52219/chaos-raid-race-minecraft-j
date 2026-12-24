package io.seragl.chaosraidrace.chaos;

import io.seragl.chaosraidrace.highlight.HighlightLog;
import io.seragl.chaosraidrace.team.GameTeam;
import io.seragl.chaosraidrace.team.TeamManager;
import io.seragl.chaosraidrace.ui.AnnouncementManager;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/**
 * 最下位チームが次のカオスルールを3択から選ぶ投票を管理するクラス。
 */
public final class RuleDraft {

    private final TeamManager teamManager;
    private final AnnouncementManager announcements;
    private final HighlightLog highlights;
    private final Random random = new Random();

    private List<ChaosRule> candidates = List.of();
    private GameTeam chooser = null;
    private final Map<UUID, Integer> votes = new HashMap<>();

    public RuleDraft(TeamManager teamManager, AnnouncementManager announcements, HighlightLog highlights) {
        this.teamManager = teamManager;
        this.announcements = announcements;
        this.highlights = highlights;
    }

    /**
     * 投票を開始する。
     *
     * @param options 候補ルール
     */
    public void open(MinecraftServer server, List<ChaosRule> options) {
        Optional<GameTeam> lowest = teamManager.getLowestScoreTeam();
        if (lowest.isEmpty() || options.size() < 2) return;
        chooser = lowest.get();
        candidates = List.copyOf(options);
        votes.clear();

        announcements.broadcast(server, "§d§l【ルール選択】§f最下位の " + chooser.getColor()
                + chooser.getDisplayName() + "§f が次のカオスルールを選んでいる……");
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!chooser.isMember(player.getUUID())) continue;
            player.sendSystemMessage(Component.literal(
                    "§d30秒以内に選べ！ §7クリックするか /rule pick <番号>"));
            for (int i = 0; i < candidates.size(); i++) {
                player.sendSystemMessage(option(i));
            }
        }
    }

    /**
     * 投票する。締め切りまでは選び直せる。
     *
     * @param number 1から始まる候補番号
     */
    public void vote(ServerPlayer player, int number) {
        if (!isOpen()) {
            player.sendSystemMessage(Component.literal("§c今はルールを選べません"));
            return;
        }
        if (!chooser.isMember(player.getUUID())) {
            player.sendSystemMessage(Component.literal("§cルールを選べるのは最下位チームだけです"));
            return;
        }
        if (number < 1 || number > candidates.size()) {
            player.sendSystemMessage(Component.literal("§c1〜" + candidates.size() + " の番号で選んでください"));
            return;
        }
        votes.put(player.getUUID(), number - 1);
        String text = "§d" + player.getName().getString() + " が「" + candidates.get(number - 1).getName() + "」に投票";
        for (ServerPlayer other : player.level().getServer().getPlayerList().getPlayers()) {
            if (chooser.isMember(other.getUUID())) other.sendSystemMessage(Component.literal(text));
        }
    }

    /**
     * 投票を締め切り、最多得票のルールを返す。同票は抽選、無投票なら空。
     */
    public Optional<ChaosRule> close(MinecraftServer server) {
        if (!isOpen()) return Optional.empty();
        GameTeam team = chooser;
        List<ChaosRule> options = candidates;
        int[] counts = new int[options.size()];
        votes.values().forEach(v -> counts[v]++);
        int max = Arrays.stream(counts).max().orElse(0);
        cancel();
        if (max == 0) return Optional.empty();

        List<ChaosRule> winners = new ArrayList<>();
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] == max) winners.add(options.get(i));
        }
        ChaosRule chosen = winners.get(random.nextInt(winners.size()));
        announcements.broadcast(server, "§d§l【ルール選択】" + team.getColor() + team.getDisplayName()
                + "§f が「§e" + chosen.getName() + "§f」を選んだ！");
        highlights.record(30, team.getDisplayName() + "がルール「" + chosen.getName() + "」を選択");
        return Optional.of(chosen);
    }

    /**
     * 投票を破棄する。
     */
    public void cancel() {
        candidates = List.of();
        chooser = null;
        votes.clear();
    }

    /**
     * 投票受付中かどうか。
     */
    public boolean isOpen() {
        return chooser != null;
    }

    private MutableComponent option(int index) {
        ChaosRule rule = candidates.get(index);
        return Component.literal("§e[" + (index + 1) + "] §f" + rule.getName() + " " + rule.getSubtitleText())
                .withStyle(style -> style
                        .withClickEvent(new ClickEvent.RunCommand("/rule pick " + (index + 1)))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("クリックで投票"))));
    }
}
