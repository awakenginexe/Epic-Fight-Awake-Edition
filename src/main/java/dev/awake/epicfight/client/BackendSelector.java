// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import java.util.Arrays;

/**
 * Chooses between two eligible skinning backends from measured frame times.
 *
 * <p>The prior backend runs until the workload is large and steady. Then one calibration runs four blocks in the
 * order prior, alternative, alternative, prior, so a linear drift in frame time cancels out. The alternative is adopted
 * only if it is faster by a margin in both pairs and overall. The result is locked until the workload changes
 * by a large factor, and then only after a cool-down. One calibration costs at most {@code 4 * BLOCK} frames.
 * Not thread-safe: the render thread owns it.
 */
public final class BackendSelector {
    public enum Backend { CPU, COMPUTE, TRANSFORM_FEEDBACK }

    static final int MIN_DRAWS = 24;        // skinned draws per frame below which a difference cannot be told from noise
    static final int STEADY_FRAMES = 1200;  // steady workload frames before calibrating, so JIT warm-up and mesh loading settle
    static final int SKIP = 10;             // frames discarded after each switch
    static final int MEASURE = 60;          // frames measured per block
    static final int BLOCK = SKIP + MEASURE;
    static final int COOLDOWN_FRAMES = 6000;
    static final long HITCH_NANOS = 250_000_000L; // a frame this long (loading, pause) invalidates the block

    private enum State { WAITING, CALIBRATING, LOCKED }

    private final Backend prior;
    private final Backend alternative;
    private final boolean calibrate;
    private final double margin;
    private Backend current;
    private Backend settled;
    private State state;
    private String decision;

    private int steady;
    private int cooldown;
    private int block;
    private int inBlock;
    private final long[] samples = new long[MEASURE];
    private final double[] medians = new double[4];
    private double drawsAtDecision;
    private double smoothDraws;

    /** @param margin fraction by which the alternative must beat the prior, for example 0.05 */
    public BackendSelector(Backend prior, Backend alternative, double margin) {
        this.prior = prior;
        this.alternative = alternative;
        this.calibrate = prior != alternative;
        this.margin = margin;
        this.current = prior;
        this.settled = prior;
        this.state = calibrate ? State.WAITING : State.LOCKED;
        this.decision = calibrate ? "prior " + prior + " until the workload is steady" : "fixed " + prior;
    }

    public Backend current() { return current; }

    public String decision() { return decision; }

    boolean comparesBackends() { return calibrate; }

    public boolean calibrating() { return state == State.CALIBRATING; }

    /**
     * Call once per frame.
     *
     * @param frameNanos wall time of the frame that just ended
     * @param draws skinned draws requested during that frame
     * @param eligible true while the world renders without a screen, pause or loading overlay
     * @return a message when a calibration finishes or is abandoned, otherwise null
     */
    public String onFrame(long frameNanos, int draws, boolean eligible) {
        if (!calibrate) return null;
        smoothDraws = smoothDraws == 0 ? draws : smoothDraws * 0.95 + draws * 0.05;
        if (cooldown > 0) cooldown--;
        switch (state) {
            case WAITING -> {
                steady = eligible && draws >= MIN_DRAWS && frameNanos < HITCH_NANOS ? steady + 1 : 0;
                if (steady >= STEADY_FRAMES && cooldown == 0) start();
                return null;
            }
            case CALIBRATING -> {
                if (!eligible || draws < MIN_DRAWS / 2 || frameNanos >= HITCH_NANOS) return abandon();
                inBlock++;
                if (inBlock > SKIP) samples[inBlock - SKIP - 1] = frameNanos;
                if (inBlock < BLOCK) return null;
                medians[block] = median(samples);
                inBlock = 0;
                if (++block < 4) {
                    current = blockBackend(block);
                    return null;
                }
                return finish();
            }
            default -> {
                // Locked: look again only if the load changed by 2x and the cool-down is over.
                double ratio = smoothDraws / Math.max(1, drawsAtDecision);
                if (cooldown == 0 && eligible && (ratio >= 2 || ratio <= 0.5) && smoothDraws >= MIN_DRAWS) {
                    state = State.WAITING;
                    steady = 0;
                    decision = "re-measuring after a workload change";
                }
                return null;
            }
        }
    }

    private void start() {
        state = State.CALIBRATING;
        block = 0;
        inBlock = 0;
        current = blockBackend(0);
    }

    private Backend blockBackend(int index) {
        return index == 0 || index == 3 ? prior : alternative;
    }

    private String abandon() {
        current = settled;
        state = State.WAITING;
        steady = 0;
        cooldown = 600;
        decision = "calibration abandoned, using " + settled;
        return decision;
    }

    private String finish() {
        double p1 = medians[0], q1 = medians[1], q2 = medians[2], p2 = medians[3];
        double p = (p1 + p2) / 2, q = (q1 + q2) / 2;
        boolean faster = q <= p * (1 - margin) && q1 < p1 && q2 < p2;
        current = settled = faster ? alternative : prior;
        state = State.LOCKED;
        cooldown = COOLDOWN_FRAMES;
        drawsAtDecision = Math.max(1, smoothDraws);
        decision = String.format("%s: %s %.2f ms, %s %.2f ms per frame at about %.0f draws",
                current, prior, p * 1e-6, alternative, q * 1e-6, smoothDraws);
        return decision;
    }

    private static double median(long[] values) {
        long[] copy = Arrays.copyOf(values, values.length);
        Arrays.sort(copy);
        return (copy[copy.length / 2 - 1] + copy[copy.length / 2]) / 2.0;
    }
}
