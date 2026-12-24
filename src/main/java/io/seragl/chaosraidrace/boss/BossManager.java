package io.seragl.chaosraidrace.boss;

import io.seragl.chaosraidrace.ChaosRaidRace;
import io.seragl.chaosraidrace.base.BaseProtectionManager;
import io.seragl.chaosraidrace.highlight.HighlightLog;
import io.seragl.chaosraidrace.config.GameConfig;
import io.seragl.chaosraidrace.score.ScoreManager;
import io.seragl.chaosraidrace.team.GameTeam;
import io.seragl.chaosraidrace.team.TeamManager;
import io.seragl.chaosraidrace.ui.AnnouncementManager;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.*;

/**
 * 中ボスの召喚・管理・討伐報酬を処理するマネージャー。
 */
public final class BossManager {

    /** ボス情報定義 */
    private record BossInfo(EntityType<? extends Mob> entityType, float scale, double health,
                            String name, int totalPt, int walletPt) {}

    /** ウォーデンの暗闇エフェクトの半径 */
    private static final double DARKNESS_RADIUS = 8;

    private static final BossInfo[] BOSSES = {
            new BossInfo(EntityType.ZOMBIE, 3.0f, 300, "巨大ゾンビ", 500, 1000),
            new BossInfo(EntityType.RAVAGER, 3.0f, 450, "巨大ラヴェジャー", 800, 1500),
            new BossInfo(EntityType.WARDEN, 2.5f, 600, "覚醒ウォーデン", 1500, 3000),
    };

    private final TeamManager teamManager;
    private final ScoreManager scoreManager;
    private final AnnouncementManager announcements;
    private final HighlightLog highlights;
    private final BossGuard guard;
    private Mob currentBoss = null;
    private int currentBossIndex = -1;
    private float lastHealth = 0;
    private final Map<String, Double> teamDamageMap = new HashMap<>();

    public BossManager(TeamManager teamManager, ScoreManager scoreManager, AnnouncementManager announcements,
                       HighlightLog highlights, BaseProtectionManager baseProtection) {
        this.teamManager = teamManager;
        this.scoreManager = scoreManager;
        this.announcements = announcements;
        this.highlights = highlights;
        this.guard = new BossGuard(baseProtection);
    }

    /**
     * 指定回のボスを召喚する（0始まり）。前のボスが残っている場合は退場させる。
     */
    public void spawnBoss(MinecraftServer server, int bossIndex) {
        if (bossIndex < 0 || bossIndex >= BOSSES.length) return;
        if (isBossActive()) {
            announcements.broadcast(server, "§7" + getCurrentBossName() + " は倒されないまま去っていった……");
            highlights.record(40, getCurrentBossName() + "が誰にも倒されず去った");
            killCurrentBoss();
        }

        BossInfo info = BOSSES[bossIndex];
        if (!placeBoss(server.overworld(), info, (float) info.health)) return;
        currentBossIndex = bossIndex;
        teamDamageMap.clear();

        // 演出
        announcements.showTitle(server, "§4§l【BOSS出現】", "§f" + info.name + " が現れた！");
        ChaosRaidRace.LOGGER.info("中ボス#{} ({}) を召喚しました: {}", bossIndex + 1, info.name,
                currentBoss.blockPosition().toShortString());
    }

    /**
     * ボスを安全な場所に配置する。
     */
    private boolean placeBoss(ServerLevel level, BossInfo info, float health) {
        Mob boss = info.entityType.create(level, EntitySpawnReason.COMMAND);
        if (boss == null) return false;

        BossArena.setLoaded(level, true);
        setAttribute(boss, Attributes.SCALE, info.scale);
        setAttribute(boss, Attributes.MAX_HEALTH, info.health);
        setAttribute(boss, Attributes.ATTACK_DAMAGE, 12);
        setAttribute(boss, Attributes.KNOCKBACK_RESISTANCE, 1.0);
        setAttribute(boss, Attributes.FOLLOW_RANGE, 48);
        boss.refreshDimensions();
        boss.setHealth(health);
        boss.setCustomName(Component.literal("§4§l" + info.name));
        boss.setCustomNameVisible(true);
        boss.setPersistenceRequired();
        if (boss instanceof Warden) BossGuard.keepWarden(boss);

        // 大きさを反映した後の体のサイズで、挟まらない場所を探す
        Vec3 pos = BossArena.findSpawn(level, boss.getBbWidth(), boss.getBbHeight());
        boss.setPos(pos);
        level.addFreshEntity(boss);
        currentBoss = boss;
        lastHealth = health;
        guard.start();
        return true;
    }

