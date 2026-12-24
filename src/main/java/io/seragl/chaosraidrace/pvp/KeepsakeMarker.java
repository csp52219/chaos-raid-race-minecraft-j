package io.seragl.chaosraidrace.pvp;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

/**
 * 倒されたプレイヤーが落とした装備に、元の持ち主の名前を刻むクラス。
 */
public final class KeepsakeMarker {

    /** 1つの装備に刻む最大行数 */
    private static final int MAX_LINES = 5;

    private KeepsakeMarker() {}

    /**
     * 今落ちたばかりの武器・防具に遺品の銘を刻む。
     *
     * @param killerName 倒した相手の名前
     * @param time       ゲーム内経過時間
     */
    public static void mark(ServerPlayer victim, String killerName, String time) {
        Component line = Component.literal("§7" + victim.getName().getString()
                + " の遺品（" + time + " " + killerName + " に敗れる）");
        for (ItemEntity item : victim.level().getEntitiesOfClass(ItemEntity.class,
                victim.getBoundingBox().inflate(3), e -> e.getAge() == 0)) {
            ItemStack stack = item.getItem();
            if (!stack.isDamageableItem()) continue;
            ItemLore lore = stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY);
            if (lore.lines().size() >= MAX_LINES) continue;
            ItemStack marked = stack.copy();
            marked.set(DataComponents.LORE, lore.withLineAdded(line));
            item.setItem(marked);
        }
    }
}
