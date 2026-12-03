package dev.cpuc.modules.visuals.ext;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;

/**
 * Optional 1.7 / Legacy PvP visual aesthetics:
 * <ul>
 *   <li>Classic sword block-hit tilt animation when blocking with an offhand shield or sword</li>
 *   <li>Old-school red hurt damage tint applied to worn armor pieces</li>
 * </ul>
 */
public final class LegacyVisualsModule extends Module {

    private final BoolSetting swordBlockHit;
    private final NumberSetting blockTiltStrength;
    private final BoolSetting hideOffhandShieldWhileBlocking;
    private final BoolSetting armorDamageTint;

    public LegacyVisualsModule() {
        super(
            "legacy_visuals",
            "Legacy Visuals",
            "Optional 1.7 PvP aesthetics: classic sword block-hit tilt animation and old-school armor damage red tint.",
            Category.ANIMATIONS,
            false
        );
        this.swordBlockHit = boolSetting(
            "sword_block_hit",
            "1.7 Sword Block-Hit",
            "Tilts your mainhand sword into the classic 1.7 block-hit pose while blocking with an offhand shield or sword.",
            true
        );
        this.blockTiltStrength = numberSetting(
            "block_tilt_strength",
            "Block Tilt Strength",
            "Intensity multiplier for the 1.7 sword block-hit tilt and swing dip.",
            1.0,
            0.50,
            1.50,
            0.05,
            "x"
        );
        this.hideOffhandShieldWhileBlocking = boolSetting(
            "tuck_offhand_shield",
            "Tuck Offhand Shield",
            "Lowers the offhand shield while performing the 1.7 mainhand sword block pose.",
            false
        );
        this.armorDamageTint = boolSetting(
            "armor_damage_tint",
            "1.7 Armor Damage Tint",
            "Applies the red damage overlay flash to worn armor models when entities take damage.",
            true
        );
    }

    public boolean isSwordBlockHit() {
        return swordBlockHit.get();
    }

    public float getBlockTiltStrength() {
        return blockTiltStrength.getFloat();
    }

    public boolean isHideOffhandShieldWhileBlocking() {
        return hideOffhandShieldWhileBlocking.get();
    }

    public boolean isArmorDamageTint() {
        return armorDamageTint.get();
    }

    public static LegacyVisualsModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null) {
            return null;
        }
        LegacyVisualsModule module = client.moduleManager().getByClass(LegacyVisualsModule.class).orElse(null);
        return (module != null && client.moduleManager().isEffectivelyEnabled(module)) ? module : null;
    }

    public static boolean isArmorDamageTintActive() {
        LegacyVisualsModule module = getActive();
        return module != null && module.isArmorDamageTint();
    }
}
