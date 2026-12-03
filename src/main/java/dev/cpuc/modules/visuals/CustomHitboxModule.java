package dev.cpuc.modules.visuals;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.ColorSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Customizable clean entity hitboxes with independent colors and toggles for
 * Players, End Crystals, Ender Pearls, Items, and other entities, plus optional
 * eye-height bands, look vectors, and line alpha/width controls.
 */
public final class CustomHitboxModule extends Module {
    private final BoolSetting requireF3B;
    private final BoolSetting hideLocalPlayer;

    private final BoolSetting showPlayers;
    private final ColorSetting playerColor;

    private final BoolSetting showCrystals;
    private final ColorSetting crystalColor;

    private final BoolSetting showPearls;
    private final ColorSetting pearlColor;

    private final BoolSetting showItems;
    private final ColorSetting itemColor;

    private final BoolSetting showOtherEntities;
    private final ColorSetting otherColor;

    private final BoolSetting showEyeHeight;
    private final ColorSetting eyeHeightColor;

    private final BoolSetting showLookVector;
    private final ColorSetting lookVectorColor;

    private final NumberSetting lineAlpha;
    private final NumberSetting lineWidth;

    public CustomHitboxModule() {
        super(
            "custom_hitbox",
            "Custom Hitboxes",
            "Clean customizable entity hitboxes with per-entity colors, eye-height band, look vector, and alpha.",
            Category.VISUALS,
            true
        );

        this.requireF3B = boolSetting(
            "require_f3b",
            "Only When F3+B Active",
            "Respect Minecraft's F3+B entity hitbox toggle instead of always drawing hitboxes.",
            true
        );
        this.hideLocalPlayer = boolSetting(
            "hide_local_player",
            "Hide Self Hitbox",
            "Skip drawing a hitbox around your own player model in third-person.",
            true
        );

        this.showPlayers = boolSetting("players", "Players", "Draw hitboxes for players.", true);
        this.playerColor = colorSetting("player_color", "Player Color", "Hitbox color for players.", 0xFF38BDF8, true);

        this.showCrystals = boolSetting("crystals", "End Crystals", "Draw hitboxes for End Crystals.", true);
        this.crystalColor = colorSetting("crystal_color", "Crystal Color", "Hitbox color for End Crystals.", 0xFFC084FC, false);

        this.showPearls = boolSetting("pearls", "Ender Pearls", "Draw hitboxes for thrown Ender Pearls.", true);
        this.pearlColor = colorSetting("pearl_color", "Pearl Color", "Hitbox color for Ender Pearls.", 0xFF34D399, false);

        this.showItems = boolSetting("items", "Dropped Items", "Draw hitboxes for dropped item entities.", true);
        this.itemColor = colorSetting("item_color", "Item Color", "Hitbox color for dropped items.", 0xFFFBBF24, false);

        this.showOtherEntities = boolSetting("other_entities", "Other Entities", "Draw hitboxes for mobs and other entities.", true);
        this.otherColor = colorSetting("other_color", "Other Color", "Hitbox color for other entities.", 0xFFE2E8F0, false);

        this.showEyeHeight = boolSetting("show_eye_height", "Eye Height Band", "Show horizontal eye-level hitbox band on living entities.", true);
        this.eyeHeightColor = colorSetting("eye_height_color", "Eye Band Color", "Color of the living entity eye-height band.", 0xFFF43F5E, false);

        this.showLookVector = boolSetting("show_look_vector", "Look Vector", "Show entity facing/view vector arrow.", true);
        this.lookVectorColor = colorSetting("look_vector_color", "Look Vector Color", "Color of the look vector arrow.", 0xFF60A5FA, false);

        this.lineAlpha = numberSetting(
            "line_alpha",
            "Line Alpha",
            "Master opacity applied to hitbox lines.",
            0.90, 0.10, 1.0, 0.05, ""
        );
        this.lineWidth = numberSetting(
            "line_width",
            "Line Width",
            "Hitbox stroke line width in pixels.",
            2.0, 1.0, 5.0, 0.25, "px"
        );
    }

