package io.seragl.chaosraidrace.shop;

import io.seragl.chaosraidrace.config.GameConfig;
import io.seragl.chaosraidrace.team.GameTeam;
import io.seragl.chaosraidrace.util.PlayerUtil;
import io.seragl.chaosraidrace.team.TeamManager;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.*;

/**
 * ショップシステムを管理するクラス。
 */
public final class ShopManager {

    /**
     * ショップ商品定義。
     */
    public record ShopItem(String id, String displayName, int price, ItemProvider provider) {}

    @FunctionalInterface
    public interface ItemProvider {
        /** 購入時にプレイヤーにアイテムを付与する。 */
        void provide(ServerPlayer player);
    }

    /** 最下位割引の対象商品 */
    private static final Set<String> DISCOUNTABLE = Set.of(
            "totem", "sharpness4", "protection4", "infinity", "diamond_sword", "diamond_armor_set");
    /** 欠片パックに必要な欠片の数 */
    private static final int FRAGMENT_COST = 3;
    /** 欠片パックで得られる消費Pt */
    private static final int FRAGMENT_REWARD = 300;

    private final TeamManager teamManager;
    private final List<ShopItem> items = new ArrayList<>();

    public ShopManager(TeamManager teamManager) {
        this.teamManager = teamManager;
        registerItems();
    }

