package dev.cpuc.modules.visuals.ext;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;

/**
 * Provides independent opacity sliders for cast Fishing Bobbers, Arrows, and Thrown Projectiles
 * (Ender Pearls, Splash Potions, Snowballs, Eggs, XP Bottles) to keep Crystal PvP aim uncluttered.
 */
public final class ProjectileOpacityModule extends Module {

    private final NumberSetting bobberOpacity;
    private final NumberSetting arrowOpacity;
    private final NumberSetting projectileOpacity;
    private final BoolSetting affectFishingLine;

    public ProjectileOpacityModule() {
        super(
            "projectile_opacity",
            "Projectile Opacity",
            "Independently adjusts opacity of fishing bobbers, arrows, and ender pearls/projectiles for clean aim.",
            Category.CLARITY,
            true
        );
        this.bobberOpacity = numberSetting(
            "bobber_opacity",
            "Bobber Opacity",
            "Opacity of cast fishing rod bobbers.",
            0.65,
            0.10,
            1.00,
            0.05,
            ""
        );
        this.arrowOpacity = numberSetting(
            "arrow_opacity",
            "Arrow Opacity",
            "Opacity of fired and lodged arrows (normal, tipped, and spectral).",
            0.85,
            0.10,
            1.00,
            0.05,
            ""
        );
        this.projectileOpacity = numberSetting(
            "projectile_opacity",
            "Pearl & Projectile Opacity",
            "Opacity of thrown ender pearls, splash potions, snowballs, eggs, and XP bottles.",
            0.90,
            0.10,
            1.00,
            0.05,
            ""
        );
        this.affectFishingLine = boolSetting(
            "affect_fishing_line",
            "Fade Fishing Line",
            "Also apply Bobber Opacity to the cast fishing line.",
            true
        );
    }

    public float getBobberOpacity() {
        return clampOpacity(bobberOpacity.getFloat());
    }

    public float getArrowOpacity() {
        return clampOpacity(arrowOpacity.getFloat());
    }

    public float getProjectileOpacity() {
        return clampOpacity(projectileOpacity.getFloat());
    }

    public boolean isAffectFishingLine() {
        return affectFishingLine.get();
    }

    private static float clampOpacity(float v) {
        return Math.max(0.10f, Math.min(1.00f, v));
    }

    public static ProjectileOpacityModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null) {
            return null;
        }
        ProjectileOpacityModule module = client.moduleManager().getByClass(ProjectileOpacityModule.class).orElse(null);
        return (module != null && client.moduleManager().isEffectivelyEnabled(module)) ? module : null;
    }
}
