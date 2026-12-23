package igivc.dopplereffect;

/**
 * Computes a radix-2 FFT of one block of mono PCM samples and extracts the bins around the
 * reference. The audio thread reuses the analyzer and its work arrays between transforms.
 */
final class SpectrumAnalyzer {
    static final int DISPLAY_RADIUS = 88;
    private static final double PCM_SCALE = 32768.0;

    private final DopplerSettings settings;
    private final int firstBin;
    private final int lastBin;
    private final int[] reversed;
    private final double[] cosine;
    private final double[] sine;
    private final double[] real;
    private final double[] imaginary;

    SpectrumAnalyzer(DopplerSettings settings) {
        this.settings = settings;
        int size = settings.fftSize;
        // Real PCM has a mirrored negative-frequency spectrum. Display only positive-frequency
        // bins below Nyquist and clip the display range when the reference is close to an edge.
        firstBin = Math.max(1, settings.referenceBin - DISPLAY_RADIUS);
        lastBin = Math.min(size / 2 - 1, settings.referenceBin + DISPLAY_RADIUS);
        reversed = new int[size];
        cosine = new double[size / 2];
        sine = new double[size / 2];
        real = new double[size];
        imaginary = new double[size];

        // Precompute the bit-reversal order and complex rotation factors for this FFT size.
        int bits = Integer.numberOfTrailingZeros(size);
        for (int i = 0; i < size; i++) {
            reversed[i] = Integer.reverse(i) >>> (Integer.SIZE - bits);
        }
        for (int i = 0; i < size / 2; i++) {
            double angle = -2 * Math.PI * i / size;
            cosine[i] = Math.cos(angle);
            sine[i] = Math.sin(angle);
        }
    }

    /**
     * Transforms exactly one FFT block of signed 16-bit PCM and returns normalized amplitudes
     * indexed from the first displayed frequency bin.
     */
    Frame analyze(short[] samples) {
        int size = settings.fftSize;
        // Loading in bit-reversed order lets the iterative butterflies produce bins in order.
        // A rectangular window keeps a bin-aligned reference tone in its own bin.
        for (int i = 0; i < size; i++) {
            real[reversed[i]] = samples[i] / PCM_SCALE;
            imaginary[i] = 0;
        }
        // Each stage combines two transforms of half the current length.
        for (int length = 2; length <= size; length *= 2) {
            int half = length / 2;
            int twiddleStep = size / length;
            for (int start = 0; start < size; start += length) {
                for (int j = 0; j < half; j++) {
                    int left = start + j;
                    int right = left + half;
                    int twiddle = j * twiddleStep;
                    double re = real[right] * cosine[twiddle] - imaginary[right] * sine[twiddle];
                    double im = real[right] * sine[twiddle] + imaginary[right] * cosine[twiddle];
                    real[right] = real[left] - re;
                    imaginary[right] = imaginary[left] - im;
                    real[left] += re;
                    imaginary[left] += im;
                }
            }
        }

        // Hide the unshifted reference so direct sound and stationary reflections do not dominate
        // the display. Double the positive-frequency magnitude to account for its mirrored bin.
        float[] amplitudes = new float[lastBin - firstBin + 1];
        for (int bin = firstBin; bin <= lastBin; bin++) {
            if (bin != settings.referenceBin) {
                amplitudes[bin - firstBin] = (float) (2 * Math.hypot(real[bin], imaginary[bin]) / size);
            }
        }
        return new Frame(firstBin, amplitudes);
    }

    /** Holds a fresh amplitude array that the audio thread hands off to the UI. */
    static final class Frame {
        final int firstBin;
        final float[] amplitudes;

        Frame(int firstBin, float[] amplitudes) {
            this.firstBin = firstBin;
            this.amplitudes = amplitudes;
        }
    }
}