    /**
     * 全商品を登録する。
     */
    private void registerItems() {
        // 超目玉
        items.add(new ShopItem("totem", "不死のトーテム", 1500,
                p -> PlayerUtil.give(p, new ItemStack(Items.TOTEM_OF_UNDYING))));

        // 補給
        items.add(new ShopItem("iron_set", "鉄装備セット", 150, p -> {
            PlayerUtil.give(p, new ItemStack(Items.IRON_HELMET));
            PlayerUtil.give(p, new ItemStack(Items.IRON_CHESTPLATE));
            PlayerUtil.give(p, new ItemStack(Items.IRON_LEGGINGS));
            PlayerUtil.give(p, new ItemStack(Items.IRON_BOOTS));
            PlayerUtil.give(p, new ItemStack(Items.IRON_SWORD));
        }));

        items.add(new ShopItem("arrows_64", "矢（64本）", 50,
                p -> PlayerUtil.give(p, new ItemStack(Items.ARROW, 64))));

        items.add(new ShopItem("steak_32", "ステーキ（32個）", 30,
                p -> PlayerUtil.give(p, new ItemStack(Items.COOKED_BEEF, 32))));

        // 強化
        items.add(new ShopItem("diamond_sword", "ダイヤ剣", 500,
                p -> PlayerUtil.give(p, new ItemStack(Items.DIAMOND_SWORD))));

        items.add(new ShopItem("diamond_armor_set", "ダイヤ防具セット", 1800, p -> {
            PlayerUtil.give(p, new ItemStack(Items.DIAMOND_HELMET));
            PlayerUtil.give(p, new ItemStack(Items.DIAMOND_CHESTPLATE));
            PlayerUtil.give(p, new ItemStack(Items.DIAMOND_LEGGINGS));
            PlayerUtil.give(p, new ItemStack(Items.DIAMOND_BOOTS));
        }));

        // 特殊
        items.add(new ShopItem("anvil", "金床", 100,
                p -> PlayerUtil.give(p, new ItemStack(Items.ANVIL))));

        items.add(new ShopItem("ender_pearls_16", "エンダーパール（16個）", 200,
                p -> PlayerUtil.give(p, new ItemStack(Items.ENDER_PEARL, 16))));

        items.add(new ShopItem("speed2_30min", "スピードII（30分）", 200,
                p -> p.addEffect(new MobEffectInstance(MobEffects.SPEED, 36000, 1, false, true))));

        items.add(new ShopItem("invisibility_10min", "不可視（10分）", 500,
                p -> p.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 12000, 0, false, true))));

        // 状態異常矢
        items.add(new ShopItem("arrow_slowness", "鈍化の矢（8本）", 80,
                p -> PlayerUtil.give(p, potion(Items.TIPPED_ARROW, Potions.SLOWNESS, 8))));

        items.add(new ShopItem("arrow_weakness", "弱体化の矢（8本）", 80,
                p -> PlayerUtil.give(p, potion(Items.TIPPED_ARROW, Potions.WEAKNESS, 8))));

        items.add(new ShopItem("arrow_poison", "毒の矢（8本）", 100,
                p -> PlayerUtil.give(p, potion(Items.TIPPED_ARROW, Potions.POISON, 8))));

        items.add(new ShopItem("arrow_harming", "即ダメの矢（8本）", 150,
                p -> PlayerUtil.give(p, potion(Items.TIPPED_ARROW, Potions.HARMING, 8))));

        // ポーション
        items.add(new ShopItem("splash_slowness", "鈍化スプラッシュ", 120,
                p -> PlayerUtil.give(p, potion(Items.SPLASH_POTION, Potions.SLOWNESS, 1))));

        items.add(new ShopItem("splash_weakness", "弱体化スプラッシュ", 120,
                p -> PlayerUtil.give(p, potion(Items.SPLASH_POTION, Potions.WEAKNESS, 1))));

        items.add(new ShopItem("splash_poison", "毒スプラッシュ", 150,
                p -> PlayerUtil.give(p, potion(Items.SPLASH_POTION, Potions.POISON, 1))));

        items.add(new ShopItem("splash_harming", "即ダメスプラッシュ", 200,
                p -> PlayerUtil.give(p, potion(Items.SPLASH_POTION, Potions.HARMING, 1))));

        items.add(new ShopItem("lingering_poison", "毒の残留ポーション", 250,
                p -> PlayerUtil.give(p, potion(Items.LINGERING_POTION, Potions.POISON, 1))));

        items.add(new ShopItem("lingering_harming", "即ダメ残留ポーション", 300,
                p -> PlayerUtil.give(p, potion(Items.LINGERING_POTION, Potions.HARMING, 1))));

        // 強化付与（エンチャント本）
        items.add(new ShopItem("sharpness4", "鋭さIV（エンチャント本）", 600, p -> {
            Holder<Enchantment> ench = p.level().getServer().registryAccess()
                    .lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS);
            PlayerUtil.give(p, EnchantmentHelper.createBook(new EnchantmentInstance(ench, 4)));
        }));

        items.add(new ShopItem("protection4", "ダメージ軽減IV（エンチャント本）", 600, p -> {
            Holder<Enchantment> ench = p.level().getServer().registryAccess()
                    .lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.PROTECTION);
            PlayerUtil.give(p, EnchantmentHelper.createBook(new EnchantmentInstance(ench, 4)));
        }));

        items.add(new ShopItem("infinity", "無限I（エンチャント本）", 1000, p -> {
            Holder<Enchantment> ench = p.level().getServer().registryAccess()
                    .lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.INFINITY);
            PlayerUtil.give(p, EnchantmentHelper.createBook(new EnchantmentInstance(ench, 1)));
        }));

        items.add(new ShopItem("fire_resistance", "火炎耐性", 300,
                p -> p.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 36000, 0, false, true))));
    }

    /**
     * 商品を購入する。
     *
     * @param player 購入者
     * @param itemId 商品ID
     * @return 購入成功した場合true
     */
    public boolean purchase(ServerPlayer player, String itemId) {
        Optional<ShopItem> itemOpt = items.stream()
                .filter(i -> i.id().equals(itemId))
                .findFirst();

        if (itemOpt.isEmpty()) {
            player.sendSystemMessage(Component.literal("§c商品が見つかりません: " + itemId));
            return false;
        }

        ShopItem item = itemOpt.get();
        Optional<GameTeam> teamOpt = teamManager.getPlayerTeam(player.getUUID());
        if (teamOpt.isEmpty()) {
            player.sendSystemMessage(Component.literal("§cチームに所属していません"));
            return false;
        }

        GameTeam team = teamOpt.get();
        int price = item.price();

        // 最下位割引適用（トーテムと強化系のみ）
        boolean discounted = team.isUnderdogActive() && DISCOUNTABLE.contains(item.id());
        if (discounted) {
            price = (int) (price * GameConfig.UNDERDOG_DISCOUNT);
        }

        if (team.getWalletScore() < price) {
            player.sendSystemMessage(Component.literal(
                    "§cポイントが足りません（必要: " + price + "pt / 所持: " + team.getWalletScore() + "pt）"));
            return false;
        }

        // 購入処理
        team.addWalletScore(-price);
        if (discounted) {
            team.useUnderdog();
        }
        item.provider().provide(player);
        player.sendSystemMessage(Component.literal(
                "§a【購入完了】" + item.displayName() + "（-" + price + "pt）"));
        return true;
    }

    /**
     * 商品一覧をプレイヤーに表示する。
     */
    public void showList(ServerPlayer player) {
        player.sendSystemMessage(Component.literal("§6§l=== ショップ ==="));
        for (ShopItem item : items) {
            player.sendSystemMessage(Component.literal(
                    "§7" + item.id() + " §f" + item.displayName() + " §e" + item.price() + "pt")
                    .withStyle(style -> style
                            .withClickEvent(new ClickEvent.RunCommand("/shop buy " + item.id()))
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal("クリックで購入")))));
        }
        player.sendSystemMessage(Component.literal("§7クリックでも購入できます。欠片の交換は /shop fragments"));
    }

    /**
     * ミッションの欠片を消費Ptに交換する。
     *
     * @return 交換できた場合true
     */
    public boolean exchangeFragments(ServerPlayer player) {
        Optional<GameTeam> team = teamManager.getPlayerTeam(player.getUUID());
        if (team.isEmpty() || !team.get().spendMissionFragments(FRAGMENT_COST)) {
            player.sendSystemMessage(Component.literal("§c欠片が足りません（必要: " + FRAGMENT_COST
                    + " / 所持: " + team.map(GameTeam::getMissionFragments).orElse(0) + "）"));
            return false;
        }
        team.get().addWalletScore(FRAGMENT_REWARD);
        player.sendSystemMessage(Component.literal("§a【欠片パック】欠片" + FRAGMENT_COST
                + "個を " + FRAGMENT_REWARD + "pt に交換しました"));
        return true;
    }

    private static ItemStack potion(Item item, Holder<Potion> potion, int count) {
        ItemStack stack = PotionContents.createItemStack(item, potion);
        stack.setCount(count);
        return stack;
    }

    /**
     * 商品一覧を返す。
     */
    public List<ShopItem> getItems() {
        return Collections.unmodifiableList(items);
    }
}
