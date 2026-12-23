package igivc.dopplereffect;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SpectrumAnalyzerTest {
    @Test
    public void referenceUsesTheNearestBin() {
        // Use the 20 kHz example from the article as a fixed frequency conversion fixture.
        DopplerSettings settings = settings(true);
        assertEquals(3715, settings.referenceBin);
        assertEquals(5.38330078125, settings.binWidthHz(), 1e-10);
        assertEquals(19998.96240234375, settings.frequencyHz(settings.referenceBin), 1e-10);
    }

    @Test
    public void fftSuppressesReferenceAndFindsWeakerShiftedTones() {
        DopplerSettings settings = settings(true);
        SpectrumAnalyzer analyzer = new SpectrumAnalyzer(settings);
        // Mix a strong carrier with a weaker reflection on each side of the reference bin.
        for (int shift : new int[]{-4, 5}) {
            int shiftedBin = settings.referenceBin + shift;
            short[] samples = new short[settings.fftSize];
            for (int i = 0; i < samples.length; i++) {
                double angle = 2 * Math.PI * i / samples.length;
                samples[i] = (short) Math.round(16000 * Math.sin(angle * settings.referenceBin)
                        + 1200 * Math.sin(angle * shiftedBin));
            }
            SpectrumAnalyzer.Frame frame = analyzer.analyze(samples);
            int strongest = 0;
            for (int i = 1; i < frame.amplitudes.length; i++) {
                if (frame.amplitudes[i] > frame.amplitudes[strongest]) {
                    strongest = i;
                }
            }
            assertEquals(shiftedBin, frame.firstBin + strongest);
            assertEquals(0, frame.amplitudes[settings.referenceBin - frame.firstBin], 0);
            assertEquals(1200 / 32768.0, frame.amplitudes[strongest], 1e-5);
        }
    }

    @Test
    public void reflectorSpeedInvertsTheDoubleDopplerEquation() {
        DopplerSettings settings = settings(true);
        double c = settings.soundSpeed;
        double reference = settings.frequencyHz(settings.referenceBin);
        // Reapply the forward relation for receding, stationary, and approaching reflectors.
        for (int shift : new int[]{-8, 0, 8}) {
            int bin = settings.referenceBin + shift;
            double v = settings.speedMetersPerSecond(bin);
            double prediction = reference * (c + v) / (c - v);
            assertEquals(settings.frequencyHz(bin), prediction, 1e-10);
            assertEquals(Integer.signum(shift), (int) Math.signum(v));
        }
        double speedInCentimeters = settings.speedMetersPerSecond(settings.referenceBin + 5) * 100;
        assertTrue(speedInCentimeters > 23 && speedInCentimeters < 23.2);
    }

    @Test
    public void sourceSpeedInvertsTheMovingSourceEquation() {
        DopplerSettings settings = settings(false);
        double c = settings.soundSpeed;
        double reference = settings.frequencyHz(settings.referenceBin);
        for (int shift : new int[]{-8, 0, 8}) {
            int bin = settings.referenceBin + shift;
            double v = settings.speedMetersPerSecond(bin);
            double prediction = reference * c / (c - v);
            assertEquals(settings.frequencyHz(bin), prediction, 1e-10);
            assertEquals(Integer.signum(shift), (int) Math.signum(v));
        }
    }

    private static DopplerSettings settings(boolean playReference) {
        return new DopplerSettings(20_000, 343, 44_100, 8_192, playReference);
    }
}
