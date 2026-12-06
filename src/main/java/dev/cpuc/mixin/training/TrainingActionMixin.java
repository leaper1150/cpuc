package dev.cpuc.mixin.training;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.training.QuickAnchorModule;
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
 * Bulletproof, non-destructive observer on {@link MultiPlayerGameMode#useItemOn} that reports
 * real player Respawn Anchor placements, Glowstone charges, wasted-glowstone double-clicks,
 * and safe-slot detonations to {@link QuickAnchorModule}.
 * <p>
 * Handles standing and sneaking, offhand Totems, and rapid 1-tick place -> charge -> detonate
 * chains cleanly by checking both pre- and post-interaction block states.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class TrainingActionMixin {
    @Unique private boolean cpuc$preValid;
    @Unique private boolean cpuc$preClickedAnchor;
    @Unique private int cpuc$preAnchorCharge;
    @Unique private boolean cpuc$preHeldAnchor;
    @Unique private boolean cpuc$preHeldGlowstone;
    @Unique private BlockPos cpuc$preClickedPos;
    @Unique private BlockPos cpuc$prePlacedPos;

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
        QuickAnchorModule anchor = QuickAnchorModule.getActive();
        if (anchor == null || !anchor.isEnabled()) {
            return;
        }

        ItemStack held = player.getItemInHand(hand);
        BlockPos clickedPos = hitResult.getBlockPos();
        BlockState clickedState = player.level().getBlockState(clickedPos);
        BlockPos placedPos = clickedPos.relative(hitResult.getDirection());

        cpuc$preClickedAnchor = clickedState.is(Blocks.RESPAWN_ANCHOR);
        cpuc$preAnchorCharge = cpuc$preClickedAnchor && clickedState.hasProperty(RespawnAnchorBlock.CHARGE)
            ? clickedState.getValue(RespawnAnchorBlock.CHARGE)
            : 0;

        cpuc$preHeldAnchor = held.is(Items.RESPAWN_ANCHOR);
        cpuc$preHeldGlowstone = held.is(Items.GLOWSTONE);
        cpuc$preClickedPos = clickedPos;
        cpuc$prePlacedPos = placedPos;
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
        if (!cpuc$preValid || player == null || player.level() == null) {
            cpuc$preValid = false;
            return;
        }
        cpuc$preValid = false;

        QuickAnchorModule anchor = QuickAnchorModule.getActive();
        if (anchor == null || !anchor.isEnabled()) {
            return;
        }

        InteractionResult result = cir.getReturnValue();
        boolean consumed = result != null && result.consumesAction();

        // 1. Interacting with an existing Respawn Anchor
        if (cpuc$preClickedAnchor) {
            BlockState postClicked = player.level().getBlockState(cpuc$preClickedPos);
            int postCharge = postClicked.is(Blocks.RESPAWN_ANCHOR) && postClicked.hasProperty(RespawnAnchorBlock.CHARGE)
                ? postClicked.getValue(RespawnAnchorBlock.CHARGE)
                : -1;

            if (cpuc$preHeldGlowstone) {
                // Only count as anchor charge if charge actually increased or interaction was consumed while not sneaking-placing
                if (cpuc$preAnchorCharge == 0 && (postCharge > 0 || (consumed && !player.isShiftKeyDown()))) {
                    anchor.onAnchorCharged(cpuc$preClickedPos.asLong(), 0);
                    return;
                } else if (cpuc$preAnchorCharge > 0 && (postCharge > cpuc$preAnchorCharge || (!player.isShiftKeyDown() && consumed))) {
                    // Clicked an already-charged anchor with Glowstone -> wasted glowstone warning!
                    anchor.onAnchorCharged(cpuc$preClickedPos.asLong(), cpuc$preAnchorCharge);
                    return;
                }
            } else if (cpuc$preAnchorCharge > 0) {
                // Non-glowstone right-click on a charged anchor:
                // Detonates in Overworld/End (even when sneaking if not placing a block, or whenever consumed/anchor vanished)
                boolean anchorVanished = !postClicked.is(Blocks.RESPAWN_ANCHOR);
                boolean placedBlockWhileSneaking = player.isShiftKeyDown()
                    && !player.level().getBlockState(cpuc$prePlacedPos).isAir()
                    && !anchorVanished;
                if ((consumed || anchorVanished) && !placedBlockWhileSneaking) {
                    anchor.onAnchorDetonated(cpuc$preClickedPos.asLong());
                    return;
                }
            }
        }

        // 2. Respawn Anchor placed (checks both consumed result and post-state at placedPos)
        if (cpuc$preHeldAnchor) {
            boolean nowAnchor = player.level().getBlockState(cpuc$prePlacedPos).is(Blocks.RESPAWN_ANCHOR);
            if (consumed || nowAnchor) {
                anchor.onAnchorPlaced(cpuc$prePlacedPos.asLong());
            }
        }
    }
}
