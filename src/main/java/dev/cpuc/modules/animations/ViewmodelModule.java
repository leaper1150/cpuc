package dev.cpuc.modules.animations;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import net.minecraft.world.InteractionHand;

/**
 * First-person viewmodel customization with independent mainhand and offhand
 * X/Y/Z offsets, scale, local swing speed multiplier, and no-equip-reset toggle
 * to keep swords, crystals, and totems clean and clear of center vision.
 */
public final class ViewmodelModule extends Module {
    public static final String ID = "viewmodel";

    private final NumberSetting mainX;
    private final NumberSetting mainY;
    private final NumberSetting mainZ;
    private final NumberSetting mainScale;

    private final NumberSetting offX;
    private final NumberSetting offY;
    private final NumberSetting offZ;
    private final NumberSetting offScale;

    private final NumberSetting swingSpeed;
    private final BoolSetting noEquipReset;

    public ViewmodelModule() {
        super(
            ID,
            "Viewmodel",
            "Independent mainhand and offhand X/Y/Z offsets, scale, swing speed, and no-equip-reset for clean Crystal PvP visibility.",
            Category.ANIMATIONS,
            true
        );

        this.mainX = numberSetting("main_x", "Mainhand X", "Horizontal offset for the mainhand item.", 0.06, -1.0, 1.0, 0.02, "");
        this.mainY = numberSetting("main_y", "Mainhand Y", "Vertical offset for the mainhand item.", -0.06, -1.0, 1.0, 0.02, "");
        this.mainZ = numberSetting("main_z", "Mainhand Z", "Depth offset for the mainhand item.", -0.08, -1.0, 1.0, 0.02, "");
        this.mainScale = numberSetting("main_scale", "Mainhand Scale", "Uniform scale multiplier for the mainhand item.", 0.90, 0.30, 1.50, 0.02, "x");

        this.offX = numberSetting("off_x", "Offhand X", "Horizontal offset for the offhand item (e.g. Totem or Shield).", -0.06, -1.0, 1.0, 0.02, "");
        this.offY = numberSetting("off_y", "Offhand Y", "Vertical offset for the offhand item.", -0.08, -1.0, 1.0, 0.02, "");
        this.offZ = numberSetting("off_z", "Offhand Z", "Depth offset for the offhand item.", -0.08, -1.0, 1.0, 0.02, "");
        this.offScale = numberSetting("off_scale", "Offhand Scale", "Uniform scale multiplier for the offhand item.", 0.86, 0.30, 1.50, 0.02, "x");

        this.swingSpeed = numberSetting("swing_speed", "Swing Speed", "Visual first-person swing animation speed multiplier.", 1.0, 0.25, 2.50, 0.05, "x");
        this.noEquipReset = boolSetting(
            "no_equip_reset",
            "No Equip Reset",
            "Prevent the item drop/re-equip bob animation when rapidly swapping or placing crystals.",
            true
        );
    }

    public boolean isActive() {
        CpucClient cpuc = CpucClient.getInstance();
        return cpuc != null && isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode());
    }

    public float getOffsetX(InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND ? mainX.getFloat() : offX.getFloat();
    }

    public float getOffsetY(InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND ? mainY.getFloat() : offY.getFloat();
    }

    public float getOffsetZ(InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND ? mainZ.getFloat() : offZ.getFloat();
    }

    public float getScale(InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND ? mainScale.getFloat() : offScale.getFloat();
    }

    public float getSwingSpeed() {
        return swingSpeed.getFloat();
    }

    public boolean isNoEquipReset() {
        return noEquipReset.get();
    }

    public NumberSetting mainX() {
        return mainX;
    }

    public NumberSetting mainY() {
        return mainY;
    }

    public NumberSetting mainZ() {
        return mainZ;
    }

    public NumberSetting mainScale() {
        return mainScale;
    }

    public NumberSetting offX() {
        return offX;
    }

    public NumberSetting offY() {
        return offY;
    }

    public NumberSetting offZ() {
        return offZ;
    }

    public NumberSetting offScale() {
        return offScale;
    }

    public NumberSetting swingSpeed() {
        return swingSpeed;
    }

    public BoolSetting noEquipReset() {
        return noEquipReset;
    }
}
