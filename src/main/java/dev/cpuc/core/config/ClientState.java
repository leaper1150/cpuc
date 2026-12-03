package dev.cpuc.core.config;

import java.util.Objects;

/**
 * Persistent top-level client preferences stored in {@code <configDir>/state.json}.
 */
public final class ClientState {
    public static final String DEFAULT_PROFILE = "default";

    private String activeProfile = DEFAULT_PROFILE;
    private boolean competitiveSafeMode = false;
    private boolean customTitleScreen = true;
    private boolean tactileUiSounds = true;
    private boolean borderlessFullscreen = false;

    public ClientState() {
    }

    public ClientState(
        String activeProfile,
        boolean competitiveSafeMode,
        boolean customTitleScreen,
        boolean tactileUiSounds,
        boolean borderlessFullscreen
    ) {
        this.activeProfile = (activeProfile == null || activeProfile.isBlank()) ? DEFAULT_PROFILE : activeProfile.trim();
        this.competitiveSafeMode = competitiveSafeMode;
        this.customTitleScreen = customTitleScreen;
        this.tactileUiSounds = tactileUiSounds;
        this.borderlessFullscreen = borderlessFullscreen;
    }

    public String getActiveProfile() {
        return activeProfile;
    }

    public void setActiveProfile(String activeProfile) {
        if (activeProfile == null || activeProfile.isBlank()) {
            throw new IllegalArgumentException("Active profile name must not be blank");
        }
        this.activeProfile = activeProfile.trim();
    }

    public boolean isCompetitiveSafeMode() {
        return competitiveSafeMode;
    }

    public void setCompetitiveSafeMode(boolean competitiveSafeMode) {
        this.competitiveSafeMode = competitiveSafeMode;
    }

    public boolean isCustomTitleScreen() {
        return customTitleScreen;
    }

    public void setCustomTitleScreen(boolean customTitleScreen) {
        this.customTitleScreen = customTitleScreen;
    }

    public boolean isTactileUiSounds() {
        return tactileUiSounds;
    }

    public void setTactileUiSounds(boolean tactileUiSounds) {
        this.tactileUiSounds = tactileUiSounds;
    }

    public boolean isBorderlessFullscreen() {
        return borderlessFullscreen;
    }

    public void setBorderlessFullscreen(boolean borderlessFullscreen) {
        this.borderlessFullscreen = borderlessFullscreen;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ClientState that)) return false;
        return competitiveSafeMode == that.competitiveSafeMode
            && customTitleScreen == that.customTitleScreen
            && tactileUiSounds == that.tactileUiSounds
            && borderlessFullscreen == that.borderlessFullscreen
            && Objects.equals(activeProfile, that.activeProfile);
    }

    @Override
    public int hashCode() {
        return Objects.hash(activeProfile, competitiveSafeMode, customTitleScreen, tactileUiSounds, borderlessFullscreen);
    }
}