    public boolean isRequireF3B() {
        return requireF3B.isEnabled();
    }

    public void emitCustomHitbox(Entity entity, float partialTick) {
        if (entity == null || entity.isInvisible()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (hideLocalPlayer.isEnabled() && mc != null && entity == mc.player) {
            return;
        }
        if (entity instanceof EndCrystal) {
            CrystalSmoothingModule smoothing = CrystalSmoothingModule.getActive();
            if (smoothing != null && smoothing.shouldHideCrystal(entity.getId())) {
                return;
            }
        }

        ColorSetting matchedColor = resolveCategoryColor(entity);
        if (matchedColor == null) {
            return;
        }

        CpucClient client = CpucClient.getInstance();
        Theme theme = client != null ? client.themeManager().getRenderedTheme() : null;
        float alpha = lineAlpha.getFloat();
        float width = lineWidth.getFloat();

        int boxColor = ColorMath.mulAlpha(matchedColor.resolveColor(theme), alpha);

        Vec3 entityPos = entity.position();
        Vec3 interpPos = entity.getPosition(partialTick);
        Vec3 delta = interpPos.subtract(entityPos);
        AABB box = entity.getBoundingBox().move(delta);

        Gizmos.cuboid(box, GizmoStyle.stroke(boxColor, width));

        if (showEyeHeight.isEnabled() && entity instanceof LivingEntity) {
            int eyeCol = ColorMath.mulAlpha(eyeHeightColor.resolveColor(theme), alpha);
            double eyeY = interpPos.y + entity.getEyeHeight();
            double halfW = entity.getBbWidth() * 0.5;
            AABB eyeBand = new AABB(
                interpPos.x - halfW, eyeY - 0.01, interpPos.z - halfW,
                interpPos.x + halfW, eyeY + 0.01, interpPos.z + halfW
            );
            Gizmos.cuboid(eyeBand, GizmoStyle.stroke(eyeCol, Math.max(1.0f, width * 0.85f)));
        }

        if (entity instanceof EnderDragon dragon) {
            for (EnderDragonPart part : dragon.getSubEntities()) {
                Vec3 partDelta = part.getPosition(partialTick).subtract(part.position());
                Gizmos.cuboid(part.getBoundingBox().move(partDelta), GizmoStyle.stroke(boxColor, width));
            }
        }

        if (showLookVector.isEnabled() && (entity instanceof LivingEntity || entity instanceof ThrownEnderpearl)) {
            int vecCol = ColorMath.mulAlpha(lookVectorColor.resolveColor(theme), alpha);
            Vec3 eyePos = interpPos.add(0.0, entity.getEyeHeight(), 0.0);
            Vec3 viewVec = entity.getViewVector(partialTick);
            Gizmos.arrow(eyePos, eyePos.add(viewVec.scale(2.0)), vecCol, Math.max(1.0f, width * 0.9f));
        }
    }

    private ColorSetting resolveCategoryColor(Entity entity) {
        if (entity instanceof Player) {
            return showPlayers.isEnabled() ? playerColor : null;
        }
        if (entity instanceof EndCrystal) {
            return showCrystals.isEnabled() ? crystalColor : null;
        }
        if (entity instanceof ThrownEnderpearl) {
            return showPearls.isEnabled() ? pearlColor : null;
        }
        if (entity instanceof ItemEntity) {
            return showItems.isEnabled() ? itemColor : null;
        }
        return showOtherEntities.isEnabled() ? otherColor : null;
    }

    public static CustomHitboxModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return null;
        }
        CustomHitboxModule module = client.moduleManager().getByClass(CustomHitboxModule.class).orElse(null);
        if (module == null || !module.isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return null;
        }
        return module;
    }
}
