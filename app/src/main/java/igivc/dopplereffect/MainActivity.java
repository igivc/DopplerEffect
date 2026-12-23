package igivc.dopplereffect;

import android.Manifest;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioManager;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * Manages the measurement controls, microphone permission, and the lifetime of the audio session.
 * The activity displays frames from the audio thread and keeps all view updates on the main thread.
 */
public class MainActivity extends ComponentActivity implements AudioSession.Listener {
    private EditText frequency;
    private EditText soundSpeed;
    private EditText sampleRate;
    private EditText fftSize;
    private CheckBox play;
    private Button startStop;
    private TextView status;
    private SpectrumView spectrum;
    private SharedPreferences preferences;
    private AudioSession session;
    private boolean stopping;
    private boolean resumed;
    private boolean startWhenResumed;
    private ActivityResultLauncher<String> microphonePermission;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this, SystemBarStyle.dark(Color.TRANSPARENT),
                SystemBarStyle.dark(Color.TRANSPARENT));
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        setContentView(R.layout.activity_main);

        View content = findViewById(R.id.main_content);
        // Keep the controls and spectrum clear of system bars, display cutouts, and the keyboard.
        ViewCompat.setOnApplyWindowInsetsListener(content, (view, windowInsets) -> {
            Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return windowInsets;
        });
        if (getResources().getBoolean(R.bool.wide_controls)) {
            LinearLayout controls = findViewById(R.id.controls);
            controls.setOrientation(LinearLayout.HORIZONTAL);
            findViewById(R.id.parameters).setLayoutParams(
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            findViewById(R.id.actions).setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        frequency = findViewById(R.id.central_frequency);
        soundSpeed = findViewById(R.id.sound_speed);
        sampleRate = findViewById(R.id.sample_rate);
        fftSize = findViewById(R.id.fft_size);
        play = findViewById(R.id.play_reference);
        startStop = findViewById(R.id.start_stop);
        status = findViewById(R.id.status);
        spectrum = findViewById(R.id.spectrum);
        preferences = getSharedPreferences("doppler_settings", MODE_PRIVATE);
        loadSettings();

        // Android may deliver the permission result before the activity has resumed.
        microphonePermission = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    if (granted) {
                        startWhenResumed = true;
                        startAfterPermission();
                    } else {
                        status.setText(R.string.microphone_permission_denied);
                    }
                });
        startStop.setOnClickListener(view -> {
            if (session != null) {
                stopMeasurement();
            } else if (readSettings() != null) {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    startMeasurement();
                } else {
                    microphonePermission.launch(Manifest.permission.RECORD_AUDIO);
                }
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        startAfterPermission();
    }

    @Override
    protected void onPause() {
        resumed = false;
        // Leaving the measurement screen ends both capture and optional playback.
        stopMeasurement();
        super.onPause();
    }

    private void startAfterPermission() {
        if (startWhenResumed && resumed && session == null) {
            startWhenResumed = false;
            startMeasurement();
        }
    }

    /**
     * Reads and locks the settings for one measurement. Play selects reflected-signal measurement
     * with a local tone or direct reception from a moving external source.
     */
    private void startMeasurement() {
        DopplerSettings settings = readSettings();
        if (settings == null) {
            return;
        }
        saveSettings();
        WindowInsetsControllerCompat controller = ViewCompat.getWindowInsetsController(startStop);
        if (controller != null) {
            controller.hide(WindowInsetsCompat.Type.ime());
        }
        startStop.requestFocus();
        setControlsEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        spectrum.setSettings(settings);
        int statusMessage = settings.playReference ? R.string.reference_reflected : R.string.reference_source;
        status.setText(getString(statusMessage,
                settings.frequencyHz(settings.referenceBin), settings.binWidthHz()));
        startStop.setText(R.string.stop);
        session = new AudioSession(this, settings, this);
        session.start();
    }

    private void stopMeasurement() {
        if (session != null && !stopping) {
            stopping = true;
            // Block another start until the audio thread has finished releasing its resources.
            startStop.setEnabled(false);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            session.requestStop();
        }
    }

    @Override
    public void onSpectrum(AudioSession source, SpectrumAnalyzer.Frame frame) {
        runOnUiThread(() -> {
            // A frame queued before Stop may arrive while the audio thread is shutting down.
            if (session == source && !stopping) {
                spectrum.setFrame(frame);
            }
        });
    }

    @Override
    public void onStopped(AudioSession source, int errorMessage) {
        runOnUiThread(() -> {
            if (session != source || isDestroyed()) {
                return;
            }
            session = null;
            stopping = false;
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            setControlsEnabled(true);
            // The audio thread reports completion after cleaning up capture and playback.
            startStop.setEnabled(true);
            startStop.setText(R.string.start);
            if (errorMessage != 0) {
                status.setText(errorMessage);
                spectrum.clear();
            }
        });
    }

    private void loadSettings() {
        frequency.setText(preferences.getString("frequency", Integer.toString((int) DopplerSettings.DEFAULT_FREQUENCY)));
        soundSpeed.setText(preferences.getString("sound_speed", Integer.toString((int) DopplerSettings.DEFAULT_SOUND_SPEED)));
        sampleRate.setText(preferences.getString("sample_rate", Integer.toString(DopplerSettings.DEFAULT_SAMPLE_RATE)));
        fftSize.setText(preferences.getString("fft_size", Integer.toString(DopplerSettings.DEFAULT_FFT_SIZE)));
        play.setChecked(preferences.getBoolean("play", false));
    }

    private void saveSettings() {
        preferences.edit()
                .putString("frequency", frequency.getText().toString())
                .putString("sound_speed", soundSpeed.getText().toString())
                .putString("sample_rate", sampleRate.getText().toString())
                .putString("fft_size", fftSize.getText().toString())
                .putBoolean("play", play.isChecked())
                .apply();
    }

    private void setControlsEnabled(boolean enabled) {
        frequency.setEnabled(enabled);
        soundSpeed.setEnabled(enabled);
        sampleRate.setEnabled(enabled);
        fftSize.setEnabled(enabled);
        play.setEnabled(enabled);
    }

    /**
     * Checks the numeric inputs before creating a session. The audio thread separately checks
     * whether the device can open the requested sample rate.
     */
    private DopplerSettings readSettings() {
        double requestedHz = number(frequency);
        double speed = number(soundSpeed);
        double rate = number(sampleRate);
        double size = number(fftSize);

        if (!Double.isFinite(rate) || rate < 4000 || rate > 192_000 || rate != (int) rate) {
            return invalid(sampleRate, R.string.invalid_rate);
        }
        int samples = (int) size;
        if (size != samples || samples < 4 || samples > DopplerSettings.MAX_FFT_SIZE
                || Integer.bitCount(samples) != 1) {
            return invalid(fftSize, R.string.invalid_fft);
        }
        // Check the rounded reference bin as well as the requested frequency.
        // DC and the Nyquist bin are outside the spectrum used for speed measurements.
        double bin = requestedHz / (rate / samples);
        if (!Double.isFinite(requestedHz) || requestedHz <= 0 || requestedHz >= rate / 2
                || Math.round(bin) < 1 || Math.round(bin) >= samples / 2) {
            return invalid(frequency, R.string.invalid_frequency);
        }
        if (!Double.isFinite(speed) || speed <= 0) {
            return invalid(soundSpeed, R.string.invalid_sound_speed);
        }
        return new DopplerSettings(requestedHz, speed, (int) rate, samples, play.isChecked());
    }

    private static double number(EditText input) {
        try {
            return Double.parseDouble(input.getText().toString().trim().replace(',', '.'));
        } catch (NumberFormatException ignored) {
            return Double.NaN;
        }
    }

    private DopplerSettings invalid(EditText field, int message) {
        field.requestFocus();
        field.setError(getString(message));
        status.setText(message);
        return null;
    }
}
