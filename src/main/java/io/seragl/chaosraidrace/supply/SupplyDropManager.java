package io.seragl.chaosraidrace.supply;

import io.seragl.chaosraidrace.ChaosRaidRace;
import io.seragl.chaosraidrace.base.BaseProtectionManager;
import io.seragl.chaosraidrace.config.CompetitiveConfig;
import io.seragl.chaosraidrace.config.GameConfig;
import io.seragl.chaosraidrace.game.GameTimer;
import io.seragl.chaosraidrace.highlight.HighlightLog;
import io.seragl.chaosraidrace.score.ScoreManager;
import io.seragl.chaosraidrace.team.TeamManager;
import io.seragl.chaosraidrace.ui.AnnouncementManager;
import io.seragl.chaosraidrace.util.PlayerUtil;
import io.seragl.chaosraidrace.util.SpawnLocator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/**
 * 中央付近に投下され、チーム間の争いの場になる補給物資を管理するクラス。
 */
public final class SupplyDropManager {

    private static final int WARNING_SECONDS = 60;

    private final GameTimer timer;
    private final TeamManager teamManager;
    private final ScoreManager scoreManager;
    private final AnnouncementManager announcements;
    private final HighlightLog highlights;
    private final BaseProtectionManager baseProtection;
    private final Random random = new Random();

    /** 予告済みでまだ投下されていない座標 */
    private BlockPos announced = null;
    /** 投下済みのチェスト */
    private BlockPos chest = null;
    private boolean claimed = false;

    public SupplyDropManager(GameTimer timer, TeamManager teamManager, ScoreManager scoreManager,
                             AnnouncementManager announcements, HighlightLog highlights,
                             BaseProtectionManager baseProtection) {
        this.timer = timer;
        this.teamManager = teamManager;
        this.scoreManager = scoreManager;
        this.announcements = announcements;
        this.highlights = highlights;
        this.baseProtection = baseProtection;
    }

    /**
     * 毎秒の処理。
     */
    public void tick(MinecraftServer server) {
        if (!CompetitiveConfig.supplyDropEnabled) return;
        ServerLevel level = server.overworld();
        int seconds = timer.getElapsedSeconds();
        if (isDropTime(seconds + WARNING_SECONDS)) announce(server, level);
        if (isDropTime(seconds)) land(server, level);

        if (chest != null && !claimed) {
            level.sendParticles(ParticleTypes.END_ROD, true, true,
                    chest.getX() + 0.5, chest.getY() + 12, chest.getZ() + 0.5, 40, 0.1, 8, 0.1, 0);
        }
    }

    private static boolean isDropTime(int seconds) {
        int first = CompetitiveConfig.supplyDropFirstMinute * 60;
        int interval = Math.max(1, CompetitiveConfig.supplyDropIntervalMinutes) * 60;
        return seconds >= first && seconds < GameConfig.FINAL_PHASE_START_MINUTES * 60
                && (seconds - first) % interval == 0;
    }

    private void announce(MinecraftServer server, ServerLevel level) {
        announced = findDropPos(level).orElse(null);
        if (announced == null) {
            ChaosRaidRace.LOGGER.warn("補給物資の投下地点が見つかりませんでした");
            return;
        }
        announcements.broadcast(server, "§b§l【補給物資】§f1分後、X:" + announced.getX()
                + " Z:" + announced.getZ() + " に投下！ 矢と特殊装備を奪い取れ！");
        announcements.playSound(server, SoundEvents.BELL_BLOCK, 1.0f, 1.2f);
    }

    private void land(MinecraftServer server, ServerLevel level) {
        if (announced == null) return;
        removeChest(level);
        level.setBlockAndUpdate(announced, Blocks.CHEST.defaultBlockState());
        if (level.getBlockEntity(announced) instanceof Container container) {
            List<ItemStack> loot = createLoot();
            for (int i = 0; i < loot.size(); i++) container.setItem(9 + i, loot.get(i));
        }
        chest = announced;
        announced = null;
        claimed = false;
        announcements.broadcast(server, "§b§l【補給物資】§fX:" + chest.getX() + " Y:" + chest.getY()
                + " Z:" + chest.getZ() + " に着弾！ 光の柱を目指せ！");
    }

