package dev.cpuc.modules.visuals.ext;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.ModeSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;

/**
 * Customizes dropped item entity rendering with either realistic flat-resting + airborne-tumble
 * physics or crisp, non-bobbing 2D billboard sprites.
 */
public final class ItemPhysicsModule extends Module {

    public enum Mode {
        REALISTIC_FLAT,
        SPRITE_2D
    }

    private final ModeSetting<Mode> mode;
    private final NumberSetting tumbleSpeed;
    private final NumberSetting itemScale;

    public ItemPhysicsModule() {
        super(
            "item_physics",
            "Item Physics",
            "Dropped items lie flat on the ground and tumble in mid-air, or render as clean 2D billboard sprites.",
            Category.VISUALS,
            false
        );
        this.mode = modeSetting(
            "mode",
            "Physics Mode",
            "REALISTIC_FLAT lies flat on the ground with airborne tumble; SPRITE_2D renders crisp non-bobbing 2D sprites.",
            Mode.REALISTIC_FLAT
        );
        this.tumbleSpeed = numberSetting(
            "tumble_speed",
            "Tumble Speed",
            "Airborne spin speed multiplier in Realistic Flat mode.",
            1.0,
            0.25,
            2.50,
            0.05,
            "x"
        );
        this.itemScale = numberSetting(
            "item_scale",
            "Item Scale",
            "Scale multiplier for dropped item entities.",
            1.0,
            0.60,
            1.50,
            0.05,
            "x"
        );
    }

    public Mode getMode() {
        return mode.get();
    }

    public float getTumbleSpeed() {
        return tumbleSpeed.getFloat();
    }

    public float getItemScale() {
        return itemScale.getFloat();
    }

    public static ItemPhysicsModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null) {
            return null;
        }
        ItemPhysicsModule module = client.moduleManager().getByClass(ItemPhysicsModule.class).orElse(null);
        return (module != null && client.moduleManager().isEffectivelyEnabled(module)) ? module : null;
    }
}
