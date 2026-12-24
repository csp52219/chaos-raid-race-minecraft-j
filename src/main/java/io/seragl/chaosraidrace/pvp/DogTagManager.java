package io.seragl.chaosraidrace.pvp;

import io.seragl.chaosraidrace.base.BaseProtectionManager;
import io.seragl.chaosraidrace.config.CompetitiveConfig;
import io.seragl.chaosraidrace.highlight.HighlightLog;
import io.seragl.chaosraidrace.score.ScoreManager;
import io.seragl.chaosraidrace.team.GameTeam;
import io.seragl.chaosraidrace.team.TeamManager;
import io.seragl.chaosraidrace.ui.AnnouncementManager;
import io.seragl.chaosraidrace.util.PlayerUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

import java.util.List;

/**
 * ドッグタグを管理するクラス。
 * 倒されたプレイヤーがタグを落とし、自拠点まで持ち帰ったチームの得点になる。
 */
public final class DogTagManager {

    private static final String TEAM_KEY = "crr_tag_team";
    private static final String NAME_KEY = "crr_tag_name";

    private final TeamManager teamManager;
    private final ScoreManager scoreManager;
    private final BaseProtectionManager baseProtection;
    private final AnnouncementManager announcements;
    private final HighlightLog highlights;

    public DogTagManager(TeamManager teamManager, ScoreManager scoreManager, BaseProtectionManager baseProtection,
                         AnnouncementManager announcements, HighlightLog highlights) {
        this.teamManager = teamManager;
        this.scoreManager = scoreManager;
        this.baseProtection = baseProtection;
        this.announcements = announcements;
        this.highlights = highlights;
    }

    /**
     * 倒されたプレイヤーの位置にタグを落とす。
     */
    public void drop(ServerPlayer victim) {
        if (!CompetitiveConfig.dogTagEnabled) return;
        teamManager.getPlayerTeam(victim.getUUID()).ifPresent(team -> {
            ItemEntity item = new ItemEntity(victim.level(), victim.getX(), victim.getY() + 0.5, victim.getZ(),
                    create(team, victim.getName().getString()));
            item.setDefaultPickUpDelay();
            item.setUnlimitedLifetime();
            item.setGlowingTag(true);
            victim.level().addFreshEntity(item);
        });
    }

    /**
     * 自拠点に戻ったプレイヤーのタグを精算する（毎秒呼ぶ）。
     */
    public void tick(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!PlayerUtil.isCompetitor(player) || player.isDeadOrDying()) continue;
            if (player.level() != server.overworld() || !baseProtection.isPlayerInOwnBase(player)) continue;
            teamManager.getPlayerTeam(player.getUUID()).ifPresent(team -> bank(server, player, team));
        }
    }

    private void bank(MinecraftServer server, ServerPlayer player, GameTeam team) {
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!isTag(stack)) continue;
            CompoundTag data = stack.get(DataComponents.CUSTOM_DATA).copyTag();
            String owner = data.getStringOr(NAME_KEY, "？");
            boolean ally = team.getId().equals(data.getStringOr(TEAM_KEY, ""));
            int count = stack.getCount();
            player.getInventory().setItem(slot, ItemStack.EMPTY);

            String name = player.getName().getString();
            if (ally) {
                int points = CompetitiveConfig.dogTagRecoverTotal * count;
                scoreManager.addScoreRaw(team, points, 0);
                announcements.broadcast(server, "§a[タグ奪還] " + name + " が仲間 " + owner
                        + " のタグを取り返した！ 累計+" + points + "pt");
                highlights.record(45, name + "が仲間" + owner + "のタグを奪還");
            } else {
                int total = CompetitiveConfig.dogTagTotal * count;
                int wallet = CompetitiveConfig.dogTagWallet * count;
                scoreManager.addScoreRaw(team, total, wallet);
                announcements.broadcast(server, "§6[タグ回収] " + team.getColor() + team.getDisplayName()
                        + "§6 の " + name + " が " + owner + " のタグを持ち帰った！ 累計+" + total + "pt");
                highlights.count(player, HighlightLog.Stat.TAG_BANKED);
            }
        }
    }

    /**
     * 持ち帰れなかったタグを消す（最終フェーズ突入時）。
     */
    public void expireAll(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
                if (isTag(player.getInventory().getItem(slot))) {
                    player.getInventory().setItem(slot, ItemStack.EMPTY);
                    player.sendSystemMessage(Component.literal("§7持ち帰れなかったドッグタグは砕け散った……"));
                }
            }
        }
    }

    /**
     * ドッグタグかどうか。
     */
    public static boolean isTag(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().contains(TEAM_KEY);
    }

    private static ItemStack create(GameTeam team, String playerName) {
        ItemStack stack = new ItemStack(Items.NAME_TAG);
        CompoundTag tag = new CompoundTag();
        tag.putString(TEAM_KEY, team.getId());
        tag.putString(NAME_KEY, playerName);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(
                team.getColor() + playerName + "§6 のドッグタグ"));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("§7自拠点へ持ち帰ると得点になる"),
                Component.literal("§7最終決戦までに持ち帰らないと消える"))));
        return stack;
    }
}
