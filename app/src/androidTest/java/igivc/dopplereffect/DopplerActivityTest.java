package igivc.dopplereffect;

import android.widget.Button;
import android.widget.EditText;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class DopplerActivityTest {
    @Test
    public void opensWithSpectrumAndRejectsInvalidFftWindow() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                assertTrue(activity.findViewById(R.id.spectrum).isShown());
                EditText fftSize = activity.findViewById(R.id.fft_size);
                // An invalid FFT size must be rejected while the activity is still idle.
                fftSize.setText("8000");
                Button start = activity.findViewById(R.id.start_stop);
                start.performClick();
                assertNotNull(fftSize.getError());
                assertEquals(activity.getString(R.string.start), start.getText().toString());
            });
        }
    }
}