    private static void setAttribute(Mob boss, Holder<Attribute> attribute, double value) {
        var instance = boss.getAttribute(attribute);
        if (instance != null) instance.setBaseValue(value);
    }

    /**
     * 毎ティック処理（事故防止・ウォーデンの暗闇エフェクト等）。
     */
    public void tick(MinecraftServer server) {
        if (currentBoss == null) return;
        if (currentBoss.isDeadOrDying()) return; // 討伐処理は onBossKilled で行う
        if (currentBoss.isRemoved()) {
            // 討伐以外の理由で消えた場合は、同じ体力で復帰させる
            ChaosRaidRace.LOGGER.warn("中ボスが討伐以外の理由で消えたため復帰させます");
            if (!placeBoss(server.overworld(), BOSSES[currentBossIndex], Math.max(1.0f, lastHealth))) {
                killCurrentBoss();
            }
            return;
        }
        guard.tick(server.overworld(), currentBoss);

        // ウォーデンの暗闇エフェクト（半径8m以内）
        if (currentBossIndex == 2) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                boolean near = player.level() == currentBoss.level()
                        && player.distanceToSqr(currentBoss) <= DARKNESS_RADIUS * DARKNESS_RADIUS;
                if (near) {
                    player.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 60, 1, false, false));
                } else {
                    player.removeEffect(MobEffects.DARKNESS);
                }
            }
        }
    }

    /**
     * 指定エンティティが現在の中ボスかどうか。
     */
    public boolean isCurrentBoss(Entity entity) {
        return currentBoss != null && entity == currentBoss;
    }

    /**
     * ボスが実際に失った体力を、攻撃したチームの貢献として記録する。
     *
     * @param attacker 攻撃者（プレイヤー以外の場合はnull）
     */
    public void recordDamage(ServerPlayer attacker) {
        if (currentBoss == null) return;
        double dealt = lastHealth - Math.max(0, currentBoss.getHealth());
        lastHealth = currentBoss.getHealth();
        if (attacker == null || dealt <= 0) return;
        teamManager.getPlayerTeam(attacker.getUUID())
                .ifPresent(t -> teamDamageMap.merge(t.getId(), dealt, Double::sum));
    }

    /**
     * ボスが討伐された時の処理。
     *
     * @param killer 最後の一撃を入れたプレイヤー（いない場合はnull）
     */
    public void onBossKilled(MinecraftServer server, ServerPlayer killer) {
        if (currentBoss == null || currentBossIndex < 0) return;
        recordDamage(killer);
        BossInfo info = BOSSES[currentBossIndex];

        List<GameTeam> ranked = teamDamageMap.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .flatMap(e -> teamManager.getTeam(e.getKey()).stream())
                .toList();
        GameTeam lastHit = killer == null ? null
                : teamManager.getPlayerTeam(killer.getUUID()).orElse(null);

        if (lastHit != null) {
            scoreManager.addScoreRaw(lastHit, info.totalPt, info.walletPt);
            String name = killer.getName().getString();
            announcements.broadcast(server, "§6§l" + lastHit.getDisplayName() + " の " + name
                    + " がラストヒット！ 累計+" + info.totalPt + "pt / 消費+" + info.walletPt + "pt");
            if (!ranked.isEmpty() && ranked.getFirst() != lastHit) {
                announcements.broadcast(server, "§d§l横取り成立！ §f最も削ったのは "
                        + ranked.getFirst().getDisplayName() + " だった……");
                highlights.record(95, name + "（" + lastHit.getDisplayName() + "）が"
                        + ranked.getFirst().getDisplayName() + "から" + info.name + "を横取り");
                highlights.count(killer, HighlightLog.Stat.BOSS_STEAL);
            } else {
                highlights.record(80, name + "（" + lastHit.getDisplayName() + "）が" + info.name + "を討伐");
            }
        }

        // ラストヒット以外のチームへの貢献度報酬
        int[] bonuses = {150, 75};
        int place = 0;
        for (GameTeam team : ranked) {
            if (team == lastHit || place >= bonuses.length) continue;
            scoreManager.addScoreRaw(team, bonuses[place], 0);
            announcements.broadcast(server, "§7" + team.getDisplayName()
                    + " 貢献報酬 累計+" + bonuses[place] + "pt");
            place++;
        }

        ChaosRaidRace.LOGGER.info("中ボス#{} を討伐しました", currentBossIndex + 1);
        spawnBossDrops(server, currentBossIndex);
        clear();
    }

    private void clear() {
        if (currentBoss != null && currentBoss.level() instanceof ServerLevel level) {
            BossArena.setLoaded(level, false);
            level.getServer().getPlayerList().getPlayers().forEach(p -> p.removeEffect(MobEffects.DARKNESS));
        }
        currentBoss = null;
        currentBossIndex = -1;
        teamDamageMap.clear();
    }

    /**
     * ボス討伐時の物理ドロップを散布する。
     */
    private void spawnBossDrops(MinecraftServer server, int bossIndex) {
        if (currentBoss == null) return;
        ServerLevel level = server.overworld();
        double bx = currentBoss.getX(), by = currentBoss.getY(), bz = currentBoss.getZ();
        Random rng = new Random();

        List<ItemStack> drops = new ArrayList<>();
        switch (bossIndex) {
            case 0 -> { // 第1弾: トーテム×1、金リンゴ×8、鋭さIV本×1
                drops.add(new ItemStack(Items.TOTEM_OF_UNDYING));
                drops.add(new ItemStack(Items.GOLDEN_APPLE, 8));
                // 鋭さIVエンチャント本
                Holder<Enchantment> sharpness = server.registryAccess()
                        .lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS);
                ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
                book.enchant(sharpness, 4);
                drops.add(book);
            }
            case 1 -> { // 第2弾: トーテム×2、ダイヤ剣(鋭さV)×1、金リンゴ×16、経験値ボトル×32
                drops.add(new ItemStack(Items.TOTEM_OF_UNDYING));
                drops.add(new ItemStack(Items.TOTEM_OF_UNDYING));
                Holder<Enchantment> sharpness = server.registryAccess()
                        .lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS);
                ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
                sword.enchant(sharpness, 5);
                drops.add(sword);
                drops.add(new ItemStack(Items.GOLDEN_APPLE, 16));
                drops.add(new ItemStack(Items.EXPERIENCE_BOTTLE, 32));
            }
            case 2 -> { // 第3弾: トーテム×3、フルダイヤ防具セット×1、金リンゴ×32、経験値ボトル×64
                drops.add(new ItemStack(Items.TOTEM_OF_UNDYING));
                drops.add(new ItemStack(Items.TOTEM_OF_UNDYING));
                drops.add(new ItemStack(Items.TOTEM_OF_UNDYING));
                drops.add(new ItemStack(Items.DIAMOND_HELMET));
                drops.add(new ItemStack(Items.DIAMOND_CHESTPLATE));
                drops.add(new ItemStack(Items.DIAMOND_LEGGINGS));
                drops.add(new ItemStack(Items.DIAMOND_BOOTS));
                drops.add(new ItemStack(Items.GOLDEN_APPLE, 32));
                drops.add(new ItemStack(Items.EXPERIENCE_BOTTLE, 64));
            }
        }

        // ボスの位置を中心に半径5ブロック以内にランダム散布
        for (ItemStack stack : drops) {
            double dx = (rng.nextDouble() - 0.5) * 10.0;
            double dz = (rng.nextDouble() - 0.5) * 10.0;
            ItemEntity itemEntity = new ItemEntity(level, bx + dx, by + 1.0, bz + dz, stack);
            itemEntity.setDefaultPickUpDelay();
            level.addFreshEntity(itemEntity);
        }

        ChaosRaidRace.LOGGER.info("ボス#{} のドロップアイテムを散布しました（{}個）", bossIndex + 1, drops.size());
    }

    /**
     * 現在のボスを即時消去する。
     */
    public void killCurrentBoss() {
        if (currentBoss != null) {
            Mob boss = currentBoss;
            clear();
            boss.discard();
        }
    }

    /**
     * ボスが現在スポーン中かどうか。
     */
    public boolean isBossActive() {
        return currentBoss != null && currentBoss.isAlive();
    }

    /**
     * 現在のボスの体力割合を返す。
     */
    public float getBossHealthPercent() {
        if (currentBoss == null || !currentBoss.isAlive()) return 0;
        return currentBoss.getHealth() / currentBoss.getMaxHealth();
    }

    /**
     * 現在のボス名を返す。
     */
    public String getCurrentBossName() {
        if (currentBossIndex >= 0 && currentBossIndex < BOSSES.length) {
            return BOSSES[currentBossIndex].name;
        }
        return "";
    }
}
