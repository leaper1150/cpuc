package dev.cpuc.engine.anim;

/**
 * Analytical damped harmonic oscillator (second-order spring) for smooth,
 * frame-rate independent UI animation across 30/60/144/240+ FPS.
 * <p>
 * Solves {@code x'' + damping * x' + stiffness * (x - target) = 0} in closed form
 * for underdamped, critically damped, and overdamped regimes. Delta time is clamped
 * to {@code [0.0, 0.05]} seconds to guarantee stability during frame hitches.
 */
public final class SpringFloat {
    public static final float MAX_DT = 0.05f;
    private static final float DEFAULT_SETTLE_EPSILON = 1.0e-3f;

    public enum Preset {
        /** Fast, crisp response with minimal overshoot for toggles, clicks, hovers. */
        SNAPPY(420.0f, 36.0f),
        /** Critically damped silky glide for panels, drawers, and HUD snapping. */
        SMOOTH(220.0f, 29.6648f),
        /** Playful, tactile bounce with controlled overshoot for pop-ins & badges. */
        BOUNCY(300.0f, 18.0f),
        /** Calm, unhurried reveal for ambient overlays and modal backdrops. */
        GENTLE(120.0f, 22.0f);

        public final float stiffness;
        public final float damping;

        Preset(float stiffness, float damping) {
            this.stiffness = stiffness;
            this.damping = damping;
        }
    }

    private float value;
    private float target;
    private float velocity;
    private float stiffness;
    private float damping;

    public SpringFloat(float initialValue, float stiffness, float damping) {
        float safeInit = Float.isFinite(initialValue) ? initialValue : 0.0f;
        this.value = safeInit;
        this.target = safeInit;
        this.velocity = 0.0f;
        setParams(stiffness, damping);
    }

    public static SpringFloat create(Preset preset, float initialValue) {
        return new SpringFloat(initialValue, preset.stiffness, preset.damping);
    }

    public static SpringFloat of(float initialValue, float stiffness, float damping) {
        return new SpringFloat(initialValue, stiffness, damping);
    }

    public void setParams(float stiffness, float damping) {
        this.stiffness = Float.isFinite(stiffness) ? Math.max(0.01f, stiffness) : Preset.SMOOTH.stiffness;
        this.damping = Float.isFinite(damping) ? Math.max(0.01f, damping) : Preset.SMOOTH.damping;
    }

    public void setPreset(Preset preset) {
        this.stiffness = preset.stiffness;
        this.damping = preset.damping;
    }

    public void setTarget(float target) {
        if (Float.isFinite(target)) {
            this.target = target;
        }
    }

    public void snapTo(float value) {
        float safe = Float.isFinite(value) ? value : 0.0f;
        this.value = safe;
        this.target = safe;
        this.velocity = 0.0f;
    }

    public void setValueImmediate(float value) {
        if (Float.isFinite(value)) {
            this.value = value;
        }
    }

    public void impulse(float deltaVelocity) {
        if (Float.isFinite(deltaVelocity)) {
            this.velocity += deltaVelocity;
        }
    }

    /**
     * Advances the spring analytically by {@code dtSeconds} (clamped to {@code [0, 0.05]}).
     *
     * @return the updated spring value
     */
    public float update(float dtSeconds) {
        if (!Float.isFinite(dtSeconds) || dtSeconds <= 0.0f) {
            return this.value;
        }
        double dt = Math.min(dtSeconds, MAX_DT);

        double x0 = (double) this.value - (double) this.target;
        double v0 = this.velocity;

        if (Math.abs(x0) < 1.0e-7 && Math.abs(v0) < 1.0e-7) {
            this.value = this.target;
            this.velocity = 0.0f;
            return this.value;
        }

        double k = this.stiffness;
        double c = this.damping;
        double omega0 = Math.sqrt(k);
        double zeta = c / (2.0 * omega0);

        double xNew;
        double vNew;

        if (zeta < 1.0 - 1.0e-4) {
            // Underdamped
            double omegaD = omega0 * Math.sqrt(1.0 - zeta * zeta);
            double decay = Math.exp(-zeta * omega0 * dt);
            double cos = Math.cos(omegaD * dt);
            double sin = Math.sin(omegaD * dt);
            double a = x0;
            double b = (v0 + zeta * omega0 * x0) / omegaD;

            xNew = decay * (a * cos + b * sin);
            vNew = decay * ((b * omegaD - a * zeta * omega0) * cos - (a * omegaD + b * zeta * omega0) * sin);
        } else if (zeta > 1.0 + 1.0e-4) {
            // Overdamped
            double root = omega0 * Math.sqrt(zeta * zeta - 1.0);
            double r1 = -omega0 * zeta + root;
            double r2 = -omega0 * zeta - root;
            double c1 = (v0 - r2 * x0) / (r1 - r2);
            double c2 = x0 - c1;
            double e1 = Math.exp(r1 * dt);
            double e2 = Math.exp(r2 * dt);

            xNew = c1 * e1 + c2 * e2;
            vNew = c1 * r1 * e1 + c2 * r2 * e2;
        } else {
            // Critically damped
            double decay = Math.exp(-omega0 * dt);
            double c1 = x0;
            double c2 = v0 + omega0 * x0;

            xNew = decay * (c1 + c2 * dt);
            vNew = decay * (c2 - omega0 * (c1 + c2 * dt));
        }

        double nextVal = (double) this.target + xNew;
        if (!Double.isFinite(nextVal) || !Double.isFinite(vNew)) {
            this.value = this.target;
            this.velocity = 0.0f;
            return this.value;
        }

        this.value = (float) nextVal;
        this.velocity = (float) vNew;
        return this.value;
    }

    public float getValue() {
        return value;
    }

    public float getTarget() {
        return target;
    }

    public float getVelocity() {
        return velocity;
    }

    public float getStiffness() {
        return stiffness;
    }

    public float getDamping() {
        return damping;
    }

    public boolean isSettled() {
        return isSettled(DEFAULT_SETTLE_EPSILON);
    }

    public boolean isSettled(float epsilon) {
        return Math.abs(value - target) <= epsilon && Math.abs(velocity) <= epsilon * 10.0f;
    }
}
