package dk.foss.jarvis.assist;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class ScreenshotLifecycleTest {
    private final List<String> events = new ArrayList<>();
    private final ScreenshotLifecycle<String> lifecycle = new ScreenshotLifecycle<String>() {
        @Override void publish(long token, String image) {
            events.add(token + "=" + image);
        }

        @Override void launch(long token) {
            events.add("launch " + token);
        }
    };

    private void expect(String... expected) {
        assertEquals(Arrays.asList(expected), events);
    }

    @Test public void earlyScreenshotIsPublishedBeforeLaunch() {
        lifecycle.screenshot("early", 0);
        lifecycle.show(1, true, 10);
        lifecycle.timeout(1);
        expect("1=early", "launch 1");
    }

    @Test public void lateScreenshotUpdatesTimedOutRequestWithoutRelaunch() {
        lifecycle.show(2, true, 20);
        lifecycle.timeout(2);
        lifecycle.timeout(2);
        lifecycle.screenshot("late", 2000);
        expect("2=null", "launch 2", "2=late");
    }

    @Test public void earlyNullCompletesRequestImmediately() {
        lifecycle.screenshot(null, 0);
        lifecycle.show(3, true, 10);
        expect("3=null", "launch 3");
    }

    @Test public void expiredImageAndSupersededTimeoutAreIgnored() {
        lifecycle.screenshot("expired", 0);
        lifecycle.show(4, true, 2000);
        lifecycle.show(5, true, 2010);
        lifecycle.timeout(4);
        lifecycle.screenshot("current", 2020);
        expect("5=current", "launch 5");
    }

    @Test public void ordinaryShowDiscardsBufferedImageAndResetRetiresPendingRequest() {
        lifecycle.screenshot("unrequested", 0);
        lifecycle.show(6, false, 10);
        lifecycle.show(7, true, 20);
        lifecycle.reset();
        lifecycle.timeout(7);
        expect("launch 6");
    }
}
