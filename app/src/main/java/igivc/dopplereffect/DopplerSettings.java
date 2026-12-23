package igivc.dopplereffect;

/** Immutable sampling parameters and Doppler model for one measurement. */
final class DopplerSettings {
    static final double DEFAULT_FREQUENCY = 18_000;
    static final double DEFAULT_SOUND_SPEED = 343;
    static final int DEFAULT_SAMPLE_RATE = 44_100;
    static final int DEFAULT_FFT_SIZE = 8_192;
    static final int MAX_FFT_SIZE = 262_144;

    final double soundSpeed;
    final int sampleRate;
    final int fftSize;
    final int referenceBin;
    final boolean playReference;

    DopplerSettings(double referenceHz, double soundSpeed, int sampleRate, int fftSize,
                    boolean playReference) {
        this.soundSpeed = soundSpeed;
        this.sampleRate = sampleRate;
        this.fftSize = fftSize;
        this.playReference = playReference;
        // The generator and the speed calculation share the same bin-centered reference.
        referenceBin = (int) Math.round(referenceHz / binWidthHz());
    }

    /** Returns the spacing between adjacent FFT bins in hertz. */
    double binWidthHz() {
        return (double) sampleRate / fftSize;
    }

    double frequencyHz(int bin) {
        return bin * binWidthHz();
    }

    /**
     * Estimates radial speed relative to the stationary phone. Positive speed means approaching.
     * With Play on, the phone emits the tone and receives a reflection. The round-trip relation is
     * f_received = f_reference * (c + v) / (c - v).
     * With Play off, a moving external source emits directly toward the phone. The one-way
     * relation is f_received = f_reference * c / (c - v).
     */
    double speedMetersPerSecond(int bin) {
        double reference = frequencyHz(referenceBin);
        double received = frequencyHz(bin);
        double denominator = playReference ? received + reference : received;
        return soundSpeed * ((received - reference) / denominator);
    }
}
