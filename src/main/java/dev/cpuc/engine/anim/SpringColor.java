package dev.cpuc.engine.anim;

/**
 * 4-channel ARGB analytical spring smoother for buttery theme and state color transitions.
 */
public final class SpringColor {
    private final SpringFloat alpha;
    private final SpringFloat red;
    private final SpringFloat green;
    private final SpringFloat blue;

    public SpringColor(int initialArgb, float stiffness, float damping) {
        this.alpha = new SpringFloat((initialArgb >>> 24) & 0xFF, stiffness, damping);
        this.red = new SpringFloat((initialArgb >>> 16) & 0xFF, stiffness, damping);
        this.green = new SpringFloat((initialArgb >>> 8) & 0xFF, stiffness, damping);
        this.blue = new SpringFloat(initialArgb & 0xFF, stiffness, damping);
    }

    public static SpringColor create(SpringFloat.Preset preset, int initialArgb) {
        return new SpringColor(initialArgb, preset.stiffness, preset.damping);
    }

    public static SpringColor of(int initialArgb, float stiffness, float damping) {
        return new SpringColor(initialArgb, stiffness, damping);
    }

    public void setTarget(int argb) {
        alpha.setTarget((argb >>> 24) & 0xFF);
        red.setTarget((argb >>> 16) & 0xFF);
        green.setTarget((argb >>> 8) & 0xFF);
        blue.setTarget(argb & 0xFF);
    }

    public void snapTo(int argb) {
        alpha.snapTo((argb >>> 24) & 0xFF);
        red.snapTo((argb >>> 16) & 0xFF);
        green.snapTo((argb >>> 8) & 0xFF);
        blue.snapTo(argb & 0xFF);
    }

    public void setPreset(SpringFloat.Preset preset) {
        alpha.setPreset(preset);
        red.setPreset(preset);
        green.setPreset(preset);
        blue.setPreset(preset);
    }

    public int update(float dtSeconds) {
        alpha.update(dtSeconds);
        red.update(dtSeconds);
        green.update(dtSeconds);
        blue.update(dtSeconds);
        return getValue();
    }

    public int getValue() {
        int a = clampByte(alpha.getValue());
        int r = clampByte(red.getValue());
        int g = clampByte(green.getValue());
        int b = clampByte(blue.getValue());
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    public int getTarget() {
        int a = clampByte(alpha.getTarget());
        int r = clampByte(red.getTarget());
        int g = clampByte(green.getTarget());
        int b = clampByte(blue.getTarget());
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    public boolean isSettled() {
        return alpha.isSettled(0.5f)
                && red.isSettled(0.5f)
                && green.isSettled(0.5f)
                && blue.isSettled(0.5f);
    }

    private static int clampByte(float v) {
        if (!Float.isFinite(v)) {
            return 0;
        }
        int i = Math.round(v);
        return i < 0 ? 0 : (Math.min(i, 255));
    }
}
