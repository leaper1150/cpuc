package dev.cpuc.modules.visuals;

import dev.cpuc.CpucClient;
import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;

/**
 * Marlow-style client-side visual End Crystal disappearance smoothing when attacked on high ping.
 * Purely visual (zero packet modification), tagged server-sensitive, and defaults OFF.
 */
public final class CrystalSmoothingModule extends Module {
    public static final String SERVER_WARNING =
        "Client-side crystal removal smoothing may be restricted on some strict servers.";

    private final NumberSetting timeoutMs;
    private final NumberSetting fadeOutMs;
    private final BoolSetting respectWeakness;

    private final Map<Integer, Long> attackedCrystals = new ConcurrentHashMap<>();

    public CrystalSmoothingModule() {
        super(
            "crystal_smoothing",
            "Crystal Smoothing",
            "Smoothly hides End Crystals visually the moment you punch them on high ping until the server confirms removal.",
            Category.COMBAT,
            false,
            true,
            SERVER_WARNING,
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE
        );

        this.timeoutMs = numberSetting(
            "timeout_ms",
            "Restore Timeout",
            "Maximum time to keep an attacked crystal hidden before restoring it if the server did not break it.",
            250.0, 50.0, 500.0, 10.0, "ms"
        );
        this.fadeOutMs = numberSetting(
            "fade_out_ms",
            "Shrink Fade",
            "Optional ultra-fast shrink animation duration before hiding (0 ms = instant disappearance).",
            0.0, 0.0, 120.0, 10.0, "ms"
        );
        this.respectWeakness = boolSetting(
            "respect_weakness",
            "Respect Weakness",
            "Avoid smoothing when attacking with bare hands/non-weapons while affected by Weakness.",
            true
        );
    }

    public void bindEvents(EventBus bus) {
        bus.subscribe(ClientTickEvent.class, event -> {
            if (!event.inWorld()) {
                attackedCrystals.clear();
                return;
            }
            pruneExpired();
        });
    }

    @Override
    public void onDisable() {
        attackedCrystals.clear();
    }

    public void onCrystalAttacked(Player attacker, Entity target) {
        if (!(target instanceof EndCrystal) || attacker == null || attacker.isSpectator()) {
            return;
        }
        CpucClient client = CpucClient.getInstance();
        if (client == null || !isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return;
        }
        if (respectWeakness.isEnabled() && isWeaknessBlocked(attacker)) {
            return;
        }
        attackedCrystals.put(target.getId(), System.currentTimeMillis());
    }

    public void onEntityRemoved(int entityId) {
        attackedCrystals.remove(entityId);
    }

    /**
     * Returns true if the given crystal should be completely hidden from rendering right now.
     */
    public boolean shouldHideCrystal(int entityId) {
        CpucClient client = CpucClient.getInstance();
        if (client == null || !isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return false;
        }
        Long attackedAt = attackedCrystals.get(entityId);
        if (attackedAt == null) {
            return false;
        }
        long elapsed = System.currentTimeMillis() - attackedAt;
        long timeout = Math.round(timeoutMs.getDouble());
        if (elapsed < 0L || elapsed >= timeout) {
            attackedCrystals.remove(entityId);
            return false;
        }
        long fade = Math.round(fadeOutMs.getDouble());
        return fade <= 0L || elapsed >= fade;
    }

    /**
     * Returns a scale multiplier in (0, 1] during the optional shrink-out transition.
     */
    public float getFadeScale(int entityId) {
        CpucClient client = CpucClient.getInstance();
        if (client == null || !isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return 1.0f;
        }
        Long attackedAt = attackedCrystals.get(entityId);
        if (attackedAt == null) {
            return 1.0f;
        }
        long elapsed = System.currentTimeMillis() - attackedAt;
        long fade = Math.round(fadeOutMs.getDouble());
        if (fade <= 0L || elapsed >= fade) {
            return 0.0f;
        }
        float progress = ColorMath.clamp((float) elapsed / (float) fade, 0.0f, 1.0f);
        return Math.max(0.01f, 1.0f - progress * progress);
    }

    private void pruneExpired() {
        if (attackedCrystals.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        long timeout = Math.round(timeoutMs.getDouble());
        attackedCrystals.entrySet().removeIf(entry -> (now - entry.getValue()) >= timeout);
    }

    private static boolean isWeaknessBlocked(Player player) {
        if (!player.hasEffect(MobEffects.WEAKNESS)) {
            return false;
        }
        ItemStack held = player.getMainHandItem();
        if (held.isEmpty()) {
            return true;
        }
        ItemAttributeModifiers modifiers = held.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        for (ItemAttributeModifiers.Entry entry : modifiers.modifiers()) {
            if (entry.attribute().equals(Attributes.ATTACK_DAMAGE) && entry.modifier().amount() > 0.0) {
                return false;
            }
        }
        return true;
    }

    public static CrystalSmoothingModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return null;
        }
        CrystalSmoothingModule module = client.moduleManager().getByClass(CrystalSmoothingModule.class).orElse(null);
        if (module == null || !module.isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return null;
        }
        return module;
    }
}
