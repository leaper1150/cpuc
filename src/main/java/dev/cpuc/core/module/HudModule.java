package dev.cpuc.core.module;

import dev.cpuc.core.theme.ColorMath;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Base class for all draggable/scalable HUD widgets with normalized screen anchors
 * and Magnetic Snap Corner Merging edge state.
 */
public abstract class HudModule extends Module {
    public static final float MIN_SCALE = 0.5f;
    public static final float MAX_SCALE = 2.5f;

    private final float defaultAnchorX;
    private final float defaultAnchorY;
    private final float defaultOffsetX;
    private final float defaultOffsetY;
    private final float defaultScale;

    private float anchorX;
    private float anchorY;
    private float offsetX;
    private float offsetY;
    private float scale;
    private float width;
    private float height;

    // Docked edge flags for Magnetic Snap Corner Merging
    private boolean dockedTop;
    private boolean dockedRight;
    private boolean dockedBottom;
    private boolean dockedLeft;

    protected HudModule(
        String id,
        String name,
        String description,
        boolean defaultEnabled,
        float defaultAnchorX,
        float defaultAnchorY,
        float defaultOffsetX,
        float defaultOffsetY,
        float defaultWidth,
        float defaultHeight
    ) {
        this(
            id,
            name,
            description,
            Category.HUD,
            defaultEnabled,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            defaultAnchorX,
            defaultAnchorY,
            defaultOffsetX,
            defaultOffsetY,
            1.0f,
            defaultWidth,
            defaultHeight
        );
    }

    protected HudModule(
        String id,
        String name,
        String description,
        Category category,
        boolean defaultEnabled,
        boolean serverSensitive,
        String serverSensitiveWarning,
        int defaultKeybind,
        BindMode defaultBindMode,
        float defaultAnchorX,
        float defaultAnchorY,
        float defaultOffsetX,
        float defaultOffsetY,
        float defaultScale,
        float defaultWidth,
        float defaultHeight
    ) {
        super(id, name, description, category, defaultEnabled, serverSensitive, serverSensitiveWarning, defaultKeybind, defaultBindMode);
        this.defaultAnchorX = ColorMath.clamp(defaultAnchorX, 0.0f, 1.0f);
        this.defaultAnchorY = ColorMath.clamp(defaultAnchorY, 0.0f, 1.0f);
        this.defaultOffsetX = defaultOffsetX;
        this.defaultOffsetY = defaultOffsetY;
        this.defaultScale = ColorMath.clamp(defaultScale, MIN_SCALE, MAX_SCALE);

        this.anchorX = this.defaultAnchorX;
        this.anchorY = this.defaultAnchorY;
        this.offsetX = this.defaultOffsetX;
        this.offsetY = this.defaultOffsetY;
        this.scale = this.defaultScale;
        this.width = Math.max(1.0f, defaultWidth);
        this.height = Math.max(1.0f, defaultHeight);
    }

