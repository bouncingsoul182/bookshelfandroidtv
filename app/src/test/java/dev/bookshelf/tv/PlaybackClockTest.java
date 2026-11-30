package dev.bookshelf.tv;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class PlaybackClockTest {
    @Test public void pausedAndBufferingIntervalsDoNotCount() {
        PlaybackClock clock = new PlaybackClock();
        clock.reset(1000);
        clock.update(false, 5000);
        clock.update(true, 6000);
        clock.update(false, 8500);
        clock.update(false, 20000);
        clock.update(true, 25000);
        clock.update(false, 26750);
        assertEquals(4.25, clock.seconds(), 0.00001);
    }

    @Test public void checkpointsDoNotDoubleCountListening() {
        PlaybackClock clock = new PlaybackClock();
        clock.reset(0);
        clock.update(true, 100);
        clock.update(true, 1100);
        clock.update(true, 1100);
        clock.update(true, 2100);
        clock.update(false, 3100);
        assertEquals(3, clock.seconds(), 0);
    }

    @Test public void switchingBooksResetsListeningTotal() {
        PlaybackClock clock = new PlaybackClock();
        clock.reset(0);
        clock.update(true, 0);
        clock.update(false, 5000);
        clock.reset(6000);
        clock.update(true, 7000);
        clock.update(false, 9000);
        assertEquals(2, clock.seconds(), 0);
    }
}