    /**
     * チェストを開けた・壊したプレイヤーを確保者として扱う。
     */
    public void onTouched(MinecraftServer server, ServerPlayer player, BlockPos pos) {
        if (claimed || chest == null || !chest.equals(pos) || !PlayerUtil.isCompetitor(player)) return;
        teamManager.getPlayerTeam(player.getUUID()).ifPresent(team -> {
            claimed = true;
            scoreManager.addScoreRaw(team, CompetitiveConfig.supplyDropTotal, 0);
            String name = player.getName().getString();
            announcements.broadcast(server, "§b【補給物資】" + team.getColor() + team.getDisplayName()
                    + "§f の " + name + " が確保！ 累計+" + CompetitiveConfig.supplyDropTotal + "pt");
            highlights.record(35, name + "（" + team.getDisplayName() + "）が補給物資を確保");
            highlights.count(player, HighlightLog.Stat.SUPPLY);
        });
    }

    private Optional<BlockPos> findDropPos(ServerLevel level) {
        for (int attempt = 0; attempt < 40; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double distance = 15 + random.nextDouble() * Math.max(1, CompetitiveConfig.supplyDropRadius - 15);
            int x = CompetitiveConfig.arenaCenterX + (int) (Math.cos(angle) * distance);
            int z = CompetitiveConfig.arenaCenterZ + (int) (Math.sin(angle) * distance);
            OptionalInt y = SpawnLocator.surfaceY(level, x, z);
            if (y.isEmpty()) continue;
            BlockPos pos = new BlockPos(x, y.getAsInt(), z);
            if (!baseProtection.isInsideAnyBase(pos)
                    && SpawnLocator.isFree(level, Vec3.atBottomCenterOf(pos), 0.9, 2.0)) {
                return Optional.of(pos);
            }
        }
        return Optional.empty();
    }

    private List<ItemStack> createLoot() {
        List<ItemStack> loot = new ArrayList<>();
        loot.add(new ItemStack(Items.ARROW, 64));
        loot.add(new ItemStack(Items.ARROW, 64));
        loot.add(new ItemStack(Items.GOLDEN_APPLE, 4));
        loot.add(tipped());
        loot.add(switch (random.nextInt(5)) {
            case 0 -> new ItemStack(Items.TOTEM_OF_UNDYING);
            case 1 -> new ItemStack(Items.DIAMOND_CHESTPLATE);
            case 2 -> new ItemStack(Items.CROSSBOW);
            case 3 -> new ItemStack(Items.ENDER_PEARL, 8);
            default -> new ItemStack(Items.DIAMOND, 6);
        });
        return loot;
    }

    private ItemStack tipped() {
        Item arrow = Items.TIPPED_ARROW;
        ItemStack stack = random.nextBoolean()
                ? PotionContents.createItemStack(arrow, Potions.HARMING)
                : PotionContents.createItemStack(arrow, Potions.SLOWNESS);
        stack.setCount(12);
        return stack;
    }

    private void removeChest(ServerLevel level) {
        if (chest == null) return;
        if (level.getBlockEntity(chest) instanceof Container container && level.getBlockState(chest).is(Blocks.CHEST)) {
            container.clearContent();
            level.removeBlock(chest, false);
        }
        chest = null;
    }

    /**
     * 投下済みのチェストを片付け、状態を初期化する。
     */
    public void reset(MinecraftServer server) {
        removeChest(server.overworld());
        announced = null;
        claimed = false;
    }

    /**
     * 投下済みチェストの座標を返す。
     */
    public Optional<BlockPos> getChestPos() {
        return Optional.ofNullable(chest);
    }
}
