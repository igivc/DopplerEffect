package igivc.dopplereffect;

/** Immutable sampling parameters and frequency conversions for one measurement. */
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

    DopplerSettings(double referenceHz, double soundSpeed, int sampleRate, int fftSize) {
        this.soundSpeed = soundSpeed;
        this.sampleRate = sampleRate;
        this.fftSize = fftSize;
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
     * Estimates the reflector's radial speed from the returned frequency.
     * With c as the speed of sound and v positive toward the phone, the round-trip Doppler
     * relation is f_received = f_reference * (c + v) / (c - v). Solving for v gives the
     * expression below. A negative result indicates that the reflector is moving away.
     */
    double reflectorSpeedMetersPerSecond(int bin) {
        double reference = frequencyHz(referenceBin);
        double received = frequencyHz(bin);
        return soundSpeed * ((received - reference) / (received + reference));
    }
}