    /**
     * Renders this HUD module. When {@code previewMode} is true (inside the HUD Editor),
     * the module should render realistic sample data even if live combat state is idle.
     */
    public abstract void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode);

    public float getAnchorX() {
        return anchorX;
    }

    public void setAnchorX(float anchorX) {
        this.anchorX = ColorMath.clamp(anchorX, 0.0f, 1.0f);
    }

    public float getAnchorY() {
        return anchorY;
    }

    public void setAnchorY(float anchorY) {
        this.anchorY = ColorMath.clamp(anchorY, 0.0f, 1.0f);
    }

    public float getOffsetX() {
        return offsetX;
    }

    public void setOffsetX(float offsetX) {
        this.offsetX = offsetX;
    }

    public float getOffsetY() {
        return offsetY;
    }

    public void setOffsetY(float offsetY) {
        this.offsetY = offsetY;
    }

    public float getScale() {
        return scale;
    }

    public void setScale(float scale) {
        this.scale = ColorMath.clamp(scale, MIN_SCALE, MAX_SCALE);
    }

    public float getWidth() {
        return width;
    }

    public float getHeight() {
        return height;
    }

    public void setSize(float width, float height) {
        this.width = Math.max(1.0f, width);
        this.height = Math.max(1.0f, height);
    }

    public float getScaledWidth() {
        return width * scale;
    }

    public float getScaledHeight() {
        return height * scale;
    }

    public float getDefaultAnchorX() {
        return defaultAnchorX;
    }

    public float getDefaultAnchorY() {
        return defaultAnchorY;
    }

    public float getDefaultOffsetX() {
        return defaultOffsetX;
    }

    public float getDefaultOffsetY() {
        return defaultOffsetY;
    }

    public float getDefaultScale() {
        return defaultScale;
    }

    public float resolveScreenX(int screenW) {
        float availW = Math.max(0.0f, screenW - getScaledWidth());
        return ColorMath.clamp(anchorX * availW + offsetX, 0.0f, availW);
    }

    public float resolveScreenY(int screenH) {
        float availH = Math.max(0.0f, screenH - getScaledHeight());
        return ColorMath.clamp(anchorY * availH + offsetY, 0.0f, availH);
    }

    /**
     * Updates normalized anchor + pixel offset from an absolute screen-space coordinate,
     * selecting the nearest cardinal/center anchor (0.0, 0.5, or 1.0) so resizing the game
     * window keeps widgets pinned to their intended screen quadrant.
     */
    public void setPositionFromScreen(float screenX, float screenY, int screenW, int screenH) {
        float[] clamped = HudSnapEngine.clampToScreen(screenX, screenY, getScaledWidth(), getScaledHeight(), screenW, screenH);
        float availW = Math.max(0.0f, screenW - getScaledWidth());
        float availH = Math.max(0.0f, screenH - getScaledHeight());

        float normX = availW > 0.001f ? clamped[0] / availW : 0.0f;
        float normY = availH > 0.001f ? clamped[1] / availH : 0.0f;

        this.anchorX = quantizeAnchor(normX);
        this.anchorY = quantizeAnchor(normY);
        this.offsetX = clamped[0] - this.anchorX * availW;
        this.offsetY = clamped[1] - this.anchorY * availH;
    }

    private static float quantizeAnchor(float norm) {
        if (norm < 0.33f) {
            return 0.0f;
        }
        if (norm > 0.67f) {
            return 1.0f;
        }
        return 0.5f;
    }

    public HudSnapEngine.HudRect toHudRect(int screenW, int screenH) {
        return new HudSnapEngine.HudRect(
            getId(),
            resolveScreenX(screenW),
            resolveScreenY(screenH),
            getScaledWidth(),
            getScaledHeight()
        );
    }

    public boolean isDockedTop() {
        return dockedTop;
    }

    public boolean isDockedRight() {
        return dockedRight;
    }

    public boolean isDockedBottom() {
        return dockedBottom;
    }

    public boolean isDockedLeft() {
        return dockedLeft;
    }

    public void setDockedEdges(boolean top, boolean right, boolean bottom, boolean left) {
        this.dockedTop = top;
        this.dockedRight = right;
        this.dockedBottom = bottom;
        this.dockedLeft = left;
    }

    public void setDockState(HudSnapEngine.DockState state) {
        HudSnapEngine.DockState safe = state == null ? HudSnapEngine.DockState.NONE : state;
        setDockedEdges(safe.dockedTop(), safe.dockedRight(), safe.dockedBottom(), safe.dockedLeft());
    }

    public HudSnapEngine.DockState getDockState() {
        return new HudSnapEngine.DockState(dockedTop, dockedRight, dockedBottom, dockedLeft);
    }

    public float[] resolveCornerRadii(float baseRadius) {
        return getDockState().resolveCornerRadii(baseRadius);
    }

    public void resetPosition() {
        this.anchorX = defaultAnchorX;
        this.anchorY = defaultAnchorY;
        this.offsetX = defaultOffsetX;
        this.offsetY = defaultOffsetY;
        this.scale = defaultScale;
        setDockState(HudSnapEngine.DockState.NONE);
    }

    @Override
    public void resetToDefaults() {
        super.resetToDefaults();
        resetPosition();
    }
}
