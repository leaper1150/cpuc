package dev.cpuc.core.module;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Central registry for all CPUC modules, supporting type/id/category lookups,
 * live search filtering, HUD module enumeration, and Competitive Safe Mode enforcement.
 */
public final class ModuleManager {
    private final Map<String, Module> byId = new LinkedHashMap<>();
    private final Map<Class<?>, Module> byClass = new LinkedHashMap<>();
    private final List<Module> ordered = new ArrayList<>();
    private boolean competitiveSafeMode;

    public <M extends Module> M register(M module) {
        Objects.requireNonNull(module, "module");
        String key = module.getId().toLowerCase(Locale.ROOT);
        if (byId.containsKey(key)) {
            throw new IllegalArgumentException("Duplicate module id: " + module.getId());
        }
        byId.put(key, module);
        byClass.put(module.getClass(), module);
        ordered.add(module);
        return module;
    }

    public Optional<Module> getById(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(byId.get(id.trim().toLowerCase(Locale.ROOT)));
    }

    @SuppressWarnings("unchecked")
    public <M extends Module> Optional<M> getByClass(Class<M> type) {
        Objects.requireNonNull(type, "type");
        Module direct = byClass.get(type);
        if (direct != null) {
            return Optional.of((M) direct);
        }
        for (Module module : ordered) {
            if (type.isInstance(module)) {
                return Optional.of(type.cast(module));
            }
        }
        return Optional.empty();
    }

    public <M extends Module> M require(Class<M> type) {
        return getByClass(type).orElseThrow(() -> new IllegalStateException("Module not registered: " + type.getName()));
    }

    public List<Module> getAll() {
        return Collections.unmodifiableList(ordered);
    }

    public List<Module> getByCategory(Category category) {
        Objects.requireNonNull(category, "category");
        List<Module> result = new ArrayList<>();
        for (Module module : ordered) {
            if (module.getCategory() == category) {
                result.add(module);
            }
        }
        return Collections.unmodifiableList(result);
    }

    public List<HudModule> getHudModules() {
        List<HudModule> result = new ArrayList<>();
        for (Module module : ordered) {
            if (module instanceof HudModule hud) {
                result.add(hud);
            }
        }
        return Collections.unmodifiableList(result);
    }

    public List<Module> search(String query) {
        if (query == null || query.isBlank()) {
            return getAll();
        }
        String needle = query.trim().toLowerCase(Locale.ROOT);
        List<Module> matches = new ArrayList<>();
        for (Module module : ordered) {
            if (matchesQuery(module, needle)) {
                matches.add(module);
            }
        }
        return Collections.unmodifiableList(matches);
    }

    public List<Module> search(Category category, String query) {
        if (category == null) {
            return search(query);
        }
        String needle = (query == null) ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<Module> matches = new ArrayList<>();
        for (Module module : ordered) {
            if (module.getCategory() == category && (needle.isEmpty() || matchesQuery(module, needle))) {
                matches.add(module);
            }
        }
        return Collections.unmodifiableList(matches);
    }

    private static boolean matchesQuery(Module module, String needle) {
        if (module.getName().toLowerCase(Locale.ROOT).contains(needle)
            || module.getId().toLowerCase(Locale.ROOT).contains(needle)
            || module.getDescription().toLowerCase(Locale.ROOT).contains(needle)
            || module.getCategory().displayName().toLowerCase(Locale.ROOT).contains(needle)) {
            return true;
        }
        for (Setting<?> setting : module.getSettings()) {
            if (setting.getName().toLowerCase(Locale.ROOT).contains(needle)
                || setting.getId().toLowerCase(Locale.ROOT).contains(needle)) {
                return true;
            }
        }
        return false;
    }

    public boolean isCompetitiveSafeMode() {
        return competitiveSafeMode;
    }

    public void setCompetitiveSafeMode(boolean competitiveSafeMode) {
        this.competitiveSafeMode = competitiveSafeMode;
    }

    public boolean isEffectivelyEnabled(Module module) {
        return module != null && module.isEffectivelyEnabled(competitiveSafeMode);
    }

    public boolean isEffectivelyEnabled(Class<? extends Module> type) {
        return getByClass(type).map(this::isEffectivelyEnabled).orElse(false);
    }

    public List<Module> getEnabledModules() {
        List<Module> result = new ArrayList<>();
        for (Module module : ordered) {
            if (module.isEnabled()) {
                result.add(module);
            }
        }
        return Collections.unmodifiableList(result);
    }

    public List<Module> getEffectivelyEnabledModules() {
        List<Module> result = new ArrayList<>();
        for (Module module : ordered) {
            if (module.isEffectivelyEnabled(competitiveSafeMode)) {
                result.add(module);
            }
        }
        return Collections.unmodifiableList(result);
    }
}
