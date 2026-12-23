package igivc.dopplereffect;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

/**
 * Owns microphone capture, optional reference playback, and FFT processing for one measurement.
 * Audio resources are opened and released on this worker thread.
 */
final class AudioSession extends Thread {
    /** Receives callbacks on the audio thread. A zero error message indicates a normal stop. */
    interface Listener {
        void onSpectrum(AudioSession session, SpectrumAnalyzer.Frame frame);
        void onStopped(AudioSession session, int errorMessage);
    }

    private static final int PCM = AudioFormat.ENCODING_PCM_16BIT;
    private static final int INPUT_CHANNEL = AudioFormat.CHANNEL_IN_MONO;
    private static final int OUTPUT_CHANNEL = AudioFormat.CHANNEL_OUT_MONO;
    private static final int READ_CHUNK = 1024;
    private static final long MIN_FRAME_INTERVAL_MS = 33;

    private final Context context;
    private final DopplerSettings settings;
    private final boolean playReference;
    private final Listener listener;
    private volatile boolean cancelled;

    AudioSession(Context context, DopplerSettings settings, boolean playReference, Listener listener) {
        super("Doppler audio");
        this.context = context.getApplicationContext();
        this.settings = settings;
        this.playReference = playReference;
        this.listener = listener;
    }

    /**
     * Signals the audio thread to stop. Interrupting the thread also wakes it if it is waiting
     * for microphone samples. Completion is reported separately after cleanup.
     */
    void requestStop() {
        cancelled = true;
        interrupt();
    }

    @Override
    public void run() {
        AudioRecord record = null;
        AudioTrack track = null;
        int errorMessage = R.string.microphone_error;
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            SpectrumAnalyzer analyzer = new SpectrumAnalyzer(settings);
            if (cancelled) {
                return;
            }

            // Open the microphone first so a capture failure cannot leave a tone playing.
            record = startRecording();
            if (playReference && !cancelled) {
                errorMessage = R.string.playback_error;
                track = createTone();
                if (cancelled) {
                    return;
                }
                track.play();
                if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                    throw new IllegalStateException("Reference playback did not start");
                }
            }
            if (!cancelled) {
                errorMessage = R.string.microphone_error;
                recordSpectrum(record, analyzer);
            }
            errorMessage = 0;
        } catch (InterruptedException ignored) {
            errorMessage = 0;
            Thread.currentThread().interrupt();
        } catch (RuntimeException error) {
            Log.w("DopplerAudio", "Audio session ended", error);
        } finally {
            // Attempt both releases even if the first one fails, then notify the activity.
            try {
                if (track != null) {
                    track.release();
                }
            } finally {
                try {
                    if (record != null) {
                        record.release();
                    }
                } finally {
                    listener.onStopped(this, cancelled ? 0 : errorMessage);
                }
            }
        }
    }

    private AudioRecord startRecording() {
        int minBytes = AudioRecord.getMinBufferSize(settings.sampleRate, INPUT_CHANNEL, PCM);
        if (minBytes <= 0) {
            throw new IllegalArgumentException("Unsupported input sample rate: " + settings.sampleRate);
        }
        // Prefer raw capture to avoid audio processing that can alter weak Doppler peaks.
        // Use the voice recognition input if raw capture is unavailable or fails to open.
        AudioManager audioManager = context.getSystemService(AudioManager.class);
        if (audioManager != null && "true".equalsIgnoreCase(
                audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED))) {
            try {
                return openRecorder(MediaRecorder.AudioSource.UNPROCESSED, minBytes);
            } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException error) {
                Log.i("DopplerAudio", "Unprocessed capture unavailable; trying voice recognition", error);
            }
        }
        return openRecorder(MediaRecorder.AudioSource.VOICE_RECOGNITION, minBytes);
    }

    @SuppressLint("MissingPermission") // The activity checks that RECORD_AUDIO has been granted.
    private AudioRecord openRecorder(int source, int minBytes) {
        AudioRecord record = new AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(format(INPUT_CHANNEL))
                .setBufferSizeInBytes(Math.max(minBytes * 2, READ_CHUNK * Short.BYTES))
                .build();
        try {
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("Microphone capture did not start");
            }
            return record;
        } catch (RuntimeException error) {
            record.release();
            throw error;
        }
    }

    /**
     * Prepares a looping sine wave at the center frequency of the selected FFT bin.
     * One FFT block contains an integer number of periods, so repeating it keeps the phase
     * continuous across loop boundaries. Short blocks are repeated to fill about 250 ms or more.
     */
    private AudioTrack createTone() {
        int repeats = Math.max(1, (settings.sampleRate / 4 + settings.fftSize - 1) / settings.fftSize);
        short[] tone = new short[settings.fftSize * repeats];
        double radians = 2 * Math.PI * settings.referenceBin / settings.fftSize;
        for (int i = 0; i < settings.fftSize; i++) {
            tone[i] = (short) Math.round(Short.MAX_VALUE * 0.25 * Math.sin(radians * i));
        }
        for (int i = 1; i < repeats; i++) {
            System.arraycopy(tone, 0, tone, i * settings.fftSize, settings.fftSize);
        }

        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                .setAudioFormat(format(OUTPUT_CHANNEL))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(tone.length * Short.BYTES)
                .build();
        try {
            if (track.write(tone, 0, tone.length) != tone.length
                    || track.setLoopPoints(0, tone.length, -1) != AudioTrack.SUCCESS) {
                throw new IllegalStateException("Unable to load the reference tone");
            }
            return track;
        } catch (RuntimeException error) {
            track.release();
            throw error;
        }
    }

    private AudioFormat format(int channelMask) {
        return new AudioFormat.Builder()
                .setEncoding(PCM)
                .setSampleRate(settings.sampleRate)
                .setChannelMask(channelMask)
                .build();
    }

    /**
     * Accumulates partial reads into non-overlapping FFT blocks. Nonblocking reads and a short,
     * interruptible sleep keep Stop responsive when no samples are ready.
     */
    private void recordSpectrum(AudioRecord record, SpectrumAnalyzer analyzer) throws InterruptedException {
        short[] samples = new short[settings.fftSize];
        int filled = 0;
        long nextFrame = 0;
        while (!cancelled) {
            int count = record.read(samples, filled, settings.fftSize - filled, AudioRecord.READ_NON_BLOCKING);
            if (count < 0) {
                throw new IllegalStateException("AudioRecord read failed: " + count);
            }
            if (count == 0) {
                Thread.sleep(5);
                continue;
            }
            filled += count;
            if (filled == samples.length) {
                // At short window sizes, skip complete blocks to limit calculation and drawing
                // to roughly 30 frames per second. Each analyzed block still has the full FFT size.
                long now = SystemClock.elapsedRealtime();
                if (now >= nextFrame) {
                    listener.onSpectrum(this, analyzer.analyze(samples));
                    nextFrame = now + MIN_FRAME_INTERVAL_MS;
                }
                filled = 0;
            }
        }
    }
}
