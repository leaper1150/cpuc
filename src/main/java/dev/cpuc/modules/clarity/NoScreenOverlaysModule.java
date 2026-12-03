package dev.cpuc.modules.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;

/**
 * Strips distracting full-screen overlays with individual per-overlay controls:
 * vignette (low HP / world border), Nether portal overlay, portal/nausea camera wobble,
 * carved pumpkin overlay, and powder-snow frost overlay.
 */
public final class NoScreenOverlaysModule extends Module {
    private final BoolSetting removeVignette;
    private final BoolSetting removePortalOverlay;
    private final BoolSetting removePortalWobble;
    private final BoolSetting removePumpkinBlur;
    private final BoolSetting removePowderSnowFrost;

    public NoScreenOverlaysModule() {
        super(
            "no_screen_overlays",
            "No Screen Overlays",
            "Removes vignette, Nether portal overlay and wobble, pumpkin blur, and powder-snow frost with per-overlay toggles.",
            Category.CLARITY,
            true
        );

        this.removeVignette = boolSetting(
            "remove_vignette",
            "Remove Vignette",
            "Hide dark edge darkening and red world-border / low-HP vignette.",
            true
        );
        this.removePortalOverlay = boolSetting(
            "remove_portal_overlay",
            "Remove Portal Overlay",
            "Hide the translucent purple Nether portal screen overlay.",
            true
        );
        this.removePortalWobble = boolSetting(
            "remove_portal_wobble",
            "Remove Portal Wobble",
            "Disable Nether portal and nausea spinning camera distortion.",
            true
        );
        this.removePumpkinBlur = boolSetting(
            "remove_pumpkin_blur",
            "Remove Pumpkin Blur",
            "Hide carved pumpkin and equippable headgear camera overlays.",
            true
        );
        this.removePowderSnowFrost = boolSetting(
            "remove_powder_snow_frost",
            "Remove Powder Snow Frost",
            "Hide freezing frost edge overlay when standing in powder snow.",
            true
        );
    }

    public boolean shouldRemoveVignette() {
        return removeVignette.isEnabled();
    }

    public boolean shouldRemovePortalOverlay() {
        return removePortalOverlay.isEnabled();
    }

    public boolean shouldRemovePortalWobble() {
        return removePortalWobble.isEnabled();
    }

    public boolean shouldRemovePumpkinBlur() {
        return removePumpkinBlur.isEnabled();
    }

    public boolean shouldRemovePowderSnowFrost() {
        return removePowderSnowFrost.isEnabled();
    }

    public static NoScreenOverlaysModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return null;
        }
        NoScreenOverlaysModule module = client.moduleManager().getByClass(NoScreenOverlaysModule.class).orElse(null);
        if (module == null || !module.isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return null;
        }
        return module;
    }
}
