package io.seragl.chaosraidrace.mixin;

import io.seragl.chaosraidrace.ChaosRaidRace;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * エンドクリスタルを壊した本人を知るためのMixin。
 * Fabric APIに該当イベントがないため、破壊処理に差し込む。
 */
@Mixin(EndCrystal.class)
abstract class EndCrystalMixin {

    @Inject(method = "onDestroyedBy", at = @At("HEAD"))
    private void chaosraidrace$onDestroyed(ServerLevel level, DamageSource source, CallbackInfo ci) {
        ChaosRaidRace.getGameManager().getFinalPhaseManager().onCrystalDestroyed(source);
    }
}
