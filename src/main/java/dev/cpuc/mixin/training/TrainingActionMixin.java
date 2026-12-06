package dev.cpuc.mixin.training;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.training.AimAnalyticsMatchSummaryModule;
import dev.cpuc.modules.training.CrystalAnchorTimerModule;
import dev.cpuc.modules.training.HotkeyAnchorDrillModule;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Minimal, non-destructive observer on {@link MultiPlayerGameMode#useItemOn} that reports
 * real player Obsidian/Crystal/Anchor placements, Glowstone charges, and Anchor detonations
 * to CPUC's Crystal PvP Training Suite.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class TrainingActionMixin {
    @Unique private boolean cpuc$preValid;
    @Unique private boolean cpuc$preClickedAnchor;
    @Unique private boolean cpuc$preClickedCrystalBase;
    @Unique private int cpuc$preAnchorCharge;
    @Unique private boolean cpuc$preHeldObsidian;
    @Unique private boolean cpuc$preHeldCrystal;
    @Unique private boolean cpuc$preHeldAnchor;
    @Unique private boolean cpuc$preHeldGlowstone;
    @Unique private long cpuc$preClickedPosKey;
    @Unique private long cpuc$prePlacedPosKey;

    @Inject(
        method = "useItemOn(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;",
        at = @At("HEAD")
    )
    private void cpuc$beforeUseItemOn(
        LocalPlayer player,
        InteractionHand hand,
        BlockHitResult hitResult,
        CallbackInfoReturnable<InteractionResult> cir
    ) {
        cpuc$preValid = false;
        if (player == null || hitResult == null || player.level() == null || CpucClient.getInstance() == null) {
            return;
        }
        ItemStack held = player.getItemInHand(hand);
        BlockPos clickedPos = hitResult.getBlockPos();
        BlockState clickedState = player.level().getBlockState(clickedPos);
        BlockPos placedPos = clickedPos.relative(hitResult.getDirection());

        cpuc$preClickedAnchor = clickedState.is(Blocks.RESPAWN_ANCHOR);
        cpuc$preClickedCrystalBase = clickedState.is(Blocks.OBSIDIAN) || clickedState.is(Blocks.BEDROCK);
        cpuc$preAnchorCharge = cpuc$preClickedAnchor && clickedState.hasProperty(RespawnAnchorBlock.CHARGE)
            ? clickedState.getValue(RespawnAnchorBlock.CHARGE)
            : 0;

        cpuc$preHeldObsidian = held.is(Items.OBSIDIAN);
        cpuc$preHeldCrystal = held.is(Items.END_CRYSTAL);
        cpuc$preHeldAnchor = held.is(Items.RESPAWN_ANCHOR);
        cpuc$preHeldGlowstone = held.is(Items.GLOWSTONE);
        cpuc$preClickedPosKey = clickedPos.asLong();
        cpuc$prePlacedPosKey = placedPos.asLong();
        cpuc$preValid = true;
    }

    @Inject(
        method = "useItemOn(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;",
        at = @At("RETURN")
    )
    private void cpuc$afterUseItemOn(
        LocalPlayer player,
        InteractionHand hand,
        BlockHitResult hitResult,
        CallbackInfoReturnable<InteractionResult> cir
    ) {
        if (!cpuc$preValid) {
            return;
        }
        cpuc$preValid = false;

        InteractionResult result = cir.getReturnValue();
        boolean consumed = result != null && result.consumesAction();

        // Notify AimAnalytics so block-use arm swings aren't counted as missed melee swings
        if (consumed) {
            AimAnalyticsMatchSummaryModule aim = AimAnalyticsMatchSummaryModule.getActive();
            if (aim != null) {
                aim.onBlockInteract();
            }
        }

        CrystalAnchorTimerModule timer = CrystalAnchorTimerModule.getActive();
        HotkeyAnchorDrillModule drill = HotkeyAnchorDrillModule.getActive();
        boolean timerActive = timer != null && timer.isEnabled();
        boolean drillActive = drill != null && drill.isDrillRunning();
        if (!timerActive && !drillActive) {
            return;
        }

        // 1. Interacting with an existing Respawn Anchor
        if (cpuc$preClickedAnchor && !player.isShiftKeyDown()) {
            if (cpuc$preHeldGlowstone) {
                if (cpuc$preAnchorCharge == 0 && consumed) {
                    if (timerActive) {
                        timer.onAnchorCharged(cpuc$preClickedPosKey);
                    }
                    if (drillActive) {
                        drill.onAnchorChargedAction(0);
                    }
                } else if (cpuc$preAnchorCharge > 0) {
                    // Clicking an already-charged anchor with Glowstone (double-charge or detonate with glowstone)
                    if (drillActive) {
                        drill.onAnchorChargedAction(cpuc$preAnchorCharge);
                    }
                }
                return;
            } else if (cpuc$preAnchorCharge > 0 && consumed) {
                if (timerActive) {
                    timer.onAnchorDetonated(cpuc$preClickedPosKey);
                }
                if (drillActive) {
                    drill.onAnchorDetonatedAction(false);
                }
                return;
            }
        }

        if (!consumed) {
            return;
        }

        // 2. End Crystal placed on Obsidian or Bedrock
        if (cpuc$preHeldCrystal && cpuc$preClickedCrystalBase) {
            if (timerActive) {
                timer.onCrystalPlaced(cpuc$preClickedPosKey);
            }
            if (drillActive) {
                drill.onCrystalPlacedAction();
            }
            return;
        }

        // 3. Obsidian placed
        if (cpuc$preHeldObsidian) {
            if (timerActive) {
                timer.onObsidianPlaced(cpuc$prePlacedPosKey);
            }
            if (drillActive) {
                drill.onObsidianPlacedAction();
            }
            return;
        }

        // 4. Respawn Anchor placed
        if (cpuc$preHeldAnchor) {
            if (timerActive) {
                timer.onAnchorPlaced(cpuc$prePlacedPosKey);
            }
            if (drillActive) {
                drill.onAnchorPlacedAction();
            }
        }
    }
}
